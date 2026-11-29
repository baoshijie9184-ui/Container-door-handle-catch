#!/usr/bin/env python3
"""Apply verified migration 014 to local 8080 and check renamed account access.

Run check-cdhc-number-migration.py --complete first on the same revision.
The unchanged inspector password is read from stdin solely to verify logins.
No service rebuild, password reset, historical object move, or audit rewrite.
"""
from pathlib import Path
import gzip
import hashlib
import importlib.util
import json
import shutil
import subprocess
import sys
from urllib.parse import quote

import bcrypt

ROOT = Path(__file__).resolve().parents[2]
HERE = ROOT / "work/employee-numbers-complete-8080"
MIGRATION = ROOT / "sql/mysql/compact/014-complete-three-digit-employee-numbers.sql"
spec = importlib.util.spec_from_file_location("accounts", ROOT / "script/local/provision-inspector-accounts.py")
accounts = importlib.util.module_from_spec(spec)
spec.loader.exec_module(accounts)


def main():
    password = sys.stdin.readline().rstrip("\r\n")
    revision = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
    assert not subprocess.check_output(["git", "status", "--porcelain"], cwd=ROOT, text=True).strip()
    verification = json.loads((HERE / "migration-check.json").read_text())
    assert verification["passed"] and verification["revision"] == revision
    assert verification["migrationSha256"] == hashlib.sha256(MIGRATION.read_bytes()).hexdigest()
    live = json.loads(subprocess.check_output(["docker", "inspect", "doorhandle-monolith-backend-1"], text=True))[0]
    environment = dict(line.split("=", 1) for line in live["Config"]["Env"] if "=" in line)
    assert accounts.SCHEMA in environment["DB_URL"]
    assert live["State"]["Health"]["Status"] == "healthy"
    assert accounts.sql("SELECT (SELECT COUNT(*) FROM agent_run WHERE active_slot IS NOT NULL)+"
                        "(SELECT COUNT(*) FROM agent_connector WHERE status='INSTALLING')+"
                        "(SELECT COUNT(*) FROM workflow_instance WHERE (kind='DETECTION_DISPATCH' AND status IN ('PENDING','SENDING')) "
                        "OR (kind='DETECTION_WORKER' AND status IN ('RUNNING','CLAIMED','PROCESSING')))")[0][0] == "0"
    manifest_path = HERE / "mapping.json"
    if manifest_path.exists():
        manifest = json.loads(manifest_path.read_text())
        assert manifest["revision"] == revision
    else:
        employees = accounts.sql("SELECT e.id,e.employee_number,CONCAT(SUBSTRING_INDEX(e.employee_number,'-',1),'-',LPAD(e.id,3,'0')),"
                                 "e.name,COALESCE(u.id,0),COALESCE(u.username,'') FROM employee e LEFT JOIN users u ON u.employee_id=e.id "
                                 "WHERE e.employee_number NOT REGEXP '^(SUP|DET|EMP|COL|MNT)-[0-9]{3}$' ORDER BY e.id")
        assert len(employees) == 19
        records = [{"employeeId": int(row[0]), "oldNumber": row[1], "newNumber": row[2], "name": row[3],
                    "userId": int(row[4]), "oldLogin": row[5]} for row in employees]
        before = accounts.users()
        for row in records:
            if row["userId"]:
                user = before[row["userId"]]
                assert user["username"] == row["oldLogin"] and bcrypt.checkpw(password.encode(), user["password"].encode())
                aliases = [row["oldLogin"]]
                if row["oldLogin"] in ("DET-202602", "DET-202605", "DET-202612", "DET-202618"):
                    aliases.append("EMP-" + row["oldLogin"][4:])
                names = ",".join("'" + name + "'" for name in aliases)
                row["legacyNames"] = aliases
                row["taskIds"] = [item[0] for item in accounts.sql(
                    f"SELECT task_id FROM detection_task WHERE (created_user_id={row['userId']} AND created_by IN ({names})) "
                    f"OR (assignee_user_id={row['userId']} AND assignee IN ({names})) ORDER BY id")]
                row["workUnits"] = [item[0] for item in accounts.sql(
                    f"SELECT work_unit_id FROM detection_work_unit WHERE strategy<>'OSS_FOLDER' AND "
                    f"(applicant_user_id IN ({names}) OR assignee_user_id IN ({names})) ORDER BY id")]
        assert sum(bool(row["userId"]) for row in records) == 8
        backup = HERE / "private/database-before.sql.gz"
        with gzip.open(backup, "wb") as output, subprocess.Popen(
            ["docker", "exec", accounts.MYSQL, "sh", "-c", 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump --protocol=socket -uroot --single-transaction --skip-lock-tables --no-tablespaces --set-gtid-purged=OFF "$1"', "mysql", accounts.SCHEMA], stdout=subprocess.PIPE) as process:
            shutil.copyfileobj(process.stdout, output)
            assert process.wait() == 0
        assert backup.stat().st_size > 4096
        backup.chmod(0o600)
        manifest = {"revision": revision, "employees": records, "backupSha256": hashlib.sha256(backup.read_bytes()).hexdigest(),
                    "accountDigests": {str(key): accounts.digest({k: v for k, v in row.items() if k != "username"}) for key, row in before.items()}}
        accounts.save(manifest_path, manifest)

    accounts.sql(MIGRATION.read_text())
    after = accounts.users()
    assert all(accounts.digest({k: v for k, v in after[int(key)].items() if k != "username"}) == value
               for key, value in manifest["accountDigests"].items())
    assert accounts.sql("SELECT COUNT(*) FROM employee WHERE employee_number NOT REGEXP '^(SUP|DET|EMP|COL|MNT)-[0-9]{3}$'")[0][0] == "0"
    assert accounts.sql("SELECT COUNT(*) FROM employee e JOIN users u ON u.employee_id=e.id WHERE e.employee_type='DETECTION' AND u.username=e.employee_number AND u.enabled=1 AND u.role='INSPECTOR'")[0][0] == "30"
    receipt = {"revision": revision, "site": accounts.BASE, "renamedEmployees": 19, "renamedAccounts": 8,
               "passwordsAndStableIdsPreserved": True, "accounts": [], "passed": False}
    accounts.save(HERE / "deployment.json", {"revision": revision, "migrationSha256": verification["migrationSha256"],
                  "backupSha256": manifest["backupSha256"], "status": "applied", "schemaChanged": False,
                  "runtimeImage": live["Image"], "recovery": "forward-fix-on-same-database"})
    for row in manifest["employees"]:
        if not row["userId"]:
            continue
        employee = accounts.login(row["newNumber"], password, "INSPECTOR")
        try:
            identity = accounts.request(employee, "/api/organization/me")
            assert int(identity["userId"]) == row["userId"] and int(identity["employeeId"]) == row["employeeId"]
            assert identity["employeeNumber"] == row["newNumber"] and identity["dataScope"] == "OWNED_OR_ASSIGNED"
            accounts.request(employee, "/api/organization/accounts", expected=403)
            accounts.request(employee, "/api/detection/board/uploads?scope=mine")
            accounts.request(employee, "/api/chat-assistant/sessions")
            units = accounts.request(employee, "/api/detection/tasks/work-units/mine")
            assert set(row["workUnits"]).issubset({item["workUnitId"] for item in units})
            completed = 0
            for task in row["taskIds"]:
                progress = accounts.request(employee, "/api/detection/tasks/" + task)
                if progress["status"] in ("COMPLETED", "PARTIAL_FAILED"):
                    accounts.request(employee, "/api/detection/tasks/" + task + "/result")
                    completed += 1
            receipt["accounts"].append({"username": row["newNumber"], "userId": row["userId"], "loginPassed": True,
                                        "supervisorAccessDenied": True, "historicalTasksReadable": len(row["taskIds"]),
                                        "historicalResultsReadable": completed, "historicalWorkUnitsReadable": len(row["workUnits"])})
            accounts.save(HERE / "business-receipt.json", receipt)
            print(f"Verified {row['newNumber']}: {len(row['taskIds'])} tasks, {len(row['workUnits'])} work units", flush=True)
        finally:
            accounts.request(employee, "/api/auth/logout", "POST")
            employee.close()

    credentials = dict(line.split("=", 1) for line in (ROOT / "work/test-access/credentials-8080.txt").read_text().splitlines() if "=" in line)
    for role in ("SUPERVISOR", "INSPECTOR"):
        client = accounts.login(credentials[role + "_USERNAME"], credentials[role + "_PASSWORD"], role)
        try:
            accounts.request(client, "/api/organization/me")
            if role == "INSPECTOR":
                old = json.loads((ROOT / "work/oss-cdhc-8080/business-receipt.json").read_text())
                archive = next(case for case in old["cases"] if case["sourcePrefix"].startswith("CDHC/员工/"))
                accounts.request(client, "/api/detection/tasks/" + archive["taskId"] + "/result")
                response = client.get(accounts.BASE + "/api/oss/preview?key=" + quote(archive["reviewArchive"]["imageKeys"][0], safe=""),
                                      headers={"Sec-Fetch-Dest": "image"}, timeout=45)
                assert response.status_code == 200 and len(response.content) > 100
                receipt["historicalOssImageReadable"] = True
        finally:
            accounts.request(client, "/api/auth/logout", "POST")
            client.close()
    receipt.update(passed=True, supervisorAndZhangSanUnaffected=True)
    accounts.save(HERE / "business-receipt.json", receipt)
    print(json.dumps({"passed": True, "employees": 19, "accounts": 8}))


if __name__ == "__main__":
    main()
