#!/usr/bin/env python3
"""Apply verified migration 015 to the current local 8080 business database.

Run check-cdhc-number-migration.py --category-prefixes on the same fixed revision.
Back up the live database, preserve stable identities and validate API readback.
No service replacement, account creation, password reset or historical OSS move.
"""
from pathlib import Path
import gzip
import hashlib
import importlib.util
import json
import re
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[2]
HERE = ROOT / "work/employee-category-prefixes-8080"
MIGRATION = ROOT / "sql/mysql/compact/015-collection-maintenance-number-prefixes.sql"
spec = importlib.util.spec_from_file_location("accounts", ROOT / "script/local/provision-inspector-accounts.py")
accounts = importlib.util.module_from_spec(spec)
spec.loader.exec_module(accounts)


def preserved_rows(table):
    assert table in ("employee", "device_usage")
    columns = [row[0] for row in accounts.sql("SELECT column_name FROM information_schema.columns "
               f"WHERE table_schema=DATABASE() AND table_name='{table}' ORDER BY ordinal_position")
               if row[0] not in ("employee_number", "version")]
    assert all(re.fullmatch("[a-z_]+", column) for column in columns)
    return accounts.digest(accounts.sql("SELECT id,SHA2(JSON_ARRAY(" +
        ",".join("CAST(`" + column + "` AS CHAR)" for column in columns) + "),256) FROM `" + table + "` ORDER BY id"))


def page_records(client, path):
    rows = []
    page = 1
    while True:
        data = accounts.request(client, path + ("&" if "?" in path else "?") + f"page={page}&size=100")
        rows.extend(data["records"])
        if len(rows) == int(data["total"]):
            return rows
        assert data["records"] and len(rows) < int(data["total"])
        page += 1


def main():
    revision = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
    assert not subprocess.check_output(["git", "status", "--porcelain"], cwd=ROOT, text=True).strip()
    verification = json.loads((HERE / "migration-check.json").read_text())
    assert verification["passed"] and verification["revision"] == revision
    assert verification["migrationSha256"] == hashlib.sha256(MIGRATION.read_bytes()).hexdigest()
    live = json.loads(subprocess.check_output(["docker", "inspect", "doorhandle-monolith-backend-1"], text=True))[0]
    environment = dict(line.split("=", 1) for line in live["Config"]["Env"] if "=" in line)
    assert accounts.SCHEMA in environment["DB_URL"] and live["State"]["Health"]["Status"] == "healthy"
    assert accounts.sql("SELECT (SELECT COUNT(*) FROM agent_run WHERE active_slot IS NOT NULL)+"
                        "(SELECT COUNT(*) FROM agent_connector WHERE status='INSTALLING')+"
                        "(SELECT COUNT(*) FROM workflow_instance WHERE (kind='DETECTION_DISPATCH' AND status IN ('PENDING','SENDING')) "
                        "OR (kind='DETECTION_WORKER' AND status IN ('RUNNING','CLAIMED','PROCESSING')))")[0][0] == "0"
    manifest_path = HERE / "mapping.json"
    if not manifest_path.exists():
        rows = accounts.sql("SELECT id,name,employee_type,employee_number,"
                            "CONCAT(IF(employee_type='COLLECTION','COL-','MNT-'),RIGHT(employee_number,3)),version "
                            "FROM employee WHERE employee_type IN ('COLLECTION','MAINTENANCE') AND employee_number LIKE 'EMP-%' ORDER BY id")
        assert len(rows) == 49 and sum(row[2] == "COLLECTION" for row in rows) == 33
        records = [dict(employeeId=int(row[0]), name=row[1], category=row[2], oldNumber=row[3], newNumber=row[4], version=int(row[5])) for row in rows]
        usages = accounts.sql("SELECT d.id,d.employee_id,d.version FROM device_usage d JOIN employee e ON e.id=d.employee_id "
                              "WHERE e.employee_type IN ('COLLECTION','MAINTENANCE') ORDER BY d.id")
        assert len(usages) == 225
        backup = HERE / "private/database-before.sql.gz"
        with gzip.open(backup, "wb") as output, subprocess.Popen(
            ["docker", "exec", accounts.MYSQL, "sh", "-c", 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump --protocol=socket -uroot --single-transaction --skip-lock-tables --no-tablespaces --set-gtid-purged=OFF "$1"', "mysql", accounts.SCHEMA], stdout=subprocess.PIPE) as process:
            shutil.copyfileobj(process.stdout, output)
            assert process.wait() == 0
        assert backup.stat().st_size > 4096
        backup.chmod(0o600)
        manifest = dict(revision=revision, employees=records, usageVersions={row[0]: int(row[2]) for row in usages},
                        accountDigest=accounts.digest(accounts.users()),
                        preserved={table: preserved_rows(table) for table in ("employee", "device_usage")},
                        backupSha256=hashlib.sha256(backup.read_bytes()).hexdigest())
        accounts.save(manifest_path, manifest)
    else:
        manifest = json.loads(manifest_path.read_text())
        assert manifest["revision"] == revision

    accounts.sql(MIGRATION.read_text())
    assert accounts.digest(accounts.users()) == manifest["accountDigest"]
    assert all(preserved_rows(table) == digest for table, digest in manifest["preserved"].items())
    current = {int(row[0]): row[1:] for row in accounts.sql("SELECT id,employee_number,version FROM employee")}
    for employee in manifest["employees"]:
        assert current[employee["employeeId"]] == [employee["newNumber"], str(employee["version"] + 1)]
    usages = accounts.sql("SELECT d.id,d.version,d.employee_number,e.employee_number FROM device_usage d JOIN employee e ON e.id=d.employee_id "
                          "WHERE e.employee_type IN ('COLLECTION','MAINTENANCE') ORDER BY d.id")
    assert len(usages) == 225
    assert all(int(row[1]) == manifest["usageVersions"][row[0]] + 1 and row[2] == row[3] for row in usages)
    assert accounts.sql("SELECT COUNT(*) FROM employee WHERE employee_number LIKE 'EMP-%'")[0][0] == "0"
    accounts.save(HERE / "deployment.json", dict(revision=revision, migrationSha256=verification["migrationSha256"],
                  backupSha256=manifest["backupSha256"], status="applied", schemaChanged=False,
                  runtimeImage=live["Image"], recovery="forward-fix-on-same-database"))

    credentials = dict(line.split("=", 1) for line in (ROOT / "work/test-access/credentials-8080.txt").read_text().splitlines() if "=" in line)
    receipt = dict(revision=revision, site=accounts.BASE, collectionRenamed=33, maintenanceRenamed=16,
                   deviceUsageRenamed=225, accountsUnchanged=True, actors=[], passed=False)
    expected = {row["employeeId"]: row["newNumber"] for row in manifest["employees"]}
    for role in ("SUPERVISOR", "INSPECTOR"):
        client = accounts.login(credentials[role + "_USERNAME"], credentials[role + "_PASSWORD"], role)
        try:
            identity = accounts.request(client, "/api/organization/me")
            employees = page_records(client, "/api/employees")
            assert len(employees) == 81
            by_id = {int(row["id"]): row for row in employees}
            assert all(by_id[key]["employeeNumber"] == value for key, value in expected.items())
            verified_usage = 0
            if role == "SUPERVISOR":
                for prefix in ("COL-", "MNT-"):
                    for usage in page_records(client, "/api/device-usage-records?employeeNumber=" + prefix):
                        assert usage["employeeNumber"] == expected[int(usage["employeeId"])]
                        verified_usage += 1
                assert verified_usage == 225
            else:
                accounts.request(client, "/api/organization/accounts", expected=403)
            receipt["actors"].append(dict(username=identity["username"], role=role, personnelReadback=49, usageReadback=verified_usage))
        finally:
            accounts.request(client, "/api/auth/logout", "POST")
            client.close()
    receipt["passed"] = True
    accounts.save(HERE / "business-receipt.json", receipt)
    print(json.dumps(receipt, ensure_ascii=False))


if __name__ == "__main__":
    main()
