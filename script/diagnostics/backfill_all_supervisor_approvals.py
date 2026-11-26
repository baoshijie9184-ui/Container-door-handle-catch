#!/usr/bin/env python3
"""Backfill detection_work_unit (WU-<32hex>) + audit_event (DETECTION_APPLICATION_APPROVED)
approval history records for ALL existing formal detection tasks (BATCH / BATCH_DIRECT)
across BOTH supervisors (SUP-0001 id=19 and SUP-0002 id=21), matching each task's exact
5-stage lifecycle status.
"""
import hashlib
import json
import subprocess
import uuid

MYSQL_CONTAINER = "doorhandle-lab-340e254220"
DB_NAME = "doorhandle_compact_candidate_340e254220"


def run_sql(sql, fetch=False):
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


def main():
    # Fetch all BATCH / BATCH_DIRECT tasks that have entered detection or beyond
    # and do NOT already have a non-OSS_FOLDER detection_work_unit referencing them
    rows = run_sql(
        """
        SELECT t.id, t.task_id, COALESCE(NULLIF(t.created_by,''), 'DET-0001'),
               COALESCE(NULLIF(t.assignee,''), COALESCE(NULLIF(t.created_by,''), 'DET-0001')),
               COALESCE(NULLIF(t.assignee_identity_name,''), COALESCE(NULLIF(t.created_identity_name,''), '张三')),
               GREATEST(COALESCE(t.total_images, 12), 1),
               COALESCE(t.processed_images, 0),
               t.status, COALESCE(t.flow_status, ''), COALESCE(t.review_status, ''),
               COALESCE(NULLIF(t.model_version,''), 'v5-fourband-v1'),
               COALESCE(NULLIF(t.region,''), '上海'),
               COALESCE(NULLIF(t.work_order_no,''), t.task_id),
               COALESCE(t.reviewer_user_id, 0),
               DATE_FORMAT(COALESCE(t.created_at, NOW()), '%Y-%m-%d %H:%i:%s'),
               DATE_FORMAT(COALESCE(t.updated_at, t.created_at, NOW()), '%Y-%m-%d %H:%i:%s'),
               DATE_FORMAT(DATE_SUB(COALESCE(t.updated_at, t.created_at, NOW()), INTERVAL 8 HOUR), '%Y-%m-%d %H:%i:%s.000000')
        FROM detection_task t
        WHERE t.task_type IN ('BATCH', 'BATCH_DIRECT')
          AND t.status IN ('READY', 'DETECTING', 'COMPLETED')
          AND NOT EXISTS (
              SELECT 1 FROM detection_work_unit u
              WHERE u.strategy <> 'OSS_FOLDER'
                AND (BINARY u.source_batch_id = BINARY t.task_id OR BINARY u.batch_id = BINARY t.task_id)
          )
        ORDER BY t.id ASC;
        """,
        fetch=True,
    ).strip().splitlines()

    print(f"Found {len(rows)} detection_task rows needing supervisor approval history backfill.")
    if not rows:
        return

    payload_str = json.dumps(
        {
            "scope": "ENTERPRISE",
            "domain": "DETECTION",
            "result": "APPLIED",
            "resourceVersion": 1,
            "legacyId": None,
            "legacyCreatedAt": None,
        },
        ensure_ascii=False,
    )

    lines = ["SET NAMES utf8mb4;", "START TRANSACTION;"]

    for line in rows:
        if not line.strip():
            continue
        (
            tid_num_s, task_id, creator, assignee, assignee_name,
            total_imgs_s, proc_imgs_s, st, fl, rv, model_ver, region, wo_no,
            rev_uid_s, ts_create, ts_update, ts_utc
        ) = line.split("\t")
        tid_num = int(tid_num_s)
        total_imgs = int(total_imgs_s)
        proc_imgs = int(proc_imgs_s)
        rev_uid = int(rev_uid_s)

        # Assign supervisor: respect reviewer_user_id (19/21) if present, else alternate SUP-0001 / SUP-0002
        if rev_uid in (19, 21):
            sup_id = rev_uid
        else:
            sup_id = 19 if (tid_num % 2 == 1) else 21
        sup_code = "SUP-0001" if sup_id == 19 else "SUP-0002"
        sup_name = "主管" if sup_id == 19 else "王副主管"

        # Map exact 5-stage label & detection_work_unit status
        if st == "READY":
            stage_label = "未检测"
            wu_status = "ASSIGNED"
            reason = f"{sup_name}（{sup_code}）已审批派单，当前阶段：未检测"
        elif st == "DETECTING":
            stage_label = "检测中"
            wu_status = "PROCESSING"
            reason = f"{sup_name}（{sup_code}）已审批派单，当前阶段：检测中"
        elif st == "COMPLETED" and fl == "CLOSED" and rv == "REVIEWED":
            stage_label = "完成校验核对"
            wu_status = "COMPLETED"
            reason = f"{sup_name}（{sup_code}）已完成人工校验核对与归档，当前阶段：完成校验核对"
        elif st == "COMPLETED" and fl == "REVIEWING":
            stage_label = "校验核对中"
            wu_status = "SUBMITTED"
            reason = f"{sup_name}（{sup_code}）已审批并分派校验员复核，当前阶段：校验核对中"
        else:
            stage_label = "检测完成"
            wu_status = "SUBMITTED"
            reason = f"{sup_name}（{sup_code}）已审批派单并完成模型检测，当前阶段：检测完成"

        wuid = "WU-" + hashlib.md5(f"hist_approval:{task_id}".encode("utf-8")).hexdigest()
        req_id = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"hist_req:{task_id}"))
        ev_id = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"hist_evt:{task_id}"))

        lines.append(
            f"""INSERT INTO detection_work_unit (
                work_unit_id, source_batch_id, applicant_user_id, assignee_user_id, assigned_user_name,
                image_count, completed_count, strategy, status, model_version, version, remark,
                batch_id, assigned_at, submitted_at, completed_at, created_at, updated_at,
                decision_request_id, decision_actor_user_id, decision_reason
            ) VALUES (
                {sql_str(wuid)}, {sql_str(task_id)}, {sql_str(creator)},
                {sql_str(assignee)}, {sql_str(assignee_name)},
                {total_imgs}, {proc_imgs}, 'UNDETECTED_ONLY', {sql_str(wu_status)}, {sql_str(model_ver)}, 1,
                {sql_str(f'[{stage_label}] {region}港门把手检测批次（工单 {wo_no}）')},
                {sql_str(task_id)}, {sql_str(ts_create)},
                {sql_str(ts_update) if st == 'COMPLETED' else 'NULL'},
                {sql_str(ts_update) if wu_status == 'COMPLETED' else 'NULL'},
                {sql_str(ts_create)}, {sql_str(ts_update)},
                {sql_str(req_id)}, {sup_id}, {sql_str(reason)}
            ) ON DUPLICATE KEY UPDATE
                status = VALUES(status), decision_actor_user_id = VALUES(decision_actor_user_id),
                decision_reason = VALUES(decision_reason), updated_at = VALUES(updated_at);"""
        )

        lines.append(
            f"""DELETE FROM audit_event WHERE event_id = {sql_str(ev_id)};
            INSERT INTO audit_event (
                event_id, kind, owner_user_id, actor_user_id, resource_type, resource_id,
                request_id, action, occurred_at, payload_version, payload_json
            ) VALUES (
                {sql_str(ev_id)}, 'OPERATIONS', {sup_id}, {sup_id}, 'OPERATIONS', {sql_str(wuid)},
                {sql_str(req_id)}, 'DETECTION_APPLICATION_APPROVED', {sql_str(ts_utc)},
                1, {sql_str(payload_str)}
            );"""
        )

    lines.append("COMMIT;")
    run_sql("\n".join(lines))

    summary = run_sql(
        """
        SELECT COALESCE(u.username, '待审批/撤回') AS supervisor_account,
               w.status, COUNT(*) AS cnt
        FROM detection_work_unit w
        LEFT JOIN users u ON u.id = w.decision_actor_user_id
        WHERE w.strategy <> 'OSS_FOLDER' AND w.work_unit_id REGEXP '^WU-[a-f0-9]{32}$'
        GROUP BY supervisor_account, w.status
        ORDER BY supervisor_account, w.status;

        SELECT 'TOTAL_WU_HISTORY', COUNT(*)
        FROM detection_work_unit
        WHERE strategy <> 'OSS_FOLDER' AND work_unit_id REGEXP '^WU-[a-f0-9]{32}$';
        """,
        fetch=True,
    )
    print("--- Full Approval Backfill Summary ---")
    print(summary.strip())


if __name__ == "__main__":
    main()
