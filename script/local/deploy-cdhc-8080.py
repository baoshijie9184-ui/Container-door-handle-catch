"""Deploy the fixed CDHC archive candidate to the existing local 8080 stack.

Receipts and private recovery inputs live in work/oss-cdhc-8080. After any new
writer starts, recovery is a forward fix on this database, never an old writer.
"""
from pathlib import Path
from urllib.request import build_opener, ProxyHandler
from urllib.error import HTTPError
import gzip
import hashlib
import json
import os
import re
import shutil
import subprocess
import tempfile
import time
import sys

root = Path(__file__).resolve().parents[2]
three_digits = '--three-digits' in sys.argv
personnel = '--personnel' in sys.argv
profile_approval = '--profile-approval' in sys.argv
profile_workflow = '--profile-workflow' in sys.argv
employee_creator = '--employee-creator' in sys.argv
agent_flow = '--agent-flow' in sys.argv
task_numbers = '--task-numbers' in sys.argv
independent_review = '--independent-review' in sys.argv
owner_layout = '--oss-owner-layout' in sys.argv
batch_stages = '--batch-stages' in sys.argv
assert sum((personnel,three_digits,profile_approval,profile_workflow,employee_creator,agent_flow,task_numbers,independent_review,owner_layout,batch_stages))<=1, 'Choose one deployment scope'
here = root / ('work/batch-stage-8080' if batch_stages else 'work/oss-owner-layout-8080' if owner_layout else 'work/independent-verification-8080' if independent_review else 'work/task-numbers-8080' if task_numbers else 'work/agent-business-flow-8080' if agent_flow else 'work/employee-creator-8080' if employee_creator else 'work/personnel-workflow-8080' if profile_workflow else 'work/personal-profile-8080' if profile_approval else 'work/personnel-management-8080' if personnel else 'work/employee-three-digit-8080' if three_digits else 'work/oss-cdhc-8080')
private = here / 'private'
compose = root / 'work/single-local-8080/main'
schema = 'doorhandle_compact_candidate_340e254220'
mysql = 'doorhandle-lab-340e254220'
pins = {
 'backend': (root/'work/higress-otel/private/edge.env','LOCAL_BACKEND_IMAGE','backend.iid'),
 'nginx': (root/'work/single-local-8080/private/main-candidate.env','LOCAL_WEB_IMAGE','web.iid'),
 'detection-worker': (root/'work/single-local-8080/private/main-candidate.env','MAIN_DETECTION_WORKER_IMAGE','worker.iid')
}
def command(*args):
 return subprocess.check_output(args,text=True,cwd=root).strip()
def config():
 return json.loads(command(compose,'config','--format','json'))
def sql(query):
 return command('docker','exec',mysql,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --protocol=socket -uroot -BN --default-character-set=utf8mb4 "$1" -e "$2"','mysql-cli',schema,query)
def replace(path,data):
 with tempfile.NamedTemporaryFile(dir=path.parent,delete=False) as f:
  f.write(data);f.flush();os.fsync(f.fileno())
 os.chmod(f.name,0o600);os.replace(f.name,path)
def backup():
 target=private/f'database-before-{time.time_ns()}.sql.gz'
 args=['docker','exec',mysql,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump --protocol=socket -uroot --single-transaction --skip-lock-tables --no-tablespaces --set-gtid-purged=OFF "$1"','mysql-cli',schema]
 with gzip.open(target,'wb') as out,subprocess.Popen(args,stdout=subprocess.PIPE) as process:
  shutil.copyfileobj(process.stdout,out)
  if process.wait(): raise RuntimeError('Database backup failed')
 assert target.stat().st_size>4096
 return {'file':target.name,'sha256':hashlib.sha256(target.read_bytes()).hexdigest()}
def available():
 opener=build_opener(ProxyHandler({}))
 for attempt in range(40):
  try:
   for path in ('/','/agent-ui/'):
    with opener.open('http://127.0.0.1:8080'+path,timeout=4) as response: assert response.status==200
   try:
    opener.open('http://127.0.0.1:8080/api/auth/check',timeout=4)
   except HTTPError as error: assert error.code in (401,403)
   return
  except (OSError,AssertionError): time.sleep(1)
 raise RuntimeError('8080 is not ready')

def main():
 revision=(here/'revision').read_text().strip()
 assert command('git','rev-parse','HEAD')==revision
 assert not command('git','status','--porcelain=v1')
 checks=json.loads((here/'verification.json').read_text())
 assert checks['revision']==revision and checks['passed'] is True
 initial=config();assert initial['name']=='doorhandle-monolith'
 assert schema in initial['services']['backend']['environment']['DB_URL']
 assert initial['services']['nginx']['ports']==[{'mode':'ingress','host_ip':'127.0.0.1','target':80,'published':'8080','protocol':'tcp'}]
 assert not initial['services'].get('higress',{}).get('ports'), 'AI gateway must remain private'
 busy=sql("SELECT (SELECT COUNT(*) FROM agent_run WHERE active_slot IS NOT NULL)+(SELECT COUNT(*) FROM agent_connector WHERE status='INSTALLING')+(SELECT COUNT(*) FROM workflow_instance WHERE (kind='DETECTION_DISPATCH' AND status IN ('PENDING','SENDING')) OR (kind='DETECTION_WORKER' AND status IN ('RUNNING','CLAIMED','PROCESSING')))")
 assert busy=='0','等待已有业务执行进入终态'
 assert sql("SELECT COUNT(*) FROM detection_task WHERE status='UPLOADING' AND source_oss_prefix LIKE 'detection/%'")=='0','旧上传须先完成再切换写入目录'
 assert sql("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='detection_task' AND COLUMN_NAME='review_annotations_json'")=='1'
 prior={};desired={};old={};candidate={}
 for name,(path,key,iid) in pins.items():
  old[name]=command('docker','inspect','doorhandle-monolith-'+name+'-1','--format','{{.Image}}')
  assert initial['services'][name]['image']==old[name]
  image=(here/iid).read_text().strip();assert re.fullmatch(r'sha256:[0-9a-f]{64}',image)
  assert command('docker','image','inspect',image,'--format','{{.Id}}')==image
  if name=='nginx':
   template=command('docker','run','--rm','--network','none','--entrypoint','cat',image,'/etc/nginx/templates/default.conf.template')
   assert template==(root/'deploy/nginx/nginx.monolith.conf').read_text().strip(),'8080 requires the monolith Nginx upstream configuration'
  candidate[name]=image
  prior.setdefault(path,path.read_bytes());desired.setdefault(path,prior[path])
  before=f'{key}={old[name]}'.encode();assert desired[path].splitlines().count(before)==1
  desired[path]=desired[path].replace(before,f'{key}={image}'.encode(),1)
 layout=root/'work/single-local-8080/main.local.yml'
 prior[layout]=layout.read_bytes()
 assert prior[layout].count('detection/图片上传/'.encode())==2 or prior[layout].count(b'CDHC/')==2
 desired[layout]=prior[layout].replace('detection/图片上传/'.encode(),b'CDHC/')
 if task_numbers or independent_review or owner_layout or batch_stages:
  migration=root/'sql/mysql/compact'/('019-independent-verification.sql' if independent_review else '018-task-stage-numbers.sql')
  if owner_layout:
   migration=private/'migration.sql'
   staged=json.loads((here/'stage.json').read_text())
   plan=json.loads((private/'plan.json').read_text())
   assert staged['revision']==revision and staged['metadataVerified']==len(plan['records']) and staged['migrationSha256']==plan['migrationSha256']
  if batch_stages:
   migration=private/'migration.sql'
   plan=json.loads((private/'plan.json').read_text())
   assert plan['migrationSha256']==hashlib.sha256(migration.read_bytes()).hexdigest()
  verified=json.loads((here/'mysql-verification.json').read_text())
  assert verified['passed'] and verified['revision']==revision and verified['migrationSha256']==hashlib.sha256(migration.read_bytes()).hexdigest()
  if batch_stages:
   subprocess.run([sys.executable,'script/local/migrate-batch-stage-numbers.py','precopy'],cwd=root,check=True)
  # Stop request ingress and both writers before reserving historical sequence numbers.
  subprocess.run([compose,'stop','nginx','backend','detection-worker'],cwd=root,check=True)
  archive_started=False
  try:
   assert sql("SELECT COUNT(*) FROM workflow_instance WHERE (kind='DETECTION_DISPATCH' AND status IN ('PENDING','SENDING')) OR (kind='DETECTION_WORKER' AND status IN ('RUNNING','CLAIMED','PROCESSING'))")=='0'
   if owner_layout:
    assert int(sql("SELECT COUNT(*) FROM runtime_state WHERE namespace='TASK_STAGE'"))==len(plan['records']), 'Stage ledger changed during cutover'
    assert sql("SELECT COUNT(*) FROM detection_task WHERE status='UPLOADING' AND source_oss_prefix REGEXP '^CDHC/(员工|主管)/上传图片/'")=='0'
   if batch_stages:
    assert int(sql("SELECT COUNT(*) FROM runtime_state WHERE namespace='TASK_STAGE'"))==len(plan['numbers'])
    assert sql("SELECT COUNT(*) FROM runtime_state WHERE namespace='OSS_UPLOAD_RESERVATION'")=='0'
    assert sql("SELECT COUNT(*) FROM detection_task WHERE status='UPLOADING' AND source_oss_prefix LIKE 'CDHC/%'")=='0'
   snapshot=backup()
   if batch_stages:
    subprocess.run([sys.executable,'script/local/migrate-batch-stage-numbers.py','baseline'],cwd=root,check=True)
    archive_started=True
    subprocess.run([sys.executable,'script/local/migrate-batch-stage-numbers.py','install'],cwd=root,check=True)
   subprocess.run(['docker','exec','-i',mysql,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --protocol=socket -uroot -BN --default-character-set=utf8mb4 "$1"','mysql-cli',schema],cwd=root,input=migration.read_bytes(),check=True)
   snapshot['migrationSha256']=hashlib.sha256(migration.read_bytes()).hexdigest()
  except BaseException:
   if archive_started:
    subprocess.run([sys.executable,'script/local/migrate-batch-stage-numbers.py','restore'],cwd=root,check=True)
   subprocess.run([compose,'up','-d','--no-build','--no-deps','--pull','never','detection-worker','backend','nginx'],cwd=root,check=True)
   raise
 else: snapshot=backup()
 if profile_approval or employee_creator:
  migration=root/('sql/mysql/compact/017-employee-creator.sql' if employee_creator else 'sql/mysql/compact/016-personal-profile-approval.sql')
  verified=json.loads((here/'mysql-verification.json').read_text())
  assert verified['passed'] and verified['revision']==revision and verified['migrationSha256']==hashlib.sha256(migration.read_bytes()).hexdigest()
  subprocess.run(['docker','exec','-i',mysql,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --protocol=socket -uroot -BN --default-character-set=utf8mb4 "$1"','mysql-cli',schema],cwd=root,input=migration.read_bytes(),check=True)
  assert sql("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='workflow_instance' AND COLUMN_NAME='profile_pending_employee'")=='1'
  if employee_creator:
   assert sql("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='employee' AND COLUMN_NAME IN ('created_by_user_id','created_by_username','created_by_employee_number','created_by_name')")=='4'
   assert sql("SELECT COUNT(*) FROM information_schema.triggers WHERE trigger_schema=DATABASE() AND trigger_name='compact_employee_creator_immutable'")=='1'
  snapshot['migrationSha256']=hashlib.sha256(migration.read_bytes()).hexdigest()
 elif not personnel and not profile_workflow and not agent_flow and not task_numbers and not independent_review and not owner_layout and not batch_stages:
  migration=root/'sql/mysql/compact'/('013-three-digit-employee-numbers.sql' if three_digits else '012-detection-employee-numbers.sql')
  subprocess.run(['docker','exec','-i',mysql,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --protocol=socket -uroot -BN --default-character-set=utf8mb4 "$1"','mysql-cli',schema],cwd=root,input=migration.read_bytes(),check=True)
  assert sql("SELECT COUNT(*) FROM employee WHERE "+("employee_number REGEXP '^(SUP|DET|EMP|COL|MNT)-0[0-9]{3}$'" if three_digits else "employee_type='DETECTION' AND employee_number NOT LIKE 'DET-%'"))=='0'
  assert sql("SELECT COUNT(*) FROM users u JOIN employee e ON e.id=u.employee_id WHERE e.employee_type='DETECTION' AND u.username LIKE 'EMP-%'")=='0'
  snapshot['migrationSha256']=hashlib.sha256(migration.read_bytes()).hexdigest()
 if three_digits:
  credentials=root/'work/test-access/credentials-8080.txt'
  contents=credentials.read_bytes()
  replace(private/'browser-credentials-before.txt',contents)
  for old_name,new_name in ((b'SUP-0001',b'SUP-001'),(b'DET-0001',b'DET-001')):
   contents=contents.replace(b'_USERNAME='+old_name,b'_USERNAME='+new_name)
  replace(credentials,contents)
 for index,(path,data) in enumerate(prior.items()): replace(private/f'configuration-before-{index}',data)
 started=False
 try:
  for path,data in desired.items(): replace(path,data)
  updated=config()
  for name,before in initial['services'].items():
   expected=json.loads(json.dumps(before))
   if name in candidate: expected['image']=candidate[name]
   if name=='backend': expected['environment']['ALIYUN_OSS_WRITEPREFIX']='CDHC/'
   if name=='detection-worker': expected['environment']['DETECTION_OSS_WRITE_PREFIX']='CDHC/'
   assert updated['services'][name]==expected,name
  # No active work; update the reader/worker first so all new backend events are supported.
  for name in ('detection-worker','backend','nginx'):
   if initial['services'][name]==updated['services'][name] and not (task_numbers or independent_review or owner_layout or batch_stages): continue
   started=True
   subprocess.run([compose,'up','-d','--no-build','--no-deps','--pull','never','--wait','--wait-timeout','150',name],cwd=root,check=True)
   assert command('docker','inspect','doorhandle-monolith-'+name+'-1','--format','{{.Image}} {{.State.Health.Status}}')==candidate[name]+' healthy'
  available()
 except BaseException:
  if not started:
   for path,data in prior.items(): replace(path,data)
  (here/'deployment-failure.json').write_text(json.dumps({'revision':revision,'writerStartAttempted':started,'backup':snapshot,'recovery':'forward-fix-on-same-database'},indent=2))
  raise
 receipt={'revision':revision,'status':'healthy','site':'http://127.0.0.1:8080','images':candidate,'priorImages':old,'backup':snapshot,'schemaChanged':profile_approval or employee_creator or task_numbers or batch_stages,'batchStageNumbers':batch_stages,'ossOwnerLayout':owner_layout,'independentReviewBackfill':independent_review,'historicalKeysPreserved':True}
 (here/'deployment.json').write_text(json.dumps(receipt,indent=2)+'\n');print(json.dumps(receipt))

if __name__=='__main__': main()
