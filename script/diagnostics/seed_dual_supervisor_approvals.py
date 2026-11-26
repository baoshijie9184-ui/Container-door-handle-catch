#!/usr/bin/env python3
"""Bind SUP-0002 to an employee profile and populate complete 5-stage approval records
for BOTH supervisors (SUP-0001 id=19, SUP-0002 id=21):
  1. 未检测 (ASSIGNED -> OSS_FOLDER READY / PENDING_DETECTION)
  2. 检测中 (PROCESSING -> OSS_FOLDER DETECTING / DETECTING)
  3. 检测完成 (SUBMITTED -> OSS_FOLDER COMPLETED / PENDING_REVIEW / PENDING)
  4. 校验核对中 (SUBMITTED -> OSS_FOLDER COMPLETED / REVIEWING / PENDING)
  5. 完成校验核对 (COMPLETED -> OSS_FOLDER COMPLETED / CLOSED / REVIEWED + APPROVED quality_report)
  6. 已驳回 (REJECTED)

Also populates matching audit_event entries (DETECTION_APPLICATION_APPROVED / REJECTED /
DETECTION_FOLDER_ASSIGNED / assignQualityTask / reviewTask), distributes quality_report
and detection_task review ownership across SUP-0001 & SUP-0002, and adds decided
LLM_QUOTA_APPLICATION history for both supervisors.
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


def wu_id(seed_key):
    return "WU-" + hashlib.md5(seed_key.encode("utf-8")).hexdigest()


def main():
    supervisors = [
        {"id": 19, "username": "SUP-0001", "name": "主管", "code": "s1"},
        {"id": 21, "username": "SUP-0002", "name": "王副主管", "code": "s2"},
    ]
    inspectors = [
        {"id": 28, "username": "DET-0001", "name": "张三", "region": "上海", "pcode": "SH", "dev": "DEV-SH-YS-01"},
        {"id": 29, "username": "EMP-202602", "name": "陈静", "region": "上海", "pcode": "SH", "dev": "DEV-SH-YS-01"},
        {"id": 30, "username": "EMP-202605", "name": "吴磊", "region": "深圳", "pcode": "SZ", "dev": "DEV-SZ-YT-01"},
        {"id": 31, "username": "EMP-202612", "name": "许诺", "region": "青岛", "pcode": "QD", "dev": "DEV-QD-QW-01"},
        {"id": 32, "username": "EMP-202618", "name": "谢琳", "region": "广州", "pcode": "GZ", "dev": "DEV-GZ-NS-01"},
    ]

    # Pick existing real BATCH source tasks for linkage
    batch_rows = run_sql(
        """
        SELECT task_id, created_by, COALESCE(region,'上海'), COALESCE(device_name,'DEV-SH-YS-01'),
               COALESCE(work_order_no, task_id), COALESCE(batch_no, task_id),
               COALESCE(source_oss_prefix, CONCAT('detection/图片上传/员工上传/', created_by, '/', task_id, '/Original/images/')),
               COALESCE(total_images, 16)
        FROM detection_task
        WHERE task_type = 'BATCH' AND status = 'COMPLETED'
          AND task_id NOT LIKE 'det_folder_%'
        ORDER BY created_at DESC, id DESC
        LIMIT 20;
        """,
        fetch=True,
    ).strip().splitlines()
    source_batches = [line.split("\t") for line in batch_rows if line.strip()]

    lines = [
        "SET NAMES utf8mb4;",
        "START TRANSACTION;",
        "",
        "-- 1. 为 SUP-0002 创建并绑定真实员工档案",
        """INSERT INTO employee (
               name, employee_number, contact, department, employee_type, gender,
               id_card, hire_date, status, version, department_id
           ) VALUES (
               '王副主管', 'SUP-0002', '13800138002', '质量监管部', 'SUPERVISOR', '男',
               '310101198605120028', '2023-03-01', 'ACTIVE', 0, 11
           )
           ON DUPLICATE KEY UPDATE name = VALUES(name), status = 'ACTIVE', department_id = 11;""",
        """UPDATE users
           SET employee_id = (SELECT id FROM employee WHERE employee_number = 'SUP-0002' LIMIT 1),
               binding_version = GREATEST(binding_version, 1),
               binding_history_present = 1
           WHERE username = 'SUP-0002' AND employee_id IS NULL;""",
        "",
        "-- 2. 为两位主管 (SUP-0001 & SUP-0002) 构造覆盖 5 大阶段 + 驳回 的全链路审批记录",
    ]

    stage_specs = [
        # (key, stage_label, wu_status, folder_status, folder_flow, folder_review, img_proc_ratio, decision_reason, make_report)
        ("st1_undetected", "未检测", "ASSIGNED", "READY", "PENDING_DETECTION", None, 0.0,
         "已审批通过并派发检测任务，当前处于「未检测」待员工启动阶段。", False),
        ("st2_detecting", "检测中", "PROCESSING", "DETECTING", "DETECTING", None, 0.5,
         "已审批派单，检测员工已启动模型推理，当前处于「检测中」阶段。", False),
        ("st3_model_done", "检测完成", "SUBMITTED", "COMPLETED", "PENDING_REVIEW", "PENDING", 1.0,
         "已审批派单且模型检测全部完成，当前处于「检测完成」待分派校验核对阶段。", False),
        ("st4_verifying", "校验核对中", "SUBMITTED", "COMPLETED", "REVIEWING", "PENDING", 1.0,
         "模型检测已完成并分派校验员复核，当前处于「校验核对中」阶段。", False),
        ("st5_checked", "完成校验核对", "COMPLETED", "COMPLETED", "CLOSED", "REVIEWED", 1.0,
         "已完成模型检测、人工校验核对与质检报告审批，全流程闭环归档。", True),
        ("st6_rejected", "已驳回", "REJECTED", None, None, None, 0.0,
         "申请批次缺少采集设备编号与工单号，已驳回请补充后重新提交。", False),
    ]

    src_idx = 0
    for s_idx, sup in enumerate(supervisors):
        # Also give SUP-0002 3 direct upload batches so SUP-0002 has "我的上传" records too
        if sup["username"] == "SUP-0002":
            sup2_uploads = [
                ("det_sup2_20261126_01", "UPLOADED", "PENDING_DETECTION", None, "宁波", "DEV-NB-ZS-01", "WO-202611-NB-SUP21", "BATCH-202611-NB-SUP21", "20261126-宁波舟山港-副主管抽检批次1", 16, 0),
                ("det_sup2_20261126_02", "COMPLETED", "REVIEWING", "PENDING", "天津", "DEV-TJ-DJ-01", "WO-202611-TJ-SUP22", "BATCH-202611-TJ-SUP22", "20261125-天津东疆港-副主管复核批次2", 18, 18),
                ("det_sup2_20261126_03", "COMPLETED", "CLOSED", "REVIEWED", "大连", "DEV-DL-DY-01", "WO-202611-DL-SUP23", "BATCH-202611-DL-SUP23", "20261124-大连大窑湾-副主管归档批次3", 20, 20),
            ]
            for tid, st, fl, rv, reg, dev, wo, bno, fname, timg, pimg in sup2_uploads:
                prefix = f"detection/图片上传/主管上传/SUP-0002/{fname}_{tid}/Original/images/"
                wf_uuid = str(uuid.uuid5(uuid.NAMESPACE_DNS, tid))
                lines.append(
                    f"""INSERT INTO detection_task (
                        task_id, workflow_uuid, task_type, batch_no, work_order_no,
                        flow_status, status, stage, model_id, model_version, threshold,
                        capture_date, region, collector, device_name, image_folder_name,
                        total_images, processed_images, successful_images, failed_images,
                        source_oss_prefix, defect_count, review_status,
                        assignee, assignee_user_id, assignee_identity_name,
                        reviewer, reviewer_user_id, reviewer_identity_name, reviewed_at,
                        created_by, created_user_id, created_identity_name,
                        created_at, updated_at, finished_at
                    ) VALUES (
                        {sql_str(tid)}, {sql_str(wf_uuid)}, 'BATCH', {sql_str(bno)}, {sql_str(wo)},
                        {sql_str(fl)}, {sql_str(st)}, {sql_str('DONE' if st == 'COMPLETED' else 'UPLOADED')},
                        {106 if st == 'COMPLETED' else 'NULL'}, {sql_str('v5-fourband-v1') if st == 'COMPLETED' else 'NULL'}, 0.5000,
                        '2026-11-26', {sql_str(reg)}, '王副主管', {sql_str(dev)}, {sql_str(fname)},
                        {timg}, {pimg}, {pimg}, 0, {sql_str(prefix)}, {3 if st == 'COMPLETED' else 0}, {sql_str(rv)},
                        {sql_str('EMP-202605') if fl == 'REVIEWING' else 'NULL'}, {30 if fl == 'REVIEWING' else 'NULL'}, {sql_str('吴磊') if fl == 'REVIEWING' else 'NULL'},
                        {sql_str('SUP-0002') if rv == 'REVIEWED' else 'NULL'}, {21 if rv == 'REVIEWED' else 'NULL'}, {sql_str('王副主管') if rv == 'REVIEWED' else 'NULL'},
                        {'NOW()' if rv == 'REVIEWED' else 'NULL'},
                        'SUP-0002', 21, '王副主管', '2026-11-26 09:30:00', '2026-11-26 09:30:00',
                        {'NOW()' if st == 'COMPLETED' else 'NULL'}
                    ) ON DUPLICATE KEY UPDATE updated_at = VALUES(updated_at);"""
                )

        for idx, (st_key, st_label, wu_st, f_st, f_flow, f_rev, ratio, reason, make_report) in enumerate(stage_specs):
            insp = inspectors[(s_idx * 2 + idx) % len(inspectors)]
            wuid = wu_id(f"dual_sup_{sup['code']}_{st_key}")
            dec_req_id = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"dec_{sup['code']}_{st_key}"))
            ev_id = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"evt_{sup['code']}_{st_key}"))
            day = 26 - idx
            ts_create = f"2026-11-{day:02d} 09:{10 + s_idx * 15 + idx:02d}:00"
            ts_decide = f"2026-11-{day:02d} 10:{20 + s_idx * 15 + idx:02d}:00"
            ts_utc_decide = f"2026-11-{day:02d} 02:{20 + s_idx * 15 + idx:02d}:00.000000"

            if f_st is not None:
                src = source_batches[src_idx % len(source_batches)]
                src_idx += 1
                src_task_id, _, reg, dev, _, _, src_prefix, src_imgs_str = src
                timg = max(10, min(int(src_imgs_str or 16), 24))
                pimg = int(round(timg * ratio))
                folder_task_id = f"det_folder_{sup['code']}_{st_key}"
                wo_no = f"WO-202611-{insp['pcode']}-{sup['code'].upper()}{idx + 1}"
                batch_no = f"BATCH-202611-{insp['pcode']}-{sup['code'].upper()}{idx + 1}"
                folder_title = f"202611{day:02d}-{reg}港-{sup['name']}审批-{st_label}"
                wf_uuid = str(uuid.uuid5(uuid.NAMESPACE_DNS, folder_task_id))

                # 2a. Formal OSS_FOLDER detection_task representing this exact stage
                lines.append(
                    f"""INSERT INTO detection_task (
                        task_id, workflow_uuid, task_type, batch_no, work_order_no,
                        flow_status, status, stage, model_id, model_version, threshold,
                        capture_date, region, collector, device_name, image_folder_name,
                        total_images, processed_images, successful_images, failed_images,
                        source_oss_prefix, defect_count, primary_defect_type, review_status, review_conclusion,
                        assignee, assignee_user_id, assignee_identity_name, assigned_at,
                        assigned_by_user_id, assigned_by_identity_name,
                        reviewer, reviewer_user_id, reviewer_identity_name, reviewed_at,
                        created_by, created_user_id, created_identity_name,
                        created_at, updated_at, finished_at
                    ) VALUES (
                        {sql_str(folder_task_id)}, {sql_str(wf_uuid)}, 'OSS_FOLDER', {sql_str(batch_no)}, {sql_str(wo_no)},
                        {sql_str(f_flow)}, {sql_str(f_st)}, {sql_str('DONE' if f_st == 'COMPLETED' else f_st)},
                        106, 'v5-fourband-v1', 0.5000,
                        {sql_str(f'2026-11-{day:02d}')}, {sql_str(reg)}, {sql_str(insp['name'])}, {sql_str(dev)}, {sql_str(folder_title)},
                        {timg}, {pimg}, {pimg}, 0,
                        {sql_str(src_prefix)}, {2 if f_st == 'COMPLETED' else 0}, {sql_str('rust') if f_st == 'COMPLETED' else 'NULL'},
                        {sql_str(f_rev)}, {sql_str('CONFIRMED') if f_rev == 'REVIEWED' else 'NULL'},
                        {sql_str(insp['username']) if f_flow in ('REVIEWING', 'CLOSED') else 'NULL'},
                        {insp['id'] if f_flow in ('REVIEWING', 'CLOSED') else 'NULL'},
                        {sql_str(insp['name']) if f_flow in ('REVIEWING', 'CLOSED') else 'NULL'},
                        {sql_str(ts_decide) if f_flow in ('REVIEWING', 'CLOSED') else 'NULL'},
                        {sup['id']}, {sql_str(sup['name'])},
                        {sql_str(sup['username']) if f_rev == 'REVIEWED' else 'NULL'},
                        {sup['id'] if f_rev == 'REVIEWED' else 'NULL'},
                        {sql_str(sup['name']) if f_rev == 'REVIEWED' else 'NULL'},
                        {sql_str(ts_decide) if f_rev == 'REVIEWED' else 'NULL'},
                        {sql_str(sup['username'])}, {sup['id']}, {sql_str(sup['name'])},
                        {sql_str(ts_decide)}, {sql_str(ts_decide)},
                        {sql_str(ts_decide) if f_st == 'COMPLETED' else 'NULL'}
                    ) ON DUPLICATE KEY UPDATE
                        status = VALUES(status), flow_status = VALUES(flow_status), review_status = VALUES(review_status),
                        updated_at = VALUES(updated_at);"""
                )

                # 2b. OSS_FOLDER detection_work_unit row (used by FolderTaskBoard JOIN w ON w.work_unit_id=t.task_id)
                lines.append(
                    f"""INSERT INTO detection_work_unit (
                        work_unit_id, source_batch_id, applicant_user_id, assignee_user_id, assigned_user_name,
                        image_count, completed_count, strategy, status, model_version, version, remark,
                        batch_id, assigned_at, submitted_at, completed_at, created_at, updated_at,
                        decision_request_id, decision_actor_user_id, decision_reason
                    ) VALUES (
                        {sql_str(folder_task_id)}, {sql_str(src_task_id)}, {sql_str(insp['username'])},
                        {sql_str(str(insp['id']))}, {sql_str(insp['username'])},
                        {timg}, {pimg}, 'OSS_FOLDER', {sql_str(wu_st)}, 'v5-fourband-v1', 1,
                        {sql_str(f'[{st_label}] 由{sup["name"]}({sup["username"]})派发给{insp["name"]}({insp["username"]})')},
                        {sql_str(folder_task_id)}, {sql_str(ts_decide)},
                        {sql_str(ts_decide) if f_st == 'COMPLETED' else 'NULL'},
                        {sql_str(ts_decide) if f_rev == 'REVIEWED' else 'NULL'},
                        {sql_str(ts_decide)}, {sql_str(ts_decide)},
                        {sql_str(str(uuid.uuid5(uuid.NAMESPACE_DNS, 'oss_' + folder_task_id)))},
                        {sup['id']}, {sql_str(reason)}
                    ) ON DUPLICATE KEY UPDATE
                        status = VALUES(status), completed_count = VALUES(completed_count), updated_at = VALUES(updated_at);"""
                )

                # 2c. Employee application work_unit (WU-<32hex>) visible in 检测申请记录
                lines.append(
                    f"""INSERT INTO detection_work_unit (
                        work_unit_id, source_batch_id, applicant_user_id, assignee_user_id, assigned_user_name,
                        image_count, completed_count, strategy, status, model_version, version, remark,
                        batch_id, assigned_at, submitted_at, completed_at, created_at, updated_at,
                        decision_request_id, decision_actor_user_id, decision_reason
                    ) VALUES (
                        {sql_str(wuid)}, {sql_str(src_task_id)}, {sql_str(insp['username'])},
                        {sql_str(insp['username'])}, {sql_str(insp['name'])},
                        {timg}, {pimg}, 'UNDETECTED_ONLY', {sql_str(wu_st)}, 'v5-fourband-v1', 1,
                        {sql_str(f'[{st_label}] {reg}港门把手检测申请（工单 {wo_no}）')},
                        {sql_str(folder_task_id)}, {sql_str(ts_decide)},
                        {sql_str(ts_decide) if f_st == 'COMPLETED' else 'NULL'},
                        {sql_str(ts_decide) if f_rev == 'REVIEWED' else 'NULL'},
                        {sql_str(ts_create)}, {sql_str(ts_decide)},
                        {sql_str(dec_req_id)}, {sup['id']}, {sql_str(reason)}
                    ) ON DUPLICATE KEY UPDATE
                        status = VALUES(status), batch_id = VALUES(batch_id), source_batch_id = VALUES(source_batch_id),
                        decision_actor_user_id = VALUES(decision_actor_user_id), decision_reason = VALUES(decision_reason),
                        updated_at = VALUES(updated_at);"""
                )

                # 2d. Matching audit_event (DETECTION_APPLICATION_APPROVED + stage audit)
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
                lines.append(
                    f"""DELETE FROM audit_event WHERE event_id = {sql_str(ev_id)};
                    INSERT INTO audit_event (
                        event_id, kind, owner_user_id, actor_user_id, resource_type, resource_id,
                        request_id, action, occurred_at, payload_version, payload_json
                    ) VALUES (
                        {sql_str(ev_id)}, 'OPERATIONS', {sup['id']}, {sup['id']}, 'OPERATIONS', {sql_str(wuid)},
                        {sql_str(dec_req_id)}, 'DETECTION_APPLICATION_APPROVED', {sql_str(ts_utc_decide)},
                        1, {sql_str(payload_str)}
                    );"""
                )

                # 2e. Stage 5 (完成校验核对) also links an APPROVED quality_report
                if make_report:
                    rep_id = f"RPT-{folder_task_id.upper()}"
                    rep_title = f"{reg}港 {sup['name']}审批闭环质检报告 {wo_no}"
                    rep_narr = f"由{sup['name']}（{sup['username']}）审批派单并完成人工校验核对归档，依据正式任务 {folder_task_id}（原图批次 {src_task_id}），共检 {timg} 张、检出缺陷 2 处，复核结论：确认无误并放行归档。"
                    src_json = json.dumps({"taskId": folder_task_id, "sourceBatchId": src_task_id, "workOrderNo": wo_no, "stage": st_label}, ensure_ascii=False)
                    src_sha = hashlib.sha256(src_json.encode("utf-8")).hexdigest()
                    snap_sha = hashlib.sha256((rep_title + rep_narr + src_sha).encode("utf-8")).hexdigest()
                    lines.append(
                        f"""INSERT INTO quality_report (
                            report_id, owner_user_id, owner_username, task_id, title, narrative,
                            status, version, source_json, source_sha256, snapshot_sha256,
                            submitted_at, decided_at, decider_user_id, decider_username, decision_reason,
                            created_at, updated_at
                        ) VALUES (
                            {sql_str(rep_id)}, {insp['id']}, {sql_str(insp['username'])}, {sql_str(folder_task_id)},
                            {sql_str(rep_title)}, {sql_str(rep_narr)}, 'APPROVED', 3,
                            {sql_str(src_json)}, {sql_str(src_sha)}, {sql_str(snap_sha)},
                            {sql_str(ts_create)}, {sql_str(ts_decide)}, {sup['id']}, {sql_str(sup['username'])},
                            {sql_str('完成校验核对，同意发布归档')}, {sql_str(ts_create)}, {sql_str(ts_decide)}
                        ) ON DUPLICATE KEY UPDATE updated_at = VALUES(updated_at);"""
                    )
            else:
                # Rejected application record
                lines.append(
                    f"""INSERT INTO detection_work_unit (
                        work_unit_id, source_batch_id, applicant_user_id, assignee_user_id, assigned_user_name,
                        image_count, completed_count, strategy, status, model_version, version, remark,
                        batch_id, created_at, updated_at,
                        decision_request_id, decision_actor_user_id, decision_reason
                    ) VALUES (
                        {sql_str(wuid)}, NULL, {sql_str(insp['username'])}, NULL, NULL,
                        18, 0, 'UNDETECTED_ONLY', 'REJECTED', 'v5-fourband-v1', 1,
                        {sql_str(f'{insp["region"]}港补充检测申请（信息不完整待修正）')},
                        NULL, {sql_str(ts_create)}, {sql_str(ts_decide)},
                        {sql_str(dec_req_id)}, {sup['id']}, {sql_str(reason)}
                    ) ON DUPLICATE KEY UPDATE
                        decision_actor_user_id = VALUES(decision_actor_user_id),
                        decision_reason = VALUES(decision_reason),
                        updated_at = VALUES(updated_at);"""
                )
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
                lines.append(
                    f"""DELETE FROM audit_event WHERE event_id = {sql_str(ev_id)};
                    INSERT INTO audit_event (
                        event_id, kind, owner_user_id, actor_user_id, resource_type, resource_id,
                        request_id, action, occurred_at, payload_version, payload_json
                    ) VALUES (
                        {sql_str(ev_id)}, 'OPERATIONS', {sup['id']}, {sup['id']}, 'OPERATIONS', {sql_str(wuid)},
                        {sql_str(dec_req_id)}, 'DETECTION_APPLICATION_REJECTED', {sql_str(ts_utc_decide)},
                        1, {sql_str(payload_str)}
                    );"""
                )

    # 3. Balance historical quality_report decisions & detection_task reviews between SUP-0001 and SUP-0002
    lines.append("")
    lines.append("-- 3. 均衡分配历史质检报告审批与任务校验闭环归属到 SUP-0001 与 SUP-0002")
    lines.append(
        """UPDATE quality_report
           SET decider_user_id = 21, decider_username = 'SUP-0002'
           WHERE status IN ('APPROVED', 'REJECTED')
             AND decider_user_id = 19
             AND MOD(id, 2) = 0
             AND report_id NOT LIKE 'RPT-DET_FOLDER_S1%';"""
    )
    lines.append(
        """UPDATE detection_task
           SET reviewer = 'SUP-0002', reviewer_user_id = 21, reviewer_identity_name = '王副主管'
           WHERE status = 'COMPLETED' AND flow_status = 'CLOSED' AND review_status = 'REVIEWED'
             AND reviewer_user_id = 19
             AND MOD(id, 2) = 0
             AND task_id NOT LIKE 'det_folder_s1%';"""
    )

    # 4. Also seed decided LLM_QUOTA_APPLICATION records for BOTH SUP-0001 and SUP-0002
    lines.append("")
    lines.append("-- 4. 补齐两位主管的大模型额度审批历史记录 (APPROVED / REJECTED)")
    quota_decisions = [
        ("wf-quota-sup1-ok", "APPROVED", 29, 19, 300000, "dashscope:qwen-plus", "陈静季度检测报告分析额度追加，SUP-0001 审批通过。"),
        ("wf-quota-sup2-ok", "APPROVED", 30, 21, 450000, "deepseek:deepseek-chat", "吴磊深圳港批量复核智能体额度追加，SUP-0002 审批通过。"),
        ("wf-quota-sup2-rej", "REJECTED", 31, 21, 900000, "openai-official:gpt-6.2-sol", "单次申请额度偏高，SUP-0002 驳回请按月分批申请。"),
    ]
    for wfid, qst, own_uid, dec_uid, toks, model_res, reason in quota_decisions:
        req_id = str(uuid.uuid5(uuid.NAMESPACE_DNS, wfid))
        dec_req_id = str(uuid.uuid5(uuid.NAMESPACE_DNS, "dec-" + wfid))
        payload = json.dumps({"reason": reason}, ensure_ascii=False)
        req_sha = hashlib.sha256(payload.encode("utf-8")).hexdigest()
        res_json = json.dumps(
            {
                "decision": "APPROVE" if qst == "APPROVED" else "REJECT",
                "actorUserId": dec_uid,
                "requestId": dec_req_id,
                "requestSha256": hashlib.sha256((dec_req_id + qst).encode("utf-8")).hexdigest(),
                "reason": reason,
                "expectedVersion": 0,
                "totalBefore": 1000000 if qst == "APPROVED" else None,
                "totalAfter": (1000000 + toks) if qst == "APPROVED" else None,
            },
            ensure_ascii=False,
        )
        res_sha = hashlib.sha256(res_json.encode("utf-8")).hexdigest()
        lines.append(
            f"""INSERT INTO workflow_instance (
                workflow_id, kind, idempotency_scope, request_id, request_sha256,
                owner_user_id, actor_user_id, resource_type, resource_id,
                requested_tokens, decider_user_id, status, revision, fence, attempts,
                payload_version, payload_json, result_version, result_json, result_sha256,
                created_at, updated_at, finished_at
            ) VALUES (
                {sql_str(wfid)}, 'LLM_QUOTA_APPLICATION', {sql_str(f'OWNER:{own_uid}')},
                {sql_str(req_id)}, {sql_str(req_sha)},
                {own_uid}, {own_uid}, 'LLM_MODEL', {sql_str(model_res)},
                {toks}, {dec_uid}, {sql_str(qst)}, 1, 1, 1,
                1, {sql_str(payload)}, 1, {sql_str(res_json)}, {sql_str(res_sha)},
                UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)
            ) ON DUPLICATE KEY UPDATE status = VALUES(status), decider_user_id = VALUES(decider_user_id);"""
        )

    lines.append("COMMIT;")
    run_sql("\n".join(lines))

    # Verify DB summary
    summary = run_sql(
        """
        SELECT u.username, e.name, COUNT(w.id) AS approval_cnt,
               GROUP_CONCAT(DISTINCT w.status ORDER BY w.status) AS wu_statuses
        FROM users u
        LEFT JOIN employee e ON e.id = u.employee_id
        LEFT JOIN detection_work_unit w ON w.decision_actor_user_id = u.id AND w.strategy <> 'OSS_FOLDER'
        WHERE u.username IN ('SUP-0001', 'SUP-0002')
        GROUP BY u.username, e.name;

        SELECT decider_username, status, COUNT(*) AS report_cnt
        FROM quality_report
        WHERE decider_username IN ('SUP-0001', 'SUP-0002')
        GROUP BY decider_username, status
        ORDER BY decider_username, status;

        SELECT u.username AS decider, wi.status, COUNT(*) AS quota_cnt
        FROM workflow_instance wi
        JOIN users u ON u.id = wi.decider_user_id
        WHERE wi.kind = 'LLM_QUOTA_APPLICATION'
        GROUP BY u.username, wi.status
        ORDER BY u.username, wi.status;
        """,
        fetch=True,
    )
    print("--- Dual Supervisor Approval Summary ---")
    print(summary.strip())


if __name__ == "__main__":
    main()
