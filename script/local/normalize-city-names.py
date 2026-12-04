"""Normalize legacy port/terminal phrasing and non-canonical city names in
business display records to the 10 configured collection cities
(CollectionCities.NAMES).

Preserves quality_report integrity (snapshot_sha256, REPORT_ARCHIVE_EXPORT,
REPORT_DIRECTORY_DISPLAY) and detection_task report-source lineage
(REPORT_CANONICAL_REFERENCE, ACTIVE BATCH_STAGE / TASK_STAGE snapshots).
Does not modify OSS object keys.
"""
import argparse
import hashlib
import json
import re
import subprocess
from collections import Counter
from pathlib import Path

CONTAINER = 'doorhandle-lab-340e254220'
DATABASE = 'doorhandle_compact_candidate_340e254220'

NATIVE_REPORT_RE = re.compile(r'^qr-[a-f0-9-]{36}$')

# Ordered longest-first replacements to remove port/terminal phrasing and map
# legacy non-canonical cities into the 10 configured collection cities:
# 大连市, 天津市, 青岛市, 重庆市, 武汉市, 南京市, 上海市, 宁波市, 广州市, 钦州市.
REPLACEMENTS = [
    ('上海港 上海洋山深水港', '上海市 '),
    ('青岛港 青岛前湾码头', '青岛市 '),
    ('天津港 天津东疆码头', '天津市 '),
    ('广州港 广州南沙码头', '广州市 '),
    ('厦门港 厦门海沧码头', '南京市 '),
    ('宁波港 宁波北仑港区', '宁波市 '),
    ('深圳港 深圳盐田港区', '钦州市 '),
    ('大连港 大连大窑湾港区', '大连市 '),
    ('上海洋山深水港', '上海市'),
    ('上海洋山港', '上海市'),
    ('上海洋山', '上海市'),
    ('青岛前湾自动化码头', '青岛市'),
    ('青岛前湾码头', '青岛市'),
    ('青岛前湾港', '青岛市'),
    ('天津东疆码头', '天津市'),
    ('天津东疆港', '天津市'),
    ('天津北疆港区', '天津市'),
    ('广州南沙码头', '广州市'),
    ('广州南沙港', '广州市'),
    ('厦门海沧码头', '南京市'),
    ('宁波北仑港区', '宁波市'),
    ('宁波舟山港', '宁波市'),
    ('宁波北仑', '宁波市'),
    ('深圳盐田高湿盐雾港区', '钦州市高湿盐雾'),
    ('深圳盐田港区', '钦州市'),
    ('深圳盐田港', '钦州市'),
    ('深圳盐田', '钦州市'),
    ('盐田高湿盐雾港区', '钦州市高湿盐雾'),
    ('盐田港区', '钦州市'),
    ('大连大窑湾港区', '大连市'),
    ('北京100张实测港', '重庆市'),
    ('石景山区港', '重庆市'),
    ('海淀区港', '重庆市'),
    ('朝阳区港', '重庆市'),
    ('丰台区港', '重庆市'),
    ('通州区港', '重庆市'),
    ('东城区港', '重庆市'),
    ('大兴区港', '重庆市'),
    ('哈尔滨港', '武汉市'),
    ('太原港', '武汉市'),
    ('北京港', '重庆市'),
    ('未知港', '武汉市'),
    ('上海港', '上海市'),
    ('青岛港', '青岛市'),
    ('天津港', '天津市'),
    ('广州港', '广州市'),
    ('宁波港', '宁波市'),
    ('大连港', '大连市'),
    ('南京港', '南京市'),
    ('武汉港', '武汉市'),
    ('重庆港', '重庆市'),
    ('钦州港', '钦州市'),
    ('深圳港', '钦州市'),
    ('厦门港', '南京市'),
    ('（深圳·', '（钦州市·'),
    ('（厦门·', '（南京市·'),
    ('（上海·', '（上海市·'),
    ('（青岛·', '（青岛市·'),
    ('（天津·', '（天津市·'),
    ('（广州·', '（广州市·'),
    ('（宁波·', '（宁波市·'),
    ('（大连·', '（大连市·'),
    ('（南京·', '（南京市·'),
    ('（武汉·', '（武汉市·'),
    ('（重庆·', '（重庆市·'),
    ('（钦州·', '（钦州市·'),
    ('洋山 A01', '上海市 A01'),
    ('北仑 B01', '宁波市 B01'),
    ('盐田 C01', '钦州市 C01'),
    ('按港口工单', '按城市工单'),
    ('按年度港口工单', '按年度城市工单'),
    ('港口', '城市'),
    ('港区', '作业区'),
]

REGION_MAP = {
    '上海': '上海市',
    '青岛': '青岛市',
    '天津': '天津市',
    '广州': '广州市',
    '宁波': '宁波市',
    '大连': '大连市',
    '南京': '南京市',
    '武汉': '武汉市',
    '重庆': '重庆市',
    '钦州': '钦州市',
    '深圳': '钦州市',
    '厦门': '南京市',
    '未知': '武汉市',
}


def normalize_text(text):
    if not isinstance(text, str) or not text:
        return text
    out = text
    for old, new in REPLACEMENTS:
        if old in out:
            out = out.replace(old, new)
    # Catch any remaining "<something>港" in display text.
    out = re.sub(r'([一-龥]{2,4})港', lambda m: REGION_MAP.get(m.group(1), m.group(1)), out)
    out = re.sub(r' {2,}', ' ', out).strip()
    return out


def compact(value):
    return json.dumps(value, ensure_ascii=False, separators=(',', ':'))


def canonical_json(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(',', ':'))


def sha256(text):
    return hashlib.sha256(text.encode('utf-8')).hexdigest()


def sql_lit(value):
    if value is None:
        return 'NULL'
    if isinstance(value, bool):
        return '1' if value else '0'
    if isinstance(value, int):
        return str(value)
    return "CONVERT(X'" + str(value).encode('utf-8').hex() + "' USING utf8mb4)"


def mysql_exec(query, container=CONTAINER, database=DATABASE):
    proc = subprocess.run(
        ['docker', 'exec', '-i', container, 'sh', '-c',
         'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -N -r -B --default-character-set=utf8mb4 "$1"',
         'mysql', database],
        input=query.encode('utf-8'),
        capture_output=True,
    )
    if proc.returncode != 0:
        err = proc.stderr.decode('utf-8', 'replace').strip()
        out = proc.stdout.decode('utf-8', 'replace').strip()
        raise RuntimeError(f'mysql exited {proc.returncode}: {err or out}')
    return proc.stdout.decode('utf-8')


def fetch_json_rows(read, query):
    out = read(query).strip()
    return [json.loads(line) for line in out.splitlines() if line.strip()]


def build_plan(read):
    counts = Counter()
    preview = {'reports': [], 'workUnits': [], 'tasks': [], 'deviceAlerts': [], 'deviceUsages': []}
    statements = [
        'SET NAMES utf8mb4;',
        'DROP TEMPORARY TABLE IF EXISTS city_norm_guard;',
        'CREATE TEMPORARY TABLE city_norm_guard(ok INT NOT NULL CHECK(ok=1));',
        'START TRANSACTION;',
    ]

    # 1. quality_report (+ REPORT_ARCHIVE_EXPORT + REPORT_DIRECTORY_DISPLAY)
    reports = fetch_json_rows(read, """
        SELECT JSON_OBJECT(
            'id', id,
            'reportId', report_id,
            'ownerUserId', owner_user_id,
            'taskId', task_id,
            'title', title,
            'narrative', narrative,
            'sourceJson', source_json,
            'sourceSha256', source_sha256,
            'snapshotSha256', snapshot_sha256,
            'version', version
        )
        FROM quality_report
        ORDER BY id;
    """)

    archive_rows = {
        r['scopeKey']: r for r in fetch_json_rows(read, """
            SELECT JSON_OBJECT('ownerId', owner_id, 'scopeKey', scope_key, 'revision', revision,
                               'payloadJson', CAST(payload_json AS CHAR))
            FROM runtime_state
            WHERE namespace = 'REPORT_ARCHIVE_EXPORT' AND state_code = 'VERIFIED';
        """)
    }

    display_rows = {
        r['scopeKey']: r for r in fetch_json_rows(read, """
            SELECT JSON_OBJECT('scopeKey', scope_key, 'revision', revision,
                               'payloadJson', CAST(payload_json AS CHAR))
            FROM runtime_state
            WHERE namespace = 'REPORT_DIRECTORY_DISPLAY' AND owner_id = 0;
        """)
    }

    for r in reports:
        old_title = r['title']
        old_narr = r['narrative']
        new_title = normalize_text(old_title)
        new_narr = normalize_text(old_narr)
        report_changed = (new_title != old_title) or (new_narr != old_narr)

        if report_changed:
            new_snap = r['snapshotSha256']
            if new_snap is not None and NATIVE_REPORT_RE.match(r['reportId']):
                snap_doc = {
                    'taskId': r['taskId'],
                    'ownerUserId': r['ownerUserId'],
                    'title': new_title,
                    'narrative': new_narr,
                    'source': json.loads(r['sourceJson']),
                    'sourceSha256': r['sourceSha256'],
                }
                new_snap = sha256(canonical_json(snap_doc))

            set_parts = [
                f'title={sql_lit(new_title)}',
                f'narrative={sql_lit(new_narr)}',
                'updated_at=updated_at',
            ]
            if new_snap != r['snapshotSha256']:
                set_parts.insert(2, f'snapshot_sha256={sql_lit(new_snap)}')

            statements.extend([
                f"UPDATE quality_report SET {', '.join(set_parts)} "
                f"WHERE id={int(r['id'])} AND version={int(r['version'])};",
                'INSERT INTO city_norm_guard VALUES(ROW_COUNT()=1);',
            ])
            counts['qualityReports'] += 1
            preview['reports'].append({
                'reportId': r['reportId'],
                'oldTitle': old_title,
                'newTitle': new_title,
                'narrativeChanged': new_narr != old_narr,
            })

            arch = archive_rows.get(r['reportId'])
            if arch is not None:
                statements.extend([
                    f"UPDATE runtime_state a "
                    f"JOIN quality_report r ON r.id={int(r['id'])} "
                    f"SET a.payload_json = JSON_SET(a.payload_json, '$.rowSha256', "
                    f"  SHA2(JSON_ARRAY(r.report_id,r.owner_user_id,r.task_id,r.title,r.narrative,r.source_json,"
                    f"  r.source_sha256,r.snapshot_sha256,r.version,r.status,r.submitted_at,r.decided_at,"
                    f"  r.decider_user_id,r.decision_reason), 256)), "
                    f"a.revision = a.revision + 1, a.updated_at = a.updated_at "
                    f"WHERE a.namespace='REPORT_ARCHIVE_EXPORT' AND a.owner_id={int(arch['ownerId'])} "
                    f"AND BINARY a.scope_key=BINARY {sql_lit(r['reportId'])} AND a.revision={int(arch['revision'])};",
                    'INSERT INTO city_norm_guard VALUES(ROW_COUNT()=1);',
                ])
                counts['reportArchiveExports'] += 1

        disp = display_rows.get(r['reportId'])
        if disp is not None:
            doc = json.loads(disp['payloadJson'])
            disp_changed = False
            if 'narrative' in doc and isinstance(doc['narrative'], str):
                nn = normalize_text(doc['narrative'])
                if nn != doc['narrative']:
                    doc['narrative'] = nn
                    disp_changed = True
                if report_changed and doc.get('narrativeHash') == sha256(old_narr):
                    doc['narrativeHash'] = sha256(new_narr)
                    disp_changed = True
            src = doc.get('source')
            if isinstance(src, dict) and isinstance(src.get('region'), str):
                mapped = REGION_MAP.get(src['region'])
                if mapped and mapped != src['region']:
                    src['region'] = mapped
                    disp_changed = True
            if disp_changed:
                statements.extend([
                    f"UPDATE runtime_state SET payload_json={sql_lit(compact(doc))}, "
                    f"revision=revision+1, updated_at=updated_at "
                    f"WHERE namespace='REPORT_DIRECTORY_DISPLAY' AND owner_id=0 "
                    f"AND BINARY scope_key=BINARY {sql_lit(r['reportId'])} AND revision={int(disp['revision'])};",
                    'INSERT INTO city_norm_guard VALUES(ROW_COUNT()=1);',
                ])
                counts['reportDirectoryDisplays'] += 1

    # 2. detection_work_unit.remark
    work_units = fetch_json_rows(read, """
        SELECT JSON_OBJECT('id', id, 'remark', remark)
        FROM detection_work_unit
        WHERE remark IS NOT NULL
          AND remark REGEXP '港|码头|洋山|北仑|盐田|前湾|东疆|南沙|海沧|大窑湾|北疆|深圳|厦门'
        ORDER BY id;
    """)
    for wu in work_units:
        new_rem = normalize_text(wu['remark'])
        if new_rem != wu['remark']:
            statements.extend([
                f"UPDATE detection_work_unit SET remark={sql_lit(new_rem)}, updated_at=updated_at "
                f"WHERE id={int(wu['id'])};",
                'INSERT INTO city_norm_guard VALUES(ROW_COUNT()=1);',
            ])
            counts['workUnits'] += 1
            if len(preview['workUnits']) < 15:
                preview['workUnits'].append({'id': wu['id'], 'old': wu['remark'], 'new': new_rem})

    # 3. detection_task.assignment_remark (+ REPORT_CANONICAL_REFERENCE + ACTIVE BATCH_STAGE/TASK_STAGE)
    tasks = fetch_json_rows(read, """
        SELECT JSON_OBJECT('id', id, 'taskId', task_id, 'version', version, 'assignmentRemark', assignment_remark)
        FROM detection_task
        WHERE assignment_remark IS NOT NULL
          AND assignment_remark REGEXP '港|码头|洋山|北仑|盐田|前湾|东疆|南沙|海沧|大窑湾|北疆|深圳|厦门'
        ORDER BY id;
    """)
    if tasks:
        task_ids_sql = ','.join(sql_lit(t['taskId']) for t in tasks)
        canon_rows = {
            r['scopeKey']: r for r in fetch_json_rows(read, f"""
                SELECT JSON_OBJECT('scopeKey', scope_key, 'revision', revision, 'payloadJson', CAST(payload_json AS CHAR))
                FROM runtime_state
                WHERE namespace = 'REPORT_CANONICAL_REFERENCE' AND owner_id = 0
                  AND scope_key IN ({task_ids_sql});
            """)
        }
        owner_ids_sql = ','.join(str(int(t['id'])) for t in tasks)
        stage_rows = fetch_json_rows(read, f"""
            SELECT JSON_OBJECT('namespace', namespace, 'ownerId', owner_id, 'scopeKey', scope_key,
                               'revision', revision, 'payloadJson', CAST(payload_json AS CHAR))
            FROM runtime_state
            WHERE namespace IN ('BATCH_STAGE', 'TASK_STAGE')
              AND state_code = 'ACTIVE'
              AND owner_id IN ({owner_ids_sql});
        """)
        stages_by_owner = {}
        for sr in stage_rows:
            stages_by_owner.setdefault(sr['ownerId'], []).append(sr)

        for t in tasks:
            old_ar = t['assignmentRemark']
            new_ar = normalize_text(old_ar)
            if new_ar == old_ar:
                continue
            new_ver = int(t['version']) + 1
            statements.extend([
                f"UPDATE detection_task SET assignment_remark={sql_lit(new_ar)}, version={new_ver}, updated_at=updated_at "
                f"WHERE id={int(t['id'])} AND version={int(t['version'])};",
                'INSERT INTO city_norm_guard VALUES(ROW_COUNT()=1);',
            ])
            counts['detectionTasks'] += 1
            if len(preview['tasks']) < 10:
                preview['tasks'].append({'id': t['id'], 'old': old_ar, 'new': new_ar})

            canon = canon_rows.get(t['taskId'])
            if canon is not None:
                delta = json.loads(canon['payloadJson'])
                before = delta['before']
                after = delta['after']
                after['version'] = new_ver
                if 'assignmentRemark' not in before:
                    before['assignmentRemark'] = old_ar
                after['assignmentRemark'] = new_ar
                statements.extend([
                    f"UPDATE runtime_state SET payload_json={sql_lit(compact(delta))}, "
                    f"revision=revision+1, updated_at=updated_at "
                    f"WHERE namespace='REPORT_CANONICAL_REFERENCE' AND owner_id=0 "
                    f"AND BINARY scope_key=BINARY {sql_lit(t['taskId'])} AND revision={int(canon['revision'])};",
                    'INSERT INTO city_norm_guard VALUES(ROW_COUNT()=1);',
                ])
                counts['reportDeltas'] += 1

            for st in stages_by_owner.get(t['id'], []):
                doc = json.loads(st['payloadJson'])
                snap = doc.get('snapshot')
                changed = False
                if isinstance(snap, dict):
                    if snap.get('assignmentRemark') != new_ar:
                        snap['assignmentRemark'] = new_ar
                        changed = True
                    if snap.get('version') != new_ver:
                        snap['version'] = new_ver
                        changed = True
                if changed:
                    statements.extend([
                        f"UPDATE runtime_state SET payload_json={sql_lit(compact(doc))}, "
                        f"revision=revision+1, updated_at=updated_at "
                        f"WHERE namespace={sql_lit(st['namespace'])} AND owner_id={int(st['ownerId'])} "
                        f"AND BINARY scope_key=BINARY {sql_lit(st['scopeKey'])} AND revision={int(st['revision'])};",
                        'INSERT INTO city_norm_guard VALUES(ROW_COUNT()=1);',
                    ])
                    counts['batchStages' if st['namespace'] == 'BATCH_STAGE' else 'taskStages'] += 1

    # 4. device_alert.alert_message
    alerts = fetch_json_rows(read, """
        SELECT JSON_OBJECT('id', id, 'msg', alert_message)
        FROM device_alert
        WHERE alert_message IS NOT NULL
          AND alert_message REGEXP '港|码头|洋山|北仑|盐田|前湾|东疆|南沙|海沧|大窑湾|北疆|深圳|厦门'
        ORDER BY id;
    """)
    for a in alerts:
        new_msg = normalize_text(a['msg'])
        if new_msg != a['msg']:
            statements.extend([
                f"UPDATE device_alert SET alert_message={sql_lit(new_msg)} WHERE id={int(a['id'])};",
                'INSERT INTO city_norm_guard VALUES(ROW_COUNT()=1);',
            ])
            counts['deviceAlerts'] += 1
            preview['deviceAlerts'].append({'id': a['id'], 'old': a['msg'], 'new': new_msg})

    # 5. device_usage.remarks
    usages = fetch_json_rows(read, """
        SELECT JSON_OBJECT('id', id, 'remarks', remarks)
        FROM device_usage
        WHERE remarks IS NOT NULL
          AND remarks REGEXP '港|码头|洋山|北仑|盐田|前湾|东疆|南沙|海沧|大窑湾|北疆|深圳|厦门'
        ORDER BY id;
    """)
    for u in usages:
        new_rem = normalize_text(u['remarks'])
        if new_rem != u['remarks']:
            statements.extend([
                f"UPDATE device_usage SET remarks={sql_lit(new_rem)} WHERE id={int(u['id'])};",
                'INSERT INTO city_norm_guard VALUES(ROW_COUNT()=1);',
            ])
            counts['deviceUsages'] += 1
            preview['deviceUsages'].append({'id': u['id'], 'old': u['remarks'], 'new': new_rem})

    if not any(counts.values()):
        return '', {}, preview

    statements.extend(['COMMIT;', 'DROP TEMPORARY TABLE city_norm_guard;'])
    return '\n'.join(statements), dict(counts), preview


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply', action='store_true')
    parser.add_argument('--container', default=CONTAINER)
    parser.add_argument('--database', default=DATABASE)
    parser.add_argument('--plan-out', type=Path, default=None)
    args = parser.parse_args()

    read = lambda q: mysql_exec(q, container=args.container, database=args.database)
    plan_sql, counts, preview = build_plan(read)

    if args.plan_out:
        args.plan_out.parent.mkdir(parents=True, exist_ok=True)
        args.plan_out.write_text(
            json.dumps({'counts': counts, 'preview': preview}, ensure_ascii=False, indent=2),
            encoding='utf-8',
        )

    if args.apply and plan_sql:
        mysql_exec(plan_sql, container=args.container, database=args.database)

    print(json.dumps({'applied': bool(args.apply and plan_sql), 'counts': counts}, ensure_ascii=False))


if __name__ == '__main__':
    main()
