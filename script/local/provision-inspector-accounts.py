#!/usr/bin/env python3
"""Provision missing local inspector logins, then bind through the audited API.

Reads the new accounts' password from stdin. Existing accounts are never reset.
Receipts and a fresh database backup stay under the ignored work directory.
An interrupted invocation can resume with the same receipt directory/password.
Requires the local requests and bcrypt packages; does not redeploy the service.
"""
import argparse
import gzip
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import uuid
from urllib.parse import unquote

import bcrypt
import requests

ROOT = Path(__file__).resolve().parents[2]
MYSQL = "doorhandle-lab-340e254220"
SCHEMA = "doorhandle_compact_candidate_340e254220"
BASE = "http://127.0.0.1:8080"


def sql(statement):
    result = subprocess.run(
        ["docker", "exec", "-i", MYSQL, "sh", "-c",
         'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --protocol=socket -uroot -BN -r --default-character-set=utf8mb4 "$1"',
         "mysql", SCHEMA], input=statement, text=True, capture_output=True)
    if result.returncode:
        # Do not echo SQL statements or password hashes from database errors.
        raise RuntimeError("Database operation failed; transaction was not accepted")
    return [line.split("\t") for line in result.stdout.splitlines()]


def users():
    rows = sql("SELECT JSON_OBJECT('id',id,'username',username,'password',password,"
               "'email',email,'phone',phone,'role',role,'enabled',enabled,"
               "'accountVersion',account_version,'employeeId',employee_id,"
               "'bindingVersion',binding_version,'bindingHistory',binding_history_present,"
               "'createdAt',created_at,'updatedAt',updated_at) FROM users ORDER BY id")
    return {int((row := json.loads(item[0]))['id']): row for item in rows}


def digest(value):
    return hashlib.sha256(json.dumps(value, sort_keys=True).encode()).hexdigest()


def save(path, value):
    temporary = path.with_suffix(path.suffix + ".tmp")
    with temporary.open("w") as output:
        json.dump(value, output, ensure_ascii=False, indent=2)
        output.write("\n")
        output.flush()
        os.fsync(output.fileno())
    temporary.chmod(0o600)
    temporary.replace(path)


def request(session, path, method="GET", body=None, expected=200):
    headers = {"X-Request-ID": str(uuid.uuid4())}
    if method != "GET":
        headers["X-XSRF-TOKEN"] = unquote(session.cookies.get("XSRF-TOKEN") or "")
    if method == "PUT":
        headers["X-Organization-Action"] = "update"
    response = session.request(method, BASE + path, json=body, headers=headers, timeout=30)
    if response.status_code != expected:
        raise RuntimeError(f"{method} {path}: HTTP {response.status_code}")
    result = response.json()
    if expected == 200 and result.get("code") != 200:
        raise RuntimeError(f"{method} {path}: business code {result.get('code')}")
    return result.get("data")


def login(username, password, role):
    session = requests.Session()
    session.trust_env = False
    session.headers.update({"Origin": BASE, "Referer": BASE + "/", "Sec-Fetch-Site": "same-origin"})
    result = request(session, "/api/auth/login", "POST", {"username": username, "password": password})
    assert result["username"] == username and result["role"] == role
    session.headers["X-Account-Context"] = result["accountContext"]
    return session


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--expected-count", type=int, required=True)
    parser.add_argument("--receipts", required=True)
    args = parser.parse_args()
    password = sys.stdin.readline().rstrip("\r\n")
    assert 6 <= len(password.encode()) <= 72
    directory = (ROOT / args.receipts).resolve()
    assert directory.is_relative_to(ROOT / "work") and directory != ROOT / "work"
    directory.mkdir(mode=0o700, parents=True, exist_ok=True)
    private = directory / "private"
    private.mkdir(mode=0o700, exist_ok=True)
    manifest_path = directory / "manifest.json"
    hashes_path = private / "password-hashes.json"
    receipt_path = directory / "receipt.json"
    if receipt_path.exists() and json.loads(receipt_path.read_text()).get("passed"):
        raise RuntimeError("This provisioning batch already completed; use its receipt")

    credentials = dict(line.split("=", 1) for line in
                       (ROOT / "work/test-access/credentials-8080.txt").read_text().splitlines() if "=" in line)
    supervisor = login(credentials["SUPERVISOR_USERNAME"], credentials["SUPERVISOR_PASSWORD"], "SUPERVISOR")
    try:
        actor = request(supervisor, "/api/organization/me")
        if not manifest_path.exists():
            candidates = sql("SELECT e.id,e.employee_number,e.name FROM employee e LEFT JOIN users u ON u.employee_id=e.id "
                             "WHERE e.employee_type='DETECTION' AND e.status='ACTIVE' AND e.department_id IS NOT NULL "
                             "AND u.id IS NULL ORDER BY e.id")
            assert len(candidates) == args.expected_count
            before = users()
            records = [{"employeeId": int(e), "username": number, "employeeName": name} for e, number, name in candidates]
            assert all(re.fullmatch(r"DET-[A-Z0-9-]+", item["username"]) for item in records)
            assert not ({item["username"].lower() for item in records} & {u["username"].lower() for u in before.values()})
            hashes = {item["username"]: bcrypt.hashpw(password.encode(), bcrypt.gensalt(rounds=10, prefix=b"2a")).decode() for item in records}
            backup = private / "database-before.sql.gz"
            with gzip.open(backup, "wb") as output, subprocess.Popen(
                ["docker", "exec", MYSQL, "sh", "-c", 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump --protocol=socket -uroot --single-transaction --skip-lock-tables --no-tablespaces --set-gtid-purged=OFF "$1"', "mysql", SCHEMA], stdout=subprocess.PIPE) as process:
                shutil.copyfileobj(process.stdout, output)
                assert process.wait() == 0
            assert backup.stat().st_size > 4096
            backup.chmod(0o600)
            manifest = {"revision": subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip(),
                        "site": BASE, "actor": actor["username"], "accounts": records,
                        "existingAccountDigests": {str(key): digest(value) for key, value in before.items()},
                        "backupSha256": hashlib.sha256(backup.read_bytes()).hexdigest()}
            save(hashes_path, hashes)
            save(manifest_path, manifest)
        else:
            manifest = json.loads(manifest_path.read_text())
            hashes = json.loads(hashes_path.read_text())
        assert len(manifest["accounts"]) == args.expected_count and manifest["actor"] == actor["username"]
        assert all(bcrypt.checkpw(password.encode(), encoded.encode()) for encoded in hashes.values())
        current = {row["username"]: row for row in users().values()}
        pending = []
        for item in manifest["accounts"]:
            number = item["username"]
            existing = current.get(number)
            if existing:
                assert existing["password"] == hashes[number] and existing["role"] == "INSPECTOR"
                assert existing["employeeId"] in (None, item["employeeId"])
                assert str(existing["id"]) not in manifest["existingAccountDigests"]
            else:
                pending.append(item)
        if pending:
            statements = ["START TRANSACTION;", "CREATE TEMPORARY TABLE account_guard (valid INT CHECK(valid=1));"]
            for item in pending:
                number, employee_id = item["username"], item["employeeId"]
                statements.append(f"INSERT INTO account_guard SELECT COUNT(*) FROM employee e WHERE e.id={employee_id} "
                                  f"AND BINARY e.employee_number=BINARY '{number}' AND e.employee_type='DETECTION' "
                                  "AND e.status='ACTIVE' AND e.department_id IS NOT NULL "
                                  "AND NOT EXISTS (SELECT 1 FROM users u WHERE u.employee_id=e.id);")
                statements.append("INSERT INTO users(username,password,role,enabled) VALUES "
                                  f"('{number}','{hashes[number]}','INSPECTOR',1);")
            statements.append("COMMIT;")
            sql("\n".join(statements))

        receipt = {"revision": manifest["revision"], "site": BASE, "accounts": [], "passed": False}
        current = {row["username"]: row for row in users().values()}
        for item in manifest["accounts"]:
            user = current[item["username"]]
            user_id = user["id"]
            if user["employeeId"] is None:
                request(supervisor, f"/api/organization/accounts/{user_id}/employee", "PUT",
                        {"employeeId": item["employeeId"], "version": user["bindingVersion"]})
            audit = request(supervisor, f"/api/organization/accounts/{user_id}/audit")
            assert any(int(row["afterEmployeeId"]) == item["employeeId"] and row["action"] == "BIND"
                       and row["actorUsername"] == actor["username"] for row in audit)
            employee = login(item["username"], password, "INSPECTOR")
            try:
                identity = request(employee, "/api/organization/me")
                assert int(identity["userId"]) == user_id and int(identity["employeeId"]) == item["employeeId"]
                assert identity["employeeNumber"] == item["username"] and identity["dataScope"] == "OWNED_OR_ASSIGNED"
                request(employee, "/api/detection/board/uploads?scope=mine")
                request(employee, "/api/organization/accounts", expected=403)
            finally:
                request(employee, "/api/auth/logout", "POST")
                employee.close()
            receipt["accounts"].append({**item, "userId": user_id, "loginPassed": True, "supervisorAccessDenied": True, "bindingAudited": True})
            save(receipt_path, receipt)
            print(f"Verified {len(receipt['accounts'])}/{args.expected_count}: {item['username']}", flush=True)
        after = users()
        assert all(digest(after[int(key)]) == value for key, value in manifest["existingAccountDigests"].items())
        for item in receipt["accounts"]:
            user = after[item["userId"]]
            assert user["enabled"] == 1 and user["role"] == "INSPECTOR" and user["employeeId"] == item["employeeId"]
            assert user["bindingVersion"] == 1 and user["bindingHistory"] == 1
        assert sql("SELECT COUNT(*) FROM employee e LEFT JOIN users u ON u.employee_id=e.id WHERE e.employee_type='DETECTION' AND u.id IS NULL")[0][0] == "0"
        receipt.update(passed=True, existingAccountsUnchanged=True, createdCount=len(receipt["accounts"]))
        save(receipt_path, receipt)
        hashes_path.unlink()
    finally:
        request(supervisor, "/api/auth/logout", "POST")
        supervisor.close()


if __name__ == "__main__":
    main()
