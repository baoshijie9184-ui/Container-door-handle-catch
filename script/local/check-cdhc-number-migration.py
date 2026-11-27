"""Verify employee/account renaming on a private snapshot in a disposable, offline MySQL."""
from pathlib import Path
import gzip
import hashlib
import json
import re
import shutil
import subprocess
import time
import uuid

root=Path(__file__).resolve().parents[2]
here=root/'work/oss-cdhc-8080'
source='doorhandle-lab-340e254220'
schema='doorhandle_compact_candidate_340e254220'
name='doorhandle-cdhc-numbers-'+uuid.uuid4().hex[:10]
migration=root/'sql/mysql/compact/012-detection-employee-numbers.sql'

def output(*args): return subprocess.check_output(args,cwd=root,text=True).strip()
def query(sql,db='candidate',check=True):
 result=subprocess.run(['docker','exec','-i',name,'mysql','--protocol=socket','-uroot','-BN','-r','--default-character-set=utf8mb4',db],input=sql,text=True,capture_output=True,cwd=root)
 if check and result.returncode: raise RuntimeError(result.stderr)
 return result.stdout.strip() if check else result

def main():
 revision=(here/'revision').read_text().strip();assert output('git','rev-parse','HEAD')==revision
 image=output('docker','inspect',source,'--format','{{.Image}}')
 snapshot=here/'private/number-migration-input.sql.gz'
 with gzip.open(snapshot,'wb') as archive,subprocess.Popen(['docker','exec',source,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump --protocol=socket -uroot --single-transaction --skip-lock-tables --no-tablespaces --set-gtid-purged=OFF "$1"','mysql',schema],stdout=subprocess.PIPE) as process:
  shutil.copyfileobj(process.stdout,archive)
  assert process.wait()==0
 subprocess.run(['docker','run','--rm','-d','--name',name,'--network','none','--tmpfs','/var/lib/mysql:rw,size=1024m','--env','MYSQL_ALLOW_EMPTY_PASSWORD=yes',image,'--innodb-buffer-pool-size=64m'],check=True,stdout=subprocess.DEVNULL)
 try:
  for _ in range(50):
   ready=query('SELECT @@skip_networking','mysql',False)
   if ready.returncode==0 and ready.stdout.strip()=='0': break
   time.sleep(1)
  else: raise RuntimeError('isolated MySQL not ready')
  query('CREATE DATABASE candidate CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci','mysql')
  with gzip.open(snapshot,'rt') as dump:
   # Keep trigger bodies, but bind their execution identity to the disposable server owner.
   # Only mysqldump DDL comment lines are rewritten; source data and the original dump stay intact.
   ddl=''.join(re.sub(r'DEFINER=`[^`]+`@`[^`]+`','DEFINER=CURRENT_USER',line)
               if line.startswith('/*!') else line for line in dump)
   query(ddl)
  immutable="SELECT id,SHA2(CONCAT_WS('|',password,COALESCE(employee_id,'NULL'),role,enabled),256) FROM users ORDER BY id; CHECKSUM TABLE detection_task,detection_work_unit,audit_journal;"
  before=query(immutable)
  changed=int(query("SELECT COUNT(*) FROM employee WHERE employee_type='DETECTION' AND employee_number NOT LIKE 'DET-%'"))
  accounts=int(query("SELECT COUNT(*) FROM users u JOIN employee e ON e.id=u.employee_id WHERE e.employee_type='DETECTION' AND u.username LIKE 'EMP-%'"))
  query(migration.read_text())
  assert query(immutable)==before
  assert query("SELECT COUNT(*) FROM employee WHERE employee_type='DETECTION' AND employee_number NOT LIKE 'DET-%'")=='0'
  assert query("SELECT COUNT(*) FROM users u JOIN employee e ON e.id=u.employee_id WHERE e.employee_type='DETECTION' AND u.username LIKE 'EMP-%'")=='0'
  checksum='CHECKSUM TABLE employee,users,device_usage,chat_project,chat_session;'
  first=query(checksum);query(migration.read_text());assert query(checksum)==first
  # Create a conflicting alias without changing the stable employee/user binding.
  query("UPDATE users SET username='EMP-202602' WHERE username='DET-202602'; INSERT INTO users(username,password,role,enabled) VALUES('DET-202602','collision-fixture','INSPECTOR',0);")
  conflict_before=query(checksum)
  conflict=query(migration.read_text(),check=False)
  assert conflict.returncode!=0 and 'Check constraint' in conflict.stderr
  assert query(checksum)==conflict_before
  receipt={'revision':revision,'isolated':True,'migrationApplications':2,'employeesRenamed':changed,'accountsRenamed':accounts,'passwordsIdsAndBusinessHistoryPreserved':True,'idempotent':True,'collisionRejectedWithoutChanges':True,'migrationSha256':hashlib.sha256(migration.read_bytes()).hexdigest(),'passed':True}
  (here/'migration-check.json').write_text(json.dumps(receipt,indent=2)+'\n');print(json.dumps(receipt))
 finally: subprocess.run(['docker','rm','-f',name],check=True,stdout=subprocess.DEVNULL)

if __name__=='__main__': main()
