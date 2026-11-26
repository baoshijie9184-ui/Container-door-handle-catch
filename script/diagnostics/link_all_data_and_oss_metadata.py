#!/usr/bin/env python3
"""Link all unlinked detection_task records, seed SUP-0001 & inspector upload batches,
and create matching OSS folder markers + Original/metadata.json + runtime_state entries.

- Reads OSS credentials directly from the running backend container env (no secrets on disk).
- Does NOT upload heavy image files; creates clean OSS directory markers and schemaVersion=1
  metadata.json files following UploadFolders.java & DetectionUploadMetadataStore.java.
- Idempotent & transactional for MySQL updates/inserts.
"""
import hashlib
import json
import os
import subprocess
import sys
import uuid
from datetime import datetime, timedelta

import oss2

BACKEND_CONTAINER = "doorhandle-monolith-backend-1"
MYSQL_CONTAINER = "doorhandle-lab-340e254220"
DB_NAME = "doorhandle_compact_candidate_340e254220"


def get_backend_env():
    out = subprocess.check_output(
        ["docker", "inspect", BACKEND_CONTAINER, "--format", "{{json .Config.Env}}"],
        text=True,
    )
    env = {}
    for item in json.loads(out):
        if "=" in item:
            k, v = item.split("=", 1)
            env[k] = v
    return env


def get_oss_bucket(env):
    ak = env["ALIYUN_OSS_ACCESS_KEY_ID"]
    sk = env["ALIYUN_OSS_ACCESS_KEY_SECRET"]
    endpoint = env["ALIYUN_OSS_ENDPOINT"]
    bucket_name = env["ALIYUN_OSS_BUCKET"]
    auth = oss2.Auth(ak, sk)
    # Direct connection to Aliyun Beijing OSS works from the host; disable system proxy env if unset/unreachable
    for k in ("http_proxy", "https_proxy", "HTTP_PROXY", "HTTPS_PROXY", "all_proxy", "ALL_PROXY"):
        os.environ.pop(k, None)
    return oss2.Bucket(auth, endpoint, bucket_name, connect_timeout=15)


def run_mysql(sql, fetch=False):
    cmd = [
        "docker", "exec", "-i", MYSQL_CONTAINER,
        "sh", "-c",
        f'mysql --default-character-set=utf8mb4 -uroot -p"$MYSQL_ROOT_PASSWORD" {DB_NAME}' + (" -N -B" if fetch else ""),
    ]
    res = subprocess.run(cmd, input=sql, text=True, capture_output=True)
    if res.returncode != 0:
        raise RuntimeError(f"MySQL error:\n{res.stderr}\n{res.stdout}")
    return res.stdout


def sql_str(v):
    if v is None:
        return "NULL"
    s = str(v).replace("\\", "\\\\").replace("'", "''")
    return f"'{s}'"


def make_metadata_json(capture_info, notes, image_names):
    doc = {
        "schemaVersion": 1,
        "captureInfo": capture_info,
        "notes": notes,
        "images": [
            {
                "path": name,
                "attributes": {
                    "部位": "集装箱门把手盖",
                    "来源工单": capture_info["workOrderNo"],
                    "采集设备": capture_info["deviceName"],
                },
            }
            for name in image_names
        ],
    }
    return json.dumps(doc, ensure_ascii=False, separators=(",", ":"))


def main():
    env = get_backend_env()
    bucket = get_oss_bucket(env)

    # Fetch real user & employee identities from DB
    user_rows = run_mysql(
        """
        SELECT u.id, u.username, COALESCE(e.name, u.username), COALESCE(e.id, 0)
        FROM users u
        LEFT JOIN employee e ON e.id = u.employee_id
        WHERE u.username IN ('SUP-0001','DET-0001','EMP-202602','EMP-202605','EMP-202612','EMP-202618')
        ORDER BY u.id;
        """,
        fetch=True,
    ).strip().splitlines()
    users = {}
    for line in user_rows:
        uid, uname, ename, eid = line.split("\t")
        users[uname] = {"id": int(uid), "username": uname, "name": ename, "employee_id": int(eid)}
    print("Loaded users:", {k: (v["id"], v["name"]) for k, v in users.items()})

    sup = users["SUP-0001"]
    inspector_list = [users[u] for u in ("DET-0001", "EMP-202602", "EMP-202605", "EMP-202612", "EMP-202618")]

    # Build 6 SUP-0001 upload batches + 5 inspector UPLOADED batches (1 per inspector)
    # Each has real UploadFolders.java path + OSS folder marker + Original/metadata.json + runtime_state
    new_batches = [
        # --- SUP-0001 (6 batches: 2 UPLOADED awaiting dispatch, 2 COMPLETED pending review, 2 COMPLETED reviewed) ---
        {
            "task_id": "det_sup_20261126_01",
            "owner": sup,
            "supervisor_upload": True,
            "status": "UPLOADED",
            "flow_status": None,
            "review_status": None,
            "region": "上海",
            "collector": "林涛",
            "device_name": "DEV-SH-YS-01",
            "work_order_no": "WO-202611-SH-SUP01",
            "batch_no": "BATCH-202611-SH-SUP01",
            "folder_name": "20261126-上海洋山港-主控巡检批次1",
            "total_images": 16,
            "processed_images": 0,
            "successful_images": 0,
            "defect_count": 0,
            "model_id": None,
            "model_version": None,
            "assignee": None,
            "reviewer": None,
            "capture_date": "2026-11-26",
            "created_at": "2026-11-26 09:15:00",
            "notes": "主管现场抽检上海洋山港集装箱门把手原图批次，待派发检测任务。",
        },
        {
            "task_id": "det_sup_20261126_02",
            "owner": sup,
            "supervisor_upload": True,
            "status": "UPLOADED",
            "flow_status": None,
            "review_status": None,
            "region": "深圳",
            "collector": "吴磊",
            "device_name": "DEV-SZ-YT-01",
            "work_order_no": "WO-202611-SZ-SUP02",
            "batch_no": "BATCH-202611-SZ-SUP02",
            "folder_name": "20261126-深圳盐田港-主控抽检批次2",
            "total_images": 14,
            "processed_images": 0,
            "successful_images": 0,
            "defect_count": 0,
            "model_id": None,
            "model_version": None,
            "assignee": None,
            "reviewer": None,
            "capture_date": "2026-11-26",
            "created_at": "2026-11-26 10:05:00",
            "notes": "主管上传深圳盐田港防锈复核原图批次，等待分派检测员工。",
        },
        {
            "task_id": "det_sup_20261126_03",
            "owner": sup,
            "supervisor_upload": True,
            "status": "COMPLETED",
            "flow_status": "PENDING_REVIEW",
            "review_status": "PENDING",
            "region": "青岛",
            "collector": "高明",
            "device_name": "DEV-QD-QW-01",
            "work_order_no": "WO-202611-QD-SUP03",
            "batch_no": "BATCH-202611-QD-SUP03",
            "folder_name": "20261125-青岛前湾港-重点复检批次3",
            "total_images": 18,
            "processed_images": 18,
            "successful_images": 18,
            "defect_count": 4,
            "primary_defect": "rust",
            "model_id": 106,
            "model_version": "v5-fourband-v1",
            "assignee": users["EMP-202612"],
            "reviewer": None,
            "capture_date": "2026-11-25",
            "created_at": "2026-11-25 14:20:00",
            "notes": "主管上传青岛前湾港门把手原图，已完成 DEIMv2-S 模型检测，等待人工校验审核。",
            "report_status": "SUBMITTED",
        },
        {
            "task_id": "det_sup_20261126_04",
            "owner": sup,
            "supervisor_upload": True,
            "status": "COMPLETED",
            "flow_status": "REVIEWING",
            "review_status": "PENDING",
            "region": "广州",
            "collector": "梁超",
            "device_name": "DEV-GZ-NS-01",
            "work_order_no": "WO-202611-GZ-SUP04",
            "batch_no": "BATCH-202611-GZ-SUP04",
            "folder_name": "20261125-广州南沙港-专项巡检批次4",
            "total_images": 15,
            "processed_images": 15,
            "successful_images": 15,
            "defect_count": 3,
            "primary_defect": "bend",
            "model_id": 107,
            "model_version": "v5-wacga-s3",
            "assignee": users["EMP-202618"],
            "reviewer": None,
            "capture_date": "2026-11-25",
            "created_at": "2026-11-25 16:40:00",
            "notes": "主管上传广州南沙港门把手专项批次，模型检测已完成并进入校验阶段。",
        },
        {
            "task_id": "det_sup_20261126_05",
            "owner": sup,
            "supervisor_upload": True,
            "status": "COMPLETED",
            "flow_status": "CLOSED",
            "review_status": "REVIEWED",
            "region": "宁波",
            "collector": "陈刚",
            "device_name": "DEV-NB-ZS-01",
            "work_order_no": "WO-202611-NB-SUP05",
            "batch_no": "BATCH-202611-NB-SUP05",
            "folder_name": "20261124-宁波舟山港-例行抽检批次5",
            "total_images": 20,
            "processed_images": 20,
            "successful_images": 20,
            "defect_count": 2,
            "primary_defect": "deformation",
            "model_id": 106,
            "model_version": "v5-fourband-v1",
            "assignee": users["DET-0001"],
            "reviewer": sup,
            "capture_date": "2026-11-24",
            "created_at": "2026-11-24 11:10:00",
            "notes": "宁波舟山港主管抽检批次，已完成模型检测、人工校验及报告归档。",
            "report_status": "APPROVED",
        },
        {
            "task_id": "det_sup_20261126_06",
            "owner": sup,
            "supervisor_upload": True,
            "status": "COMPLETED",
            "flow_status": "CLOSED",
            "review_status": "REVIEWED",
            "region": "天津",
            "collector": "王军",
            "device_name": "DEV-TJ-DJ-01",
            "work_order_no": "WO-202611-TJ-SUP06",
            "batch_no": "BATCH-202611-TJ-SUP06",
            "folder_name": "20261123-天津东疆港-月度核验批次6",
            "total_images": 16,
            "processed_images": 16,
            "successful_images": 16,
            "defect_count": 1,
            "primary_defect": "missing",
            "model_id": 105,
            "model_version": "pth-s42-e60-20261014",
            "assignee": users["EMP-202602"],
            "reviewer": sup,
            "capture_date": "2026-11-23",
            "created_at": "2026-11-23 15:30:00",
            "notes": "天津东疆港月度核验批次，已完成全流程质检与报告审批。",
            "report_status": "APPROVED",
        },
    ]

    # --- 5 Inspector UPLOADED batches (1 per inspector, linked to their region/device/work-order) ---
    inspector_specs = [
        ("DET-0001", "上海", "SH", "DEV-SH-YS-01", "张三", "上海洋山港-早班原图批次A", 14),
        ("EMP-202602", "上海", "SH", "DEV-SH-YS-01", "陈静", "上海外高桥-午班原图批次B", 16),
        ("EMP-202605", "深圳", "SZ", "DEV-SZ-YT-01", "吴磊", "深圳盐田港-东区原图批次C", 12),
        ("EMP-202612", "青岛", "QD", "DEV-QD-QW-01", "许诺", "青岛前湾港-北区原图批次D", 15),
        ("EMP-202618", "广州", "GZ", "DEV-GZ-NS-01", "谢琳", "广州南沙港-三期原图批次E", 18),
    ]
    for idx, (uname, region, pcode, dev, collector, fname, cnt) in enumerate(inspector_specs, start=1):
        u = users[uname]
        new_batches.append({
            "task_id": f"det_emp_20261126_0{idx}",
            "owner": u,
            "supervisor_upload": False,
            "status": "UPLOADED",
            "flow_status": None,
            "review_status": None,
            "region": region,
            "collector": collector,
            "device_name": dev,
            "work_order_no": f"WO-202611-{pcode}-UP0{idx}",
            "batch_no": f"BATCH-202611-{pcode}-UP0{idx}",
            "folder_name": f"20261126-{fname}",
            "total_images": cnt,
            "processed_images": 0,
            "successful_images": 0,
            "defect_count": 0,
            "model_id": None,
            "model_version": None,
            "assignee": None,
            "reviewer": None,
            "capture_date": "2026-11-26",
            "created_at": f"2026-11-26 11:{10 + idx * 7:02d}:00",
            "notes": f"{u['name']}（{uname}）上传的{region}港区集装箱门把手原图批次，已登记 OSS 目录与元数据，等待主管派发检测。",
        })

    # Also collect existing seeded tasks (det_mi_* and det_seed2612_*) that need OSS folders + metadata
    existing_seeded = run_mysql(
        """
        SELECT task_id, created_by, COALESCE(region, '上海'), COALESCE(collector, created_by),
               COALESCE(device_name, 'DEV-0001'), COALESCE(work_order_no, task_id),
               COALESCE(batch_no, task_id), COALESCE(image_folder_name, task_id),
               COALESCE(total_images, 12), COALESCE(capture_date, '2026-11-20')
        FROM detection_task
        WHERE task_id LIKE 'det_mi_%' OR task_id LIKE 'det_seed2612_%'
        ORDER BY id;
        """,
        fetch=True,
    ).strip().splitlines()

    oss_objects_to_write = []  # (prefix, metadata_key, metadata_json)
    sql_lines = [
        "SET NAMES utf8mb4;",
        "START TRANSACTION;",
        "",
        "-- 1. 补齐所有 detection_task 已有工号的 created_user_id / created_identity_name",
        """UPDATE detection_task t
           JOIN users u ON BINARY t.created_by = BINARY u.username
           LEFT JOIN employee e ON e.id = u.employee_id
           SET t.created_user_id = u.id,
               t.created_identity_name = COALESCE(e.name, u.username)
           WHERE t.created_user_id IS NULL;""",
        "",
        "-- 2. 补齐 assignee_user_id / reviewer_user_id（按工号或姓名匹配真实账号）",
        """UPDATE detection_task t
           JOIN users u ON BINARY t.assignee = BINARY u.username
           LEFT JOIN employee e ON e.id = u.employee_id
           SET t.assignee_user_id = u.id,
               t.assignee_identity_name = COALESCE(e.name, u.username)
           WHERE t.assignee IS NOT NULL AND t.assignee_user_id IS NULL;""",
        """UPDATE detection_task t
           JOIN employee e ON BINARY t.assignee = BINARY e.name
           JOIN users u ON u.employee_id = e.id
           SET t.assignee = u.username,
               t.assignee_user_id = u.id,
               t.assignee_identity_name = e.name
           WHERE t.assignee IS NOT NULL AND t.assignee_user_id IS NULL;""",
        """UPDATE detection_task t
           JOIN users u ON BINARY t.reviewer = BINARY u.username
           LEFT JOIN employee e ON e.id = u.employee_id
           SET t.reviewer_user_id = u.id,
               t.reviewer_identity_name = COALESCE(e.name, u.username)
           WHERE t.reviewer IS NOT NULL AND t.reviewer_user_id IS NULL;""",
        "",
        "-- 3. 将历史未关联上传人 (admin/anonymousUser) 的待派/失败批次绑定到真实检测员工，消除“工号：未关联”",
    ]

    legacy_unlinked = run_mysql(
        """
        SELECT task_id FROM detection_task
        WHERE task_type IN ('BATCH','BATCH_DIRECT')
          AND (created_user_id IS NULL OR created_by IN ('admin','anonymousUser',''))
          AND status IN ('UPLOADED','FAILED')
        ORDER BY id;
        """,
        fetch=True,
    ).strip().splitlines()
    for i, tid in enumerate(legacy_unlinked):
        if not tid:
            continue
        insp = inspector_list[i % len(inspector_list)]
        sql_lines.append(
            f"UPDATE detection_task SET created_by={sql_str(insp['username'])}, "
            f"created_user_id={insp['id']}, created_identity_name={sql_str(insp['name'])} "
            f"WHERE task_id={sql_str(tid)};"
        )

    sql_lines.append("")
    sql_lines.append("-- 4. 插入 SUP-0001 及 5 位检测员工的关联上传批次 + runtime_state 元数据 + 关联报告")

    for b in new_batches:
        owner = b["owner"]
        role_dir = "主管上传" if b["supervisor_upload"] else "员工上传"
        prefix = f"detection/图片上传/{role_dir}/{owner['username']}/{b['folder_name']}_{b['task_id']}/Original/images/"
        meta_key = f"detection/图片上传/{role_dir}/{owner['username']}/{b['folder_name']}_{b['task_id']}/Original/metadata.json"
        image_names = [f"{b['batch_no']}_img_{n:03d}.jpg" for n in range(1, b["total_images"] + 1)]
        orig_keys = [prefix + name for name in image_names]

        capture_info = {
            "captureDate": b["capture_date"],
            "region": b["region"],
            "collector": b["collector"],
            "deviceName": b["device_name"],
            "workOrderNo": b["work_order_no"],
            "batchNo": b["batch_no"],
            "imageFolderName": b["folder_name"],
        }
        meta_json = make_metadata_json(capture_info, b["notes"], image_names)
        oss_objects_to_write.append((prefix, meta_key, meta_json))

        stats_json = None
        if b["status"] == "COMPLETED":
            normal_cnt = max(0, b["total_images"] - b["defect_count"])
            pdef = b.get("primary_defect", "rust")
            stats_json = json.dumps(
                {
                    "totalImages": b["total_images"],
                    "processedImages": b["processed_images"],
                    "defectCount": b["defect_count"],
                    "classCounts": {
                        "normal": normal_cnt,
                        "bend": b["defect_count"] if pdef == "bend" else 0,
                        "deformation": b["defect_count"] if pdef == "deformation" else 0,
                        "rust": b["defect_count"] if pdef == "rust" else 0,
                        "missing": b["defect_count"] if pdef == "missing" else 0,
                        "structural_damage": 0,
                    },
                },
                ensure_ascii=False,
            )

        assignee = b["assignee"]
        reviewer = b["reviewer"]
        wf_uuid = str(uuid.uuid5(uuid.NAMESPACE_DNS, b["task_id"]))
        sql_lines.append(
            f"""INSERT INTO detection_task (
                task_id, workflow_uuid, task_type, batch_no, work_order_no,
                flow_status, status, stage, model_id, model_version, threshold,
                capture_date, region, collector, device_name, image_folder_name,
                total_images, processed_images, successful_images, failed_images,
                source_oss_prefix, original_image_keys_json, statistics_json,
                defect_count, primary_defect_type, review_status,
                assignee, assignee_user_id, assignee_identity_name,
                reviewer, reviewer_user_id, reviewer_identity_name, reviewed_at,
                created_by, created_user_id, created_identity_name,
                created_at, updated_at, finished_at
            ) VALUES (
                {sql_str(b['task_id'])}, {sql_str(wf_uuid)}, 'BATCH', {sql_str(b['batch_no'])}, {sql_str(b['work_order_no'])},
                {sql_str(b['flow_status'])}, {sql_str(b['status'])}, {sql_str('DONE' if b['status'] == 'COMPLETED' else 'UPLOADED')},
                {b['model_id'] if b['model_id'] is not None else 'NULL'}, {sql_str(b['model_version'])}, 0.5000,
                {sql_str(b['capture_date'])}, {sql_str(b['region'])}, {sql_str(b['collector'])}, {sql_str(b['device_name'])}, {sql_str(b['folder_name'])},
                {b['total_images']}, {b['processed_images']}, {b['successful_images']}, 0,
                {sql_str(prefix)}, {sql_str(json.dumps(orig_keys, ensure_ascii=False))}, {sql_str(stats_json)},
                {b['defect_count']}, {sql_str(b.get('primary_defect'))}, {sql_str(b['review_status'])},
                {sql_str(assignee['username']) if assignee else 'NULL'}, {assignee['id'] if assignee else 'NULL'}, {sql_str(assignee['name']) if assignee else 'NULL'},
                {sql_str(reviewer['username']) if reviewer else 'NULL'}, {reviewer['id'] if reviewer else 'NULL'}, {sql_str(reviewer['name']) if reviewer else 'NULL'},
                {sql_str(b['created_at']) if reviewer else 'NULL'},
                {sql_str(owner['username'])}, {owner['id']}, {sql_str(owner['name'])},
                {sql_str(b['created_at'])}, {sql_str(b['created_at'])}, {sql_str(b['created_at']) if b['status'] == 'COMPLETED' else 'NULL'}
            )
            ON DUPLICATE KEY UPDATE
                source_oss_prefix = VALUES(source_oss_prefix),
                original_image_keys_json = VALUES(original_image_keys_json),
                created_by = VALUES(created_by),
                created_user_id = VALUES(created_user_id),
                created_identity_name = VALUES(created_identity_name),
                updated_at = VALUES(updated_at);"""
        )

        # Upsert runtime_state DETECTION_UPLOAD_METADATA
        sql_lines.append(
            f"""DELETE FROM runtime_state WHERE namespace='DETECTION_UPLOAD_METADATA' AND owner_id=0 AND scope_key={sql_str(b['task_id'])};
            INSERT INTO runtime_state(namespace, owner_id, scope_key, state_code, payload_version, payload_json, created_at, updated_at)
            VALUES('DETECTION_UPLOAD_METADATA', 0, {sql_str(b['task_id'])}, 'OSS_STORED', 1, {sql_str(meta_json)}, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));"""
        )

        # Link quality_report for SUP-0001 completed batches that specify report_status
        if b.get("report_status"):
            rep_id = f"RPT-{b['task_id'].upper()}"
            rep_status = b["report_status"]
            rep_owner = (assignee or owner)["username"]
            rep_owner_uid = (assignee or owner)["id"]
            rep_title = f"{b['region']}港 主控抽检质检报告 {b['work_order_no']}"
            rep_narrative = (
                f"依据检测任务 {b['task_id']}（工单 {b['work_order_no']}，批次 {b['batch_no']}，设备 {b['device_name']}，"
                f"模型 {b['model_version']}）：共检测 {b['total_images']} 张原图，检出缺陷 {b['defect_count']} 处。{b['notes']}"
            )
            src_json = json.dumps(
                {
                    "taskId": b["task_id"],
                    "workOrderNo": b["work_order_no"],
                    "batchNo": b["batch_no"],
                    "region": b["region"],
                    "deviceName": b["device_name"],
                    "modelVersion": b["model_version"],
                    "totalImages": b["total_images"],
                    "defectCount": b["defect_count"],
                },
                ensure_ascii=False,
            )
            src_sha = hashlib.sha256(src_json.encode("utf-8")).hexdigest()
            snap_sha = hashlib.sha256((rep_title + rep_narrative + src_sha).encode("utf-8")).hexdigest()
            sql_lines.append(
                f"""INSERT INTO quality_report (
                    report_id, owner_user_id, owner_username, task_id, title, narrative,
                    status, version, source_json, source_sha256, snapshot_sha256,
                    submitted_at, decided_at, decider_user_id, decider_username, decision_reason,
                    created_at, updated_at
                ) VALUES (
                    {sql_str(rep_id)}, {rep_owner_uid}, {sql_str(rep_owner)}, {sql_str(b['task_id'])},
                    {sql_str(rep_title)}, {sql_str(rep_narrative)},
                    {sql_str(rep_status)}, {2 if rep_status == 'SUBMITTED' else 3},
                    {sql_str(src_json)}, {sql_str(src_sha)}, {sql_str(snap_sha)},
                    {sql_str(b['created_at'])},
                    {sql_str(b['created_at']) if rep_status == 'APPROVED' else 'NULL'},
                    {sup['id'] if rep_status == 'APPROVED' else 'NULL'},
                    {sql_str(sup['username']) if rep_status == 'APPROVED' else 'NULL'},
                    {sql_str('核验无误，同意归档发布') if rep_status == 'APPROVED' else 'NULL'},
                    {sql_str(b['created_at'])}, {sql_str(b['created_at'])}
                )
                ON DUPLICATE KEY UPDATE updated_at = VALUES(updated_at);"""
            )

    # 5. Backfill OSS folders + metadata.json + runtime_state for existing seeded tasks (det_mi_* and det_seed2612_*)
    sql_lines.append("")
    sql_lines.append("-- 5. 为既有种子任务补齐规范 OSS 目录、metadata.json 及 runtime_state 元数据")
    for line in existing_seeded:
        if not line:
            continue
        tid, cby, region, collector, dev, wo, bno, fname, timg, cdate = line.split("\t")
        owner = users.get(cby, users["DET-0001"])
        role_dir = "主管上传" if owner["username"] == "SUP-0001" else "员工上传"
        safe_fname = fname.replace("/", "_").replace("\\", "_")[:40]
        prefix = f"detection/图片上传/{role_dir}/{owner['username']}/{safe_fname}_{tid}/Original/images/"
        meta_key = f"detection/图片上传/{role_dir}/{owner['username']}/{safe_fname}_{tid}/Original/metadata.json"
        cnt = max(1, min(int(timg or 12), 20))
        image_names = [f"{bno}_img_{n:03d}.jpg" for n in range(1, cnt + 1)]
        orig_keys = [prefix + name for name in image_names]
        capture_info = {
            "captureDate": cdate,
            "region": region,
            "collector": collector,
            "deviceName": dev,
            "workOrderNo": wo,
            "batchNo": bno,
            "imageFolderName": fname,
        }
        meta_json = make_metadata_json(
            capture_info,
            f"已关联历史质检批次（工单 {wo} / 批次 {bno}），元数据已同步至 OSS。",
            image_names,
        )
        oss_objects_to_write.append((prefix, meta_key, meta_json))
        sql_lines.append(
            f"UPDATE detection_task SET source_oss_prefix={sql_str(prefix)}, "
            f"original_image_keys_json={sql_str(json.dumps(orig_keys, ensure_ascii=False))}, "
            f"created_user_id={owner['id']}, created_identity_name={sql_str(owner['name'])} "
            f"WHERE task_id={sql_str(tid)};"
        )
        sql_lines.append(
            f"""DELETE FROM runtime_state WHERE namespace='DETECTION_UPLOAD_METADATA' AND owner_id=0 AND scope_key={sql_str(tid)};
            INSERT INTO runtime_state(namespace, owner_id, scope_key, state_code, payload_version, payload_json, created_at, updated_at)
            VALUES('DETECTION_UPLOAD_METADATA', 0, {sql_str(tid)}, 'OSS_STORED', 1, {sql_str(meta_json)}, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));"""
        )

    sql_lines.append("COMMIT;")

    # First write all OSS folder markers & metadata.json files to real Aliyun OSS
    if "--skip-oss" not in sys.argv:
        print(f"Writing {len(oss_objects_to_write)} OSS folder markers + metadata.json files to bucket '{env['ALIYUN_OSS_BUCKET']}'...")
        oss_ok = 0
        for prefix, meta_key, meta_json in oss_objects_to_write:
            bucket.put_object(prefix, b"")
            bucket.put_object(
                meta_key,
                meta_json.encode("utf-8"),
                headers={"Content-Type": "application/json; charset=utf-8"},
            )
            oss_ok += 1
        print(f"OSS write complete: {oss_ok} folders + {oss_ok} metadata.json files created.")
    else:
        print(f"Skipping OSS upload (--skip-oss); {len(oss_objects_to_write)} OSS entries already created.")

    # Execute transactional MySQL updates/inserts
    run_mysql("\n".join(sql_lines))
    print("MySQL transaction committed successfully.")

    # Print verification summary
    summary = run_mysql(
        """
        SELECT 'SUP-0001 uploads', COUNT(*) FROM detection_task WHERE created_user_id = 19 AND task_type IN ('BATCH','BATCH_DIRECT');
        SELECT 'Unlinked awaitingDispatch', COUNT(*) FROM detection_task
          WHERE task_type IN ('BATCH','BATCH_DIRECT') AND status IN ('UPLOADED','FAILED') AND created_user_id IS NULL;
        SELECT 'Total awaitingDispatch', COUNT(*) FROM detection_task t
          WHERE t.task_type IN ('BATCH','BATCH_DIRECT')
            AND t.status NOT IN ('UPLOADING','CANCELLED','QUEUED','DETECTING','RUNNING','COMPLETED','PARTIAL_FAILED')
            AND COALESCE(t.processed_images,0)=0 AND t.total_images>0
            AND t.source_oss_prefix LIKE 'detection/%/';
        SELECT 'OSS_STORED metadata count', COUNT(*) FROM runtime_state
          WHERE namespace='DETECTION_UPLOAD_METADATA' AND state_code='OSS_STORED';
        """,
        fetch=True,
    )
    print("\n--- Verification Summary ---")
    print(summary.strip())


if __name__ == "__main__":
    main()
