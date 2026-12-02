#!/usr/bin/env python3
"""Transactional seeder for 4 additional detection inspectors (EMP-202602/05/12/18).

Creates bound login accounts (password copied from DET-0001 -> 123456) and linked:
  +16 detection_task (4 per inspector across Shanghai/Shenzhen/Qingdao/Guangzhou)
  +8  detection_work_unit (WU-<32hex> WAITING applications visible on SUP-0001 Home)
  +12 quality_report (DRAFT / SUBMITTED / APPROVED, 3 per inspector)
  +4  workflow_instance (PENDING LLM_QUOTA_APPLICATION, 1 per inspector)
"""
import hashlib
import json
import subprocess
import sys
import uuid

CONTAINER = "doorhandle-lab-340e254220"
DB = "doorhandle_compact_candidate_340e254220"


def sql_str(v):
    if v is None:
        return "NULL"
    s = str(v).replace("\\", "\\\\").replace("'", "''")
    return f"'{s}'"


def build_sql():
    inspectors = [
        # (emp_no, name, phone, region, pcode, station, device_code, collector, repairman, model_id, model_ver)
        ("EMP-202602", "陈静", "13916022026", "上海", "SH", "QA-SH-02", "DEV-SH-YS-01", "林涛", "周强", 106, "v5-fourband-v1"),
        ("EMP-202605", "吴磊", "13823112026", "深圳", "SZ", "QA-SZ-02", "DEV-SZ-YT-01", "吴磊", "宋杰", 107, "v5-wacga-s3"),
        ("EMP-202612", "许诺", "13953210012", "青岛", "QD", "QA-QD-02", "DEV-QD-QW-01", "高明", "韩冰", 106, "v5-fourband-v1"),
        ("EMP-202618", "谢琳", "13711210018", "广州", "GZ", "QA-GZ-02", "DEV-GZ-NS-01", "梁超", "宋杰", 105, "pth-s42-e60-20261014"),
    ]

    lines = [
        "SET NAMES utf8mb4;",
        "SET FOREIGN_KEY_CHECKS = 1;",
        "START TRANSACTION;",
        "",
        "SET @pwd_hash = (SELECT password FROM users WHERE username = 'DET-0001' LIMIT 1);",
        "",
        "-- 1. 为 4 位检测员工创建工号登录账号并绑定员工档案 (users -> employee)",
    ]
    for idx, (eno, name, phone, *_) in enumerate(inspectors, start=1):
        lines.append(f"SET @emp_{idx} = (SELECT id FROM employee WHERE employee_number = {sql_str(eno)} LIMIT 1);")
        lines.append(
            "INSERT IGNORE INTO users (username, password, phone, role, enabled, account_version, employee_id, binding_version, binding_history_present, created_at) VALUES "
            f"({sql_str(eno)}, @pwd_hash, {sql_str(phone)}, 'INSPECTOR', 1, 0, @emp_{idx}, 1, 1, '2026-11-01 09:00:00');"
        )
        lines.append(f"SET @uid_{idx} = (SELECT id FROM users WHERE username = {sql_str(eno)} LIMIT 1);")

    lines.append("")
    lines.append("-- 2. 为 4 位检测员工各新增 4 条强关联检测任务 (+16 detection_task)")
    flow_cycle = [
        ("CONFIRMED",       "REVIEWED", "CONFIRMED_DEFECT", "MAJOR",    "DISPOSED", "REWORK",  "COMPLETED"),
        ("REWORK_REQUIRED", "REVIEWED", "CONFIRMED_DEFECT", "CRITICAL", "DISPOSED", "REWORK",  "IN_PROGRESS"),
        ("RELEASED",        "REVIEWED", "FALSE_POSITIVE",   "MINOR",    "DISPOSED", "RELEASE", None),
        ("PENDING_REVIEW",  "PENDING",  None,               None,       None,       None,      None),
    ]

    task_records = []
    for i, (eno, name, phone, reg, pcode, station, dcode, coll, repairman, mid, mver) in enumerate(inspectors, start=1):
        for j in range(4):
            flow_st, rev_st, rev_conc, sev, disp_st, disp_act, rework_res = flow_cycle[j]
            day = 18 + j * 2
            cdate = f"2026-11-{day:02d}"
            created_at = f"{cdate} {9 + i:02d}:{10 + j * 10:02d}:00"
            tid = f"det_mi_{pcode.lower()}_{i}_{j+1}"
            wo_no = f"WO-202611-{pcode}-M{i}"
            batch_no = f"BATCH-{pcode}-202611-M{i}{j+1}"
            folder = f"{reg}港{name}专检第{j+1}批次"
            total = 90 + i * 15 + j * 10
            bent = 1 + (j % 3)
            deformed = 1 if j in (0, 1) else 0
            rusty = 2 + (i % 3) if j != 2 else 1
            missing = 1 if j == 1 else 0
            compromised = 1 if j == 1 else 0
            defects = bent + deformed + rusty + missing + compromised
            normal = total - defects
            primary = "Rusty" if rusty >= bent else "Bent"
            max_sev = "CRITICAL" if missing > 0 else ("MAJOR" if defects >= 4 else "MINOR")
            stats_json = json.dumps({
                "Normal": normal, "Bent": bent, "Deformed": deformed,
                "Rusty": rusty, "Missing": missing, "Compromised": compromised,
                "normal": normal, "defect": defects
            }, ensure_ascii=False)
            evidence_json = json.dumps([{
                "imageName": f"{tid}_001.jpg",
                "defectType": primary,
                "confidence": 0.935,
                "area": 10850.0,
                "positionRegion": "handle-latch",
                "severityLevel": max_sev,
            }], ensure_ascii=False)
            wf_uuid = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"doorhandle.mi.{tid}"))
            disp_id = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"dispatch.mi.{tid}"))
            reviewed_at = f"{cdate} 16:15:00" if rev_st == "REVIEWED" else None
            disposed_at = f"{cdate} 17:00:00" if disp_st == "DISPOSED" else None
            rework_at = f"{cdate} 18:20:00" if rework_res == "COMPLETED" else None
            rework_op = repairman if rework_res else None
            rework_rmk = f"维修部{repairman}完成返工复检" if rework_res == "COMPLETED" else (f"{repairman}正在现场返工" if rework_res == "IN_PROGRESS" else None)
            rev_rmk = f"{name}({eno})完成人工复核，主缺陷：{primary}" if rev_st == "REVIEWED" else None
            disp_rmk = f"主管 SUP-0001 处置：{disp_act}" if disp_st == "DISPOSED" else None

            task_records.append((i, eno, name, tid, batch_no, wo_no, mid, mver, reg, coll, dcode, folder, total, defects, cdate, created_at, primary))

            lines.append(
                "INSERT IGNORE INTO detection_task ("
                "task_id, workflow_uuid, task_type, batch_no, work_order_no, flow_status, quality_station, "
                "assignee, assignment_remark, assigned_at, due_at, status, stage, dispatch_id, "
                "model_id, model_version, threshold, capture_date, region, collector, device_name, image_folder_name, "
                "total_images, processed_images, successful_images, failed_images, "
                "statistics_json, defect_evidence_json, defect_count, primary_defect_type, max_defect_severity, "
                "review_status, review_conclusion, severity_level, confirmed_defect_count, false_positive_count, "
                "review_remark, reviewer, reviewed_at, disposition_status, disposition_action, disposition_remark, "
                "disposition_operator, disposed_at, recheck_required, rework_result, rework_operator, rework_remark, rework_completed_at, "
                "created_by, created_at, started_at, finished_at, created_user_id, created_identity_name, "
                "assignee_user_id, assignee_identity_name, reviewer_user_id, reviewer_identity_name, "
                "disposition_user_id, disposition_identity_name, assigned_by_user_id, assigned_by_identity_name, version"
                ") VALUES ("
                f"{sql_str(tid)}, {sql_str(wf_uuid)}, 'BATCH', {sql_str(batch_no)}, {sql_str(wo_no)}, {sql_str(flow_st)}, {sql_str(station)}, "
                f"{sql_str(eno)}, {sql_str(f'分派给{name}专检')}, {sql_str(created_at)}, {sql_str(cdate + ' 20:00:00')}, 'COMPLETED', 'COMPLETED', {sql_str(disp_id)}, "
                f"{mid}, {sql_str(mver)}, 0.5000, {sql_str(cdate)}, {sql_str(reg)}, {sql_str(coll)}, {sql_str(dcode)}, {sql_str(folder)}, "
                f"{total}, {total}, {total}, 0, "
                f"{sql_str(stats_json)}, {sql_str(evidence_json)}, {defects}, {sql_str(primary)}, {sql_str(max_sev)}, "
                f"{sql_str(rev_st)}, {sql_str(rev_conc)}, {sql_str(sev)}, {defects if rev_st == 'REVIEWED' and rev_conc == 'CONFIRMED_DEFECT' else 0}, "
                f"{defects if rev_conc == 'FALSE_POSITIVE' else 0}, "
                f"{sql_str(rev_rmk)}, {sql_str(eno if rev_st == 'REVIEWED' else None)}, {sql_str(reviewed_at)}, "
                f"{sql_str(disp_st)}, {sql_str(disp_act)}, {sql_str(disp_rmk)}, "
                f"{sql_str('SUP-0001' if disp_st == 'DISPOSED' else None)}, {sql_str(disposed_at)}, {1 if rework_res else 0}, "
                f"{sql_str(rework_res)}, {sql_str(rework_op)}, {sql_str(rework_rmk)}, {sql_str(rework_at)}, "
                f"{sql_str(eno)}, {sql_str(created_at)}, {sql_str(created_at)}, {sql_str(cdate + ' 13:00:00')}, @uid_{i}, {sql_str(name)}, "
                f"@uid_{i}, {sql_str(name)}, {f'@uid_{i}' if rev_st == 'REVIEWED' else 'NULL'}, {sql_str(name if rev_st == 'REVIEWED' else None)}, "
                f"{19 if disp_st == 'DISPOSED' else 'NULL'}, {sql_str('主管' if disp_st == 'DISPOSED' else None)}, 19, '主管', 0"
                ");"
            )

    lines.append("")
    lines.append("-- 3. 为 4 位检测员工各新增 2 条待主管审批的检测申请 (+8 WU-<32hex>)")
    for i, (eno, name, phone, reg, pcode, station, dcode, coll, repairman, mid, mver) in enumerate(inspectors, start=1):
        for k, (cnt, label) in enumerate([(35, "早班港口抽检批次"), (50, "高湿箱体重点复检批次")], start=1):
            wuid = "WU-" + hashlib.md5(f"mi.app.{eno}.{k}".encode()).hexdigest()
            rmk = f"{name}（{reg}港）申请检测 {label}，共 {cnt} 张原图待派单"
            ts = f"2026-11-26 {8 + i:02d}:{15 * k:02d}:00"
            lines.append(
                "INSERT IGNORE INTO detection_work_unit "
                "(work_unit_id, source_batch_id, applicant_user_id, assignee_user_id, image_count, completed_count, strategy, status, model_version, version, remark, created_at) VALUES "
                f"({sql_str(wuid)}, NULL, {sql_str(eno)}, NULL, {cnt}, 0, 'UNDETECTED_ONLY', 'WAITING', NULL, 0, {sql_str(rmk)}, {sql_str(ts)});"
            )

    lines.append("")
    lines.append("-- 4. 为 4 位检测员工各新增 3 份检测报告 (+12 quality_report: DRAFT / SUBMITTED / APPROVED)")
    rep_modes = ["APPROVED", "SUBMITTED", "DRAFT"]
    for i in range(1, 5):
        my_tasks = [t for t in task_records if t[0] == i]
        for j, rst in enumerate(rep_modes):
            _, eno, name, tid, bno, wno, mid, mver, reg, coll, dcode, folder, total, defects, cdate, cat, prim = my_tasks[j]
            rid = f"qr-mi-{i}-{j+1}"
            title = f"{reg}港 {name}检测报告 {wno}-{j+1}"
            narr = f"{name}（{eno}）负责 {folder} 复核，共 {total} 张，检出 {defects} 处异常（主缺陷 {prim}），已按工单 {wno} 登记。"
            ver = 1 if rst == "DRAFT" else (2 if rst == "SUBMITTED" else 3)
            sub_at = None if rst == "DRAFT" else f"{cdate} 17:00:00"
            dec_at = f"{cdate} 18:10:00" if rst == "APPROVED" else None
            dec_uid = 19 if rst == "APPROVED" else None
            dec_user = "SUP-0001" if rst == "APPROVED" else None
            reason = "证据与复核一致，主管审批通过。" if rst == "APPROVED" else None
            src_obj = {
                "taskId": tid, "batchNo": bno, "workOrderNo": wno,
                "modelId": mid, "modelVersion": mver, "detectionStatus": "COMPLETED",
                "region": reg, "collector": coll, "deviceName": dcode,
                "totalImages": total, "processedImages": total, "successfulImages": total,
                "failedImages": 0, "defectCount": defects,
            }
            src_json = json.dumps(src_obj, ensure_ascii=False, separators=(",", ":"))
            src_sha = hashlib.sha256(src_json.encode("utf-8")).hexdigest()
            snap_sha = hashlib.sha256((rid + ":" + str(ver) + ":" + src_sha).encode("utf-8")).hexdigest() if rst != "DRAFT" else None
            upd_at = dec_at or sub_at or cat
            lines.append(
                "INSERT IGNORE INTO quality_report ("
                "report_id, owner_user_id, owner_username, task_id, title, narrative, status, version, "
                "source_json, source_sha256, snapshot_sha256, submitted_at, decided_at, decider_user_id, decider_username, decision_reason, created_at, updated_at"
                ") VALUES ("
                f"{sql_str(rid)}, @uid_{i}, {sql_str(eno)}, {sql_str(tid)}, {sql_str(title)}, {sql_str(narr)}, {sql_str(rst)}, {ver}, "
                f"{sql_str(src_json)}, {sql_str(src_sha)}, {sql_str(snap_sha)}, {sql_str(sub_at)}, {sql_str(dec_at)}, "
                f"{dec_uid if dec_uid else 'NULL'}, {sql_str(dec_user)}, {sql_str(reason)}, {sql_str(cat)}, {sql_str(upd_at)}"
                ");"
            )

    lines.append("")
    lines.append("-- 5. 为 4 位检测员工各新增 1 条待审批 LLM 额度申请 (+4 workflow_instance)")
    quota_models = [
        ("openai-official:gpt-6.2-sol", 400000, "洋山批次缺陷归因与检测报告智能草拟"),
        ("dashscope:qwen-plus",         600000, "盐田港区日常复检问答与工单排查"),
        ("deepseek:deepseek-chat",      500000, "青岛前湾多批次对比分析与复核汇总"),
        ("openai-official:gpt-6.2-sol", 350000, "广州南沙冷链箱门把手专项异常分析"),
    ]
    for i, ((eno, name, *_), (qmid, qtok, qreason)) in enumerate(zip(inspectors, quota_models), start=1):
        wfid = f"wf-quota-mi-{i:03d}"
        req_id = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"quota.mi.{wfid}"))
        payload = json.dumps({"reason": f"{name}（{eno}）：{qreason}"}, ensure_ascii=False, separators=(",", ":"))
        sha = hashlib.sha256((req_id + "|" + qmid + "|" + str(qtok) + "|" + payload).encode("utf-8")).hexdigest()
        ts = f"2026-11-26 {10 + i:02d}:12:00"
        lines.append(
            "INSERT IGNORE INTO workflow_instance ("
            "workflow_id, kind, idempotency_scope, request_id, request_sha256, owner_user_id, actor_user_id, "
            "resource_type, resource_id, requested_tokens, status, revision, fence, attempts, "
            "payload_version, payload_json, created_at, updated_at"
            ") VALUES ("
            f"{sql_str(wfid)}, 'LLM_QUOTA_APPLICATION', CONCAT('OWNER:', @uid_{i}), {sql_str(req_id)}, {sql_str(sha)}, @uid_{i}, @uid_{i}, "
            f"'LLM_MODEL', {sql_str(qmid)}, {qtok}, 'PENDING', 0, 0, 0, "
            f"1, {sql_str(payload)}, {sql_str(ts)}, {sql_str(ts)});"
        )

    lines.extend([
        "",
        "COMMIT;",
        "SELECT 'MULTI_INSPECTOR_SEED_OK' AS status;",
    ])
    return "\n".join(lines) + "\n"


def main():
    sql = build_sql()
    proc = subprocess.run(
        [
            "docker", "exec", "-i", CONTAINER, "sh", "-c",
            f'mysql --default-character-set=utf8mb4 -uroot -p"$MYSQL_ROOT_PASSWORD" {DB}'
        ],
        input=sql,
        text=True,
        capture_output=True,
    )
    if proc.returncode != 0:
        print("STDERR:", proc.stderr, file=sys.stderr)
        print("STDOUT:", proc.stdout, file=sys.stderr)
        sys.exit(proc.returncode)
    print(proc.stdout)


if __name__ == "__main__":
    main()
