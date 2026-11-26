#!/usr/bin/env python3
"""Batch 2 transactional linked business data seeder (full-year 2026-01..2026-11, 8 ports).

Adds:
  +4 organization_department
  +12 employee
  +12 device_management
  +24 device_usage
  +16 device_alert
  +60 detection_task (15 multi-task work orders across 11 months & 8 ports)
  +12 detection_work_unit
  +24 quality_report (6 DRAFT, 6 SUBMITTED, 9 APPROVED, 3 REJECTED)
All strictly foreign-key and business-key linked.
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
    lines = [
        "SET NAMES utf8mb4;",
        "SET FOREIGN_KEY_CHECKS = 1;",
        "START TRANSACTION;",
        "",
        "-- 1. 新增 4 个港口班组",
        "INSERT IGNORE INTO organization_department (name, version, created_at) VALUES",
        "  ('青岛前湾质检班', 0, '2026-01-05 08:30:00'),",
        "  ('天津东疆质检班', 0, '2026-01-05 08:35:00'),",
        "  ('广州南沙质检班', 0, '2026-01-05 08:40:00'),",
        "  ('厦门海沧质检班', 0, '2026-01-05 08:45:00');",
        "",
        "SET @d_qd = (SELECT id FROM organization_department WHERE name = '青岛前湾质检班' LIMIT 1);",
        "SET @d_tj = (SELECT id FROM organization_department WHERE name = '天津东疆质检班' LIMIT 1);",
        "SET @d_gz = (SELECT id FROM organization_department WHERE name = '广州南沙质检班' LIMIT 1);",
        "SET @d_xm = (SELECT id FROM organization_department WHERE name = '厦门海沧质检班' LIMIT 1);",
        "",
        "-- 2. 新增 12 名关联员工",
    ]

    employees = [
        ("高明", "EMP-202611", "13953210011", "青岛前湾质检班", "@d_qd", "COLLECTION",  "男", "370211199203110011", "2024-06-01", "ACTIVE"),
        ("许诺", "EMP-202612", "13953210012", "青岛前湾质检班", "@d_qd", "DETECTION",   "女", "370211199506210012", "2024-08-15", "ACTIVE"),
        ("韩冰", "EMP-202613", "13953210013", "青岛前湾质检班", "@d_qd", "MAINTENANCE", "男", "370211199010050013", "2023-11-10", "ACTIVE"),
        ("冯涛", "EMP-202614", "13820110014", "天津东疆质检班", "@d_tj", "COLLECTION",  "男", "120116199302140014", "2024-05-20", "ACTIVE"),
        ("曹雪", "EMP-202615", "13820110015", "天津东疆质检班", "@d_tj", "DETECTION",   "女", "120116199607180015", "2025-01-12", "ACTIVE"),
        ("董伟", "EMP-202616", "13820110016", "天津东疆质检班", "@d_tj", "MAINTENANCE", "男", "120116199109030016", "2024-02-28", "VACATION"),
        ("梁超", "EMP-202617", "13711210017", "广州南沙质检班", "@d_gz", "COLLECTION",  "男", "440115199404220017", "2024-09-01", "ACTIVE"),
        ("谢琳", "EMP-202618", "13711210018", "广州南沙质检班", "@d_gz", "DETECTION",   "女", "440115199711300018", "2025-03-05", "ACTIVE"),
        ("宋杰", "EMP-202619", "13711210019", "广州南沙质检班", "@d_gz", "MAINTENANCE", "男", "440115198912190019", "2023-07-15", "ACTIVE"),
        ("唐悦", "EMP-202620", "13606010020", "厦门海沧质检班", "@d_xm", "COLLECTION",  "女", "350205199505080020", "2025-02-18", "ACTIVE"),
        ("邓浩", "EMP-202621", "13606010021", "厦门海沧质检班", "@d_xm", "DETECTION",   "男", "350205199308160021", "2024-10-09", "ACTIVE"),
        ("潘峰", "EMP-202622", "13606010022", "厦门海沧质检班", "@d_xm", "MAINTENANCE", "男", "350205199101250022", "2024-03-14", "ACTIVE"),
    ]
    for name, num, phone, dept, dvar, etype, gender, idc, hdate, st in employees:
        lines.append(
            "INSERT IGNORE INTO employee (name, employee_number, contact, department, department_id, employee_type, gender, id_card, hire_date, status, version, created_at) VALUES "
            f"({sql_str(name)}, {sql_str(num)}, {sql_str(phone)}, {sql_str(dept)}, {dvar}, {sql_str(etype)}, {sql_str(gender)}, {sql_str(idc)}, {sql_str(hdate)}, {sql_str(st)}, 0, '2026-01-10 09:00:00');"
        )
    for i, e in enumerate(employees, start=11):
        lines.append(f"SET @e{i} = (SELECT id FROM employee WHERE employee_number = {sql_str(e[1])} LIMIT 1);")

    lines.append("")
    lines.append("-- 3. 新增 12 台产线设备")
    devices = [
        ("DEV-QD-QW-01", "IMAGE_CAPTURE", "海康 MV-CS050-10GC",   "SN-QD-2026-0001", "使用中", "ONLINE",  "ST-QD-A01", "EDGE-QD-01", "@e11", "高明", "EMP-202611", "13953210011"),
        ("DEV-QD-QW-02", "DETECTION",     "大华工业视觉一体机 D500", "SN-QD-2026-0002", "使用中", "ONLINE",  "ST-QD-A02", "EDGE-QD-02", "@e12", "许诺", "EMP-202612", "13953210012"),
        ("DEV-QD-QW-03", "IMAGE_CAPTURE", "海康 MV-CS050-10GC",   "SN-QD-2026-0003", "维修中", "OFFLINE", "ST-QD-A03", "EDGE-QD-03", "@e13", "韩冰", "EMP-202613", "13953210013"),
        ("DEV-TJ-DJ-01", "IMAGE_CAPTURE", "巴斯勒 acA2440-35gc",  "SN-TJ-2026-0001", "使用中", "ONLINE",  "ST-TJ-B01", "EDGE-TJ-01", "@e14", "冯涛", "EMP-202614", "13820110014"),
        ("DEV-TJ-DJ-02", "DETECTION",     "大华工业视觉一体机 D500", "SN-TJ-2026-0002", "使用中", "ONLINE",  "ST-TJ-B02", "EDGE-TJ-02", "@e15", "曹雪", "EMP-202615", "13820110015"),
        ("DEV-TJ-DJ-03", "DETECTION",     "巴斯勒 acA2440-35gc",  "SN-TJ-2026-0003", "未使用", "OFFLINE", "ST-TJ-B03", "EDGE-TJ-03", "NULL", None,   None,         None),
        ("DEV-GZ-NS-01", "IMAGE_CAPTURE", "海康 MV-CS050-10GC",   "SN-GZ-2026-0001", "使用中", "ONLINE",  "ST-GZ-C01", "EDGE-GZ-01", "@e17", "梁超", "EMP-202617", "13711210017"),
        ("DEV-GZ-NS-02", "DETECTION",     "大华工业视觉一体机 D500", "SN-GZ-2026-0002", "使用中", "ONLINE",  "ST-GZ-C02", "EDGE-GZ-02", "@e18", "谢琳", "EMP-202618", "13711210018"),
        ("DEV-GZ-NS-03", "IMAGE_CAPTURE", "巴斯勒 acA2440-35gc",  "SN-GZ-2026-0003", "维修中", "OFFLINE", "ST-GZ-C03", "EDGE-GZ-03", "@e19", "宋杰", "EMP-202619", "13711210019"),
        ("DEV-XM-HC-01", "IMAGE_CAPTURE", "海康 MV-CS050-10GC",   "SN-XM-2026-0001", "使用中", "ONLINE",  "ST-XM-D01", "EDGE-XM-01", "@e20", "唐悦", "EMP-202620", "13606010020"),
        ("DEV-XM-HC-02", "DETECTION",     "大华工业视觉一体机 D500", "SN-XM-2026-0002", "使用中", "ONLINE",  "ST-XM-D02", "EDGE-XM-02", "@e21", "邓浩", "EMP-202621", "13606010021"),
        ("DEV-XM-HC-03", "DETECTION",     "海康 MV-CS050-10GC",   "SN-XM-2026-0003", "未使用", "OFFLINE", "ST-XM-D03", "EDGE-XM-03", "NULL", None,   None,         None),
    ]
    for idx, (dc, dt, mn, sn, st, onl, sc, en, evar, ename, enum, eph) in enumerate(devices, start=1):
        plc = "RUN" if onl == "ONLINE" else ("FAULT" if st == "维修中" else "STOP")
        cam = "READY" if onl == "ONLINE" else ("ERROR" if st == "维修中" else "OFF")
        cap = "CAPTURING" if (onl == "ONLINE" and dt == "IMAGE_CAPTURE") else ("IDLE" if onl == "ONLINE" else "STOPPED")
        hb = "2026-11-26 12:15:00" if onl == "ONLINE" else "2026-11-24 17:30:00"
        lines.append(
            "INSERT IGNORE INTO device_management (device_code, device_type, model_name, serial_number, status, online_status, last_heartbeat_at, station_code, edge_node_id, plc_status, camera_status, capture_status, last_capture_at, last_maintenance_date, employee_id, version, created_at) VALUES "
            f"({sql_str(dc)}, {sql_str(dt)}, {sql_str(mn)}, {sql_str(sn)}, {sql_str(st)}, {sql_str(onl)}, {sql_str(hb)}, {sql_str(sc)}, {sql_str(en)}, {sql_str(plc)}, {sql_str(cam)}, {sql_str(cap)}, {sql_str(hb)}, '2026-11-15 10:00:00', {evar}, 0, '2026-01-12 09:00:00');"
        )
        lines.append(f"SET @dev{idx} = (SELECT id FROM device_management WHERE device_code = {sql_str(dc)} LIMIT 1);")

    lines.append("")
    lines.append("-- 4. 新增 20 条设备使用与归还历史")
    for idx, (dc, dt, mn, sn, st, onl, sc, en, evar, ename, enum, eph) in enumerate(devices, start=1):
        if ename is None:
            continue
        # Historical returned record + active record
        lines.append(
            "INSERT INTO device_usage (device_id, device_code, device_type, model_name, serial_number, employee_id, employee_name, employee_number, contact, start_time, end_time, status, remarks, version, created_at) "
            f"SELECT @dev{idx}, {sql_str(dc)}, {sql_str(dt)}, {sql_str(mn)}, {sql_str(sn)}, {evar}, {sql_str(ename)}, {sql_str(enum)}, {sql_str(eph)}, '2026-06-01 08:00:00', '2026-09-30 18:00:00', '已归还', '季度轮换归档与常规保养', 0, '2026-06-01 08:00:00' "
            f"FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM device_usage u WHERE u.device_code = {sql_str(dc)} AND u.start_time = '2026-06-01 08:00:00');"
        )
        lines.append(
            "INSERT INTO device_usage (device_id, device_code, device_type, model_name, serial_number, employee_id, employee_name, employee_number, contact, start_time, end_time, status, remarks, version, created_at) "
            f"SELECT @dev{idx}, {sql_str(dc)}, {sql_str(dt)}, {sql_str(mn)}, {sql_str(sn)}, {evar}, {sql_str(ename)}, {sql_str(enum)}, {sql_str(eph)}, '2026-10-01 08:00:00', NULL, '使用中', '四季度港口门把手连续质检值守', 0, '2026-10-01 08:00:00' "
            f"FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM device_usage u WHERE u.device_code = {sql_str(dc)} AND u.start_time = '2026-10-01 08:00:00');"
        )

    lines.append("")
    lines.append("-- 5. 新增 16 条设备采集告警")
    alert_templates = [
        ("CAMERA_OFFLINE",    "CRITICAL", "工业相机通信中断，PLC 触发暂停",      "OPEN",         None,       None, None, None),
        ("EXPOSURE_DRIFT",    "MAJOR",    "港区正午强反光导致局部过曝",          "ACKNOWLEDGED", "SUP-0001", "已安排调整偏振镜角度", None, None),
        ("FRAME_DROP",        "MINOR",    "连续抓拍队列出现轻微丢帧",            "RESOLVED",     "SUP-0001", "核查交换机端口", "EMP-202613", "已更换网线并恢复正常"),
        ("LENS_CONTAMINATION","MINOR",    "海风盐雾附着镜头，清晰度下降",        "RESOLVED",     "DET-0001", "已通知现场清洁", "EMP-202619", "完成镜头防雾擦拭"),
        ("HEARTBEAT_JITTER",  "MAJOR",    "边缘工控机心跳延迟超过 20 秒",        "OPEN",         None,       None, None, None),
        ("PLC_SIGNAL_TIMEOUT","CRITICAL", "PLC 触发光电传感器响应超时",          "ACKNOWLEDGED", "SUP-0001", "维修班正在现场排查传感器", None, None),
        ("DISK_HIGH_WATER",   "MAJOR",    "边缘节点本地缓存目录使用率超过 85%",  "RESOLVED",     "SUP-0001", "触发旧缓存归档", "EMP-202622", "清理完毕，使用率降至 32%"),
        ("LIGHT_FLICKER",     "MINOR",    "补光灯电源波动引起频闪",              "OPEN",         None,       None, None, None),
    ]
    for i in range(16):
        dev_idx = (i % 12) + 1
        dc, dt, mn, sn, st, onl, sc, en, evar, ename, enum, eph = devices[dev_idx - 1]
        atype, alevel, amsg, ast, ack_op, ack_rmk, res_op, res_rmk = alert_templates[i % len(alert_templates)]
        day = 10 + (i % 16)
        c_at = f"2026-11-{day:02d} {8 + (i % 10):02d}:20:00"
        ack_at = f"2026-11-{day:02d} {9 + (i % 10):02d}:05:00" if ack_op else None
        res_at = f"2026-11-{day:02d} {11 + (i % 10):02d}:30:00" if res_op else None
        lines.append(
            "INSERT IGNORE INTO device_alert (alert_id, device_id, device_code, device_type, station_code, edge_node_id, alert_type, alert_level, alert_message, status, ack_operator, ack_remark, acknowledged_at, resolved_operator, resolved_remark, resolved_at, version, created_at) VALUES "
            f"({sql_str(f'ALT-SEED2612-{i+1:03d}')}, @dev{dev_idx}, {sql_str(dc)}, {sql_str(dt)}, {sql_str(sc)}, {sql_str(en)}, {sql_str(atype)}, {sql_str(alevel)}, {sql_str(f'{sc} {amsg}')}, {sql_str(ast)}, {sql_str(ack_op)}, {sql_str(ack_rmk)}, {sql_str(ack_at)}, {sql_str(res_op)}, {sql_str(res_rmk)}, {sql_str(res_at)}, 0, {sql_str(c_at)});"
        )

    lines.append("")
    lines.append("-- 6. 新增 60 条跨全年 11 个月、8 港口、15 个多任务工单检测任务")
    port_configs = [
        ("青岛", "QD", "QA-QD-01", "高明", "DEV-QD-QW-01", "韩冰", "青岛前湾码头"),
        ("天津", "TJ", "QA-TJ-01", "冯涛", "DEV-TJ-DJ-01", "董伟", "天津东疆码头"),
        ("广州", "GZ", "QA-GZ-01", "梁超", "DEV-GZ-NS-01", "宋杰", "广州南沙码头"),
        ("厦门", "XM", "QA-XM-01", "唐悦", "DEV-XM-HC-01", "潘峰", "厦门海沧码头"),
        ("上海", "SH", "QA-SH-01", "林涛", "DEV-SH-YS-01", "周强", "上海洋山深水港"),
        ("宁波", "NB", "QA-NB-01", "赵敏", "DEV-NB-BL-01", "周强", "宁波北仑港区"),
        ("深圳", "SZ", "QA-SZ-01", "吴磊", "DEV-SZ-YT-01", "宋杰", "深圳盐田港区"),
        ("大连", "DL", "QA-DL-01", "高明", "DEV-QD-QW-02", "韩冰", "大连大窑湾港区"),
    ]
    models = [
        (106, "v5-fourband-v1"),
        (107, "v5-wacga-s3"),
        (105, "pth-s42-e60-20261014"),
        (101, "prod-2026.06"),
    ]
    flow_cycle = [
        ("CONFIRMED",       "REVIEWED", "CONFIRMED_DEFECT", "MAJOR",    "DISPOSED", "REWORK",  "COMPLETED"),
        ("REWORK_REQUIRED", "REVIEWED", "CONFIRMED_DEFECT", "CRITICAL", "DISPOSED", "REWORK",  "IN_PROGRESS"),
        ("RELEASED",        "REVIEWED", "FALSE_POSITIVE",   "MINOR",    "DISPOSED", "RELEASE", None),
        ("PENDING_REVIEW",  "PENDING",  None,               None,       None,       None,      None),
    ]

    generated_tasks = []
    for i in range(60):
        wo_idx = i // 4  # 15 work orders, 4 tasks each
        sub_idx = (i % 4) + 1
        month = (wo_idx % 11) + 1  # Jan..Nov 2026
        day = min(26, 3 + (wo_idx * 2) % 20 + sub_idx)
        cdate = f"2026-{month:02d}-{day:02d}"
        region, pcode, station, collector, dcode, repairman, port_title = port_configs[wo_idx % len(port_configs)]
        mid, mver = models[i % len(models)]
        # Make older months mostly closed/reviewed, recent Nov tasks include PENDING_REVIEW
        f_idx = (i % 4) if month >= 10 else (i % 3)
        flow_st, rev_st, rev_conc, sev, disp_st, disp_act, rework_res = flow_cycle[f_idx]

        tid = f"det_seed2612_{pcode.lower()}_{i+1:03d}"
        wo_no = f"WO-2026{month:02d}-{pcode}-{wo_idx+1:02d}"
        batch_no = f"BATCH-{pcode}-2026{month:02d}-{(sub_idx+1)//2:03d}"
        folder = f"{port_title}{month}月第{sub_idx}批次门把手"

        total = 80 + ((i * 17) % 140)
        bent = 1 + (i % 5)
        deformed = (i % 4)
        rusty = 2 + ((i * 3) % 7) if region in ("深圳", "广州", "厦门") else 1 + (i % 4)
        missing = 1 if (i % 3 == 0) else 0
        compromised = 1 if (i % 4 == 1) else 0
        if flow_st == "RELEASED":
            bent, deformed, rusty, missing, compromised = 1, 0, 1, 0, 0
        defects = bent + deformed + rusty + missing + compromised
        normal = max(1, total - defects)

        counts = [("Bent", bent), ("Deformed", deformed), ("Rusty", rusty), ("Missing", missing), ("Compromised", compromised)]
        primary = max(counts, key=lambda x: x[1])[0] if defects > 0 else "Normal"
        max_sev = "CRITICAL" if (missing > 0 or compromised > 0) else ("MAJOR" if (bent + deformed + rusty) >= 3 else "MINOR")
        stats_json = json.dumps({
            "Normal": normal, "Bent": bent, "Deformed": deformed,
            "Rusty": rusty, "Missing": missing, "Compromised": compromised,
            "normal": normal, "defect": defects
        }, ensure_ascii=False)
        evidence_json = json.dumps([{
            "imageName": f"{tid}_001.jpg",
            "defectType": primary,
            "confidence": round(0.89 + (i % 9) * 0.01, 3),
            "area": round(9200.0 + (i % 7) * 1450.5, 1),
            "positionRegion": "handle-latch" if i % 2 == 0 else "lock-seat",
            "severityLevel": max_sev,
        }], ensure_ascii=False)

        wf_uuid = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"doorhandle.b2.{tid}"))
        disp_id = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"dispatch.b2.{tid}"))
        created_at = f"{cdate} {8 + (i % 8):02d}:{(i * 7) % 50:02d}:00"
        reviewed_at = f"{cdate} 16:20:00" if rev_st == "REVIEWED" else None
        disposed_at = f"{cdate} 17:10:00" if disp_st == "DISPOSED" else None
        rework_at = f"{cdate} 18:30:00" if rework_res == "COMPLETED" else None
        rework_op = repairman if rework_res else None
        rework_remark = f"维修部{repairman}已完成校正与防锈复检" if rework_res == "COMPLETED" else (f"{repairman}正在现场更换门把手组件" if rework_res == "IN_PROGRESS" else None)
        rev_remark = f"张三人工复核完毕，主缺陷：{primary}" if rev_st == "REVIEWED" else None
        disp_remark = f"主管 SUP-0001 确认处置：{disp_act}" if disp_st == "DISPOSED" else None

        generated_tasks.append((tid, batch_no, wo_no, mid, mver, region, collector, dcode, folder, total, defects, flow_st, cdate, created_at, primary))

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
            f"'DET-0001', '按年度港口工单联动分派', {sql_str(created_at)}, {sql_str(cdate + ' 20:00:00')}, 'COMPLETED', 'COMPLETED', {sql_str(disp_id)}, "
            f"{mid}, {sql_str(mver)}, 0.5000, {sql_str(cdate)}, {sql_str(region)}, {sql_str(collector)}, {sql_str(dcode)}, {sql_str(folder)}, "
            f"{total}, {total}, {total}, 0, "
            f"{sql_str(stats_json)}, {sql_str(evidence_json)}, {defects}, {sql_str(primary)}, {sql_str(max_sev)}, "
            f"{sql_str(rev_st)}, {sql_str(rev_conc)}, {sql_str(sev)}, {defects if rev_st == 'REVIEWED' and rev_conc == 'CONFIRMED_DEFECT' else 0}, "
            f"{defects if rev_conc == 'FALSE_POSITIVE' else 0}, "
            f"{sql_str(rev_remark)}, {sql_str('DET-0001' if rev_st == 'REVIEWED' else None)}, {sql_str(reviewed_at)}, "
            f"{sql_str(disp_st)}, {sql_str(disp_act)}, {sql_str(disp_remark)}, "
            f"{sql_str('SUP-0001' if disp_st == 'DISPOSED' else None)}, {sql_str(disposed_at)}, {1 if rework_res else 0}, "
            f"{sql_str(rework_res)}, {sql_str(rework_op)}, {sql_str(rework_remark)}, {sql_str(rework_at)}, "
            f"'DET-0001', {sql_str(created_at)}, {sql_str(created_at)}, {sql_str(cdate + ' 13:15:00')}, 28, '张三', "
            f"28, '张三', {28 if rev_st == 'REVIEWED' else 'NULL'}, {sql_str('张三' if rev_st == 'REVIEWED' else None)}, "
            f"{19 if disp_st == 'DISPOSED' else 'NULL'}, {sql_str('主管' if disp_st == 'DISPOSED' else None)}, 19, '主管', 0"
            ");"
        )

    lines.append("")
    lines.append("-- 7. 新增 12 条强关联检测工作单元")
    wu_statuses = ["WAITING", "WAITING", "ASSIGNED", "ASSIGNED", "PROCESSING", "PROCESSING", "SUBMITTED", "SUBMITTED", "COMPLETED", "COMPLETED", "COMPLETED", "COMPLETED"]
    for i, wst in enumerate(wu_statuses):
        t = generated_tasks[-(i + 1)]
        tid, bno, wno, mid, mver, reg, coll, dcode, folder, total, defects, fst, cdate, cat, prim = t
        wuid = f"WU-SEED2612-{i+1:03d}"
        ass_u = None if wst == "WAITING" else "DET-0001"
        ass_n = None if wst == "WAITING" else "张三"
        dec_u = None if wst == "WAITING" else 19
        comp_c = total if wst in ("SUBMITTED", "COMPLETED") else (total // 2 if wst == "PROCESSING" else 0)
        ass_at = f"{cdate} 09:20:00" if ass_u else None
        comp_at = f"{cdate} 15:00:00" if wst in ("SUBMITTED", "COMPLETED") else None
        rmk = f"{folder}（{reg}·{dcode}）"
        lines.append(
            "INSERT IGNORE INTO detection_work_unit ("
            "work_unit_id, source_batch_id, applicant_user_id, assignee_user_id, image_count, completed_count, "
            "strategy, status, model_version, version, remark, submitted_at, assigned_at, completed_at, "
            "batch_id, assigned_user_name, decision_actor_user_id, created_at"
            ") VALUES ("
            f"{sql_str(wuid)}, {sql_str(bno)}, 'DET-0001', {sql_str(ass_u)}, {total}, {comp_c}, "
            f"'UNDETECTED_ONLY', {sql_str(wst)}, {sql_str(mver)}, 0, {sql_str(rmk)}, {sql_str(cat)}, {sql_str(ass_at)}, {sql_str(comp_at)}, "
            f"{sql_str(bno)}, {sql_str(ass_n)}, {dec_u if dec_u else 'NULL'}, {sql_str(cat)}"
            ");"
        )

    lines.append("")
    lines.append("-- 8. 新增 24 份强关联质检报告 (6 DRAFT, 6 SUBMITTED, 9 APPROVED, 3 REJECTED)")
    rep_states = (["APPROVED"] * 9) + (["SUBMITTED"] * 6) + (["DRAFT"] * 6) + (["REJECTED"] * 3)
    for idx, rst in enumerate(rep_states):
        t = generated_tasks[idx * 2]
        tid, bno, wno, mid, mver, reg, coll, dcode, folder, total, defects, fst, cdate, cat, prim = t
        rid = f"qr-seed2612-{idx+1:03d}"
        title = f"{reg}港 {folder}质检报告 {wno}"
        narr = f"关联工单 {wno} / 批次 {bno}，由 {coll} 使用设备 {dcode} 采集 {total} 张，模型 {mver} 检出 {defects} 处异常（主缺陷 {prim}），张三已完成核对并形成本版结论。"
        ver = 1 if rst == "DRAFT" else (2 if rst == "SUBMITTED" else 3)
        sub_at = None if rst == "DRAFT" else f"{cdate} 17:00:00"
        dec_at = f"{cdate} 18:10:00" if rst in ("APPROVED", "REJECTED") else None
        dec_uid = 19 if rst in ("APPROVED", "REJECTED") else None
        dec_user = "SUP-0001" if rst in ("APPROVED", "REJECTED") else None
        reason = ("核对检测依据与人工复核一致，审批通过。" if rst == "APPROVED" else ("请补充缺陷返工照片与复检时间后重提。" if rst == "REJECTED" else None))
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
            f"{sql_str(rid)}, 28, 'DET-0001', {sql_str(tid)}, {sql_str(title)}, {sql_str(narr)}, {sql_str(rst)}, {ver}, "
            f"{sql_str(src_json)}, {sql_str(src_sha)}, {sql_str(snap_sha)}, {sql_str(sub_at)}, {sql_str(dec_at)}, "
            f"{dec_uid if dec_uid else 'NULL'}, {sql_str(dec_user)}, {sql_str(reason)}, {sql_str(cat)}, {sql_str(upd_at)}"
            ");"
        )

    lines.extend([
        "",
        "COMMIT;",
        "SELECT 'BATCH2_COMMITTED_OK' AS status;",
        "SELECT 'organization_department' AS tbl, COUNT(*) AS cnt FROM organization_department",
        "UNION ALL SELECT 'employee', COUNT(*) FROM employee",
        "UNION ALL SELECT 'device_management', COUNT(*) FROM device_management",
        "UNION ALL SELECT 'device_usage', COUNT(*) FROM device_usage",
        "UNION ALL SELECT 'device_alert', COUNT(*) FROM device_alert",
        "UNION ALL SELECT 'detection_task', COUNT(*) FROM detection_task",
        "UNION ALL SELECT 'detection_work_unit', COUNT(*) FROM detection_work_unit",
        "UNION ALL SELECT 'quality_report', COUNT(*) FROM quality_report;",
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
