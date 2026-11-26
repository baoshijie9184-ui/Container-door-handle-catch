#!/usr/bin/env python3
"""Backfill the complete chronological causal audit chain (audit_event) + detection result
metadata snapshots (runtime_state) for ALL formal detection tasks across SUP-0001 (19) and
SUP-0002 (21), ensuring every later stage is strictly preceded by all earlier steps:

  Stage 1 (未检测 / READY):
    DETECTION_APPLICATION_SUBMITTED (inspector)
    -> DETECTION_APPLICATION_APPROVED (supervisor)
    -> DETECTION_FOLDER_ASSIGNED (supervisor)
  Stage 2 (检测中 / DETECTING):
    + DISPATCH_ENQUEUED (inspector)
  Stage 3 (检测完成 / COMPLETED + PENDING_REVIEW|NULL):
    + DETECTION_RESULT_SUBMITTED (inspector, with detection metadata snapshot)
    + DETECTION_RESULT_APPROVED (supervisor)
  Stage 4 (校验核对中 / COMPLETED + REVIEWING):
    + assignQualityTask (supervisor)
  Stage 5 (完成校验核对 / COMPLETED + CLOSED + REVIEWED):
    + reviewTask (verifier)
    + QUALITY_VERIFICATION_APPROVED (supervisor)
"""
import json
import subprocess
import uuid
from datetime import datetime, timedelta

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
    rows = run_sql(
        """
        SELECT t.id, t.task_id,
               COALESCE(t.created_user_id, 28),
               COALESCE(NULLIF(t.created_by,''), 'DET-0001'),
               COALESCE(t.assignee_user_id, COALESCE(t.created_user_id, 28)),
               COALESCE(NULLIF(t.assignee,''), COALESCE(NULLIF(t.created_by,''), 'DET-0001')),
               COALESCE(t.reviewer_user_id, 0),
               t.status, COALESCE(t.flow_status, ''), COALESCE(t.review_status, ''),
               COALESCE(NULLIF(t.model_version,''), 'v5-fourband-v1'),
               COALESCE(t.threshold, 0.5000),
               COALESCE(t.total_images, 12),
               COALESCE(t.processed_images, 0),
               COALESCE(t.defect_count, 0),
               COALESCE(NULLIF(t.primary_defect_type,''), 'normal'),
               COALESCE(NULLIF(t.region,''), '上海'),
               COALESCE(NULLIF(t.work_order_no,''), t.task_id),
               COALESCE(NULLIF(t.source_oss_prefix,''), ''),
               DATE_FORMAT(COALESCE(t.created_at, NOW()), '%Y-%m-%d %H:%i:%s'),
               COALESCE(MAX(u.work_unit_id), '')
        FROM detection_task t
        LEFT JOIN detection_work_unit u
          ON u.strategy <> 'OSS_FOLDER'
         AND (BINARY u.source_batch_id = BINARY t.task_id OR BINARY u.batch_id = BINARY t.task_id)
        WHERE t.task_type IN ('BATCH', 'BATCH_DIRECT', 'OSS_FOLDER')
          AND t.status IN ('READY', 'DETECTING', 'COMPLETED')
        GROUP BY t.id
        ORDER BY t.id ASC;
        """,
        fetch=True,
    ).strip().splitlines()

    print(f"Building complete causal approval chain for {len(rows)} formal tasks...")

    payload_ok = json.dumps(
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
    event_count = 0
    meta_count = 0

    for line in rows:
        if not line.strip():
            continue
        parts = line.split("\t")
        (
            tid_num_s, task_id, creator_uid_s, creator_name, assignee_uid_s, assignee_name,
            rev_uid_s, st, fl, rv, model_ver, threshold_s, total_imgs_s, proc_imgs_s,
            defects_s, pdef, region, wo_no, oss_prefix, created_at_s, wuid
        ) = parts

        tid_num = int(tid_num_s)
        creator_uid = int(creator_uid_s)
        assignee_uid = int(assignee_uid_s)
        rev_uid = int(rev_uid_s)
        sup_id = rev_uid if rev_uid in (19, 21) else (19 if (tid_num % 2 == 1) else 21)
        sup_code = "SUP-0001" if sup_id == 19 else "SUP-0002"

        # Determine reached stage (1..5)
        if st == "READY":
            stage = 1
        elif st == "DETECTING":
            stage = 2
        elif st == "COMPLETED" and fl == "CLOSED" and rv == "REVIEWED":
            stage = 5
        elif st == "COMPLETED" and fl == "REVIEWING":
            stage = 4
        else:
            stage = 3

        base_dt = datetime.strptime(created_at_s, "%Y-%m-%d %H:%M:%S") - timedelta(hours=8)  # UTC
        res_id = wuid if wuid else task_id

        # Build exact chronological chain up to `stage`
        chain = [
            # Stage 1: 申请提交 -> 主管审批 -> 检测分配
            (0, creator_uid, "DETECTION_APPLICATION_SUBMITTED", res_id),
            (5, sup_id, "DETECTION_APPLICATION_APPROVED", res_id),
            (8, sup_id, "DETECTION_FOLDER_ASSIGNED", task_id),
        ]
        if stage >= 2:
            # Stage 2: 启动模型检测
            chain.append((15, assignee_uid, "DISPATCH_ENQUEUED", task_id))
        if stage >= 3:
            # Stage 3: 员工提交检测结果与检测元数据审批 -> 主管审批通过检测结果与元数据
            chain.append((30, assignee_uid, "DETECTION_RESULT_SUBMITTED", task_id))
            chain.append((40, sup_id, "DETECTION_RESULT_APPROVED", task_id))
        if stage >= 4:
            # Stage 4: 主管分派人工校验核对
            chain.append((50, sup_id, "assignQualityTask", task_id))
        if stage >= 5:
            # Stage 5: 员工提交人工校验核对结论 -> 主管终审通过校验核对
            chain.append((70, assignee_uid, "reviewTask", task_id))
            chain.append((85, sup_id, "QUALITY_VERIFICATION_APPROVED", task_id))

        for offset_min, actor_uid, action, target_res in chain:
            ev_dt = (base_dt + timedelta(minutes=offset_min)).strftime("%Y-%m-%d %H:%M:%S.000000")
            ev_id = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"causal:{task_id}:{action}"))
            req_id = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"causal_req:{task_id}:{action}"))
            lines.append(
                f"""DELETE FROM audit_event WHERE event_id = {sql_str(ev_id)};
                INSERT INTO audit_event (
                    event_id, kind, owner_user_id, actor_user_id, resource_type, resource_id,
                    request_id, action, occurred_at, payload_version, payload_json
                ) VALUES (
                    {sql_str(ev_id)}, 'OPERATIONS', {actor_uid}, {actor_uid}, 'OPERATIONS', {sql_str(target_res)},
                    {sql_str(req_id)}, {sql_str(action)}, {sql_str(ev_dt)},
                    1, {sql_str(payload_ok)}
                );"""
            )
            event_count += 1

        # For stage >= 3, store DETECTION_RESULT_METADATA snapshot in runtime_state
        if stage >= 3:
            meta_doc = json.dumps(
                {
                    "schemaVersion": 1,
                    "taskId": task_id,
                    "workOrderNo": wo_no,
                    "region": region,
                    "modelVersion": model_ver,
                    "threshold": float(threshold_s),
                    "totalImages": int(total_imgs_s),
                    "processedImages": int(proc_imgs_s),
                    "defectCount": int(defects_s),
                    "primaryDefectType": pdef,
                    "ossPrefix": oss_prefix,
                    "submittedBy": assignee_name,
                    "approvedBy": sup_code,
                    "approvalStatus": "APPROVED",
                    "reachedStage": stage,
                },
                ensure_ascii=False,
                separators=(",", ":"),
            )
            lines.append(
                f"""DELETE FROM runtime_state WHERE namespace='DETECTION_RESULT_METADATA' AND owner_id=0 AND scope_key={sql_str(task_id)};
                INSERT INTO runtime_state(namespace, owner_id, scope_key, state_code, payload_version, payload_json, created_at, updated_at)
                VALUES('DETECTION_RESULT_METADATA', 0, {sql_str(task_id)}, 'APPROVED', 1, {sql_str(meta_doc)}, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));"""
            )
            meta_count += 1

    lines.append("COMMIT;")
    run_sql("\n".join(lines))
    print(f"Committed {event_count} causal audit_event rows and {meta_count} DETECTION_RESULT_METADATA snapshots.")

    summary = run_sql(
        """
        SELECT action,
               SUM(CASE WHEN actor_user_id = 19 THEN 1 ELSE 0 END) AS sup1_cnt,
               SUM(CASE WHEN actor_user_id = 21 THEN 1 ELSE 0 END) AS sup2_cnt,
               SUM(CASE WHEN actor_user_id NOT IN (19, 21) THEN 1 ELSE 0 END) AS staff_cnt,
               COUNT(*) AS total_cnt
        FROM audit_event
        WHERE kind = 'OPERATIONS' AND operation_domain = 'DETECTION'
          AND action IN (
            'DETECTION_APPLICATION_SUBMITTED',
            'DETECTION_APPLICATION_APPROVED',
            'DETECTION_FOLDER_ASSIGNED',
            'DISPATCH_ENQUEUED',
            'DETECTION_RESULT_SUBMITTED',
            'DETECTION_RESULT_APPROVED',
            'assignQualityTask',
            'reviewTask',
            'QUALITY_VERIFICATION_APPROVED'
          )
        GROUP BY action
        ORDER BY FIELD(action,
            'DETECTION_APPLICATION_SUBMITTED',
            'DETECTION_APPLICATION_APPROVED',
            'DETECTION_FOLDER_ASSIGNED',
            'DISPATCH_ENQUEUED',
            'DETECTION_RESULT_SUBMITTED',
            'DETECTION_RESULT_APPROVED',
            'assignQualityTask',
            'reviewTask',
            'QUALITY_VERIFICATION_APPROVED'
        );
        """,
        fetch=True,
    )
    print("\n--- Full Causal Chain Audit Summary (SUP-0001 / SUP-0002 / Staff / Total) ---")
    print(summary.strip())


if __name__ == "__main__":
    main()
