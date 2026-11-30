#!/usr/bin/env python3
"""Create zero-byte OSS directory markers for the complete local stage ledger."""
import argparse
from collections import Counter
import json
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[2]
OUTPUT = ROOT / 'work/independent-verification-8080'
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
SELECT JSON_OBJECT('number',st.number,'parent',st.parent,'userId',u.id,'role',u.role,
                   'employee',e.employee_number,'type',e.employee_type,
                   'reviewed',IF(st.payload_json->>'$.snapshot.reviewStatus'='REVIEWED',1,0))
FROM stages st LEFT JOIN users u ON u.id=st.actor_id LEFT JOIN employee e ON e.id=u.employee_id
ORDER BY st.number
"""


def manifest():
    rows = subprocess.check_output([
        'docker', 'exec', 'doorhandle-lab-340e254220', 'sh', '-c',
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --protocol=socket -uroot -BNr --default-character-set=utf8mb4 "$1" -e "$2"',
        'mysql', 'doorhandle_compact_candidate_340e254220', LEDGER_SQL], text=True).splitlines()
    records = {record['number']: record for record in map(json.loads, rows)}
    if not records or len(rows) != len(records):
        raise ValueError('Stage ledger is empty or ambiguous')
    keys = {}
    for number, record in records.items():
        if not re.fullmatch(r'(SC|JC|JY)-[0-9]{3,}', number):
            raise ValueError('Invalid stage number')
        stage = number[:2]
        chain = [number]
        for expected in {'SC': (), 'JC': ('SC',), 'JY': ('JC', 'SC')}[stage]:
            parent = records[chain[0]]['parent']
            if not parent and expected == 'SC':
                break  # Some historical direct runs have no separate upload record.
            if parent not in records or parent[:2] != expected:
                raise ValueError(f'Missing {expected} parent for {chain[0]}')
            chain.insert(0, parent)
        if records[chain[0]]['parent'] is not None:
            raise ValueError(f'Unexpected parent for {chain[0]}')
        uid, employee = record['userId'], record['employee']
        if uid is None:
            role = '待归档'
            operator = '待校验' if stage == 'JY' and not record['reviewed'] else '操作人待核实'
        else:
            role = '主管' if (record['type'] == 'SUPERVISOR' or
                             (not employee and record['role'] in ('SUPERVISOR', 'ADMIN'))) else '员工'
            if employee and not re.fullmatch(r'(SUP|DET|COL|MNT)-[0-9]{3,}', employee):
                raise ValueError(f'Invalid employee number for {number}')
            operator = employee or f'历史账号-{int(uid):03d}'
        keys[number] = '/'.join(['CDHC', role, STAGES[stage], operator, *chain, ''])
    return keys


# Run with the installed worker SDK, private transport and existing business write identity.
WRITE_MARKERS = r"""
import json, sys, re
from concurrent.futures import ThreadPoolExecutor
from threading import local
from time import sleep
import oss2
from kafka_settings import KafkaWorkerSettings
from kafka_detection_worker import create_oss_bucket, folder_source_bucket

settings=KafkaWorkerSettings.from_env()
writer=create_oss_bucket(settings)
reader=folder_source_bucket(writer)
if writer.bucket_name!='handlecatchs' or reader.bucket_name!=writer.bucket_name:
    raise RuntimeError('目录写入目标与正式图片桶不一致')
keys=set(json.load(sys.stdin))
pattern=r'CDHC/(?:主管|员工|待归档)/(?:上传图片|检测图片|质检图片)/(?:(?:SUP|DET|COL|MNT|历史账号)-[0-9]{3,}|待校验|操作人待核实)/(?:(?:SC|JC|JY)-[0-9]{3,}/){1,3}'
if not keys or not all(re.fullmatch(pattern,key) for key in keys):
    raise ValueError('Invalid stage marker')
def inventory():
    return {obj.key:(obj.size,obj.etag) for obj in oss2.ObjectIterator(reader,prefix='CDHC/',max_keys=1000)}
before=inventory()
if any(before[k][0] for k in keys & before.keys()):
    raise ValueError('Existing directory marker contains data')
thread=local()
def create(key):
    if not hasattr(thread,'bucket'):
        thread.bucket=create_oss_bucket(settings)
    for attempt in range(3):
        try:
            thread.bucket.put_object(key,b'',headers={'x-oss-forbid-overwrite':'true'})
            return
        except oss2.exceptions.ServerError as err:
            if err.status==409 and err.code=='FileAlreadyExists':
                return
            if err.status not in (429,500,502,503,504) or attempt==2:
                raise RuntimeError('OSS PutObject '+str(err.status)+' '+str(err.code)) from None
        except oss2.exceptions.RequestError:
            if attempt==2:
                raise RuntimeError('OSS directory transport unavailable') from None
        sleep(attempt+1)
with ThreadPoolExecutor(max_workers=6) as pool:
    for _ in pool.map(create,sorted(keys-before.keys())): pass
after=inventory()
if any(k not in after or after[k][0]!=0 for k in keys):
    raise RuntimeError('Incomplete OSS marker readback')
if any(after.get(k)!=value for k,value in before.items()):
    raise RuntimeError('A pre-existing OSS object changed during readback')
print(json.dumps({'bucket':reader.bucket_name,'expected':len(keys),'alreadyPresent':len(keys & before.keys()),
                  'added':len(keys-before.keys()),'verified':len(keys),'originalObjectsVerified':len(before)},ensure_ascii=False))
"""


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--apply', action='store_true', help='Create and read back missing OSS markers')
    args = parser.parse_args()
    keys = manifest()
    OUTPUT.mkdir(parents=True, exist_ok=True)
    ordered = sorted(keys, key=lambda number: (list(STAGES).index(number[:2]), int(number[3:])))
    receipt = {'counts': dict(Counter(n[:2] for n in keys)), 'unassigned': sum('/待归档/' in k for k in keys.values())}
    if args.apply:
        result = subprocess.run(['docker', 'exec', '-i', 'doorhandle-monolith-detection-worker-1',
                                 'python', '-c', WRITE_MARKERS], input=json.dumps(list(keys.values())), text=True,
                                check=True, stdout=subprocess.PIPE)
        receipt.update(json.loads(result.stdout))
        (OUTPUT / 'OSS目录清单.txt').write_text(''.join(f'{n}\t{keys[n]}\n' for n in ordered), encoding='utf-8')
        (OUTPUT / 'oss-readback.json').write_text(json.dumps(receipt,ensure_ascii=False,indent=2)+'\n')
    print(json.dumps(receipt,ensure_ascii=False))


if __name__ == '__main__':
    main()
