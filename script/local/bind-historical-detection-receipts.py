"""Bind read-only exports to an independent database backup and finish confirmed historical assignments."""
import argparse
import hashlib
import json
import os
import re
import subprocess
from pathlib import Path

from canonical_references import sha

FORMAL = 'doorhandle_compact_candidate_340e254220'
ARCHIVE_ID = re.compile(r'qr-(?:seed[0-9]+|mi-[0-9]+)-[0-9]+|RPT-DET_(?:SUP_[0-9]{8}_[0-9]+|FOLDER_S[0-9]+_ST[0-9]+_CHECKED)')
FROZEN = """SHA2(JSON_ARRAY(r.report_id,r.owner_user_id,r.task_id,r.title,r.narrative,r.source_json,r.source_sha256,
                 r.snapshot_sha256,r.version,r.status,r.submitted_at,r.decided_at,r.decider_user_id,r.decision_reason),256)"""


def db(schema, sql):
    if schema != FORMAL and not re.fullmatch(r'canonical_ref_[0-9a-f]{8}',schema):
        raise ValueError('Expected a local detection schema')
    args=['docker','exec','-i','doorhandle-lab-340e254220','sh','-c',
          'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot --protocol=socket --batch --skip-column-names --raw --default-character-set=utf8mb4 "$1"','db',schema]
    return subprocess.check_output(args,input=sql.encode()).decode().strip()


def quote(value):
    return "CONVERT(UNHEX('"+str(value).encode().hex()+"') USING utf8mb4) COLLATE utf8mb4_bin"


def archive_rows(schema):
    if schema==FORMAL:raise ValueError('Use the restored pre-migration backup as the independent source')
    sql="""SELECT JSON_OBJECT('report',r.report_id,'task',r.task_id,'title',r.title,'narrative',r.narrative,
          'source',r.source_json,'sourceHash',r.source_sha256,'snapshot',r.snapshot_sha256,'version',r.version,
          'owner',r.owner_user_id,'approver',r.decider_user_id,'decided',r.decided_at,'digest',"""+FROZEN+""")
          FROM quality_report r WHERE r.status='APPROVED' AND r.report_id NOT REGEXP '^qr-[a-f0-9-]{36}$' ORDER BY r.id;"""
    archived=[]
    for line in db(schema,sql).splitlines():
        r=json.loads(line)
        if not ARCHIVE_ID.fullmatch(r['report']):continue
        if not r['approver'] or not r['decided'] or json.loads(r['source']).get('taskId')!=r['task'] or sha(r['source'])!=r['sourceHash']:
            raise ValueError('Original approval or source binding unavailable: '+r['report'])
        if r['report'].startswith('RPT-'):
            valid=sha(r['title']+r['narrative']+r['sourceHash'])==r['snapshot']
        else:
            # The former personnel-directory migration advanced the row revision once.
            valid=any(sha(f"{r['report']}:{v}:{r['sourceHash']}")==r['snapshot'] for v in (r['version'],r['version']-1))
        if not valid:raise ValueError('Original snapshot digest mismatch: '+r['report'])
        archived.append({k:r[k] for k in ('report','owner','digest')})
    return archived


def apply(schema,area,proof):
    allocations=json.loads((area/'allocations.json').read_text())
    receipts=json.loads((area/'assigned.json').read_text())
    marker=json.loads((area/'plan.json').read_text())['objectPlan']
    if proof['objectPlan']!=marker:raise ValueError('Archive proof belongs to another migration')
    guard="INSERT INTO receipt_guard VALUES("
    lines=['CREATE TEMPORARY TABLE receipt_guard(ok INT NOT NULL CHECK(ok=1));','START TRANSACTION;',
           guard+"EXISTS(SELECT 1 FROM runtime_state WHERE namespace='CANONICAL_REFERENCE_RELEASE' AND scope_key='LOCAL' AND payload_json->>'$.objects'="+quote(marker)+'));']
    for r in proof['reports']:
        name,digest=quote(r['report']),quote(r['digest'])
        match='FROM quality_report r WHERE r.report_id='+name+' AND r.owner_user_id='+str(int(r['owner']))+" AND r.status='APPROVED' AND "+FROZEN+'='+digest
        lines.append(guard+'EXISTS(SELECT 1 '+match+' FOR UPDATE));')
        lines.append("INSERT INTO runtime_state(namespace,owner_id,scope_key,payload_json,state_code) SELECT 'REPORT_ARCHIVE_EXPORT',r.owner_user_id,r.report_id,JSON_OBJECT('rowSha256',"+digest+",'backupSha256',"+quote(proof['backupSha256'])+"),'VERIFIED' "+match+' ON DUPLICATE KEY UPDATE updated_at=runtime_state.updated_at;')
        lines.append(guard+"EXISTS(SELECT 1 FROM runtime_state WHERE namespace='REPORT_ARCHIVE_EXPORT' AND owner_id="+str(int(r['owner']))+' AND scope_key='+name+" AND state_code='VERIFIED' AND payload_json->>'$.rowSha256'="+digest+'));')
    for n,a in allocations.items():
        if a['stage']!='JY' or a['priorAssignee'] is not None:continue
        if receipts.get(n,{}).get('employee')!=a['employee'] or a['user']==a['detector']:
            raise ValueError('Missing confirmed independent allocation: '+n)
        target=quote(a['task']);user=str(int(a['user']))
        join=""" JOIN users u ON u.id="""+user+""" AND BINARY u.username=BINARY t.assignee AND u.enabled=1
                 JOIN employee e ON e.id=u.employee_id AND e.employee_type='DETECTION' AND e.status='ACTIVE'
                 JOIN runtime_state jc ON jc.namespace='BATCH_STAGE' AND jc.owner_id=t.id AND BINARY jc.scope_key=BINARY t.detection_number
                 JOIN runtime_state a ON a.namespace='ARCHIVE_CUSTODIAN' AND a.owner_id=t.id AND BINARY a.scope_key=BINARY t.verification_number
                 JOIN users boss ON boss.username='SUP-001' AND boss.role='SUPERVISOR' AND boss.enabled=1 """
        where=' WHERE t.task_id='+target+' AND t.verification_number='+quote(n)+' AND BINARY t.assignee=BINARY '+quote(a['employee'])+'''
                 AND t.assigned_at IS NOT NULL AND t.review_status='PENDING' AND t.flow_status='REVIEWING'
                 AND t.assignment_remark='历史待校验任务分派' AND (t.assignee_user_id IS NULL OR t.assignee_user_id=u.id)
                 AND (t.assigned_by_user_id IS NULL OR t.assigned_by_user_id=boss.id)
                 AND CAST(jc.payload_json->>'$.detectorUserId' AS UNSIGNED)<>u.id
                 AND CAST(a.payload_json->>'$.userId' AS UNSIGNED)=u.id'''
        lines.append(guard+'EXISTS(SELECT 1 FROM detection_task t '+join+where+' FOR UPDATE));')
        lines.append('UPDATE detection_task t '+join+' SET t.assignee_user_id=u.id,t.assignee_identity_name=u.username,t.assigned_by_user_id=boss.id,t.assigned_by_identity_name=boss.username,t.updated_at=t.updated_at'+where+';')
    # A published report may also name its upstream upload in the narrative.
    # The immutable report identifies the original parent and pins the display source hash.
    lines.append("""
        UPDATE runtime_state p JOIN quality_report r ON BINARY r.report_id=BINARY p.scope_key
        JOIN detection_task src ON BINARY src.task_id=BINARY JSON_UNQUOTE(JSON_EXTRACT(r.source_json,'$.sourceBatchId'))
        SET p.payload_json=JSON_SET(p.payload_json,'$.narrative',REPLACE(p.payload_json->>'$.narrative',
             CONCAT('原图批次 ',src.task_id),CONCAT('原图批次 ',src.upload_number))),p.revision=p.revision+1,p.updated_at=p.updated_at
        WHERE p.namespace='REPORT_DIRECTORY_DISPLAY' AND p.owner_id=0
          AND src.upload_number IS NOT NULL AND p.payload_json->>'$.narrativeHash'=SHA2(r.narrative,256)
          AND LOCATE(CONCAT('原图批次 ',src.task_id),p.payload_json->>'$.narrative')>0;
        """)
    lines.append('COMMIT;');db(schema,'\n'.join(lines))


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('phase',choices=('prepare','apply'));parser.add_argument('--directory',type=Path,required=True)
    parser.add_argument('--schema',required=True)
    args=parser.parse_args();area=args.directory;file=area/'imported-reports.json';os.umask(0o077)
    if args.phase=='prepare':
        with (area/'formal-before.sql.gz').open('rb') as source: digest=hashlib.file_digest(source,'sha256').hexdigest()
        proof={'backupSha256':digest,'objectPlan':json.loads((area/'plan.json').read_text())['objectPlan'],'reports':archive_rows(args.schema)}
        if file.exists() and json.loads(file.read_text())!=proof:raise ValueError('Stored archive proof changed')
        file.write_text(json.dumps(proof,ensure_ascii=False,indent=2))
    else:apply(args.schema,area,json.loads(file.read_text()))


if __name__=='__main__':main()
