#!/usr/bin/env python3
"""Owned, recoverable fixture for the explicitly authorized live 8080 personnel acceptance.

Personnel creation and all approval transitions happen through the real browser/API.
Only login provisioning (no public creation endpoint) and exact fixture disposal use SQL.
"""
import gzip
import hashlib
import importlib.util
import json
from pathlib import Path
import secrets
import shutil
import subprocess
import sys
import uuid

import bcrypt

ROOT=Path(__file__).resolve().parents[2]
HERE=ROOT/'work/personnel-workflow-8080'
PRIVATE=HERE/'private'
spec=importlib.util.spec_from_file_location('accounts',ROOT/'script/local/provision-inspector-accounts.py')
a=importlib.util.module_from_spec(spec);spec.loader.exec_module(a)
DEFINITIONS={'DET-901':('DETECTION','检测流程核验'),'COL-901':('COLLECTION','采集流程核验'),'MNT-901':('MAINTENANCE','维修流程核验')}

def rows(table,where='1=1'):
    columns=[r[0] for r in a.sql(f"SELECT column_name FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='{table}' AND extra NOT LIKE '%VIRTUAL GENERATED%' AND extra NOT LIKE '%STORED GENERATED%' ORDER BY ordinal_position")]
    expression=','.join(f"'{c}',`{c}`" for c in columns)
    order='id' if 'id' in columns else 'namespace,owner_id,scope_key'
    return [json.loads(r[0]) for r in a.sql(f'SELECT JSON_OBJECT({expression}) FROM `{table}` WHERE {where} ORDER BY {order}')]

def save(name,value):a.save(HERE/name,value)
def read(name):return json.loads((HERE/name).read_text())
def identity():return subprocess.check_output(['git','rev-parse','HEAD'],cwd=ROOT,text=True).strip()
def supervisor():
    c=dict(line.split('=',1) for line in (ROOT/'work/test-access/credentials-8080.txt').read_text().splitlines() if '=' in line)
    return a.login(c['SUPERVISOR_USERNAME'],c['SUPERVISOR_PASSWORD'],'SUPERVISOR')

def fixture_access(number,enabled):
    # General account-management rollout is disabled in this environment. This
    # is fixture provisioning/disposal, restricted to the owned manifest and hash.
    manifest=read('manifest.json');credential=read('private/accounts.json')[number]
    assert number in DEFINITIONS
    user_id=manifest['accounts'][number];current=rows('users',f'id={user_id}')[0]
    assert current['username']==number and current['role']=='INSPECTOR' and current['password']==credential['hash']
    assert user_id not in {r['id'] for r in read('private/before.json')['users']}
    if enabled:assert current['employee_id']==manifest['employees'][number]
    if bool(current['enabled'])!=enabled:
        a.sql(f"UPDATE users SET enabled={int(enabled)},account_version=account_version+1 WHERE id={user_id} AND account_version={current['account_version']} AND username='{number}'")
    assert bool(rows('users',f'id={user_id}')[0]['enabled'])==enabled

def prepare():
    assert not subprocess.check_output(['git','status','--porcelain'],cwd=ROOT,text=True).strip()
    assert not (HERE/'manifest.json').exists(),'Use the recorded run or cleanup before a new acceptance'
    previous=ROOT/'work/personnel-workflow-8080-state-attempt'
    reuse=json.loads((previous/'manifest.json').read_text()) if (previous/'cleanup.json').exists() else None
    for number in DEFINITIONS:
        assert a.sql(f"SELECT COUNT(*) FROM employee WHERE employee_number='{number}'")[0][0]=='0'
        found=rows('users',f"username='{number}'")
        if found:assert reuse and found[0]['id']==reuse['accounts'][number] and not found[0]['enabled'] and found[0]['employee_id'] is None
    deployed=HERE/'deployment.json'
    deployment=json.loads((deployed if deployed.exists() else ROOT/'work/personal-profile-8080/deployment.json').read_text())
    for service,image in deployment['images'].items():
        assert subprocess.check_output(['docker','inspect','doorhandle-monolith-'+service+'-1','--format','{{.Image}} {{.State.Health.Status}}'],text=True).strip()==image+' healthy'
    before={table:rows(table) for table in ('employee','users')}
    if reuse:before['users']=[u for u in before['users'] if u['id'] not in reuse['accounts'].values()]
    a.save(PRIVATE/'before.json',before)
    target=PRIVATE/'database-before.sql.gz'
    with gzip.open(target,'wb') as out,subprocess.Popen(['docker','exec',a.MYSQL,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump --protocol=socket -uroot --single-transaction --skip-lock-tables --no-tablespaces --set-gtid-purged=OFF "$1"','mysql',a.SCHEMA],stdout=subprocess.PIPE) as process:
        shutil.copyfileobj(process.stdout,out);assert process.wait()==0
    target.chmod(0o600)
    a.save(PRIVATE/'accounts.json',json.loads((previous/'private/accounts.json').read_text()) if reuse else {})
    save('manifest.json',{'revision':identity(),'site':a.BASE,'runtimeRevision':deployment['revision'],'images':deployment['images'],'definitions':DEFINITIONS,'beforeCounts':{t:len(v) for t,v in before.items()},'backupSha256':hashlib.sha256(target.read_bytes()).hexdigest(),'auditBoundary':int(a.sql('SELECT COALESCE(MAX(id),0) FROM audit_event')[0][0]),'employees':{},'accounts':{}})
    print('Prepared fresh recovery snapshot; temporary identities are unoccupied')

def provision(number):
    manifest=read('manifest.json');assert manifest['revision']==identity() and number in DEFINITIONS
    position,name=DEFINITIONS[number];found=rows('employee',f"employee_number='{number}'")
    assert len(found)==1 and found[0]['employee_type']==position and found[0]['name']==name and found[0]['status']=='ACTIVE'
    employee=found[0];assert employee['id'] not in {r['id'] for r in read('private/before.json')['employee']}
    manifest['employees'][number]=employee['id'];save('manifest.json',manifest)
    credentials=read('private/accounts.json')
    if number not in credentials:
        password=secrets.token_urlsafe(24);encoded=bcrypt.hashpw(password.encode(),bcrypt.gensalt(rounds=10,prefix=b'2a')).decode()
        credentials[number]={'username':number,'password':password,'hash':encoded};a.save(PRIVATE/'accounts.json',credentials)
    credential=credentials[number];existing=rows('users',f"username='{number}'")
    if not existing:
        a.sql(f"INSERT INTO users(username,password,role,enabled) VALUES('{number}','{credential['hash']}','INSPECTOR',0)")
        existing=rows('users',f"username='{number}'")
    assert len(existing)==1 and existing[0]['password']==credential['hash'] and existing[0]['role']=='INSPECTOR'
    manifest['accounts'][number]=existing[0]['id'];save('manifest.json',manifest)
    print(json.dumps({'employeeId':employee['id'],'userId':existing[0]['id'],'bindingVersion':existing[0]['binding_version']}))

def cleanup():
    manifest=read('manifest.json');before=read('private/before.json');credentials=read('private/accounts.json')
    existing_ids={t:{r['id'] for r in before[t]} for t in before}
    # Recover creation acknowledgements if the browser stopped immediately after a write.
    for number,(position,name) in DEFINITIONS.items():
        found=rows('employee',f"employee_number='{number}'")
        if found:
            assert len(found)==1 and found[0]['id'] not in existing_ids['employee'] and found[0]['employee_type']==position
            assert found[0]['name'] in (name,name+'更新')
            manifest['employees'][number]=found[0]['id']
        found=rows('users',f"username='{number}'")
        if found:
            assert len(found)==1 and found[0]['id'] not in existing_ids['users'] and found[0]['password']==credentials[number]['hash']
            manifest['accounts'][number]=found[0]['id']
    save('manifest.json',manifest)
    ids=','.join(str(v) for v in manifest['accounts'].values()) or '-1'
    employee_ids=','.join(str(v) for v in manifest['employees'].values()) or '-1'
    assert a.sql(f'SELECT COUNT(*) FROM agent_run WHERE user_id IN ({ids})')[0][0]=='0'
    assert a.sql(f'SELECT COUNT(*) FROM llm_usage WHERE account_id IN (SELECT id FROM llm_quota WHERE owner_user_id IN ({ids}))')[0][0]=='0'
    assert a.sql(f'SELECT COUNT(*) FROM chat_session WHERE user_id IN ({ids})')[0][0]=='0'
    assert a.sql(f"SELECT COUNT(*) FROM workflow_instance WHERE (owner_user_id IN ({ids}) OR decider_user_id IN ({ids})) AND kind<>'EMPLOYEE_PROFILE_CHANGE'")[0][0]=='0'
    session=supervisor()
    try:
        for application in rows('workflow_instance',f"kind='EMPLOYEE_PROFILE_CHANGE' AND owner_user_id IN ({ids}) AND status='PENDING'"):
            a.request(session,'/api/profile-change-requests/'+application['workflow_id']+'/decision','POST',{'requestId':str(uuid.uuid4()),'expectedVersion':application['revision'],'decision':'REJECT','reason':'本轮临时人员联调结束，关闭尚未完成的变更'})
        for number,user_id in manifest['accounts'].items():
            current=rows('users',f'id={user_id}')
            if current and current[0]['enabled']:
                fixture_access(number,False)
            if current and current[0]['employee_id'] is not None:
                a.request(session,f'/api/organization/accounts/{user_id}/employee','PUT',{'employeeId':None,'version':current[0]['binding_version']})
        for number,employee_id in manifest['employees'].items():
            current=rows('employee',f'id={employee_id}')
            if current:
                version=current[0]['version'];session.headers.update({'X-Expected-Version':str(version),'If-Match':'"'+str(version)+'"'})
                assert a.request(session,f'/api/employees/{employee_id}','DELETE') is True
                session.headers.pop('X-Expected-Version');session.headers.pop('If-Match')
    finally:
        a.request(session,'/api/auth/logout','POST');session.close()
    workflow=f"kind='EMPLOYEE_PROFILE_CHANGE' AND owner_user_id IN ({ids}) AND resource_id IN ({employee_ids})"
    applications=rows('workflow_instance',workflow)
    workflow_ids=','.join("'"+r['workflow_id']+"'" for r in applications) or "''"
    audit=f"id>{manifest['auditBoundary']} AND (owner_user_id IN ({ids}) OR actor_user_id IN ({ids}) OR (kind='OPERATIONS' AND ((operation_domain='EMPLOYEE' AND resource_id IN ({employee_ids})) OR (operation_domain='ORGANIZATION' AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.resourceType')) IN ('ACCOUNT_BINDING','ACCOUNT') AND resource_id IN ({ids})) OR (operation_domain='EMPLOYEE_PROFILE' AND resource_id IN ({workflow_ids})))))"
    archive={'applications':applications,'audit':rows('audit_event',audit),'runtime':rows('runtime_state',f'owner_id IN ({ids})'),'accounts':rows('users',f'id IN ({ids})'),'quotas':rows('llm_quota',f'owner_user_id IN ({ids})')}
    a.save(PRIVATE/'fixture-evidence-before-cleanup.json',archive)
    # Account-binding identities and operations evidence are protected append-only
    # records. Retire only the owned accounts; never bypass immutable-history triggers.
    assert rows('employee')==before['employee'],'original personnel changed'
    assert rows('users',f'id NOT IN ({ids})')==before['users'],'original accounts changed'
    assert all(not u['enabled'] and u['employee_id'] is None for u in rows('users',f'id IN ({ids})'))
    assert a.sql(f"SELECT COUNT(*) FROM workflow_instance WHERE kind='EMPLOYEE_PROFILE_CHANGE' AND owner_user_id IN ({ids}) AND status='PENDING'")[0][0]=='0'
    save('cleanup.json',{'passed':True,'originalEmployeesUnchanged':len(before['employee']),'originalAccountsUnchanged':len(before['users']),'temporaryEmployeesRemoved':len(manifest['employees']),'temporaryAccountsDisabledAndUnbound':len(manifest['accounts']),'applicationEvidenceRetained':len(applications),'immutableAuditEvidenceRetained':len(archive['audit'])})
    print(json.dumps(read('cleanup.json')))

if __name__=='__main__':
    {'prepare':prepare,'provision':lambda:provision(sys.argv[2]),'activate':lambda:fixture_access(sys.argv[2],True),'cleanup':cleanup}[sys.argv[1]]()
