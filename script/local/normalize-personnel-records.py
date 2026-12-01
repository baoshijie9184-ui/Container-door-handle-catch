"""Migrate live employee-number references after 026. Run with inventory and task writers paused.
Use --apply to write into the local official database, or omit it to print the change counts.
"""
import argparse
import hashlib
import json
import re
import runpy
import subprocess
from collections import Counter
from pathlib import Path
from personnel_numbers import PersonnelNumbers, historical_numbers

ROOT = Path(__file__).resolve().parents[2]
MAP014 = ROOT / 'sql/mysql/compact/014-complete-three-digit-employee-numbers.sql'
CONSTRAINTS = ROOT / 'sql/mysql/compact/027-canonical-staff-numbers.sql'
QUOTA_RECEIPTS = ROOT / 'sql/mysql/compact/028-quota-receipt-staff-numbers.sql'


def compact(value):
    return json.dumps(value, ensure_ascii=False, separators=(',', ':'))


def sql(value):
    return 'NULL' if value is None else "CONVERT(X'" + str(value).encode().hex() + "' USING utf8mb4)"


def rows(read, table, columns, where='1'):
    fields = ','.join("'" + col + "'," + ('CAST(`' + col + '` AS CHAR)' if col.endswith('_json') else '`' + col + '`')
                      for col in columns.split())
    return [json.loads(line) for line in read('SELECT JSON_OBJECT(' + fields + ') FROM ' + table + ' WHERE ' + where).splitlines()]


def make_plan(read):
    directory = rows(read, 'employee', 'id employee_type employee_number')
    people = {int(e['id']): e['employee_number'] for e in directory}
    staff = PersonnelNumbers(historical_numbers(directory, MAP014.read_text()))
    users = {u['id']: u['username'] for u in rows(read, 'users', 'id username')}
    statements = ['SET NAMES utf8mb4;', 'DROP TEMPORARY TABLE IF EXISTS directory_guard;',
                  'CREATE TEMPORARY TABLE directory_guard(ok INT NOT NULL CHECK(ok=1));', 'START TRANSACTION;']
    counts = Counter()

    def change(table, row, edits, keys=('id',), version='version'):
        edits = {k: v for k, v in edits.items() if row[k] != v}
        if not edits:
            return
        pinned = list(keys) + list(edits) + ([version] if version else [])
        match = ' AND '.join('BINARY `' + k + '` <=> BINARY ' + sql(row[k]) for k in pinned)
        values = [k + '=' + sql(v) for k, v in edits.items()]
        if version:
            values.append(version + '=' + version + '+1')
        values.append('updated_at=updated_at')
        statements.extend(['UPDATE ' + table + ' SET ' + ','.join(values) + ' WHERE ' + match + ';',
                           'INSERT INTO directory_guard VALUES(ROW_COUNT()=1);'])
        counts[table if table != 'runtime_state' else row['namespace']] += 1

    def evidence(namespace, key, body):
        statements.append("INSERT INTO runtime_state(namespace,owner_id,scope_key,payload_json) VALUES(" +
                          sql(namespace) + ',0,' + sql(key) + ',' + sql(compact(body)) + ');')

    for r in rows(read,'device_usage','id version employee_id employee_number'):
        old = r['employee_number']
        if old in staff.aliases:
            number = staff.aliases[old]
            if r['employee_id'] is not None and people.get(r['employee_id']) != number:
                raise ValueError('Equipment receipt has conflicting personnel evidence')
            change('device_usage',r,{'employee_number':number})
    for table, fields in [('device_alert','ack_operator resolved_operator'),('detection_work_unit','remark decision_reason')]:
        for r in rows(read,table,'id version '+fields):
            change(table,r,{k:staff.text(r[k]) for k in fields.split()})

    reports = rows(read,'quality_report','id version report_id status task_id owner_user_id owner_username decider_user_id decider_username narrative source_json snapshot_sha256')
    reported = {r['task_id'] for r in reports}
    task_fields = {'review_remark':'reviewRemark', 'disposition_remark':'dispositionRemark', 'review_annotations_json':'reviewAnnotationsJson'}
    for r in rows(read,'detection_task','id version task_id '+' '.join(task_fields)):
        edits = {k:staff.text(r[k]) for k in ('review_remark','disposition_remark')}
        if r['review_annotations_json']:
            original = json.loads(r['review_annotations_json']); new = staff.fields(original)
            if original != new: edits['review_annotations_json'] = compact(new)
        edits = {k:v for k,v in edits.items() if r[k]!=v}
        if not edits:continue
        change('detection_task',r,edits)
        if r['task_id'] in reported:
            before = {task_fields[k]:r[k] for k in edits}
            before['version'] = r['version']
            # Read the exact stored representation, including MySQL's JSON serialization.
            after = ','.join(sql(task_fields[k]) + ',CAST(' + k + ' AS CHAR)' for k in edits)
            statements.append("INSERT INTO runtime_state(namespace,owner_id,scope_key,payload_json) SELECT 'REPORT_STAFF_RENUMBER',0,task_id," +
                              "JSON_OBJECT('before',CAST(" + sql(compact(before)) + " AS JSON),'after',JSON_OBJECT('version',version," + after +
                              ')) FROM detection_task WHERE id=' + str(r['id']) + ';')

    namespaces = "'DETECTION_RESULT_METADATA','DETECTION_UPLOAD_METADATA','FIELD_DISPATCH_TASK','TASK_STAGE','BATCH_STAGE'"
    for r in rows(read,'runtime_state','namespace owner_id scope_key revision state_code payload_json','namespace IN (' + namespaces + ')'):
        if r['namespace'] in ('TASK_STAGE','BATCH_STAGE') and r['state_code'] != 'ACTIVE':continue
        old=json.loads(r['payload_json']);new=staff.fields(old)
        if r['namespace']=='FIELD_DISPATCH_TASK' and old.get('employeeNumber') in staff.aliases:
            if new['employeeNumber'] != people.get(int(old['employeeId'])):raise ValueError('Dispatch personnel mismatch')
        if old!=new:change('runtime_state',r,{'payload_json':compact(new)},('namespace','owner_id','scope_key'),'revision')

    capture_deltas={}
    for r in rows(read,'runtime_state','scope_key payload_json',"namespace='REPORT_CAPTURE_RENUMBER'"):
        d=json.loads(r['payload_json']);capture_deltas[r['scope_key']]=d
    for r in reports:
        edits={}
        for name,ident in [('owner_username','owner_user_id'),('decider_username','decider_user_id')]:
            if r[name] in staff.aliases:
                if users.get(r[ident])!=staff.aliases[r[name]]:raise ValueError('Report account mismatch')
                edits[name]=users[r[ident]]
        original=json.loads(r['source_json']); source=staff.fields(original); delta=capture_deltas.get(r['task_id'])
        if 'deviceName' in source and not re.fullmatch(r'CAM-(?!000)[0-9]{3}',str(source['deviceName'])):
            source['deviceName']=(delta['after']['deviceName'] if delta and delta['before']['deviceName']==source['deviceName'] else None)
        narrative=staff.text(r['narrative'])
        if r['status']=='DRAFT' and r['snapshot_sha256'] is None:
            if original!=source:edits['source_json']=compact(source)
            if narrative!=r['narrative']:edits['narrative']=narrative
        else:
            display={}
            if original!=source:display.update(source=source,sourceHash=hashlib.sha256(r['source_json'].encode()).hexdigest())
            if narrative!=r['narrative']:display.update(narrative=narrative,narrativeHash=hashlib.sha256(r['narrative'].encode()).hexdigest())
            if display:
                existing=read("SELECT payload_json FROM runtime_state WHERE namespace='REPORT_DIRECTORY_DISPLAY' AND owner_id=0 AND scope_key="+sql(r['report_id']))
                if not existing:evidence('REPORT_DIRECTORY_DISPLAY',r['report_id'],display);counts['reportDisplay']+=1
                elif json.loads(existing)!=display:raise ValueError('Report display differs from prior migration')
        change('quality_report',r,edits)

    for r in rows(read,'workflow_instance','id kind owner_user_id mcp_owner_username payload_json result_json result_sha256',"kind IN ('MCP_INSTALL_JOB','CONVERSATION_INPUT','LLM_QUOTA_APPLICATION') OR kind LIKE 'WORKBENCH\\_%'"):
        edits={}
        if r['mcp_owner_username'] in staff.aliases:
            owner=users.get(r['owner_user_id'])
            if owner!=staff.aliases[r['mcp_owner_username']]:raise ValueError('MCP owner mismatch')
            edits['mcp_owner_username']=owner
        for col in ('payload_json','result_json'):
            if r[col]:
                original=json.loads(r[col]);new=staff.fields(original)
                if original!=new:edits[col]=compact(new)
        if r['kind'] == 'LLM_QUOTA_APPLICATION' and 'result_json' in edits:
            original_digest = hashlib.sha256(r['result_json'].encode('utf-8')).hexdigest()
            if original_digest != r['result_sha256']:
                raise ValueError('Quota decision receipt differs from its recorded digest')
            edits['result_sha256'] = hashlib.sha256(edits['result_json'].encode('utf-8')).hexdigest()
        change('workflow_instance',r,edits,version=None)
    statements+=['COMMIT;','DROP TEMPORARY TABLE directory_guard;',CONSTRAINTS.read_text(),QUOTA_RECEIPTS.read_text()]
    return '\n'.join(statements),dict(counts)


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--apply',action='store_true');args=parser.parse_args()
    read=runpy.run_path(str(ROOT/'script/local/backfill-oss-stage-folders.py'))['local_sql']
    plan,counts=make_plan(read)
    if args.apply:
        subprocess.run(['docker','exec','-i','doorhandle-lab-340e254220','sh','-c',
                        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot --default-character-set=utf8mb4 "$1"',
                        'mysql','doorhandle_compact_candidate_340e254220'],input=plan.encode(),check=True)
    print(json.dumps(counts,ensure_ascii=False))
