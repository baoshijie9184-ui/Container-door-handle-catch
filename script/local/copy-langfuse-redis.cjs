// Run with the deployed Langfuse Worker image and its ioredis dependency.
// Connection credentials arrive on stdin. The callers stop both Langfuse writers before copy.
const { createRequire } = require("node:module");
const { stdin } = require("node:process");
const { text } = require("node:stream/consumers");
const redisRequire = createRequire("/app/worker/node_modules/@langfuse/shared/package.json");
const Redis = redisRequire("ioredis");

class MigrationError extends Error {}
function check(condition, message) {
  if (!condition) throw new MigrationError(message);
}

async function keys(client) {
  const result = new Map();
  let cursor = "0";
  do {
    const [next, batch] = await client.scanBuffer(cursor, "COUNT", 256);
    for (const key of batch) result.set(key.toString("hex"), key);
    cursor = next.toString();
  } while (cursor !== "0");
  return result;
}

function unpack(replies) {
  return replies.map(([error, value]) => {
    if (error) throw error;
    return value;
  });
}

async function readBatch(client, batch) {
  const pipe = client.pipeline();
  for (const key of batch) pipe.dumpBuffer(key).pexpiretime(key);
  return unpack(await pipe.exec());
}

// Redis may serialize an unordered hash or set differently after RESTORE.
async function equalUnordered(source, target, key) {
  const type = await source.type(key);
  if (!["hash", "set"].includes(type) || type !== await target.type(key)) return false;
  async function entries(client) {
    if (type === "set") return (await client.smembersBuffer(key)).map(v => v.toString("hex")).sort();
    const fields = await client.callBuffer("HGETALL", key);
    const pairs = [];
    for (let n = 0; n < fields.length; n += 2) {
      pairs.push(fields[n].toString("hex") + ":" + fields[n + 1].toString("hex"));
    }
    return pairs.sort();
  }
  const [a, b] = await Promise.all([entries(source), entries(target)]);
  return a.length === b.length && a.every((entry, i) => entry === b[i]);
}

async function queueState(client, allKeys) {
  const queues = [...allKeys.values()].map(k => k.toString()).filter(k => k.endsWith(":meta"));
  const totals = { queues: queues.length, waiting: 0, active: 0, delayed: 0, prioritized: 0 };
  for (const meta of queues) {
    const base = meta.slice(0, -4);
    const result = unpack(await client.pipeline().llen(base + "wait").llen(base + "active")
      .zcard(base + "delayed").zcard(base + "prioritized").exec());
    for (const [i, name] of ["waiting", "active", "delayed", "prioritized"].entries()) totals[name] += result[i];
  }
  return totals;
}

async function transfer(source, target, sourceKeys) {
  const all = [...sourceKeys.values()];
  let restored = 0;
  for (let start = 0; start < all.length; start += 96) {
    const batch = all.slice(start, start + 96);
    const rows = await readBatch(source, batch);
    const pipe = target.pipeline();
    for (const [i, key] of batch.entries()) {
      const [value, expiry] = rows.slice(i * 2, i * 2 + 2);
      if (value === null || expiry === -2 || (expiry > 0 && expiry <= Date.now())) continue;
      if (expiry === -1) pipe.restore(key, 0, value);
      else pipe.restore(key, expiry, value, "ABSTTL");
      restored++;
    }
    if (pipe.length) unpack(await pipe.exec());
  }
  return restored;
}

async function verify(source, target) {
  const [left, right] = await Promise.all([keys(source), keys(target)]);
  const all = [...new Map([...left, ...right]).values()];
  let verified = 0;
  for (let start = 0; start < all.length; start += 96) {
    const batch = all.slice(start, start + 96);
    const [a, b] = await Promise.all([readBatch(source, batch), readBatch(target, batch)]);
    for (const [i, key] of batch.entries()) {
      const [value, expiry] = a.slice(i * 2, i * 2 + 2);
      const [copy, copyExpiry] = b.slice(i * 2, i * 2 + 2);
      if (value === null || copy === null || expiry === -2 || copyExpiry === -2) {
        const [inSource, inTarget] = await Promise.all([source.exists(key), target.exists(key)]);
        check(!inSource && !inTarget, "Key missing on one side");
        continue;
      }
      check(expiry === copyExpiry, "Expiration timestamp differs");
      check(value.equals(copy) || await equalUnordered(source, target, key), "Restored value differs");
      verified++;
    }
  }
  return verified;
}

async function unused(client, db) {
  const own = String(await client.client("ID"));
  const lines = (await client.client("LIST")).trim().split("\n");
  const other = lines.some(row => {
    const fields = Object.fromEntries(row.split(" ").map(f => f.split("=", 2)));
    return fields.db === String(db) && fields.id !== own;
  });
  return !other && await client.dbsize() === 0;
}

async function main() {
  const mode = process.argv[2];
  check(["inspect", "copy", "verify"].includes(mode), "Unknown migration mode");
  const conf = JSON.parse(await text(stdin));
  check(Number.isInteger(conf.database) && conf.database > 0 && conf.database < 16, "Select a non-business database");
  const connect = (host, password, db) => {
    const client = new Redis({host, password, db, lazyConnect: true, connectTimeout: 5000,
      maxRetriesPerRequest: 0, retryStrategy: () => null});
    client.on("error", () => {});
    return client;
  };
  const source = connect("langfuse-redis", conf.sourcePassword, 0);
  const target = connect("redis", conf.targetPassword, conf.database);
  const stagingDb = conf.database === 15 ? 14 : 15;
  const staging = connect("redis", conf.targetPassword, stagingDb);
  try {
    await Promise.all([source.connect(), target.connect()]);
    const identity = async client => (await client.info("server")).match(/^run_id:(\w+)/m)?.[1];
    const [from, to] = await Promise.all([identity(source), identity(target)]);
    check(from && to && from !== to && from === conf.sourceRunId && to === conf.targetRunId, "Redis identity changed");
    check((await target.config("GET", "appendonly"))[1] === "yes" &&
      (await target.config("GET", "maxmemory-policy"))[1] === "noeviction", "Target queue persistence or eviction policy differs");
    const sourceKeys = await keys(source);
    const report = { sourceKeys: sourceKeys.size, database: conf.database, targetKeys: await target.dbsize(),
      sourceQueues: await queueState(source, sourceKeys) };
    if (mode === "copy") {
      check(await unused(target, conf.database), "Target database is occupied");
      check(report.sourceQueues.active === 0, "Source has active BullMQ jobs");
      await staging.connect();
      check(await unused(staging, stagingDb), "Staging database is occupied");
      try {
        report.restored = await transfer(source, staging, sourceKeys);
        report.verified = await verify(source, staging);
        report.targetQueues = await queueState(staging, await keys(staging));
        check(JSON.stringify(report.sourceQueues) === JSON.stringify(report.targetQueues), "Queue state differs");
        check(await unused(target, conf.database), "Target acquired a consumer during the copy");
      } catch (error) {
        // Only remove keys from this snapshot in the previously empty staging DB.
        const partial = [...(await keys(staging)).entries()].filter(([id]) => sourceKeys.has(id));
        for (let i = 0; i < partial.length; i += 96) {
          await staging.unlink(...partial.slice(i, i + 96).map(([, key]) => key));
        }
        throw error;
      }
      await target.swapdb(stagingDb, conf.database);
    }
    if (mode === "verify") {
      report.verified = await verify(source, target);
      report.targetQueues = await queueState(target, await keys(target));
      check(JSON.stringify(report.sourceQueues) === JSON.stringify(report.targetQueues), "Queue state differs");
    }
    console.log(JSON.stringify(report));
  } finally {
    source.disconnect();
    target.disconnect();
    staging.disconnect();
  }
}
main().catch(error => {
  console.error(error instanceof MigrationError ? error.message : "Redis operation failed");
  process.exitCode = 1;
});
