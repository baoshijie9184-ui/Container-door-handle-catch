"""Plan and install the local 8080 numbering migration. Keep the private plan and backup for retries."""
import argparse
import base64
import json
import os
import random
import re
import runpy
import secrets
import subprocess
import tarfile
from collections import Counter, defaultdict
from pathlib import Path
from canonical_references import References,compact,sha
from personnel_numbers import historical_numbers

ROOT=Path(__file__).resolve().parents[2]
helpers=runpy.run_path(str(ROOT/'script/local/normalize-personnel-records.py'))
rows,lit=helpers['rows'],helpers['sql']
read=runpy.run_path(str(ROOT/'script/local/backfill-oss-stage-folders.py'))['local_sql']
ROLE_NUMBER=re.compile(r'^(?:SUP|DET|COL|MNT)-[0-9]{3}$')
APP_ROLES={'SUPERVISOR':'主管','DETECTION':'员工'}
def save(path,value):
    tmp=path.with_suffix(path.suffix+'.tmp')
    tmp.write_text(json.dumps(value,ensure_ascii=False,indent=2));tmp.replace(path)
def read_json(path):return json.loads(path.read_text())
def field(name):return '`'+name+'`'
def camel(s):
    first,*rest=s.split('_');return first+''.join(p.title() for p in rest)
def sql_row(tag,owner,key,doc,state=None):
    return ("INSERT INTO runtime_state(namespace,owner_id,scope_key,payload_json,state_code) VALUES("
            +','.join(map(lit,(tag,owner,key,compact(doc),state)))+');')
class Transaction:
    def __init__(self):self.lines=['SET NAMES utf8mb4;', 'CREATE TEMPORARY TABLE ref_guard(ok INT NOT NULL CHECK(ok=1));','START TRANSACTION;'];self.count=Counter()
    def update(self,table,row,changes,keys=('id',),version=None,extra=()):
        edits={k:v for k,v in changes.items() if row[k]!=v}
        if not edits:return
        cols=list(dict.fromkeys([*keys,*edits,*extra]+([version] if version else [])))
        where=' AND '.join('BINARY '+field(k)+' <=> BINARY '+lit(row[k]) for k in cols)
        values=[field(k)+'='+lit(v) for k,v in edits.items()]
        if version:values.append(field(version)+'='+field(version)+'+1')
        values.append('updated_at=updated_at')
        self.lines.extend(['UPDATE '+table+' SET '+','.join(values)+' WHERE '+where+';',
                           'INSERT INTO ref_guard VALUES(ROW_COUNT()=1);'])
        self.count[table]+=1

def prepare(directory,camera_file):
    if (directory/'plan.json').exists():raise ValueError('A pinned plan already exists')
    seedfile=directory/'allocation.seed'
    if not seedfile.exists():seedfile.write_text(secrets.token_hex(32))
    rng=random.Random(seedfile.read_text())
    tx=Transaction()
    staff=rows(read,'employee','id employee_type employee_number status')
    users=rows(read,'users','id username employee_id enabled role account_version')
    roster={e['employee_number']:(u['id'],e['employee_type']) for e in staff for u in users if
            e['status']=='ACTIVE' and u['enabled'] and u['employee_id']==e['id'] and u['username']==e['employee_number']}
    byuser={uid:n for n,(uid,_) in roster.items()}
    retired={u['username']:'历史账号-'+str(u['id']).zfill(3) for u in users if re.fullmatch(r'inspector[.]demo[0-9]*',u['username'])}
    if len(retired)!=2 or any(u['employee_id'] is not None for u in users if u['username'] in retired):raise ValueError('Retired account evidence changed')
    aliases={**historical_numbers(staff,(ROOT/'sql/mysql/compact/014-complete-three-digit-employee-numbers.sql').read_text()),**retired}
    devices={r['id']:r['device_code'] for r in rows(read,'device_management','id device_code')}
    cameras={old:devices[ident] for ident,old,*rest in read_json(camera_file) if ident in devices}
    if len(cameras)!=len(devices):raise ValueError('Incomplete original device register')
    dbfields=('id task_id task_type version upload_number detection_number verification_number batch_no registered_folder_name '
              'collector created_by created_user_id created_identity_name assignee assignee_user_id assignee_identity_name '
              'reviewer reviewer_user_id reviewer_identity_name disposition_operator disposition_identity_name rework_operator '
              'rework_identity_name assigned_by_identity_name assignment_remark review_remark disposition_remark rework_remark '
              'source_oss_prefix result_oss_prefix result_json_oss_key original_image_keys_json preview_image_keys_json '
              'statistics_json defect_evidence_json review_annotations_json total_images created_at status flow_status review_status')
    tasks=rows(read,'detection_task',dbfields)
    bykey={t['task_id']:t for t in tasks};byid={t['id']:t for t in tasks}
    archives=rows(read,'runtime_state','namespace owner_id scope_key current_ref payload_json revision',"namespace='STAGE_ARCHIVE_FOLDER' ORDER BY FIELD(LEFT(scope_key,2),'SC','JC','JY'),scope_key")
    stages=rows(read,'runtime_state','scope_key payload_json',"namespace='BATCH_STAGE'")
    operators={s['scope_key']:json.loads(s['payload_json']).get('detectorUserId') for s in stages}
    allocations={};prefixes={};owners={};usage=defaultdict(Counter)
    def choose(role,stage,exclude):
        options=[n for n,(_,job) in roster.items() if job==role and n not in exclude]
        best=min(usage[stage][n] for n in options)
        selected=rng.choice(sorted(n for n in options if usage[stage][n]==best))
        usage[stage][selected]+=1
        return selected
    for arc in archives:
        num,old=arc['scope_key'],arc['current_ref'];_,role,code,stage,_,_=old.split('/')
        task=byid[arc['owner_id']];parent=task['detection_number']
        if ROLE_NUMBER.fullmatch(code):
            owners[num]=code;continue
        if not (code.startswith('历史账号-') or role=='待归档'):raise ValueError('Unknown archive owner category')
        job='SUPERVISOR' if stage=='SC' and role=='主管' else 'DETECTION'
        excluded={owners.get(parent),byuser.get(operators.get(parent))} if stage=='JY' else set()
        existing=byuser.get(task['assignee_user_id']) if stage=='JY' else None
        employee=existing if existing in roster and roster[existing][1]==job and existing not in excluded else choose(job,stage,excluded)
        owners[num]=employee
        new='CDHC/'+APP_ROLES[job]+'/'+employee+'/'+stage+'/'+num+'/'
        prefixes[old]=new
        allocations[num]=dict(employee=employee,user=roster[employee][0],task=task['task_id'],stage=stage,
                              old=old,new=new,priorAssignee=task['assignee_user_id'],status=task['status'],
                              reviewStatus=task['review_status'],detector=operators.get(parent),
                              basis='existing-assignment' if employee==existing else 'historical-allocation')
        tx.lines.append(sql_row('ARCHIVE_CUSTODIAN',task['id'],num,{'employeeNumber':employee,'userId':roster[employee][0],
                       'priorFolder':old,'basis':'existing-assignment' if employee==existing else 'historical-allocation'},'ASSIGNED'))
    ref=References(aliases,cameras,prefixes,bykey)
    for t in tasks:
        allocation=allocations.get(t['upload_number'])
        if allocation and allocation['task']==t['task_id'] and t['created_user_id'] in {1,18,20}:
            ref.upload_owners[t['task_id']]=(t['created_by'],allocation['employee'])
    inventory=read_json(directory/'oss-inventory.json')
    # The legacy storage layout also contains unregistered image groups. Keep each group
    # together and never turn an unregistered group into a formal detection task.
    legacy_groups={}
    evidence=defaultdict(set)
    for task in tasks:
        for fieldname in ('source_oss_prefix','result_oss_prefix','original_image_keys_json','preview_image_keys_json'):
            value=task[fieldname] or ''
            paths=json.loads(value) if fieldname.endswith('_json') and value else [value]
            if not isinstance(paths,list):continue
            for path in paths:
                if isinstance(path,str) and path.startswith('detection/'):
                    evidence['/'.join(path.split('/')[:6])].add(task['upload_number'])
    for key in sorted(inventory):
        if not key.startswith('detection/'):continue
        group='/'.join(key.split('/')[:6])
        if group in legacy_groups:continue
        matches=[n for n in sorted(retired,key=len,reverse=True) if re.search(r'(?<![A-Za-z0-9])'+re.escape(n)+r'(?![A-Za-z0-9])',group)]
        if not matches:continue
        candidate={owners[n] for n in evidence[group] if n in owners}
        primary=next(iter(candidate)) if len(candidate)==1 else None
        if primary not in roster:primary=choose('DETECTION','legacy-storage',set())
        ref.legacy_owners[group]=(matches[0],primary)
        legacy_groups[group]={'employee':primary,'batches':sorted(evidence[group])}
    save(directory/'legacy-groups.json',legacy_groups)
    objects={};targets={}
    for key in inventory:
        target=ref.path(key)
        if key.startswith('CDHC/') and key.endswith('/') and len(key.rstrip('/').split('/'))==4 and ('历史账号-' in key or '/待归档/' in key):
            stage=key.rstrip('/').split('/')[-1];role='主管' if key.startswith('CDHC/主管/') else '员工'
            target='CDHC/'+role+'/'+('SUP-001' if role=='主管' else 'DET-001')+'/'+stage+'/'
        if target==key:continue
        if key.rstrip('/').split('/')[-1] and not key.endswith('/') and (target in targets or target in inventory) and inventory.get(target,inventory.get(targets.get(target)))!=inventory[key]:
            parent,_,name=target.rpartition('/');stem,dot,ext=name.rpartition('.')
            target=parent+'/'+(stem if dot else name)+'-'+sha(key)[:12]+(dot+ext if dot else '')
        objects[key]=target;targets[target]=key
    ref.objects=objects
    archive_path=directory/'objects-snapshot.tar'
    with tarfile.open(archive_path) as tar:
        manifest=json.load(tar.extractfile('manifest.json'))
        if not set(objects)<=manifest.keys():raise ValueError('Missing a source backup')
        operations=[]
        for key,entry in manifest.items():
            new=objects.get(key,key);before=entry['sha'];after=before;body=None
            if key.endswith('.json'):
                raw=tar.extractfile(entry['member']).read()
                if sha(raw)!=before:raise ValueError('Invalid JSON backup')
                doc=json.loads(raw)
                nums=re.match(r'^CDHC/[^/]+/[^/]+/(?:SC|JC|JY)/([^/]+)/',key)
                stage=nums[1] if nums else None
                assoc=next((byid[f['owner_id']] for f in archives if f['scope_key']==stage),None) if stage else None
                updated=ref.document(doc,assoc)
                if stage in allocations and isinstance(updated,dict):
                    updated['archiveCustodian']={k:allocations[stage][v] for k,v in (('employeeNumber','employee'),('userId','user'),('basis','basis'))}
                if updated!=doc:
                    body=compact(updated).encode();after=sha(body)
            if key==new and after==before:continue
            item=dict(old=key,new=new,before=before,after=after,headers=entry['headers'],acl=entry['acl'],etag=entry['etag'])
            if body is not None:item['body']=base64.b64encode(body).decode()
            operations.append(item)
    save(directory/'objects.json',operations)
    data_changes(tx,ref,tasks,archives,allocations,roster,users,retired)
    # Old bookmarks resolve to their verified destination before the normal ownership check.
    for old,new in objects.items():
        if old.endswith('/'):continue
        src=lit(old);dst=lit(new)
        tx.lines.append(f"INSERT INTO runtime_state(namespace,owner_id,scope_key,payload_json) VALUES('OSS_KEY_ALIAS',0,SHA2({src},256),JSON_OBJECT('source',{src},'target',{dst})) ON DUPLICATE KEY UPDATE updated_at=updated_at;")
    version=subprocess.check_output(['git','rev-parse','HEAD'],cwd=ROOT,text=True).strip()
    marker=sha((directory/'objects.json').read_bytes())
    tx.lines.extend([sql_row('CANONICAL_REFERENCE_RELEASE',0,'LOCAL',{'objects':marker,'revision':version}),'COMMIT;'])
    sql='\n'.join(tx.lines)+'\n';(directory/'migration.sql').write_text(sql)
    save(directory/'allocations.json',allocations)
    save(directory/'plan.json',dict(revision=version,objectPlan=marker,sql=sha(sql),writes=tx.count,
            assignments=dict(Counter(v['stage'] for v in allocations.values())),files=len(operations),moves=len(objects)))
    print(compact(read_json(directory/'plan.json')))

def data_changes(tx,ref,tasks,archives,allocations,roster,users,retired):
    bytask=ref.tasks
    byid={t['id']:t for t in tasks}
    fields=('source_oss_prefix result_oss_prefix result_json_oss_key original_image_keys_json preview_image_keys_json '
            'review_annotations_json statistics_json defect_evidence_json assignment_remark review_remark disposition_remark rework_remark '
            'collector created_by assignee reviewer disposition_operator rework_operator').split()
    identities=('created_identity_name assignee_identity_name reviewer_identity_name disposition_identity_name rework_identity_name assigned_by_identity_name').split()
    signed=set(fields)|{'batch_no','registered_folder_name'}
    def any_value(value,t,fieldname):
        if not isinstance(value,str):return value
        return ref.document(value,t,camel(fieldname))
    for t in tasks:
        sc=t['upload_number']
        if not sc:raise ValueError('Missing public batch number')
        orig={'batchNo':t['batch_no'],'folder':t['registered_folder_name']}
        tx.lines.append(sql_row('ORIGINAL_BATCH_REFERENCE',t['id'],'SOURCE',orig))
        changes={k:any_value(t[k],t,k) for k in fields+identities}
        changes.update(batch_no=sc,registered_folder_name=sc)
        allocation=allocations.get(sc)
        if allocation and allocation['task']==t['task_id'] and t['created_user_id'] is not None:
            if t['created_user_id'] not in {1,18,20}:raise ValueError('Unexpected existing upload identity')
            changes.update(created_by=allocation['employee'],created_user_id=allocation['user'],created_identity_name=allocation['employee'])
        edits={k:v for k,v in changes.items() if t[k]!=v}
        if not edits:continue
        tx.update('detection_task',t,edits,version='version')
        # Read back MySQL's actual JSON serialization for exact report evidence.
        names={k:('imageFolderName' if k=='registered_folder_name' else camel(k)) for k in edits if k in signed}
        previous={v:t[k] for k,v in names.items()};previous['version']=t['version']
        after="JSON_OBJECT('version',version"+''.join(','+lit(v)+',CAST('+field(k)+' AS CHAR CHARACTER SET utf8mb4)' for k,v in names.items())+')'
        tx.lines.append("INSERT INTO runtime_state(namespace,owner_id,scope_key,payload_json) SELECT 'REPORT_CANONICAL_REFERENCE',0,task_id,JSON_OBJECT('before',CAST("+lit(compact(previous))+" AS JSON),'after',"+after+") FROM detection_task WHERE id="+str(t['id'])+';')
    accounts={u['id']:u['username'] for u in users}
    for u in users:
        if u['username'] in retired:
            tx.update('users',u,{'username':retired[u['username']],'enabled':0},version='account_version',extra=('employee_id',))
    for table in ('chat_session','chat_project'):
        columns='id username user_id'+(' status' if table=='chat_session' else '')
        for row in rows(read,table,columns):
            if row['username'] not in retired:continue
            if accounts.get(row['user_id'])!=row['username']:raise ValueError('Chat owner evidence conflicts')
            edits={'username':retired[row['username']]}
            if table=='chat_session':edits['status']='ARCHIVED'
            tx.update(table,row,edits,extra=('user_id',))
    for table,cols,version in [
            ('device_management','last_image_key runtime_metadata_json','version'),
            ('device_alert','runtime_snapshot_json ack_operator resolved_operator alert_message','version'),
            ('device_usage','remarks','version'),
            ('content_asset','title filename',None)]:
        for row in rows(read,table,'id '+cols+(' '+version if version else '')):
            edits={k:any_value(row[k],None,k) for k in cols.split()}
            tx.update(table,row,edits,version=version)
    for w in rows(read,'detection_work_unit','id version source_batch_id batch_id applicant_user_id assignee_user_id remark decision_reason image_count created_at'):
        old=w['source_batch_id'] or ''
        edits={k:ref.labels(w[k]) for k in ('applicant_user_id','assignee_user_id','remark','decision_reason')}
        if old.startswith('BATCH-'):
            candidates=[t for t in tasks if t['batch_no']==old and t['total_images']==w['image_count'] and
                        str(t['created_at'])[:10]==str(w['created_at'])[:10] and accounts.get(t['created_user_id'])==w['applicant_user_id']]
            if len(candidates)!=1:raise ValueError('Ambiguous work-unit upload reference: '+str(w['id']))
            edits['source_batch_id']=candidates[0]['task_id']
            if w['batch_id']==old:edits['batch_id']=edits['source_batch_id']
        tx.update('detection_work_unit',w,edits,version='version')
    projections={r['scope_key']:r for r in rows(read,'runtime_state','namespace owner_id scope_key revision payload_json',"namespace='REPORT_DIRECTORY_DISPLAY'")}
    for row in rows(read,'quality_report','id report_id task_id version status owner_user_id owner_username decider_username title narrative source_json snapshot_sha256'):
        task=bytask.get(row['task_id'])
        if not task:raise ValueError('Missing report source')
        projection=projections.get(row['report_id'])
        doc=json.loads(projection['payload_json']) if projection else {}
        narrative=doc.get('narrative',row['narrative']) if doc.get('narrativeHash')==sha(row['narrative'] or '') else row['narrative']
        source=doc.get('source') if doc.get('sourceHash')==sha(row['source_json']) else None
        source=source if source is not None else json.loads(row['source_json'])
        current_text=ref.report(narrative,task);current_source=ref.document(source,task)
        edits={'owner_username':ref.labels(row['owner_username']),'decider_username':ref.labels(row['decider_username'])}
        if row['owner_username'] in retired:
            if row['status']!='DRAFT' or row['snapshot_sha256'] is not None:raise ValueError('Signed report cannot change owners')
            person=allocations[task['upload_number']]
            edits.update(owner_username=person['employee'],owner_user_id=person['user'])
            tx.lines.append(sql_row('STAFF_REPORT_TRANSFER',person['user'],row['report_id'],
                {'oldUserId':row['owner_user_id'],'basis':'historical-allocation'},'ASSIGNED'))
        if row['status']=='DRAFT' and row['snapshot_sha256'] is None:
            if current_text!=row['narrative']:edits['narrative']=current_text
            if current_source!=json.loads(row['source_json']):edits['source_json']=compact(current_source)
        else:
            if current_text!=row['narrative']:doc.update(narrative=current_text,narrativeHash=sha(row['narrative']))
            if current_source!=json.loads(row['source_json']):doc.update(source=current_source,sourceHash=sha(row['source_json']))
            if doc and projection is None:tx.lines.append(sql_row('REPORT_DIRECTORY_DISPLAY',0,row['report_id'],doc))
            elif projection and doc!=json.loads(projection['payload_json']):
                tx.update('runtime_state',projection,{'payload_json':compact(doc)},keys=('namespace','owner_id','scope_key'),version='revision')
        tx.update('quality_report',row,edits,version='version' if row['status']=='DRAFT' else None)
    for row in rows(read,'runtime_state','namespace owner_id scope_key current_ref revision state_code payload_json',
            "namespace IN ('DETECTION_UPLOAD_METADATA','DETECTION_RESULT_METADATA','STAGE_ARCHIVE_FOLDER','TASK_STAGE','BATCH_STAGE','FIELD_DISPATCH_TASK','OSS_KEY_ALIAS')"):
        ns=row['namespace'];raw=json.loads(row['payload_json']);edits={}
        if ns in ('TASK_STAGE','BATCH_STAGE') and row['state_code']!='ACTIVE':continue
        t=byid.get(row['owner_id']) or bytask.get(row['scope_key']) or bytask.get(raw.get('taskId'))
        if ns=='OSS_KEY_ALIAS':
            # The former bookmark is evidence used in the exact-key lookup.
            updated={**raw,'target':ref.path(raw['target'])}
        else:
            updated=ref.document(raw,t)
            if ns=='STAGE_ARCHIVE_FOLDER':
                edits['current_ref']=ref.path(row['current_ref'])
            if ns in ('TASK_STAGE','BATCH_STAGE') and row['scope_key'] in allocations:
                a=allocations[row['scope_key']];updated['archiveCustodian']={'employeeNumber':a['employee'],'userId':a['user'],'basis':a['basis']}
        if updated!=raw:edits['payload_json']=compact(updated)
        tx.update('runtime_state',row,edits,keys=('namespace','owner_id','scope_key'),version='revision')

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('phase',choices=('prepare','database','stage','verify','retire'))
    parser.add_argument('--directory',required=True,type=Path)
    parser.add_argument('--camera-register',type=Path)
    parser.add_argument('--schema',default='doorhandle_compact_candidate_340e254220')
    args=parser.parse_args();d=args.directory.resolve();os.umask(0o077)
    if args.phase=='prepare':
        if args.camera_register is None:parser.error('prepare requires the verified pre-renumbering camera register')
        prepare(d,args.camera_register);return
    plan=read_json(d/'plan.json')
    if sha((d/'objects.json').read_bytes())!=plan['objectPlan'] or sha((d/'migration.sql').read_bytes())!=plan['sql']:
        raise ValueError('Pinned migration plan changed')
    if args.phase=='database':
        if not re.fullmatch(r'doorhandle_compact_candidate_340e254220|canonical_ref_[0-9a-f]{8}',args.schema):raise ValueError('Unexpected database')
        client=['docker','exec','-i','doorhandle-lab-340e254220','sh','-c',
                'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --protocol=socket -uroot -BN --default-character-set=utf8mb4 "$1"','db',args.schema]
        applied=subprocess.check_output(client,input=b"SELECT payload_json->>'$.objects' FROM runtime_state WHERE namespace='CANONICAL_REFERENCE_RELEASE' AND owner_id=0 AND scope_key='LOCAL';").decode().strip()
        if applied:
            if applied!=plan['objectPlan']:raise ValueError('A different reference migration was applied')
            print('Matching migration already applied');return
        sql=(d/'migration.sql').read_bytes()
        subprocess.run(client,input=sql,check=True)
    else:
        if args.phase=='retire' and not (d/'pre-retirement-readback.json').is_file():
            raise ValueError('Missing deployed readback before retiring former objects')
        ops=read_json(d/'objects.json')
        if args.phase=='retire':ops=[v for v in ops if v['old']!=v['new']]
        source=(ROOT/'script/local/canonical-oss.py').read_text()
        subprocess.run(['docker','exec','-i','doorhandle-monolith-detection-worker-1','python','-c',source,args.phase],
                       input=compact(ops).encode(),check=True)
if __name__=='__main__':main()
