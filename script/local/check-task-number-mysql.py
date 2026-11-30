#!/usr/bin/env python3
"""Verify employee creator DDL and real service flows on a disposable local MySQL snapshot."""
from pathlib import Path
import gzip
import hashlib
import json
import re
import secrets
import shutil
import subprocess
import sys
import time
import uuid
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[2]
INDEPENDENT='--independent-review' in sys.argv
OWNER_LAYOUT='--oss-owner-layout' in sys.argv
BATCH_STAGES='--batch-stages' in sys.argv
HERE=ROOT/('work/batch-stage-8080' if BATCH_STAGES else 'work/oss-owner-layout-8080' if OWNER_LAYOUT else 'work/independent-verification-8080' if INDEPENDENT else 'work/task-numbers-8080')
SOURCE='doorhandle-lab-340e254220'
SCHEMA='doorhandle_compact_candidate_340e254220'
MIGRATION=ROOT/'sql/mysql/compact'/('019-independent-verification.sql' if INDEPENDENT else '018-task-stage-numbers.sql')

if OWNER_LAYOUT or BATCH_STAGES:
    MIGRATION=HERE/'private/migration.sql'

def command(*args):return subprocess.check_output(args,cwd=ROOT,text=True).strip()

def main():
    revision=command('git','rev-parse','HEAD')
    assert not command('git','status','--porcelain') and (HERE/'revision').read_text().strip()==revision
    token=uuid.uuid4().hex[:12];name='doorhandle-stages-'+token;network=name+'-net';database='stage_verify_'+token
    image=command('docker','inspect',SOURCE,'--format','{{.Image}}')
    snapshot=HERE/('private/stage-input-'+revision[:12]+'.sql.gz')
    with gzip.open(snapshot,'wb') as output,subprocess.Popen(['docker','exec',SOURCE,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump --protocol=socket -uroot --single-transaction --skip-lock-tables --no-tablespaces --set-gtid-purged=OFF "$1"','mysql',SCHEMA],stdout=subprocess.PIPE) as process:
        shutil.copyfileobj(process.stdout,output);assert process.wait()==0
    snapshot.chmod(0o600)
    def sql(statement,db=database,check=True):
        result=subprocess.run(['docker','exec','-i',name,'mysql','--protocol=socket','-uroot','-BN','-r','--default-character-set=utf8mb4',db],input=statement,text=True,capture_output=True)
        if check and result.returncode:raise RuntimeError(result.stderr)
        return result.stdout.strip() if check else result
    def facts():
        tables=sql("SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE() AND table_type='BASE TABLE' ORDER BY table_name").splitlines()
        assert len(tables)==29
        result={}
        for table in tables:
            assert re.fullmatch('[a-z_]+',table)
            columns=sql("SELECT column_name FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='"+table+"' AND column_name NOT IN ('upload_number','detection_number','verification_number') AND extra NOT LIKE '%VIRTUAL GENERATED%' AND extra NOT LIKE '%STORED GENERATED%' ORDER BY ordinal_position").splitlines()
            if INDEPENDENT and table=='detection_task':
                mutable={'assignee','assignee_user_id','assignee_identity_name','assigned_at','assigned_by_user_id',
                         'assigned_by_identity_name','assigned_to_revision','assignment_identity_revision','claim_candidate_ids',
                         'flow_status','version','updated_at'}
                reviewed=sql("SELECT SHA2(JSON_ARRAY("+','.join('HEX(CAST(`'+c+'` AS BINARY))' for c in columns)+"),256) FROM detection_task WHERE review_status='REVIEWED' ORDER BY id")
                result['concludedReviews']=hashlib.sha256(reviewed.encode()).hexdigest()
                columns=[c for c in columns if c not in mutable]
            if (OWNER_LAYOUT or BATCH_STAGES) and table=='detection_task':
                mutable={'source_oss_prefix','result_oss_prefix','result_json_oss_key','original_image_keys_json',
                         'preview_image_keys_json','review_annotations_json','defect_evidence_json','statistics_json','image_folder_name','version'}
                columns=[c for c in columns if c not in mutable]
            assert all(re.fullmatch('[a-z_][a-z0-9_]*',column) for column in columns)
            digest=sql('SELECT SHA2(JSON_ARRAY('+','.join('HEX(CAST(`'+column+'` AS BINARY))' for column in columns)+'),256) FROM `'+table+'`'+((" WHERE namespace NOT IN ('BATCH_STAGE','TASK_NUMBER_SEQUENCE','DETECTION_UPLOAD_METADATA','OSS_KEY_ALIAS','REPORT_SOURCE_RENUMBER')" if BATCH_STAGES else " WHERE namespace NOT IN ('TASK_STAGE','DETECTION_UPLOAD_METADATA','OSS_KEY_ALIAS')" if OWNER_LAYOUT else " WHERE namespace NOT IN ('TASK_STAGE','TASK_NUMBER_SEQUENCE')") if table=='runtime_state' else '')+' ORDER BY 1')
            result[table]=hashlib.sha256(digest.encode()).hexdigest()
        return result
    # A regular dedicated bridge is needed for host-network Maven to reach the
    # loopback-only published port; Docker internal bridges suppress publishing.
    subprocess.run(['docker','network','create','--label','io.doorhandle.task=task-numbers-8080',network],check=True,stdout=subprocess.DEVNULL)
    try:
        subprocess.run(['docker','run','-d','--name',name,'--network',network,'--label','io.doorhandle.task=task-numbers-8080',
                        '-p','127.0.0.1::3306','--tmpfs','/var/lib/mysql:rw,size=1024m','--env','MYSQL_ALLOW_EMPTY_PASSWORD=yes',image,'--innodb-buffer-pool-size=64m','--skip-log-bin'],check=True,stdout=subprocess.DEVNULL)
        for _ in range(50):
            ready=sql('SELECT @@skip_networking','mysql',False)
            if ready.returncode==0 and ready.stdout.strip()=='0':break
            time.sleep(1)
        else:raise RuntimeError('Disposable MySQL did not become ready')
        sql('CREATE DATABASE '+database+' CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci','mysql')
        with gzip.open(snapshot,'rt') as data:
            ddl=''.join(re.sub(r'DEFINER=`[^`]+`@`[^`]+`','DEFINER=CURRENT_USER',line) if line.startswith('/*!') else line for line in data)
            sql(ddl)
        before=facts();sql(MIGRATION.read_text());after=facts()
        (HERE/'migration-facts.json').write_text(json.dumps({'revision':revision,'before':before,'after':after,'changed':[k for k in before if before[k]!=after[k]]},indent=2))
        assert after==before,'Migration changed original business fields; inspect migration-facts.json'
        if INDEPENDENT:
            query="SELECT COUNT(*) FROM detection_task t JOIN runtime_state s ON s.namespace='TASK_STAGE' AND s.owner_id=t.id AND s.scope_key=t.detection_number JOIN users u ON u.id=CAST(s.payload_json->>'$.detectorUserId' AS UNSIGNED) WHERE t.review_status='PENDING' AND t.reviewed_at IS NULL AND t.flow_status IN ('PENDING_REVIEW','REVIEWING') AND (t.assignee_user_id=u.id OR (t.assignee_user_id IS NULL AND BINARY t.assignee=BINARY u.username))"
            conflicts=sql(query)
            assert conflicts=='0', f'{conflicts} pending self-assignments remain'
            assert sql("SELECT payload_json->>'$.detectorUserId' FROM runtime_state WHERE namespace='TASK_STAGE' AND scope_key='JC-312'")=='28'
            stable_sql="SELECT scope_key,revision,SHA2(payload_json,256) FROM runtime_state WHERE namespace='TASK_STAGE' ORDER BY scope_key"
            stable=sql(stable_sql)
        if OWNER_LAYOUT:
            plan=json.loads((HERE/'private/plan.json').read_text())
            assert int(sql("SELECT COUNT(*) FROM runtime_state WHERE namespace='OSS_KEY_ALIAS'"))==len(plan['aliases'])
            assert int(sql("SELECT COUNT(*) FROM detection_task WHERE source_oss_prefix REGEXP '^CDHC/(主管/SUP|员工/DET)-[0-9]{3}/SC/SC-[0-9]{3,}/images/$'"))==plan['changedTasks']
            assert sql("SELECT COUNT(*) FROM runtime_state WHERE namespace IN ('TASK_STAGE','DETECTION_UPLOAD_METADATA') AND state_code <=> 'ACTIVE' AND CAST(payload_json AS CHAR) REGEXP 'CDHC/(主管|员工)/(上传图片|检测图片|质检图片)/'")=='0'
            stable_sql="SELECT namespace,owner_id,scope_key,revision,SHA2(payload_json,256) FROM runtime_state WHERE namespace IN ('TASK_STAGE','DETECTION_UPLOAD_METADATA','OSS_KEY_ALIAS') ORDER BY namespace,owner_id,scope_key"
            stable=sql(stable_sql)
            version_sql='SELECT id,version,updated_at FROM detection_task ORDER BY id'
            versions=sql(version_sql)
        if BATCH_STAGES:
            plan=json.loads((HERE/'private/plan.json').read_text())
            current=dict(line.split('\t') for line in sql("SELECT payload_json->>'$.previousNumber',scope_key FROM runtime_state WHERE namespace='BATCH_STAGE'").splitlines())
            assert current==plan['numbers']
            assert sql("SELECT COUNT(*) FROM detection_task WHERE (upload_number IS NOT NULL AND detection_number IS NOT NULL AND SUBSTRING_INDEX(upload_number,'-',-1)<>SUBSTRING_INDEX(detection_number,'-',-1)) OR (verification_number IS NOT NULL AND verification_number<>CONCAT('JY',SUBSTRING(detection_number,3)))")=='0'
            assert sql("SELECT COUNT(*) FROM runtime_state WHERE namespace='BATCH_STAGE' AND scope_key='JY-161' AND current_ref='JC-161' AND payload_json->>'$.uploadNumber'='SC-161'")=='1'
            stable_sql="SELECT namespace,owner_id,scope_key,revision,counter_value,SHA2(payload_json,256) FROM runtime_state WHERE namespace IN ('BATCH_STAGE','TASK_STAGE','TASK_NUMBER_SEQUENCE','DETECTION_UPLOAD_METADATA','OSS_KEY_ALIAS','REPORT_SOURCE_RENUMBER') ORDER BY namespace,owner_id,scope_key"
            stable=sql(stable_sql)
            version_sql='SELECT id,version,updated_at FROM detection_task ORDER BY id'
            versions=sql(version_sql)
        numbers=sql('SELECT id,upload_number,detection_number,verification_number FROM detection_task ORDER BY id')
        sql(MIGRATION.read_text());assert facts()==before
        assert sql('SELECT id,upload_number,detection_number,verification_number FROM detection_task ORDER BY id')==numbers
        if INDEPENDENT or OWNER_LAYOUT or BATCH_STAGES:
            assert sql(stable_sql)==stable
        if OWNER_LAYOUT or BATCH_STAGES:
            assert sql(version_sql)==versions
        password=secrets.token_hex(24)
        sql("CREATE USER 'profile_verify'@'%' IDENTIFIED BY '"+password+"'; GRANT ALL ON "+database+".* TO 'profile_verify'@'%';",'mysql')
        port=int(command('docker','port',name,'3306/tcp').split(':')[-1])
        config=dict(scope='local-disposable-task-numbers',database=database,username='profile_verify',password=password,
                    url=f'jdbc:mysql://127.0.0.1:{port}/{database}?sslMode=DISABLED&allowPublicKeyRetrieval=true&serverTimezone=UTC',serverUuid=sql('SELECT @@server_uuid'))
        action_db='action_verify_'+token;action_password=secrets.token_hex(24)
        sql("CREATE DATABASE "+action_db+" CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci; CREATE USER 'stage_action_verify'@'%' IDENTIFIED BY '"+action_password+"'; GRANT ALL ON "+action_db+".* TO 'stage_action_verify'@'%';",'mysql')
        config['action']=dict(scope='local-disposable-task-number-actions',database=action_db,username='stage_action_verify',password=action_password,url=f'jdbc:mysql://127.0.0.1:{port}/{action_db}?sslMode=DISABLED&allowPublicKeyRetrieval=true&serverTimezone=UTC',serverUuid=config['serverUuid'])
        private=HERE/'private/mysql-test.json';private.write_text(json.dumps(config));private.chmod(0o600)
        subprocess.run(['docker','build','--network=host','-f',str(HERE/'Dockerfile.backend'),'--target','stage-mysql-reports',
                        '--build-arg','MAVEN_MIRROR_URL=https://maven.aliyun.com/repository/public','--build-arg','STAGE_CHECK_REVISION='+revision,
                        '--secret','id=stage_mysql,src='+str(private),'--output','type=local,dest='+str(HERE/'mysql-reports'),'.'],cwd=ROOT,check=True)
        counts={key:0 for key in ('tests','failures','errors','skipped')}
        reports=list((HERE/'mysql-reports').glob('TEST-*.xml'));assert reports
        for report in reports:
            root=ET.parse(report).getroot()
            for key in counts:counts[key]+=int(root.attrib.get(key,0))
        assert counts['tests']>=33 and counts['failures']==counts['errors']==counts['skipped']==0,counts
        receipt=dict(revision=revision,passed=True,migrationSha256=hashlib.sha256(MIGRATION.read_bytes()).hexdigest(),
                     migrationIdempotent=True,all29TablesBusinessFactsPreserved=True,mysql=counts,fixture=name,scope='local-disposable-task-numbers',numberedRows=len(numbers.splitlines()))
        (HERE/'mysql-verification.json').write_text(json.dumps(receipt,indent=2)+'\n');print(json.dumps(receipt))
    finally:
        # Preserve the owned fixture and terminal evidence even when an assertion fails.
        if sql('SELECT 1','mysql',False).returncode==0:
            terminal=HERE/('private/stage-terminal-'+revision[:12]+'.sql.gz')
            with gzip.open(terminal,'wb') as output,subprocess.Popen(['docker','exec',name,'mysqldump','--protocol=socket','-uroot','--single-transaction','--skip-lock-tables','--no-tablespaces','--set-gtid-purged=OFF',database],stdout=subprocess.PIPE) as process:
                shutil.copyfileobj(process.stdout,output)
                if process.wait()!=0:raise RuntimeError('Disposable MySQL evidence backup failed')
            terminal.chmod(0o600)
        subprocess.run(['docker','rm' ,'-f',name],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        subprocess.run(['docker','network','rm',network],check=True,stdout=subprocess.DEVNULL)


if __name__=='__main__': main()
