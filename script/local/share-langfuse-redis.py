#!/usr/bin/env python3
"""Move the local Langfuse queue to a separate database in the DoorHandle Redis."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import time
from urllib.parse import quote

import requests


ROOT = Path(__file__).resolve().parents[2]
HERE = ROOT / "work/langfuse-shared-redis-8080"
PRIVATE = HERE / "private"
LAUNCHER = ROOT / "work/single-local-8080/observability"
OVERLAY = ROOT / "deploy/compose/compose.langfuse-shared-redis.local.yml"
COPY = ROOT / "script/local/copy-langfuse-redis.cjs"
ORIGINAL = PRIVATE / "original-launcher"
PROPOSED = PRIVATE / "shared-launcher"
CONNECTION = PRIVATE / "redis.env"
STATE = HERE / "migration.json"
SOURCE = "doorhandle-review-provider-langfuse-redis-1"
TARGET = "doorhandle-monolith-redis-1"
PREFIX = "doorhandle-review-provider-langfuse-"
WEB = PREFIX + "web-1"
WORKER = PREFIX + "worker-1"
STORAGE = PREFIX + "storage-1"
NETWORK = "doorhandle-monolith_doorhandle-network"
OBS_NETWORK = "doorhandle-review-provider_langfuse-data"


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def run(args, **kwargs):
    return subprocess.run(args, cwd=ROOT, check=True, stdout=subprocess.PIPE, **kwargs).stdout


def info(container):
    return json.loads(run(["docker", "inspect", container]))[0]


def env(container):
    return dict(item.split("=", 1) for item in container["Config"]["Env"])


def save(path, content, mode=0o600):
    temp = path.with_suffix(path.suffix + ".new")
    temp.write_bytes(content)
    temp.chmod(mode)
    temp.replace(path)


def record(state, **changes):
    state.update(changes)
    save(STATE, (json.dumps(state, indent=2) + "\n").encode())


def digest(data):
    return hashlib.sha256(data).hexdigest()


def revision():
    return run(["git", "rev-parse", "HEAD"]).decode().strip()


def redis_id(name, var):
    cmd = 'export REDISCLI_AUTH="$' + var + '"; exec redis-cli --raw INFO server'
    data = run(["docker", "exec", name, "sh", "-c", cmd]).decode()
    return re.search(r"^run_id:([a-f0-9]+)", data, re.M)[1]


def connection(source, target, db, source_var="REDIS_AUTH", target_var="REDIS_PASSWORD"):
    return {"sourcePassword": env(info(source))[source_var], "sourceRunId": redis_id(source, source_var),
            "targetPassword": env(info(target))[target_var], "targetRunId": redis_id(target, target_var),
            "database": db}


def migrate(mode, networks, image, config):
    args = ["docker", "run", "--pull", "never", "--rm", "-i", "--read-only", "--cap-drop", "ALL",
            "--security-opt", "no-new-privileges", "--memory", "192m"]
    for network in networks:
        args += ["--network", "name=" + network]
    args += ["--mount", f"type=bind,src={COPY},dst=/run/copy.cjs,readonly",
             "--entrypoint", "node", image, "/run/copy.cjs", mode]
    return json.loads(run(args, input=json.dumps(config).encode()))


def compose(args, candidate=False):
    extra = ["--env-file", str(CONNECTION), "-f", str(OVERLAY)] if candidate else []
    return run([str(LAUNCHER), *extra, *args], env={**os.environ, "COMPOSE_REMOVE_ORPHANS": "false"})


def prepare(db):
    require(1 <= db < 16, "Choose a separate Redis database")
    old = LAUNCHER.read_bytes()
    if STATE.exists():
        old_state = json.loads(STATE.read_bytes())
        require(old_state["phase"] in ("prepared", "source-restored") and
                digest(old) == old_state["launcherBefore"], "An existing cutover is already in progress")
    anchor = b'  --profile langfuse --profile observability "$@"'
    require(old.count(anchor) == 1 and str(OVERLAY.name).encode() not in old, "Unexpected observability launcher")
    new = old.replace(anchor, ('  --env-file "$repo/work/langfuse-shared-redis-8080/private/redis.env" '
                              '-f "$repo/deploy/compose/compose.langfuse-shared-redis.local.yml" ').encode() + anchor.lstrip())
    c = connection(SOURCE, TARGET, db)
    url = "redis://:" + quote(c["targetPassword"], safe="") + f"@redis:6379/{db}"
    save(CONNECTION, ("LF_SHARED_REDIS_URL='" + url + "'\n").encode())
    save(ORIGINAL, old, 0o700)
    save(PROPOSED, new, 0o700)
    previous = json.loads(compose(["config", "--format", "json"]))["services"]
    future = json.loads(compose(["config", "--format", "json"], candidate=True))["services"]
    require(set(previous) - set(future) == {"langfuse-redis"} and not set(future) - set(previous),
            "The candidate must retire only the private Redis service")
    for service in ["langfuse-web", "langfuse-worker"]:
        was, will = previous[service], future[service]
        live = info("doorhandle-review-provider-" + service + "-1")
        require(json.loads(run(["docker", "image", "inspect", will["image"]]))[0]["Id"] == live["Image"],
                "Langfuse image differs from the deployed image")
        require(set(was["depends_on"]) - set(will["depends_on"]) == {"langfuse-redis"} and
                "langfuse-storage" in will["depends_on"], "Storage dependencies changed")
        require(will["environment"]["REDIS_CONNECTION_STRING"] == url, "Unexpected target URL")
        for key, value in will["environment"].items():
            if key.startswith("LANGFUSE_S3_") or key in ("DATABASE_URL", "CLICKHOUSE_URL", "CLICKHOUSE_PASSWORD"):
                require(value == env(live).get(key), "Persistent storage settings changed")
        require(was["volumes"] == will["volumes"], "Storage or certificates changed")
    names = [SOURCE, TARGET, WEB, WORKER, STORAGE, PREFIX+"postgres-1", PREFIX+"clickhouse-1"]
    record({}, phase="prepared", db=db, launcherBefore=digest(old), launcherAfter=digest(new),
           overlay=digest(OVERLAY.read_bytes()), helper=digest(COPY.read_bytes()),
           originalIds={name: info(name)["Id"] for name in names})


def live_copy(mode, state):
    config = connection(SOURCE, TARGET, state["db"])
    return migrate(mode, [OBS_NETWORK, NETWORK], info(WORKER)["Image"], config)


def rehearse(state, rev):
    require(state["phase"] == "prepared", "Prepare the configuration first")
    rev = run(["git", "rev-parse", "--verify", rev + "^{commit}"]).decode().strip()
    for file in (OVERLAY, COPY, Path(__file__).resolve()):
        require(file.read_bytes() == run(["git", "show", f"{rev}:{file.relative_to(ROOT)}"]),
                "Rehearse committed inputs")
    network = "doorhandle-redis-rehearsal-" + secrets.token_hex(5)
    names = []
    run(["docker", "network", "create", "--internal", network])
    try:
        password = secrets.token_hex(24)
        for alias in ["langfuse-redis", "redis"]:
            name = network + "-" + alias
            run(["docker", "run", "-d", "--rm", "--pull", "never", "--network", network,
                 "--network-alias", alias, "--name", name, "--tmpfs", "/data",
                 "-e", "QUEUE_PASSWORD", "--entrypoint", "sh", info(TARGET)["Image"],
                 "-c", 'exec redis-server --appendonly yes --requirepass "$QUEUE_PASSWORD"'],
                env={**os.environ, "QUEUE_PASSWORD": password})
            names.append(name)
        def cli(name, *cmd):
            return run(["docker", "exec", name, "sh", "-c",
                        'export REDISCLI_AUTH="$QUEUE_PASSWORD"; exec redis-cli --raw "$@"', "_", *cmd])
        for name in names:
            for _ in range(30):
                if cli(name, "PING").strip() == b"PONG":
                    break
                time.sleep(0.2)
        seed = """redis.call('set','ttl',string.char(0,255,10),'PX',180000);
        redis.call('hset','bull:jobs:meta','version','1');
        redis.call('zadd','bull:jobs:delayed',123456,'scheduled');
        redis.call('rpush','bull:jobs:wait','queued');
        redis.call('sadd','set','first','second');
        redis.call('xadd','stream','*','message','value'); return 1"""
        require(cli(names[0], "EVAL", seed, "0").strip() == b"1", "Fixture setup failed")
        require(cli(names[1], "SET", "business-sentinel", "present").strip() == b"OK", "Fixture setup failed")
        config = connection(*names, state["db"], "QUEUE_PASSWORD", "QUEUE_PASSWORD")
        img = info(WORKER)["Image"]
        copied = migrate("copy", [network], img, config)
        require(copied["verified"] == 6 and copied["targetQueues"]["delayed"] == 1 and
                copied["targetQueues"]["waiting"] == 1, "Queue fixture readback failed")
        require(cli(names[1], "GET", "business-sentinel").strip() == b"present" and
                cli(names[1], "DBSIZE").strip() == b"1", "DB 0 changed during rehearsal")
        require(cli(names[0], "DBSIZE").strip() == b"6", "Source changed during rehearsal")
        try:
            migrate("copy", [network], img, config)
        except subprocess.CalledProcessError:
            pass
        else:
            raise RuntimeError("Occupied destination was accepted")
        require(migrate("verify", [network], img, config)["verified"] == 6, "Retry damaged existing keys")
        record(state, rehearsedCommit=rev, rehearsal=copied)
    finally:
        for name in reversed(names):
            subprocess.run(["docker", "rm", "-f", name], stdout=subprocess.DEVNULL, check=True)
        run(["docker", "network", "rm", network])


def activate(state):
    require(state["phase"] == "prepared" and state.get("rehearsedCommit"), "An accepted candidate is required")
    require(digest(LAUNCHER.read_bytes()) == state["launcherBefore"], "The launcher changed")
    require(all(info(name)["Id"] == cid for name, cid in state["originalIds"].items()), "Runtime identities changed")
    pre = live_copy("inspect", state)
    require(pre["targetKeys"] == 0, "The target Redis database is in use")
    # Keep a native, AOF-independent recovery file. Old Redis remains authoritative until publication.
    backup = PRIVATE / f"source-before-{time.time_ns()}.rdb"
    with backup.open("xb") as out:
        subprocess.run(["docker", "exec", SOURCE, "sh", "-c",
                        'export REDISCLI_AUTH="$REDIS_AUTH"; exec redis-cli --rdb -'], stdout=out,
                       stderr=subprocess.PIPE, check=True, timeout=60)
    require(backup.read_bytes()[:5] == b"REDIS", "Invalid source backup")
    business = {n: info(n) for n in ("doorhandle-monolith-backend-1", "doorhandle-monolith-detection-worker-1")}
    require(all(c["State"].get("Health", {}).get("Status") == "healthy" for c in business.values()),
            "Wait for the business deployment to become healthy")
    record(state, phase="quiescing", preflight=pre, backupFile=backup.name, backupSha256=digest(backup.read_bytes()),
           businessBefore={n:c["Id"] for n,c in business.items()})
    try:
        run(["docker", "stop", "--time", "30", state["originalIds"][WEB]])
        run(["docker", "stop", "--time", "45", state["originalIds"][WORKER]])
        copied = live_copy("copy", state)
        record(state, phase="copied", copy=copied)
        save(LAUNCHER, PROPOSED.read_bytes(), 0o700)
    except BaseException:
        for name in [WORKER, WEB]:
            run(["docker", "start", state["originalIds"][name]])
        record(state, phase="source-restored")
        raise
    record(state, phase="target-selected")
    start_target(state)


def start_target(state):
    require(state["phase"] in ("target-selected", "target-started"), "No verified copy to start")
    require(digest(LAUNCHER.read_bytes()) == state["launcherAfter"], "Wrong Redis destination in launcher")
    compose(["up", "-d", "--no-deps", "--no-build", "--pull", "never", "langfuse-web", "langfuse-worker"])
    until = time.monotonic() + 150
    while time.monotonic() < until:
        if all(info(name)["State"].get("Health", {}).get("Status") == "healthy" for name in [WEB, WORKER]):
            record(state, phase="target-started")
            return
        time.sleep(2)
    raise RuntimeError("Check the selected target; preserve its queue after writers have started")


def verify_trace():
    http = requests.Session()
    http.trust_env = False
    trace = secrets.token_hex(16)
    span = secrets.token_hex(8)
    start = time.time_ns()
    response = http.get("http://127.0.0.1:8080/nginx-health", timeout=8)
    response.raise_for_status()
    end = time.time_ns()
    collector = info("doorhandle-monolith-otel-collector-1")["NetworkSettings"]["Networks"][NETWORK]["IPAddress"]
    name = "doorhandle.nginx.health"
    span_data = {"traceId": trace, "spanId": span, "name": name, "kind": 3,
                 "startTimeUnixNano": str(start), "endTimeUnixNano": str(end), "status": {"code": 1},
                 "attributes": [{"key": "http.response.status_code", "value": {"intValue": str(response.status_code)}}]}
    payload = {"resourceSpans": [{"resource": {"attributes": [{"key": "service.name",
                "value": {"stringValue": "doorhandle-operations"}}]},
                "scopeSpans": [{"scope": {"name": "doorhandle.local"}, "spans": [span_data]}]}]}
    http.post(f"http://{collector}:4318/api/public/otel/v1/traces", json=payload, timeout=8).raise_for_status()
    envs = env(info(WEB))
    auth = (envs["LANGFUSE_INIT_PROJECT_PUBLIC_KEY"], envs["LANGFUSE_INIT_PROJECT_SECRET_KEY"])
    until = time.monotonic() + 100
    while time.monotonic() < until:
        read = http.get("http://127.0.0.1:13000/api/public/v2/observations", auth=auth,
                        params={"traceId": trace, "fields": "core,basic", "limit": 10}, timeout=8)
        read.raise_for_status()
        if any(row.get("traceId") == trace and row.get("name") == name for row in read.json()["data"]):
            return trace
        time.sleep(2)
    raise RuntimeError("The measured 8080 request did not appear in Langfuse")


def verify_and_retire(state):
    require(state["phase"] in ("target-started", "retiring"), "Start and verify both target writers first")
    live = {name: info(name) for name in [TARGET, WEB, WORKER, STORAGE, PREFIX+"postgres-1", PREFIX+"clickhouse-1"]}
    for name, row in live.items():
        require(row["State"].get("Health", {}).get("Status") == "healthy", "An active dependency is unhealthy")
        if name not in (WEB, WORKER):
            require(row["Id"] == state["originalIds"][name], "A persistent service was replaced")
    raw = run(["docker", "exec", TARGET, "sh", "-c",
               'export REDISCLI_AUTH="$REDIS_PASSWORD"; exec redis-cli --raw CLIENT LIST']).decode()
    clients = [dict(field.split("=", 1) for field in row.split() if "=" in field) for row in raw.splitlines()]
    counts = {}
    for name in (WEB, WORKER):
        ip = live[name]["NetworkSettings"]["Networks"][NETWORK]["IPAddress"]
        counts[name] = sum(c.get("addr","").rsplit(":",1)[0] == ip and c.get("db") == str(state["db"]) for c in clients)
        require(counts[name] > 0, "Langfuse has no connections to its shared Redis database")
    trace = verify_trace()
    record(state, phase="retiring", clientCounts=counts, traceId=trace)
    present = run(["docker", "ps", "-aq", "--no-trunc", "--filter", "name=^/"+SOURCE+"$"]).decode().split()
    if present:
        require(present == [state["originalIds"][SOURCE]], "Private Redis identity changed")
        old = info(SOURCE)
        retained = [m["Name"] for m in old["Mounts"] if m["Type"] == "volume" and m["Destination"] == "/data"]
        require(len(retained) == 1, "Expected the original queue recovery volume")
        if old["State"]["Running"]:
            listing = run(["docker","exec",SOURCE,"sh","-c",
                           'export REDISCLI_AUTH="$REDIS_AUTH"; exec redis-cli --raw CLIENT LIST']).decode()
            require(all("addr=127.0.0.1:" in row for row in listing.splitlines()), "The old Redis still has consumers")
            run(["docker","stop",old["Id"]])
        record(state, retainedVolume=retained[0])
        run(["docker","rm",old["Id"]])
    info_volume = run(["docker","volume","inspect","--format","{{.Name}}",state["retainedVolume"]]).decode().strip()
    require(info_volume == state["retainedVolume"], "Recovery volume is missing")
    require("langfuse-redis" not in compose(["config","--services"]).decode().splitlines(),
            "Normal startup would create a private Redis")
    business = {n: info(n) for n in state["businessBefore"]}
    require(all(c["State"].get("Health", {}).get("Status") == "healthy" for c in business.values()),
            "Business health readback failed")
    record(state, phase="complete", completedAt=int(time.time()),
           businessContainersMatch=all(c["Id"] == state["businessBefore"][n] for n,c in business.items()))


def main():
    import fcntl
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("operation", choices=["prepare", "rehearse", "activate", "start-target", "verify-and-retire"])
    parser.add_argument("--database", type=int, default=1)
    parser.add_argument("--revision", help="Fixed local candidate for rehearsal; defaults to HEAD")
    args = parser.parse_args()
    os.umask(0o077)
    PRIVATE.mkdir(parents=True, exist_ok=True)
    with (HERE/"migration.lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        if args.operation == "prepare":
            prepare(args.database)
        else:
            state = json.loads(STATE.read_bytes())
            require(digest(OVERLAY.read_bytes()) == state["overlay"] and digest(COPY.read_bytes()) == state["helper"],
                    "Candidate files changed")
            if args.operation == "rehearse":
                rehearse(state, args.revision or revision())
            elif args.operation == "activate":
                activate(state)
            elif args.operation == "start-target":
                start_target(state)
            else:
                verify_and_retire(state)
    print(json.loads(STATE.read_bytes())["phase"])


if __name__ == "__main__":
    main()
