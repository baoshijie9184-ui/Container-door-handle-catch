#!/usr/bin/env python3
"""Idempotently seed sample COLLECTION and MAINTENANCE field dispatch tasks into runtime_state.

Reads active COLLECTION employees + IMAGE_CAPTURE devices, active MAINTENANCE employees +
devices (prioritizing MAINTENANCE/OFFLINE devices), and SUP-0001 / SUP-0002 accounts from
doorhandle_compact_candidate_340e254220 inside container doorhandle-lab-340e254220, then writes:
  - 6 collection tasks: COL-20261126-SEED01..06 (ASSIGNED / IN_PROGRESS / COMPLETED)
  - 5 maintenance tasks: MNT-20261126-SEED01..05 (ASSIGNED / IN_PROGRESS / COMPLETED)

Never prints credentials or secrets. Safe to re-run repeatedly (idempotent by namespace + scope_key).
"""

import argparse
import json
import subprocess
import sys
from datetime import datetime, timedelta, timezone

MYSQL_CONTAINER = "doorhandle-lab-340e254220"
DB_NAME = "doorhandle_compact_candidate_340e254220"
NAMESPACE = "FIELD_DISPATCH_TASK"


def run_sql(sql: str, *, container: str = MYSQL_CONTAINER, db_name: str = DB_NAME, fetch: bool = False) -> str:
    mysql_flags = "--default-character-set=utf8mb4 -uroot -D " + db_name + (" -N -B" if fetch else "")
    cmd = [
        "docker",
        "exec",
        "-i",
        container,
        "sh",
        "-c",
        f'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql {mysql_flags}',
    ]
    result = subprocess.run(cmd, input=sql, text=True, capture_output=True)
    if result.returncode != 0:
        # Never expose environment or password details; keep stderr diagnostic concise.
        err = (result.stderr or "").strip()
        raise RuntimeError(f"MySQL command failed (exit={result.returncode}): {err}")
    return result.stdout


def sql_str(value) -> str:
    if value is None:
        return "NULL"
    escaped = str(value).replace("\\", "\\\\").replace("'", "''")
    return f"'{escaped}'"


def query_rows(sql: str, *, container: str, db_name: str) -> list[list[str]]:
    raw = run_sql(sql, container=container, db_name=db_name, fetch=True).strip()
    if not raw:
        return []
    return [line.split("\t") for line in raw.splitlines() if line.strip()]


def load_supervisors(container: str, db_name: str) -> dict[str, int]:
    rows = query_rows(
        """
        SELECT id, username
        FROM users
        WHERE username IN ('SUP-0001', 'SUP-0002')
          AND enabled = 1
        ORDER BY username ASC;
        """,
        container=container,
        db_name=db_name,
    )
    supervisors = {username: int(uid) for uid, username in rows}
    missing = [u for u in ("SUP-0001", "SUP-0002") if u not in supervisors]
    if missing:
        raise RuntimeError(f"Missing active supervisor account(s): {', '.join(missing)}")
    return supervisors


def load_active_employees(employee_type: str, container: str, db_name: str) -> list[dict]:
    rows = query_rows(
        f"""
        SELECT id, employee_number, name, employee_type, COALESCE(department, '')
        FROM employee
        WHERE status = 'ACTIVE'
          AND employee_type = {sql_str(employee_type)}
        ORDER BY CASE WHEN employee_number LIKE 'EMP-2026%' THEN 0 ELSE 1 END,
                 employee_number ASC,
                 id ASC;
        """,
        container=container,
        db_name=db_name,
    )
    return [
        {
            "id": int(r[0]),
            "employeeNumber": r[1],
            "employeeName": r[2],
            "employeeType": r[3],
            "department": r[4],
        }
        for r in rows
    ]


def load_devices(task_type: str, container: str, db_name: str) -> list[dict]:
    if task_type == "COLLECTION":
        sql = """
        SELECT id, device_code, device_type, COALESCE(model_name, ''),
               COALESCE(status, ''), COALESCE(online_status, ''),
               COALESCE(station_code, ''), COALESCE(employee_id, 0)
        FROM device_management
        WHERE UPPER(COALESCE(device_type, '')) = 'IMAGE_CAPTURE'
          AND UPPER(COALESCE(status, '')) NOT IN ('MAINTENANCE', 'OFFLINE')
          AND COALESCE(status, '') NOT IN ('维修中', '维护中', '离线')
        ORDER BY CASE
                   WHEN device_code LIKE 'DEV-%-%-%' AND UPPER(COALESCE(online_status, '')) = 'ONLINE' THEN 0
                   WHEN UPPER(COALESCE(online_status, '')) = 'ONLINE' THEN 1
                   ELSE 2
                 END,
                 device_code ASC,
                 id ASC;
        """
    else:
        sql = """
        SELECT id, device_code, device_type, COALESCE(model_name, ''),
               COALESCE(status, ''), COALESCE(online_status, ''),
               COALESCE(station_code, ''), COALESCE(employee_id, 0)
        FROM device_management
        ORDER BY CASE
                   WHEN device_code LIKE 'DEV-%-%-%'
                        AND (UPPER(COALESCE(status, '')) IN ('MAINTENANCE', 'OFFLINE')
                             OR status IN ('维修中', '维护中', '离线')) THEN 0
                   WHEN UPPER(COALESCE(status, '')) IN ('MAINTENANCE', 'OFFLINE')
                        OR status IN ('维修中', '维护中', '离线') THEN 1
                   WHEN UPPER(COALESCE(online_status, '')) = 'OFFLINE' THEN 2
                   ELSE 3
                 END,
                 device_code ASC,
                 id ASC;
        """
    rows = query_rows(sql, container=container, db_name=db_name)
    return [
        {
            "id": int(r[0]),
            "deviceCode": r[1],
            "deviceType": r[2],
            "modelName": r[3],
            "status": r[4],
            "onlineStatus": r[5],
            "stationCode": r[6],
            "employeeId": int(r[7]) if r[7] and r[7] != "0" else None,
        }
        for r in rows
    ]


def pick_collection_pairs(employees: list[dict], devices: list[dict], count: int) -> list[tuple[dict, dict]]:
    if not employees:
        raise RuntimeError("No ACTIVE COLLECTION employees found in database")
    if not devices:
        raise RuntimeError("No IMAGE_CAPTURE devices found in database")

    dev_by_emp = {d["employeeId"]: d for d in devices if d["employeeId"] is not None}
    used_dev_ids: set[int] = set()
    pairs: list[tuple[dict, dict]] = []

    for idx in range(count):
        emp = employees[idx % len(employees)]
        matched = dev_by_emp.get(emp["id"])
        if matched is not None and matched["id"] not in used_dev_ids:
            dev = matched
        else:
            dev = next((d for d in devices if d["id"] not in used_dev_ids), devices[idx % len(devices)])
        used_dev_ids.add(dev["id"])
        pairs.append((emp, dev))
    return pairs


def pick_maintenance_pairs(employees: list[dict], devices: list[dict], count: int) -> list[tuple[dict, dict]]:
    if not employees:
        raise RuntimeError("No ACTIVE MAINTENANCE employees found in database")
    if not devices:
        raise RuntimeError("No devices found in database for maintenance dispatch")

    selected_devices = [devices[idx % len(devices)] for idx in range(count)]
    emp_by_id = {e["id"]: e for e in employees}
    pairs: list[tuple[dict, dict]] = []

    for idx, dev in enumerate(selected_devices):
        matched_emp = emp_by_id.get(dev["employeeId"]) if dev["employeeId"] else None
        emp = matched_emp if matched_emp is not None else employees[idx % len(employees)]
        pairs.append((emp, dev))
    return pairs


def build_seed_records(
    supervisors: dict[str, int],
    collection_pairs: list[tuple[dict, dict]],
    maintenance_pairs: list[tuple[dict, dict]],
) -> list[dict]:
    base_utc = datetime(2026, 11, 26, 1, 0, 0, tzinfo=timezone.utc)

    collection_specs = [
        (
            "COL-20261126-SEED01",
            "ASSIGNED",
            "HIGH",
            "SUP-0001",
            "2026-11-27",
            320,
            "早班门把手表面高清原图批量采集",
            "重点覆盖拉手倒角与镀层反光面，上传后自动归档至待检目录",
            "",
            0,
        ),
        (
            "COL-20261126-SEED02",
            "IN_PROGRESS",
            "URGENT",
            "SUP-0002",
            "2026-11-26",
            480,
            "急单出口批次门把手多角度补采",
            "优先采集高频划痕工位样本，确保曝光一致",
            "已完成约 60% 图像采集并校验光照参数",
            25,
        ),
        (
            "COL-20261126-SEED03",
            "COMPLETED",
            "NORMAL",
            "SUP-0001",
            "2026-11-26",
            260,
            "常规产线抽检样本原图采集",
            "按标准双光源模板拍摄并同步元数据",
            "全部 260 张高清样本采集完毕并核对无模糊帧",
            55,
        ),
        (
            "COL-20261126-SEED04",
            "ASSIGNED",
            "NORMAL",
            "SUP-0002",
            "2026-11-28",
            300,
            "新品电镀门把手首件图像采集",
            "采集正面、侧面与锁孔周缘三视角图像",
            "",
            90,
        ),
        (
            "COL-20261126-SEED05",
            "IN_PROGRESS",
            "HIGH",
            "SUP-0001",
            "2026-11-27",
            400,
            "复检批次门把手补光图像采集",
            "配合质检复核补充低反光角度原图",
            "正在执行第二轮环形光角度采图",
            120,
        ),
        (
            "COL-20261126-SEED06",
            "COMPLETED",
            "NORMAL",
            "SUP-0002",
            "2026-11-26",
            240,
            "晚班交接前成品抽样图像采集",
            "完成批次交接归档并留存工位采集记录",
            "240 张样本已全部回传并通过清晰度自检",
            150,
        ),
    ]

    maintenance_specs = [
        (
            "MNT-20261126-SEED01",
            "ASSIGNED",
            "URGENT",
            "SUP-0001",
            "2026-11-26",
            "视觉工位通讯中断与镜头标定修复",
            "设备连续离线且触发信号丢帧，需排查网口供电并重做工业相机标定",
            "维修完成后同步复核边缘节点心跳状态",
            "",
            15,
        ),
        (
            "MNT-20261126-SEED02",
            "IN_PROGRESS",
            "HIGH",
            "SUP-0002",
            "2026-11-27",
            "环形光源频闪与镜头防尘玻璃更换",
            "采图边缘出现明暗条纹，光源控制器电流波动超阈值",
            "备件已领用，按产线停机窗口实施",
            "已更换光源驱动模块，正在做连续 30 分钟烤机测试",
            45,
        ),
        (
            "MNT-20261126-SEED03",
            "COMPLETED",
            "HIGH",
            "SUP-0001",
            "2026-11-26",
            "相机触发线束松动与 PLC 联锁校准",
            "工位光电触发偶发延迟导致拍照偏移，需紧固线束并重校 PLC 延时",
            "修复后留存 20 次连续触发合格日志",
            "已更换航空插头并完成 PLC 联锁校准，连续触发 50 次无异常",
            80,
        ),
        (
            "MNT-20261126-SEED04",
            "ASSIGNED",
            "NORMAL",
            "SUP-0002",
            "2026-11-28",
            "边缘视觉一体机散热清理与固件巡检",
            "机箱进风口积灰导致推理温度偏高，需停机除尘并核验散热风扇转速",
            "避开白班高峰时段进行预防性维护",
            "",
            110,
        ),
        (
            "MNT-20261126-SEED05",
            "IN_PROGRESS",
            "URGENT",
            "SUP-0001",
            "2026-11-26",
            "离线检测终端采集卡故障排查与恢复",
            "终端自检报采集卡初始化失败，无法建立与主控工位的数据链路",
            "优先恢复主通道并验证告警清除",
            "已定位为 PCIe 插槽氧化，更换备板后正在联调回传",
            140,
        ),
    ]

    records: list[dict] = []

    for (emp, dev), spec in zip(collection_pairs, collection_specs):
        (
            dispatch_id,
            status,
            priority,
            sup_username,
            due_date,
            target_count,
            title,
            remarks,
            note,
            offset_min,
        ) = spec
        created_dt = base_utc + timedelta(minutes=offset_min)
        updated_dt = created_dt + timedelta(minutes=0 if status == "ASSIGNED" else 35)
        completed_dt = updated_dt if status == "COMPLETED" else None
        revision = 1 if status == "ASSIGNED" else (2 if status == "IN_PROGRESS" else 3)

        payload = {
            "dispatchId": dispatch_id,
            "taskType": "COLLECTION",
            "status": status,
            "title": title,
            "priority": priority,
            "dueDate": due_date,
            "portLocation": dev["stationCode"] or emp["department"] or "标准采图工位",
            "targetCount": target_count,
            "faultSummary": "",
            "remarks": remarks,
            "employeeId": emp["id"],
            "employeeNumber": emp["employeeNumber"],
            "employeeName": emp["employeeName"],
            "employeeType": emp["employeeType"],
            "department": emp["department"],
            "deviceId": dev["id"],
            "deviceCode": dev["deviceCode"],
            "deviceType": dev["deviceType"],
            "modelName": dev["modelName"],
            "stationCode": dev["stationCode"],
            "dispatchedByUserId": supervisors[sup_username],
            "dispatchedByUsername": sup_username,
            "createdAt": created_dt.strftime("%Y-%m-%dT%H:%M:%SZ"),
            "updatedAt": updated_dt.strftime("%Y-%m-%dT%H:%M:%SZ"),
            "completedAt": completed_dt.strftime("%Y-%m-%dT%H:%M:%SZ") if completed_dt else None,
            "completionNote": note,
            "revision": revision,
        }
        if status != "ASSIGNED":
            payload["updatedByUsername"] = sup_username

        records.append(
            {
                "owner_id": emp["id"],
                "scope_key": dispatch_id,
                "revision": revision,
                "state_code": status,
                "current_ref": f"COLLECTION:{dev['deviceCode']}",
                "payload": payload,
                "created_at_sql": created_dt.strftime("%Y-%m-%d %H:%M:%S.000000"),
                "updated_at_sql": updated_dt.strftime("%Y-%m-%d %H:%M:%S.000000"),
            }
        )

    for (emp, dev), spec in zip(maintenance_pairs, maintenance_specs):
        (
            dispatch_id,
            status,
            priority,
            sup_username,
            due_date,
            title,
            fault_summary,
            remarks,
            note,
            offset_min,
        ) = spec
        created_dt = base_utc + timedelta(minutes=offset_min)
        updated_dt = created_dt + timedelta(minutes=0 if status == "ASSIGNED" else 40)
        completed_dt = updated_dt if status == "COMPLETED" else None
        revision = 1 if status == "ASSIGNED" else (2 if status == "IN_PROGRESS" else 3)

        payload = {
            "dispatchId": dispatch_id,
            "taskType": "MAINTENANCE",
            "status": status,
            "title": title,
            "priority": priority,
            "dueDate": due_date,
            "portLocation": dev["stationCode"] or emp["department"] or "产线维修工位",
            "targetCount": None,
            "faultSummary": fault_summary,
            "remarks": remarks,
            "employeeId": emp["id"],
            "employeeNumber": emp["employeeNumber"],
            "employeeName": emp["employeeName"],
            "employeeType": emp["employeeType"],
            "department": emp["department"],
            "deviceId": dev["id"],
            "deviceCode": dev["deviceCode"],
            "deviceType": dev["deviceType"],
            "modelName": dev["modelName"],
            "stationCode": dev["stationCode"],
            "dispatchedByUserId": supervisors[sup_username],
            "dispatchedByUsername": sup_username,
            "createdAt": created_dt.strftime("%Y-%m-%dT%H:%M:%SZ"),
            "updatedAt": updated_dt.strftime("%Y-%m-%dT%H:%M:%SZ"),
            "completedAt": completed_dt.strftime("%Y-%m-%dT%H:%M:%SZ") if completed_dt else None,
            "completionNote": note,
            "revision": revision,
        }
        if status != "ASSIGNED":
            payload["updatedByUsername"] = sup_username

        records.append(
            {
                "owner_id": emp["id"],
                "scope_key": dispatch_id,
                "revision": revision,
                "state_code": status,
                "current_ref": f"MAINTENANCE:{dev['deviceCode']}",
                "payload": payload,
                "created_at_sql": created_dt.strftime("%Y-%m-%d %H:%M:%S.000000"),
                "updated_at_sql": updated_dt.strftime("%Y-%m-%d %H:%M:%S.000000"),
            }
        )

    return records


def build_sql(records: list[dict]) -> str:
    scope_keys = ", ".join(sql_str(rec["scope_key"]) for rec in records)
    lines = [
        "START TRANSACTION;",
        f"DELETE FROM runtime_state WHERE namespace = {sql_str(NAMESPACE)} AND scope_key IN ({scope_keys});",
    ]
    for rec in records:
        payload_json = json.dumps(rec["payload"], ensure_ascii=False, separators=(",", ":"))
        lines.append(
            "INSERT INTO runtime_state("
            "namespace, owner_id, scope_key, revision, state_code, current_ref, "
            "payload_version, payload_json, created_at, updated_at"
            ") VALUES ("
            f"{sql_str(NAMESPACE)}, "
            f"{rec['owner_id']}, "
            f"{sql_str(rec['scope_key'])}, "
            f"{rec['revision']}, "
            f"{sql_str(rec['state_code'])}, "
            f"{sql_str(rec['current_ref'])}, "
            "1, "
            f"{sql_str(payload_json)}, "
            f"{sql_str(rec['created_at_sql'])}, "
            f"{sql_str(rec['updated_at_sql'])}"
            ");"
        )
    lines.append("COMMIT;")
    return "\n".join(lines) + "\n"


def main() -> int:
    parser = argparse.ArgumentParser(description="Seed idempotent COLLECTION and MAINTENANCE field dispatch tasks.")
    parser.add_argument("--container", default=MYSQL_CONTAINER, help="MySQL Docker container name")
    parser.add_argument("--db", default=DB_NAME, help="Target database name")
    parser.add_argument("--dry-run", action="store_true", help="Print planned summary without writing to MySQL")
    args = parser.parse_args()

    supervisors = load_supervisors(args.container, args.db)
    collection_employees = load_active_employees("COLLECTION", args.container, args.db)
    collection_devices = load_devices("COLLECTION", args.container, args.db)
    maintenance_employees = load_active_employees("MAINTENANCE", args.container, args.db)
    maintenance_devices = load_devices("MAINTENANCE", args.container, args.db)

    collection_pairs = pick_collection_pairs(collection_employees, collection_devices, 6)
    maintenance_pairs = pick_maintenance_pairs(maintenance_employees, maintenance_devices, 5)
    records = build_seed_records(supervisors, collection_pairs, maintenance_pairs)
    sql = build_sql(records)

    if args.dry_run:
        print(
            json.dumps(
                {
                    "dryRun": True,
                    "namespace": NAMESPACE,
                    "count": len(records),
                    "items": [
                        {
                            "dispatchId": r["scope_key"],
                            "taskType": r["payload"]["taskType"],
                            "status": r["state_code"],
                            "employee": f"{r['payload']['employeeNumber']} {r['payload']['employeeName']}",
                            "device": f"{r['payload']['deviceCode']} ({r['payload']['deviceType']})",
                            "dispatchedBy": r["payload"]["dispatchedByUsername"],
                        }
                        for r in records
                    ],
                },
                ensure_ascii=False,
                indent=2,
            )
        )
        return 0

    run_sql(sql, container=args.container, db_name=args.db, fetch=False)
    print(
        json.dumps(
            {
                "status": "SEEDED",
                "namespace": NAMESPACE,
                "collectionCount": sum(1 for r in records if r["payload"]["taskType"] == "COLLECTION"),
                "maintenanceCount": sum(1 for r in records if r["payload"]["taskType"] == "MAINTENANCE"),
                "dispatchIds": [r["scope_key"] for r in records],
            },
            ensure_ascii=False,
            indent=2,
        )
    )
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        sys.exit(1)
