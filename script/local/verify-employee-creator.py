#!/usr/bin/env python3
"""Verify creator attribution on 8080 using authorized, precisely owned temporary personnel."""
import importlib.util
import json
from pathlib import Path
import subprocess
import uuid

ROOT=Path(__file__).resolve().parents[2]
HERE=ROOT/'work/employee-creator-8080'
spec=importlib.util.spec_from_file_location('accounts',ROOT/'script/local/provision-inspector-accounts.py')
a=importlib.util.module_from_spec(spec);spec.loader.exec_module(a)
FIELDS=('createdByUserId','createdByUsername','createdByEmployeeNumber','createdByName','createdTime')

def records():
    columns=[r[0] for r in a.sql("SELECT column_name FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='employee' ORDER BY ordinal_position")]
    return [json.loads(r[0]) for r in a.sql('SELECT JSON_OBJECT('+','.join("'"+c+"',`"+c+'`' for c in columns)+') FROM employee ORDER BY id')]

def main():
    revision=subprocess.check_output(['git','rev-parse','HEAD'],cwd=ROOT,text=True).strip()
    assert not subprocess.check_output(['git','status','--porcelain'],cwd=ROOT,text=True).strip()
    deployed=json.loads((HERE/'deployment.json').read_text());assert deployed['revision']==revision and deployed['status']=='healthy'
    c=dict(line.split('=',1) for line in (ROOT/'work/test-access/credentials-8080.txt').read_text().splitlines() if '=' in line)
    before=records();users=a.digest(a.users());owned=[];report={'revision':revision,'passed':False,'checks':[]}
    a.save(HERE/'private/live-before.json',before)
    sup=a.login(c['SUPERVISOR_USERNAME'],c['SUPERVISOR_PASSWORD'],'SUPERVISOR')
    det=a.login(c['INSPECTOR_USERNAME'],c['INSPECTOR_PASSWORD'],'INSPECTOR')
    # Identity comes from the actual account/personnel relationship, never a hard-coded actor ID.
    actor=json.loads(a.sql("SELECT JSON_OBJECT('createdByUserId',u.id,'createdByUsername',u.username,'createdByEmployeeNumber',e.employee_number,'createdByName',e.name) FROM users u JOIN employee e ON e.id=u.employee_id WHERE u.username='SUP-001'")[0][0])
    try:
        for position,prefix in [('DETECTION','DET'),('COLLECTION','COL'),('MAINTENANCE','MNT')]:
            number=prefix+'-902';assert not [r for r in before if r['employee_number']==number]
            body={'name':'创建来源核验','employeeNumber':number,'employeeType':position,'departmentId':1,'status':'ACTIVE',
                  'createdByUserId':999,'createdByUsername':'SUP-999','createdByName':'伪造来源','createdByEmployeeNumber':'SUP-999','createdTime':'2000-01-01T00:00:00'}
            value=a.request(sup,'/api/employees','POST',body);owned.append((value['id'],number));a.save(HERE/'private/owned-personnel.json',owned)
            assert {key:int(value[key]) if key=='createdByUserId' else value[key] for key in actor}==actor
            read=a.request(sup,'/api/employees/'+str(value['id']));assert all(read[k]==value[k] for k in FIELDS)
            database=[r for r in records() if str(r['id'])==str(value['id'])][0]
            assert database['created_by_user_id']==actor['createdByUserId'] and database['created_by_name']==actor['createdByName']
            # Submit all spoofed creator fields again when editing. None may replace the stored snapshot.
            sup.headers.update({'X-Expected-Version':str(read['version']),'If-Match':'"'+str(read['version'])+'"'})
            try:a.request(sup,'/api/employees/'+str(value['id']),'PUT',{**body,'id':value['id'],'version':read['version'],'name':'创建来源核验更新'})
            finally:sup.headers.pop('X-Expected-Version',None);sup.headers.pop('If-Match',None)
            updated=a.request(sup,'/api/employees/'+str(value['id']));assert updated['name']=='创建来源核验更新'
            assert all(updated[k]==read[k] for k in FIELDS)
            report['checks'].append({'number':number,'creator':actor,'storedAndReturned':True,'spoofedCreatorIgnoredOnCreateAndUpdate':True})
        response=det.post(a.BASE+'/api/employees',json=body,headers={'X-XSRF-TOKEN':a.unquote(det.cookies.get('XSRF-TOKEN') or ''),'X-Request-ID':str(uuid.uuid4())},timeout=30)
        assert response.status_code==403 or response.json().get('code')==403
        report['employeeCreationDenied']=True
        report['passed']=True
    finally:
        # Recover successful writes even if the response was lost. Only this run's new exact-number/name rows qualify.
        existing_ids={r['id'] for r in before}
        for row in records():
            if row['employee_number'] in ('DET-902','COL-902','MNT-902') and row['id'] not in existing_ids:
                assert row['name'] in ('创建来源核验','创建来源核验更新') and row['created_by_user_id']==actor['createdByUserId']
                current=a.request(sup,'/api/employees/'+str(row['id']))
                sup.headers.update({'X-Expected-Version':str(current['version']),'If-Match':'"'+str(current['version'])+'"'})
                try:a.request(sup,'/api/employees/'+str(row['id']),'DELETE')
                finally:sup.headers.pop('X-Expected-Version',None);sup.headers.pop('If-Match',None)
        assert records()==before and a.digest(a.users())==users
        report['cleanup']={'temporaryPersonnelRemoved':len(owned),'originalPersonnelUnchanged':len(before),'allAccountsUnchanged':True}
        a.save(HERE/'business-receipt.json',report)
        for session in (sup,det):
            try:a.request(session,'/api/auth/logout','POST')
            finally:session.close()
    print(json.dumps(report,ensure_ascii=False))

if __name__=='__main__':main()
