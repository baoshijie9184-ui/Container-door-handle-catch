#!/usr/bin/env python3
"""Materialize owner directories and upstream metadata from the official stage ledger."""
import argparse
from collections import Counter
import json
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[2]
OUTPUT = ROOT / 'work/oss-owner-layout-8080'
STAGES = {'SC': '上传图片', 'JC': '检测图片', 'JY': '质检图片'}

# Resolve each parent from the ledger's original link. An unperformed review has no operator.
LEDGER_SQL = """
WITH stages AS (
 SELECT s.scope_key number,s.current_ref parent,s.owner_id,s.payload_json,
        t.task_id,t.upload_number,t.detection_number,t.verification_number,
        CASE s.payload_json->>'$.stage'
         WHEN 'SC' THEN COALESCE(t.created_user_id,creator.id)
         WHEN 'JC' THEN CAST(s.payload_json->>'$.detectorUserId' AS UNSIGNED)
         WHEN 'JY' THEN CASE WHEN s.payload_json->>'$.snapshot.reviewStatus'='REVIEWED'
                              AND NULLIF(s.payload_json->>'$.snapshot.reviewedAt','null') IS NOT NULL
                    THEN COALESCE(IF(s.scope_key=t.verification_number,t.reviewer_user_id,NULL),reviewer.id) END
        END AS actor_id
 FROM runtime_state s JOIN detection_task t ON t.id=s.owner_id
 LEFT JOIN users creator ON BINARY creator.username=BINARY (s.payload_json->>'$.snapshot.createdBy')
 LEFT JOIN users reviewer ON BINARY reviewer.username=BINARY (s.payload_json->>'$.snapshot.reviewer')
 WHERE s.namespace='TASK_STAGE'
)
SELECT JSON_OBJECT('taskId',st.task_id,'number',st.number,'parent',st.parent,'userId',u.id,'role',u.role,
                   'employee',e.employee_number,'type',e.employee_type,
                   'reviewed',IF(st.payload_json->>'$.snapshot.reviewStatus'='REVIEWED',1,0))
FROM stages st LEFT JOIN users u ON u.id=st.actor_id LEFT JOIN employee e ON e.id=u.employee_id
ORDER BY st.number
"""


def local_sql(statement):
    return subprocess.check_output([
        'docker', 'exec', 'doorhandle-lab-340e254220', 'sh', '-c',
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --protocol=socket -uroot -BNr --default-character-set=utf8mb4 "$1" -e "$2"',
        'mysql', 'doorhandle_compact_candidate_340e254220',statement],text=True).strip()


def stage_records(sql=local_sql, namespace='BATCH_STAGE'):
    if namespace not in ('TASK_STAGE','BATCH_STAGE'): raise ValueError('Invalid stage ledger')
    rows = sql(LEDGER_SQL.replace("'TASK_STAGE'","'"+namespace+"'")).splitlines()
    records = {record['number']: record for record in map(json.loads, rows)}
    if not records or len(rows) != len(records):
        raise ValueError('Stage ledger is empty or ambiguous')
    result = {}
    for number, record in records.items():
        if not re.fullmatch(r'(?:SC|(?:JC|JY)(?:-R(?!1-)[1-9][0-9]{0,5})?)-[0-9]{3,}', number):
            raise ValueError('Invalid stage number')
        stage = number[:2]
        chain = [number]
        for expected in {'SC': (), 'JC': ('SC',), 'JY': ('JC', 'SC')}[stage]:
            parent = records[chain[0]]['parent']
            if not parent and expected == 'SC':
                break
            if parent not in records or parent[:2] != expected:
                raise ValueError(f'Missing {expected} parent for {chain[0]}')
            chain.insert(0, parent)
        if records[chain[0]]['parent'] is not None:
            raise ValueError(f'Unexpected parent for {chain[0]}')
        uid, employee = record['userId'], record['employee']
        if uid is None:
            role = '待归档'
            folder = '待校验' if stage == 'JY' and not record['reviewed'] else '操作人待核实'
        else:
            role = '主管' if (record['type'] == 'SUPERVISOR' or
                             (not employee and record['role'] in ('SUPERVISOR', 'ADMIN'))) else '员工'
            if employee and not re.fullmatch(r'(SUP|DET|COL|MNT)-[0-9]{3}', employee):
                raise ValueError(f'Invalid employee number for {number}')
            folder = employee or f'历史账号-{int(uid):03d}'
        doc = {'schemaVersion':1, 'taskId':record['taskId'], 'stage':STAGES[stage],
               'operator':{'role':role,'userId':uid,'employeeNumber':employee} if uid is not None else None}
        for short, field in [('SC','uploadNumber'),('JC','detectionNumber'),('JY','verificationNumber')]:
            if short==stage or short=='SC' or (short=='JC' and stage=='JY'):
                doc[field]=next((value for value in chain if value.startswith(short+'-')),None)
        result[number]={'prefix':f'CDHC/{role}/{folder}/{stage}/{number}/','document':doc}
    return result


def owner_directories(records,sql=local_sql):
    owners={row['prefix'].rsplit('/',3)[0] for row in records.values() if not row['prefix'].startswith('CDHC/待归档/')}
    for line in sql("SELECT employee_type,employee_number FROM employee WHERE employee_type IN ('SUPERVISOR','DETECTION') AND status<>'RESIGNED'").splitlines():
        kind,number=line.split('\t')
        if not re.fullmatch('SUP-[0-9]{3}' if kind=='SUPERVISOR' else 'DET-[0-9]{3}',number):
            raise ValueError('Invalid roster owner')
        owners.add('CDHC/'+('主管' if kind=='SUPERVISOR' else '员工')+'/'+number)
    return sorted(owner+'/'+stage+'/' for owner in owners for stage in STAGES)


def remote(operation, data=None):
    source=(ROOT/'script/local/oss-owner-objects.py').read_text()
    cmd=['docker','exec','-i','doorhandle-monolith-detection-worker-1','python','-c',source,operation]
    result=subprocess.run(cmd,input=json.dumps(data or {},ensure_ascii=False),text=True,stdout=subprocess.PIPE,check=True)
    return json.loads(result.stdout)


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--apply',action='store_true')
    args=parser.parse_args()
    records=stage_records()
    roots=owner_directories(records)
    result={'counts':dict(Counter(n[:2] for n in records)), 'ownerStageFolders':len(roots)}
    if args.apply:
        result.update(remote('ensure',{'records':records,'roots':roots}))
    print(json.dumps(result,ensure_ascii=False))


if __name__=='__main__':
    main()
