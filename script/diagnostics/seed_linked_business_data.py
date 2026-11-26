#!/usr/bin/env python3
"""Transactional, idempotent linked business data seeder for DoorHandleCatch (29-table compact schema).

Builds a fully connected business graph across:
  organization_department -> employee -> device_management -> device_usage & device_alert
  -> detection_task (linked to real models 105/106/107, devices, employees, multi-task work orders & batches)
  -> detection_work_unit (linked to DET-0001 / SUP-0001)
  -> quality_report (DRAFT / SUBMITTED / APPROVED / REJECTED linked to new tasks & DET-0001 / SUP-0001)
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
        "-- 1. 新增 3 个港口产线班组 (organization_department)",
        "INSERT IGNORE INTO organization_department (name, version, created_at) VALUES",
        "  ('上海洋山质检班', 0, '2026-09-01 08:30:00'),",
        "  ('宁波北仑质检班', 0, '2026-09-01 08:35:00'),",
        "  ('深圳盐田质检班', 0, '2026-09-01 08:40:00');",
        "",
        "SET @dept_sh = (SELECT id FROM organization_department WHERE name = '上海洋山质检班' LIMIT 1);",
        "SET @dept_nb = (SELECT id FROM organization_department WHERE name = '宁波北仑质检班' LIMIT 1);",
        "SET @dept_sz = (SELECT id FROM organization_department WHERE name = '深圳盐田质检班' LIMIT 1);",
        "",
        "-- 2. 新增 6 名强关联员工 (employee -> organization_department)",
        "INSERT IGNORE INTO employee (name, employee_number, contact, department, department_id, employee_type, gender, id_card, hire_date, status, version, created_at) VALUES",
        "  ('林涛', 'EMP-202601', '13916012026', '上海洋山质检班', @dept_sh, 'COLLECTION', '男', '310115199305120011', '2025-03-10', 'ACTIVE', 0, '2026-09-02 09:00:00'),",
        "  ('陈静', 'EMP-202602', '13916022026', '上海洋山质检班', @dept_sh, 'DETECTION',  '女', '310115199508210022', '2025-04-15', 'ACTIVE', 0, '2026-09-02 09:05:00'),",
        "  ('周强', 'EMP-202603', '13957412026', '宁波北仑质检班', @dept_nb, 'MAINTENANCE','男', '330206199111030033', '2024-11-01', 'ACTIVE', 0, '2026-09-02 09:10:00'),",
        "  ('赵敏', 'EMP-202604', '13957422026', '宁波北仑质检班', @dept_nb, 'COLLECTION', '女', '330206199602180044', '2025-06-01', 'ACTIVE', 0, '2026-09-02 09:15:00'),",
        "  ('吴磊', 'EMP-202605', '13823112026', '深圳盐田质检班', @dept_sz, 'DETECTION',  '男', '440308199407090055', '2025-01-20', 'ACTIVE', 0, '2026-09-02 09:20:00'),",
        "  ('孙婷', 'EMP-202606', '13823122026', '深圳盐田质检班', @dept_sz, 'DETECTION',  '女', '440308199709270066', '2025-08-12', 'ACTIVE', 0, '2026-09-02 09:25:00');",
        "",
        "SET @emp_zs = (SELECT id FROM employee WHERE employee_number = 'DET-0001' LIMIT 1);",
        "SET @emp_lt = (SELECT id FROM employee WHERE employee_number = 'EMP-202601' LIMIT 1);",
        "SET @emp_cj = (SELECT id FROM employee WHERE employee_number = 'EMP-202602' LIMIT 1);",
        "SET @emp_zq = (SELECT id FROM employee WHERE employee_number = 'EMP-202603' LIMIT 1);",
        "SET @emp_zm = (SELECT id FROM employee WHERE employee_number = 'EMP-202604' LIMIT 1);",
        "SET @emp_wl = (SELECT id FROM employee WHERE employee_number = 'EMP-202605' LIMIT 1);",
        "SET @emp_st = (SELECT id FROM employee WHERE employee_number = 'EMP-202606' LIMIT 1);",
        "",
        "-- 3. 新增 6 台产线设备 (device_management -> employee)",
        "INSERT IGNORE INTO device_management (device_code, device_type, model_name, serial_number, status, online_status, last_heartbeat_at, station_code, edge_node_id, plc_status, camera_status, capture_status, last_capture_at, last_maintenance_date, employee_id, version, created_at) VALUES",
        "  ('DEV-SH-YS-01', 'IMAGE_CAPTURE', '海康 MV-CS050-10GC', 'SN-YS-2026-0001', '使用中', 'ONLINE',  '2026-11-26 11:45:00', 'ST-SH-A01', 'EDGE-SH-01', 'RUN',   'READY', 'CAPTURING', '2026-11-26 11:40:00', '2026-11-10 10:00:00', @emp_lt, 0, '2026-09-05 10:00:00'),",
        "  ('DEV-SH-YS-02', 'DETECTION',     '大华工业视觉一体机 D500', 'SN-YS-2026-0002', '使用中', 'ONLINE',  '2026-11-26 11:48:00', 'ST-SH-A02', 'EDGE-SH-02', 'RUN',   'READY', 'IDLE',      '2026-11-26 11:30:00', '2026-11-12 14:00:00', @emp_zs, 0, '2026-09-05 10:10:00'),",
        "  ('DEV-NB-BL-01', 'IMAGE_CAPTURE', '海康 MV-CS050-10GC', 'SN-BL-2026-0001', '使用中', 'ONLINE',  '2026-11-26 11:42:00', 'ST-NB-B01', 'EDGE-NB-01', 'RUN',   'READY', 'CAPTURING', '2026-11-26 11:38:00', '2026-11-05 09:30:00', @emp_zm, 0, '2026-09-05 10:20:00'),",
        "  ('DEV-NB-BL-02', 'DETECTION',     '大华工业视觉一体机 D500', 'SN-BL-2026-0002', '使用中', 'ONLINE',  '2026-11-26 11:44:00', 'ST-NB-B02', 'EDGE-NB-02', 'RUN',   'READY', 'IDLE',      '2026-11-25 18:10:00', '2026-11-08 16:00:00', @emp_cj, 0, '2026-09-05 10:30:00'),",
        "  ('DEV-SZ-YT-01', 'IMAGE_CAPTURE', '巴斯勒 acA2440-35gc', 'SN-YT-2026-0001', '使用中', 'ONLINE',  '2026-11-26 11:46:00', 'ST-SZ-C01', 'EDGE-SZ-01', 'RUN',   'READY', 'CAPTURING', '2026-11-26 11:35:00', '2026-11-15 11:00:00', @emp_wl, 0, '2026-09-05 10:40:00'),",
        "  ('DEV-SZ-YT-02', 'DETECTION',     '巴斯勒 acA2440-35gc', 'SN-YT-2026-0002', '维修中', 'OFFLINE', '2026-11-25 09:20:00', 'ST-SZ-C02', 'EDGE-SZ-02', 'FAULT', 'ERROR', 'STOPPED',   '2026-11-25 09:15:00', '2026-11-25 10:30:00', @emp_zq, 0, '2026-09-05 10:50:00');",
        "",
        "SET @dev_sh1 = (SELECT id FROM device_management WHERE device_code = 'DEV-SH-YS-01' LIMIT 1);",
        "SET @dev_sh2 = (SELECT id FROM device_management WHERE device_code = 'DEV-SH-YS-02' LIMIT 1);",
        "SET @dev_nb1 = (SELECT id FROM device_management WHERE device_code = 'DEV-NB-BL-01' LIMIT 1);",
        "SET @dev_nb2 = (SELECT id FROM device_management WHERE device_code = 'DEV-NB-BL-02' LIMIT 1);",
        "SET @dev_sz1 = (SELECT id FROM device_management WHERE device_code = 'DEV-SZ-YT-01' LIMIT 1);",
        "SET @dev_sz2 = (SELECT id FROM device_management WHERE device_code = 'DEV-SZ-YT-02' LIMIT 1);",
        "",
        "-- 4. 新增 10 条关联设备使用记录 (device_usage -> device_management + employee)",
        "INSERT INTO device_usage (device_id, device_code, device_type, model_name, serial_number, employee_id, employee_name, employee_number, contact, start_time, end_time, status, remarks, version, created_at)",
        "SELECT * FROM (",
        "  SELECT @dev_sh1 AS device_id, 'DEV-SH-YS-01' AS device_code, 'IMAGE_CAPTURE' AS device_type, '海康 MV-CS050-10GC' AS model_name, 'SN-YS-2026-0001' AS serial_number, @emp_lt AS employee_id, '林涛' AS employee_name, 'EMP-202601' AS employee_number, '13916012026' AS contact, '2026-10-01 08:00:00' AS start_time, '2026-10-31 18:00:00' AS end_time, '已归还' AS status, '上海洋山10月门把手采集轮班' AS remarks, 0 AS version, '2026-10-01 08:00:00' AS created_at",
        "  UNION ALL SELECT @dev_sh1, 'DEV-SH-YS-01', 'IMAGE_CAPTURE', '海康 MV-CS050-10GC', 'SN-YS-2026-0001', @emp_lt, '林涛', 'EMP-202601', '13916012026', '2026-11-01 08:00:00', NULL, '使用中', '上海洋山11月产线连续采集', 0, '2026-11-01 08:00:00'",
        "  UNION ALL SELECT @dev_sh2, 'DEV-SH-YS-02', 'DETECTION', '大华工业视觉一体机 D500', 'SN-YS-2026-0002', @emp_zs, '张三', 'DET-0001', '13800138001', '2026-11-01 08:30:00', NULL, '使用中', '张三负责洋山工位复核检测主机', 0, '2026-11-01 08:30:00'",
        "  UNION ALL SELECT @dev_nb1, 'DEV-NB-BL-01', 'IMAGE_CAPTURE', '海康 MV-CS050-10GC', 'SN-BL-2026-0001', @emp_zm, '赵敏', 'EMP-202604', '13957422026', '2026-11-02 09:00:00', NULL, '使用中', '宁波北仑港区高清门把手采集', 0, '2026-11-02 09:00:00'",
        "  UNION ALL SELECT @dev_nb2, 'DEV-NB-BL-02', 'DETECTION', '大华工业视觉一体机 D500', 'SN-BL-2026-0002', @emp_cj, '陈静', 'EMP-202602', '13916022026', '2026-11-03 08:30:00', NULL, '使用中', '宁波北仑复核工位检测', 0, '2026-11-03 08:30:00'",
        "  UNION ALL SELECT @dev_sz1, 'DEV-SZ-YT-01', 'IMAGE_CAPTURE', '巴斯勒 acA2440-35gc', 'SN-YT-2026-0001', @emp_wl, '吴磊', 'EMP-202605', '13823112026', '2026-11-04 08:00:00', NULL, '使用中', '深圳盐田高湿盐雾港区采集', 0, '2026-11-04 08:00:00'",
        "  UNION ALL SELECT @dev_sz2, 'DEV-SZ-YT-02', 'DETECTION', '巴斯勒 acA2440-35gc', 'SN-YT-2026-0002', @emp_st, '孙婷', 'EMP-202606', '13823122026', '2026-10-10 08:00:00', '2026-11-25 09:30:00', '已归还', '相机光源故障移交维修部', 0, '2026-10-10 08:00:00'",
        "  UNION ALL SELECT @dev_sz2, 'DEV-SZ-YT-02', 'DETECTION', '巴斯勒 acA2440-35gc', 'SN-YT-2026-0002', @emp_zq, '周强', 'EMP-202603', '13957412026', '2026-11-25 10:00:00', NULL, '使用中', '维修部周强领用检修光源与PLC接口', 0, '2026-11-25 10:00:00'",
        ") AS tmp WHERE NOT EXISTS (SELECT 1 FROM device_usage u WHERE u.device_code = tmp.device_code AND u.start_time = tmp.start_time);",
        "",
        "-- 5. 新增 6 条关联设备采集告警 (device_alert -> device_management)",
        "INSERT IGNORE INTO device_alert (alert_id, device_id, device_code, device_type, station_code, edge_node_id, alert_type, alert_level, alert_message, status, ack_operator, ack_remark, acknowledged_at, resolved_operator, resolved_remark, resolved_at, version, created_at) VALUES",
        "  ('ALT-SEED2611-001', @dev_sz2, 'DEV-SZ-YT-02', 'DETECTION',     'ST-SZ-C02', 'EDGE-SZ-02', 'CAMERA_OFFLINE',  'CRITICAL', '盐田 C02 工位工业相机通信中断，PLC 触发停止采集', 'OPEN',         NULL,       NULL, NULL, NULL, NULL, NULL, 0, '2026-11-25 09:20:00'),",
        "  ('ALT-SEED2611-002', @dev_sh1, 'DEV-SH-YS-01', 'IMAGE_CAPTURE', 'ST-SH-A01', 'EDGE-SH-01', 'EXPOSURE_DRIFT',  'MAJOR',    '洋山 A01 工位逆光时段门把手局部过曝，建议校准光源', 'ACKNOWLEDGED', 'SUP-0001', '已通知林涛现场调整补光角度', '2026-11-25 14:15:00', NULL, NULL, NULL, 0, '2026-11-25 13:50:00'),",
        "  ('ALT-SEED2611-003', @dev_nb1, 'DEV-NB-BL-01', 'IMAGE_CAPTURE', 'ST-NB-B01', 'EDGE-NB-01', 'FRAME_DROP',      'MINOR',    '北仑 B01 工位高频抓拍出现轻微丢帧（丢帧率 1.8%）', 'RESOLVED',     'SUP-0001', '排查网线抖动', '2026-11-22 10:10:00', 'EMP-202603', '周强已更换工业千兆屏蔽网线，恢复正常', '2026-11-22 11:30:00', 0, '2026-11-22 09:45:00'),",
        "  ('ALT-SEED2611-004', @dev_sh2, 'DEV-SH-YS-02', 'DETECTION',     'ST-SH-A02', 'EDGE-SH-02', 'QUEUE_LATENCY',   'MAJOR',    '洋山 A02 工位连续批次上传并发偏高，缓存队列短暂积压', 'RESOLVED',     'DET-0001', '张三确认队列正在回落', '2026-11-23 16:05:00', 'SUP-0001', '批次消费完毕，延迟恢复 30ms 内', '2026-11-23 16:40:00', 0, '2026-11-23 15:50:00'),",
        "  ('ALT-SEED2611-005', @dev_sz1, 'DEV-SZ-YT-01', 'IMAGE_CAPTURE', 'ST-SZ-C01', 'EDGE-SZ-01', 'LENS_CONTAMINATION','MINOR',   '盐田 C01 工位高湿雾气导致镜头轻微起雾', 'ACKNOWLEDGED', 'SUP-0001', '已安排吴磊班间擦拭镜头', '2026-11-26 09:10:00', NULL, NULL, NULL, 0, '2026-11-26 08:45:00'),",
        "  ('ALT-SEED2611-006', @dev_nb2, 'DEV-NB-BL-02', 'DETECTION',     'ST-NB-B02', 'EDGE-NB-02', 'HEARTBEAT_JITTER','MINOR',   '北仑 B02 边缘节点心跳延迟超过 15 秒', 'OPEN',         NULL,       NULL, NULL, NULL, NULL, NULL, 0, '2026-11-26 10:30:00');",
        "",
    ]

    # 6. 18 linked detection_task rows across 3 months, 5 ports, 3 published models, multi-task work orders & batches
    tasks_spec = [
        # (idx, task_id, batch_no, wo_no, flow_status, station, assignee, assignee_uid, assignee_name, model_id, model_ver, date, region, collector, device_code, folder, total, normal, bent, deformed, rusty, missing, compromised, review_st, rev_conc, sev, disp_st, disp_act, rework_res, created_at)
        (1,  "det_seed2611_sh_01", "BATCH-SH-202611-001", "WO-202611-SH-01", "CONFIRMED",       "QA-SH-01", "DET-0001", 28, "张三", 106, "v5-fourband-v1",     "2026-11-18", "上海", "林涛", "DEV-SH-YS-01", "洋山一期东区门把手原图", 120, 108, 4, 2, 3, 2, 1, "REVIEWED", "CONFIRMED_DEFECT", "MAJOR",    "DISPOSED", "REWORK",  "COMPLETED",   "2026-11-18 09:10:00"),
        (2,  "det_seed2611_sh_02", "BATCH-SH-202611-001", "WO-202611-SH-01", "REWORK_REQUIRED", "QA-SH-01", "DET-0001", 28, "张三", 107, "v5-wacga-s3",        "2026-11-19", "上海", "林涛", "DEV-SH-YS-01", "洋山一期西区门把手原图", 96,  86,  3, 3, 2, 1, 1, "REVIEWED", "CONFIRMED_DEFECT", "CRITICAL", "DISPOSED", "REWORK",  "IN_PROGRESS", "2026-11-19 10:20:00"),
        (3,  "det_seed2611_sh_03", "BATCH-SH-202611-002", "WO-202611-SH-01", "RELEASED",        "QA-SH-02", "DET-0001", 28, "张三", 106, "v5-fourband-v1",     "2026-11-20", "上海", "林涛", "DEV-SH-YS-02", "洋山二期冷箱门把手原图", 150, 148, 1, 0, 1, 0, 0, "REVIEWED", "FALSE_POSITIVE",   "MINOR",    "DISPOSED", "RELEASE", None,          "2026-11-20 11:05:00"),
        (4,  "det_seed2611_sh_04", "BATCH-SH-202611-003", "WO-202611-SH-02", "PENDING_REVIEW",  "QA-SH-01", "DET-0001", 28, "张三", 106, "v5-fourband-v1",     "2026-11-24", "上海", "林涛", "DEV-SH-YS-01", "洋山三期夜间采集原图",   80,  71,  3, 1, 3, 1, 1, "PENDING",  None,               None,       None,       None,      None,          "2026-11-24 15:30:00"),
        (5,  "det_seed2611_nb_01", "BATCH-NB-202611-001", "WO-202611-NB-01", "CONFIRMED",       "QA-NB-01", "DET-0001", 28, "张三", 107, "v5-wacga-s3",        "2026-11-15", "宁波", "赵敏", "DEV-NB-BL-01", "北仑三期泊位门把手批次", 140, 127, 4, 2, 5, 1, 1, "REVIEWED", "CONFIRMED_DEFECT", "MAJOR",    "DISPOSED", "REWORK",  "COMPLETED",   "2026-11-15 08:40:00"),
        (6,  "det_seed2611_nb_02", "BATCH-NB-202611-001", "WO-202611-NB-01", "RELEASED",        "QA-NB-02", "DET-0001", 28, "张三", 106, "v5-fourband-v1",     "2026-11-16", "宁波", "赵敏", "DEV-NB-BL-02", "北仑四期泊位门把手批次", 110, 107, 1, 0, 2, 0, 0, "REVIEWED", "CONFIRMED_DEFECT", "MINOR",    "DISPOSED", "RELEASE", None,          "2026-11-16 14:15:00"),
        (7,  "det_seed2611_nb_03", "BATCH-NB-202611-002", "WO-202611-NB-01", "PENDING_REVIEW",  "QA-NB-01", "DET-0001", 28, "张三", 105, "pth-s42-e60-20261014","2026-11-25","宁波", "赵敏", "DEV-NB-BL-01", "北仑梅山堆场抽检批次",   90,  81,  2, 2, 3, 1, 1, "PENDING",  None,               None,       None,       None,      None,          "2026-11-25 11:20:00"),
        (8,  "det_seed2611_sz_01", "BATCH-SZ-202611-001", "WO-202611-SZ-01", "CONFIRMED",       "QA-SZ-01", "DET-0001", 28, "张三", 106, "v5-fourband-v1",     "2026-11-12", "深圳", "吴磊", "DEV-SZ-YT-01", "盐田高湿盐雾港区A批次",  160, 141, 3, 2, 10,2, 2, "REVIEWED", "CONFIRMED_DEFECT", "CRITICAL", "DISPOSED", "REWORK",  "COMPLETED",   "2026-11-12 09:50:00"),
        (9,  "det_seed2611_sz_02", "BATCH-SZ-202611-001", "WO-202611-SZ-01", "REWORK_REQUIRED", "QA-SZ-01", "DET-0001", 28, "张三", 107, "v5-wacga-s3",        "2026-11-13", "深圳", "吴磊", "DEV-SZ-YT-01", "盐田高湿盐雾港区B批次",  130, 114, 2, 3, 8, 2, 1, "REVIEWED", "CONFIRMED_DEFECT", "CRITICAL", "DISPOSED", "REWORK",  "IN_PROGRESS", "2026-11-13 13:40:00"),
        (10, "det_seed2611_sz_03", "BATCH-SZ-202611-002", "WO-202611-SZ-01", "RELEASED",        "QA-SZ-02", "DET-0001", 28, "张三", 106, "v5-fourband-v1",     "2026-11-21", "深圳", "吴磊", "DEV-SZ-YT-01", "盐田出运复核合格批次",   100, 99,  0, 0, 1, 0, 0, "REVIEWED", "FALSE_POSITIVE",   "MINOR",    "DISPOSED", "RELEASE", None,          "2026-11-21 16:00:00"),
        (11, "det_seed2611_qd_01", "BATCH-QD-202610-001", "WO-202610-QD-01", "CONFIRMED",       "QA-QD-01", "DET-0001", 28, "张三", 105, "pth-s42-e60-20261014","2026-10-18","青岛", "林涛", "DEV-SH-YS-01", "青岛前湾自动化码头批次", 180, 166, 5, 3, 4, 1, 1, "REVIEWED", "CONFIRMED_DEFECT", "MAJOR",    "DISPOSED", "REWORK",  "COMPLETED",   "2026-10-18 10:15:00"),
        (12, "det_seed2611_qd_02", "BATCH-QD-202610-001", "WO-202610-QD-01", "RELEASED",        "QA-QD-01", "DET-0001", 28, "张三", 106, "v5-fourband-v1",     "2026-10-22", "青岛", "林涛", "DEV-SH-YS-02", "青岛前湾复检放行批次",   120, 118, 1, 0, 1, 0, 0, "REVIEWED", "CONFIRMED_DEFECT", "MINOR",    "DISPOSED", "RELEASE", None,          "2026-10-22 14:30:00"),
        (13, "det_seed2611_tj_01", "BATCH-TJ-202610-001", "WO-202610-TJ-01", "CONFIRMED",       "QA-TJ-01", "DET-0001", 28, "张三", 107, "v5-wacga-s3",        "2026-10-28", "天津", "赵敏", "DEV-NB-BL-01", "天津北疆港区秋检批次",   150, 137, 4, 4, 3, 1, 1, "REVIEWED", "CONFIRMED_DEFECT", "MAJOR",    "DISPOSED", "REWORK",  "COMPLETED",   "2026-10-28 09:00:00"),
        (14, "det_seed2611_tj_02", "BATCH-TJ-202609-001", "WO-202609-TJ-01", "RELEASED",        "QA-TJ-01", "DET-0001", 28, "张三", 105, "pth-s42-e60-20261014","2026-09-20","天津", "赵敏", "DEV-NB-BL-02", "天津东疆冷链箱门把手",   110, 106, 2, 0, 2, 0, 0, "REVIEWED", "CONFIRMED_DEFECT", "MINOR",    "DISPOSED", "RELEASE", None,          "2026-09-20 11:20:00"),
        (15, "det_seed2611_sh_05", "BATCH-SH-202609-001", "WO-202609-SH-01", "CONFIRMED",       "QA-SH-01", "DET-0001", 28, "张三", 105, "pth-s42-e60-20261014","2026-09-14","上海", "林涛", "DEV-SH-YS-01", "上海外高桥九月抽检批次", 200, 185, 5, 3, 4, 2, 1, "REVIEWED", "CONFIRMED_DEFECT", "MAJOR",    "DISPOSED", "REWORK",  "COMPLETED",   "2026-09-14 08:50:00"),
        (16, "det_seed2611_nb_04", "BATCH-NB-202611-003", "WO-202611-NB-02", "PENDING_REVIEW",  "QA-NB-01", "DET-0001", 28, "张三", 106, "v5-fourband-v1",     "2026-11-26", "宁波", "赵敏", "DEV-NB-BL-01", "北仑今日早班抽检原图",   60,  53,  2, 1, 2, 1, 1, "PENDING",  None,               None,       None,       None,      None,          "2026-11-26 09:15:00"),
    ]

    lines.append("-- 6. 新增 16 条跨港口、多工单/同批次强关联检测任务 (detection_task)")
    for t in tasks_spec:
        (idx, tid, batch_no, wo_no, flow_st, station, assignee, a_uid, a_name,
         mid, mver, cdate, region, collector, dcode, folder, total, normal,
         bent, deformed, rusty, missing, compromised, rev_st, rev_conc, sev,
         disp_st, disp_act, rework_res, created_at) = t
        defects = bent + deformed + rusty + missing + compromised
        # pick primary defect
        counts = [("Bent", bent), ("Deformed", deformed), ("Rusty", rusty), ("Missing", missing), ("Compromised", compromised)]
        primary = max(counts, key=lambda x: x[1])[0] if defects > 0 else "Normal"
        max_sev = "CRITICAL" if (missing > 0 or compromised > 0) else ("MAJOR" if (bent + deformed + rusty) >= 3 else "MINOR")
        stats_json = json.dumps({
            "Normal": normal, "Bent": bent, "Deformed": deformed,
            "Rusty": rusty, "Missing": missing, "Compromised": compromised,
            "normal": normal, "defect": defects
        }, ensure_ascii=False)
        evidence_json = json.dumps([
            {
                "imageName": f"{tid}_001.jpg",
                "defectType": primary,
                "confidence": 0.942,
                "area": 11240.5,
                "positionRegion": "handle-latch",
                "severityLevel": max_sev,
            }
        ], ensure_ascii=False)
        wf_uuid = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"doorhandle.{tid}"))
        disp_id = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"dispatch.{tid}"))
        reviewed_at = f"{cdate} 16:30:00" if rev_st == "REVIEWED" else None
        disposed_at = f"{cdate} 17:15:00" if disp_st == "DISPOSED" else None
        rework_at = f"{cdate} 18:40:00" if rework_res == "COMPLETED" else None
        rework_op = "周强" if rework_res else None
        rework_remark = "维修部周强完成门把手校正与防锈处理" if rework_res == "COMPLETED" else ("周强正在现场更换锁舌组件" if rework_res == "IN_PROGRESS" else None)
        rev_remark = f"{a_name}已完成人工核对，确认主要缺陷类型：{primary}" if rev_st == "REVIEWED" else None
        disp_remark = f"主管 SUP-0001 审核处置：{disp_act}" if disp_st == "DISPOSED" else None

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
            f"{sql_str(assignee)}, '按港口工单联动分派质检', {sql_str(created_at)}, {sql_str(cdate + ' 20:00:00')}, 'COMPLETED', 'COMPLETED', {sql_str(disp_id)}, "
            f"{mid}, {sql_str(mver)}, 0.5000, {sql_str(cdate)}, {sql_str(region)}, {sql_str(collector)}, {sql_str(dcode)}, {sql_str(folder)}, "
            f"{total}, {total}, {total}, 0, "
            f"{sql_str(stats_json)}, {sql_str(evidence_json)}, {defects}, {sql_str(primary)}, {sql_str(max_sev)}, "
            f"{sql_str(rev_st)}, {sql_str(rev_conc)}, {sql_str(sev)}, {defects if rev_st == 'REVIEWED' and rev_conc == 'CONFIRMED_DEFECT' else 0}, "
            f"{defects if rev_conc == 'FALSE_POSITIVE' else 0}, "
            f"{sql_str(rev_remark)}, {sql_str(assignee if rev_st == 'REVIEWED' else None)}, {sql_str(reviewed_at)}, "
            f"{sql_str(disp_st)}, {sql_str(disp_act)}, {sql_str(disp_remark)}, "
            f"{sql_str('SUP-0001' if disp_st == 'DISPOSED' else None)}, {sql_str(disposed_at)}, {1 if rework_res else 0}, "
            f"{sql_str(rework_res)}, {sql_str(rework_op)}, {sql_str(rework_remark)}, {sql_str(rework_at)}, "
            f"'DET-0001', {sql_str(created_at)}, {sql_str(created_at)}, {sql_str(cdate + ' 12:10:00')}, 28, '张三', "
            f"{a_uid}, {sql_str(a_name)}, {a_uid if rev_st == 'REVIEWED' else 'NULL'}, {sql_str(a_name if rev_st == 'REVIEWED' else None)}, "
            f"{19 if disp_st == 'DISPOSED' else 'NULL'}, {sql_str('主管' if disp_st == 'DISPOSED' else None)}, 19, '主管', 0"
            ");"
        )

    lines.append("")
    lines.append("-- 7. 新增 5 条强关联检测工作单元 (detection_work_unit -> DET-0001 / SUP-0001)")
    work_units = [
        ("WU-SEED2611-001", "BATCH-SH-202611-003", "DET-0001", None,       80,  0,  "WAITING",    "v5-fourband-v1", "洋山三期夜间批次申请检测，请主管审批派单", "2026-11-26 09:30:00", None, None, None, None),
        ("WU-SEED2611-002", "BATCH-NB-202611-003", "DET-0001", "DET-0001", 60,  0,  "ASSIGNED",   "v5-fourband-v1", "北仑今日早班抽检已审批派给张三",         "2026-11-26 08:50:00", "2026-11-26 09:05:00", None, "张三", 19),
        ("WU-SEED2611-003", "BATCH-SH-202611-001", "DET-0001", "DET-0001", 120, 120,"COMPLETED",  "v5-fourband-v1", "洋山一期东区门把手原图已完成模型检测",     "2026-11-18 08:30:00", "2026-11-18 08:45:00", "2026-11-18 12:10:00", "张三", 19),
        ("WU-SEED2611-004", "BATCH-SZ-202611-001", "DET-0001", "DET-0001", 160, 160,"COMPLETED",  "v5-fourband-v1", "盐田高湿盐雾港区A批次已完成检测与复核",   "2026-11-12 08:40:00", "2026-11-12 09:00:00", "2026-11-12 12:10:00", "张三", 19),
        ("WU-SEED2611-005", "BATCH-NB-202611-002", "DET-0001", "DET-0001", 90,  90, "SUBMITTED",  "pth-s42-e60-20261014", "北仑梅山堆场抽检已提交待主管抽查", "2026-11-25 10:00:00", "2026-11-25 10:20:00", "2026-11-25 15:00:00", "张三", 19),
    ]
    for wu_id, b_id, app_u, ass_u, img_c, comp_c, st, mver, rmk, sub_at, ass_at, comp_at, ass_name, dec_uid in work_units:
        lines.append(
            "INSERT IGNORE INTO detection_work_unit ("
            "work_unit_id, source_batch_id, applicant_user_id, assignee_user_id, image_count, completed_count, "
            "strategy, status, model_version, version, remark, submitted_at, assigned_at, completed_at, "
            "batch_id, assigned_user_name, decision_actor_user_id, created_at"
            ") VALUES ("
            f"{sql_str(wu_id)}, {sql_str(b_id)}, {sql_str(app_u)}, {sql_str(ass_u)}, {img_c}, {comp_c}, "
            f"'UNDETECTED_ONLY', {sql_str(st)}, {sql_str(mver)}, 0, {sql_str(rmk)}, {sql_str(sub_at)}, {sql_str(ass_at)}, {sql_str(comp_at)}, "
            f"{sql_str(b_id)}, {sql_str(ass_name)}, {dec_uid if dec_uid else 'NULL'}, {sql_str(sub_at)}"
            ");"
        )

    lines.append("")
    lines.append("-- 8. 新增 10 份强关联质检报告 (quality_report -> detection_task + DET-0001 / SUP-0001)")
    reports = [
        # (report_id, task_id, title, narrative, status, version, submitted_at, decided_at, decider_uid, decider_user, reason, created_at)
        ("qr-seed2611-001", "det_seed2611_sh_01", "上海洋山一期东区门把手质检报告 WO-202611-SH-01", "共检测 120 张，检出弯曲 4 处、锈蚀 3 处、形变 2 处、缺失 2 处、损伤 1 处。已由张三完成人工复核并移交维修部周强完成返工处理。", "APPROVED",  3, "2026-11-18 17:00:00", "2026-11-18 18:10:00", 19, "SUP-0001", "证据链完整，复核结论与返工记录一致，同意归档放行。", "2026-11-18 16:40:00"),
        ("qr-seed2611-002", "det_seed2611_sh_02", "上海洋山一期西区严重缺陷复核报告 WO-202611-SH-01", "检出形变 3 处、弯曲 3 处、缺失与严重损伤各 1 处，建议强制隔离返工并在维修完成后二次复检。", "SUBMITTED", 2, "2026-11-19 17:20:00", None, None, None, None, "2026-11-19 16:50:00"),
        ("qr-seed2611-003", "det_seed2611_sh_03", "上海洋山二期冷箱门把手误报放行报告 WO-202611-SH-01", "150 张图片中仅 2 张疑似反光误报，经人工逐张对照原图确认无结构缺陷，建议放行。", "APPROVED",  3, "2026-11-20 17:05:00", "2026-11-20 17:50:00", 19, "SUP-0001", "核对原图确属反光误报，批准放行。", "2026-11-20 16:35:00"),
        ("qr-seed2611-004", "det_seed2611_nb_01", "宁波北仑三期泊位门把手质检报告 WO-202611-NB-01", "北仑三期 140 张图片检出锈蚀 5 处、弯曲 4 处，已登记维修并完成复检闭环。", "APPROVED",  3, "2026-11-15 17:10:00", "2026-11-15 18:00:00", 19, "SUP-0001", "复核准确，同意审批通过。", "2026-11-15 16:45:00"),
        ("qr-seed2611-005", "det_seed2611_nb_02", "宁波北仑四期泊位门把手放行草稿 WO-202611-NB-01", "本批次 110 张整体状态良好，仅 3 处轻微缺陷，待补充最终复核备注后提交主管审批。", "DRAFT",     1, None, None, None, None, None, "2026-11-16 17:00:00"),
        ("qr-seed2611-006", "det_seed2611_sz_01", "深圳盐田高湿盐雾港区锈蚀专项报告 WO-202611-SZ-01", "盐田港区 160 张门把手检出锈蚀 10 处、缺失与损伤各 2 处，锈蚀占比偏高，建议增加港区防锈涂层巡检频次。", "APPROVED",  3, "2026-11-12 17:30:00", "2026-11-12 18:25:00", 19, "SUP-0001", "专项分析翔实，已同步设备与维修部门执行防锈巡检。", "2026-11-12 17:00:00"),
        ("qr-seed2611-007", "det_seed2611_sz_02", "深圳盐田B批次重度缺陷报告 WO-202611-SZ-01", "130 张图片检出 16 处缺陷，主要集中于高湿锈蚀与锁舌形变，现提交主管审批返工方案。", "SUBMITTED", 2, "2026-11-13 17:45:00", None, None, None, None, "2026-11-13 17:10:00"),
        ("qr-seed2611-008", "det_seed2611_qd_01", "青岛前湾自动化码头月度质检报告 WO-202610-QD-01", "180 张抽检中 14 处缺陷已全部处置，初版缺少维修工单号附件。", "REJECTED",  3, "2026-10-18 17:20:00", "2026-10-18 18:05:00", 19, "SUP-0001", "请补充维修部返工工单编号及复检前后对比说明后重新提交。", "2026-10-18 16:50:00"),
        ("qr-seed2611-009", "det_seed2611_tj_01", "天津北疆港区秋检专项报告 WO-202610-TJ-01", "150 张检测完毕，检出弯曲 4 处、形变 4 处，已完成维修复检，提交主管复核归档。", "SUBMITTED", 2, "2026-10-28 17:15:00", None, None, None, None, "2026-10-28 16:40:00"),
        ("qr-seed2611-010", "det_seed2611_sh_04", "上海洋山三期夜间采集初检草稿 WO-202611-SH-02", "80 张夜间采集已完成模型初检（9 处疑似缺陷），待人工逐张核对标注后完善意见并提交。", "DRAFT",     1, None, None, None, None, None, "2026-11-24 18:00:00"),
    ]
    task_map = {t[1]: t for t in tasks_spec}
    for rid, tid, title, narr, st, ver, sub_at, dec_at, dec_uid, dec_user, reason, created_at in reports:
        t = task_map[tid]
        defects = t[18] + t[19] + t[20] + t[21] + t[22]
        src_obj = {
            "taskId": tid,
            "batchNo": t[2],
            "workOrderNo": t[3],
            "modelId": t[9],
            "modelVersion": t[10],
            "detectionStatus": "COMPLETED",
            "region": t[12],
            "collector": t[13],
            "deviceName": t[14],
            "totalImages": t[16],
            "processedImages": t[16],
            "successfulImages": t[16],
            "failedImages": 0,
            "defectCount": defects,
        }
        src_json = json.dumps(src_obj, ensure_ascii=False, separators=(",", ":"))
        src_sha = hashlib.sha256(src_json.encode("utf-8")).hexdigest()
        snap_sha = hashlib.sha256((rid + ":" + str(ver) + ":" + src_sha).encode("utf-8")).hexdigest() if st != "DRAFT" else None
        upd_at = dec_at or sub_at or created_at
        lines.append(
            "INSERT IGNORE INTO quality_report ("
            "report_id, owner_user_id, owner_username, task_id, title, narrative, status, version, "
            "source_json, source_sha256, snapshot_sha256, submitted_at, decided_at, decider_user_id, decider_username, decision_reason, created_at, updated_at"
            ") VALUES ("
            f"{sql_str(rid)}, 28, 'DET-0001', {sql_str(tid)}, {sql_str(title)}, {sql_str(narr)}, {sql_str(st)}, {ver}, "
            f"{sql_str(src_json)}, {sql_str(src_sha)}, {sql_str(snap_sha)}, {sql_str(sub_at)}, {sql_str(dec_at)}, "
            f"{dec_uid if dec_uid else 'NULL'}, {sql_str(dec_user)}, {sql_str(reason)}, {sql_str(created_at)}, {sql_str(upd_at)}"
            ");"
        )

    lines.extend([
        "",
        "COMMIT;",
        "SELECT 'SEED_COMMITTED_OK' AS status;",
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
