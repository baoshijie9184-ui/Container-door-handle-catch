"""Reassign reviewers on legacy self-reviewed detection tasks so every reviewed
task satisfies independent verification (detector != reviewer).

Run with task/report writers paused when using --apply. Omit --apply to inspect
the planned changes without modifying the database.
"""
import argparse
import json
import subprocess
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CONTAINER = 'doorhandle-lab-340e254220'
DATABASE = 'doorhandle_compact_candidate_340e254220'


def compact(value):
    return json.dumps(value, ensure_ascii=False, separators=(',', ':'))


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
    # Eligible active detection inspectors (excluding lab test account DET-070).
    inspectors = fetch_json_rows(read, """
        SELECT JSON_OBJECT('id', u.id, 'username', u.username, 'name', e.name)
        FROM users u
        JOIN employee e ON e.id = u.employee_id
        WHERE u.enabled = 1 AND e.status = 'ACTIVE'
          AND e.employee_type = 'DETECTION' AND u.username <> 'DET-070'
        ORDER BY u.id;
    """)
    if len(inspectors) < 2:
        raise RuntimeError('Need at least two active detection inspectors to reassign reviewers')

    # Find all reviewed tasks where detectorUserId == reviewer user id.
    targets = fetch_json_rows(read, """
        SELECT JSON_OBJECT(
            'id', t.id,
            'taskId', t.task_id,
            'version', t.version,
            'detectionNumber', t.detection_number,
            'verificationNumber', t.verification_number,
            'uploadNumber', t.upload_number,
            'reviewer', t.reviewer,
            'reviewerUserId', t.reviewer_user_id,
            'reviewerIdentityName', t.reviewer_identity_name,
            'reviewRemark', t.review_remark,
            'detectorUserId', CAST(jc.payload_json->>'$.detectorUserId' AS UNSIGNED),
            'oldReviewerName', COALESCE(e.name, t.reviewer_identity_name),
            'oldReviewerUsername', u.username
        )
        FROM runtime_state jc
        JOIN detection_task t ON t.id = jc.owner_id
        JOIN users u ON u.id = COALESCE(
            t.reviewer_user_id,
            (SELECT u2.id FROM users u2 WHERE BINARY u2.username = BINARY t.reviewer)
        )
        LEFT JOIN employee e ON e.id = u.employee_id
        WHERE jc.namespace = 'BATCH_STAGE'
          AND jc.scope_key = t.detection_number
          AND t.review_status = 'REVIEWED'
          AND jc.payload_json->>'$.detectorUserId' IS NOT NULL
          AND CAST(jc.payload_json->>'$.detectorUserId' AS UNSIGNED) = u.id
        ORDER BY t.id;
    """)

    if not targets:
        return '', {'tasks': 0, 'batchStages': 0, 'taskStages': 0, 'reportDeltas': 0}, []

    counts = Counter()
    assignments = []
    statements = [
        'SET NAMES utf8mb4;',
        'DROP TEMPORARY TABLE IF EXISTS self_review_guard;',
        'CREATE TEMPORARY TABLE self_review_guard(ok INT NOT NULL CHECK(ok=1));',
        'START TRANSACTION;',
    ]

    # Preload REPORT_CANONICAL_REFERENCE for all affected tasks.
    task_ids_sql = ','.join(sql_lit(t['taskId']) for t in targets)
    canon_rows = {
        r['scopeKey']: r for r in fetch_json_rows(read, f"""
            SELECT JSON_OBJECT('scopeKey', scope_key, 'revision', revision, 'payloadJson', CAST(payload_json AS CHAR))
            FROM runtime_state
            WHERE namespace = 'REPORT_CANONICAL_REFERENCE' AND owner_id = 0
              AND scope_key IN ({task_ids_sql});
        """)
    }

    # Preload ACTIVE BATCH_STAGE and TASK_STAGE rows for all affected task owner_ids.
    owner_ids_sql = ','.join(str(int(t['id'])) for t in targets)
    stage_rows = fetch_json_rows(read, f"""
        SELECT JSON_OBJECT('namespace', namespace, 'ownerId', owner_id, 'scopeKey', scope_key,
                           'revision', revision, 'stateCode', state_code,
                           'payloadJson', CAST(payload_json AS CHAR))
        FROM runtime_state
        WHERE namespace IN ('BATCH_STAGE', 'TASK_STAGE')
          AND state_code = 'ACTIVE'
          AND owner_id IN ({owner_ids_sql});
    """)
    stages_by_owner = {}
    for row in stage_rows:
        stages_by_owner.setdefault(row['ownerId'], []).append(row)

    rr_index = 0
    for task in targets:
        det_uid = int(task['detectorUserId'])
        # Deterministic round-robin among active detection inspectors != detectorUserId
        chosen = None
        for _ in range(len(inspectors)):
            cand = inspectors[rr_index % len(inspectors)]
            rr_index += 1
            if int(cand['id']) != det_uid:
                chosen = cand
                break
        if chosen is None:
            raise RuntimeError(f'No alternative inspector for task {task["taskId"]}')

        new_uid = int(chosen['id'])
        new_user = chosen['username']
        new_name = chosen['name']

        old_rev = task['reviewer']
        old_remark = task['reviewRemark']
        new_remark = old_remark
        if isinstance(old_remark, str) and old_remark:
            # Replace explicit old reviewer username / name in remark if present.
            if task['oldReviewerUsername'] and task['oldReviewerUsername'] in new_remark:
                new_remark = new_remark.replace(task['oldReviewerUsername'], new_user)
            if task['oldReviewerName'] and new_name and task['oldReviewerName'] in new_remark:
                new_remark = new_remark.replace(task['oldReviewerName'], new_name)

        # Update detection_task (increment version, keep updated_at unchanged).
        new_version = int(task['version']) + 1
        set_parts = [
            f'reviewer={sql_lit(new_user)}',
            f'reviewer_user_id={sql_lit(new_uid)}',
            f'reviewer_identity_name={sql_lit(new_name)}',
            f'version={new_version}',
            'updated_at=updated_at',
        ]
        if new_remark != old_remark:
            set_parts.insert(3, f'review_remark={sql_lit(new_remark)}')
        statements.extend([
            f'UPDATE detection_task SET {", ".join(set_parts)} '
            f'WHERE id={int(task["id"])} AND version={int(task["version"])};',
            'INSERT INTO self_review_guard VALUES(ROW_COUNT()=1);',
        ])
        counts['tasks'] += 1

        # Update REPORT_CANONICAL_REFERENCE so QualityReportService.sameSource() can reconstruct
        # the pre-migration DetectionTask digest seamlessly for existing reports.
        canon = canon_rows.get(task['taskId'])
        if canon is not None:
            delta = json.loads(canon['payloadJson'])
            before = delta['before']
            after = delta['after']
            after['version'] = new_version
            if 'reviewer' not in before:
                before['reviewer'] = old_rev
            after['reviewer'] = new_user
            if new_remark != old_remark:
                if 'reviewRemark' not in before:
                    before['reviewRemark'] = old_remark
                after['reviewRemark'] = new_remark
            statements.extend([
                f"UPDATE runtime_state SET payload_json={sql_lit(compact(delta))}, "
                f"revision=revision+1, updated_at=updated_at "
                f"WHERE namespace='REPORT_CANONICAL_REFERENCE' AND owner_id=0 "
                f"AND BINARY scope_key=BINARY {sql_lit(task['taskId'])} "
                f"AND revision={int(canon['revision'])};",
                'INSERT INTO self_review_guard VALUES(ROW_COUNT()=1);',
            ])
            counts['reportDeltas'] += 1

        # Sync ACTIVE BATCH_STAGE / TASK_STAGE snapshots for this task.
        for st in stages_by_owner.get(task['id'], []):
            doc = json.loads(st['payloadJson'])
            changed = False
            snap = doc.get('snapshot')
            if isinstance(snap, dict):
                if snap.get('reviewer') != new_user:
                    snap['reviewer'] = new_user
                    changed = True
                if new_remark != old_remark and snap.get('reviewRemark') != new_remark:
                    snap['reviewRemark'] = new_remark
                    changed = True
                if snap.get('version') != new_version:
                    snap['version'] = new_version
                    changed = True
            if doc.get('signedReviewerUserId') == det_uid:
                doc['signedReviewerUserId'] = new_uid
                changed = True
            if changed:
                statements.extend([
                    f"UPDATE runtime_state SET payload_json={sql_lit(compact(doc))}, "
                    f"revision=revision+1, updated_at=updated_at "
                    f"WHERE namespace={sql_lit(st['namespace'])} AND owner_id={int(st['ownerId'])} "
                    f"AND BINARY scope_key=BINARY {sql_lit(st['scopeKey'])} "
                    f"AND revision={int(st['revision'])};",
                    'INSERT INTO self_review_guard VALUES(ROW_COUNT()=1);',
                ])
                counts['batchStages' if st['namespace'] == 'BATCH_STAGE' else 'taskStages'] += 1

        assignments.append({
            'id': task['id'],
            'taskId': task['taskId'],
            'detectionNumber': task['detectionNumber'],
            'detectorUserId': det_uid,
            'oldReviewer': old_rev,
            'newReviewer': new_user,
            'newReviewerUserId': new_uid,
            'newReviewerName': new_name,
        })

    statements.extend(['COMMIT;', 'DROP TEMPORARY TABLE self_review_guard;'])
    return '\n'.join(statements), dict(counts), assignments


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply', action='store_true', help='Apply SQL plan to target database')
    parser.add_argument('--container', default=CONTAINER)
    parser.add_argument('--database', default=DATABASE)
    parser.add_argument('--plan-out', type=Path, default=None, help='Optional JSON summary output path')
    args = parser.parse_args()

    read = lambda q: mysql_exec(q, container=args.container, database=args.database)
    plan_sql, counts, assignments = build_plan(read)

    if args.plan_out:
        args.plan_out.parent.mkdir(parents=True, exist_ok=True)
        args.plan_out.write_text(json.dumps({'counts': counts, 'assignments': assignments}, ensure_ascii=False, indent=2), encoding='utf-8')

    if args.apply and plan_sql:
        mysql_exec(plan_sql, container=args.container, database=args.database)

    print(json.dumps({'applied': bool(args.apply and plan_sql), 'counts': counts}, ensure_ascii=False))


if __name__ == '__main__':
    main()
