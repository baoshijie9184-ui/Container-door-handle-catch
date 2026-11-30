#!/usr/bin/env python3
"""Relocate registered CDHC stages. A prepared plan is immutable, repeatable and locally recoverable."""
import argparse
import base64
from collections import Counter
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import subprocess

ROOT=Path(__file__).resolve().parents[2]
HERE=ROOT/'work/oss-owner-layout-8080'
PRIVATE=HERE/'private'
spec=importlib.util.spec_from_file_location('stage_folders',ROOT/'script/local/backfill-oss-stage-folders.py')
folders=importlib.util.module_from_spec(spec)
spec.loader.exec_module(folders)
old_dir=re.compile(r'^CDHC/(主管|员工)/(上传图片|检测图片|质检图片)/((?:SUP|DET)-[0-9]{3,4})/')
fields=('id','task_id','task_type','image_folder_name','upload_number','detection_number','verification_number',
        'version','dispatch_id','last_finished_event_id','source_oss_prefix','result_oss_prefix','result_json_oss_key',
        'original_image_keys_json','preview_image_keys_json','review_annotations_json','defect_evidence_json','statistics_json')

def dump(value):
    return json.dumps(value,ensure_ascii=False,separators=(',',':'),allow_nan=False)

def sha(data):
    return hashlib.sha256(data).hexdigest()

def save(path,value):
    temp=path.with_suffix(path.suffix+'.tmp')
    temp.write_text(value if isinstance(value,str) else dump(value)+'\n')
    temp.chmod(0o600);temp.replace(path)

def hexstr(value):
    return 'NULL' if value is None else "CONVERT(X'"+str(value).encode().hex()+"' USING utf8mb4)"

def tasks(sql):
    pairs=','.join("'"+field+"',"+field for field in fields)
    lines=sql("SELECT JSON_OBJECT("+pairs+") FROM detection_task WHERE source_oss_prefix LIKE 'CDHC/%' OR result_oss_prefix LIKE 'CDHC/%'")
    return [json.loads(line) for line in lines.splitlines()]

def json_value(value):
    return json.loads(value) if isinstance(value,str) else value

def locations(rows,records):
    result={}
    def add(old,number):
        if not (old and old_dir.match(old)):return
        if not old.endswith('/') or number not in records:raise ValueError('Missing archive stage: '+old)
        role,stage,employee=old_dir.match(old).groups()
        prefix=records[number]['prefix']
        if (stage!=records[number]['document']['stage'] or prefix.split('/')[1]!=role or
            prefix.split('/')[2]!=employee[:4]+f'{int(employee[4:]):03d}'):
            raise ValueError('Operator differs from archived evidence: '+number)
        if old in result and result[old]!=number:raise ValueError('Conflicting stage target: '+old)
        result[old]=number
    for row in rows:
        source=row['source_oss_prefix'] or ''
        if source.endswith('/images/'):add(source[:-len('images/')],row['upload_number'])
        add(row['result_oss_prefix'],row['detection_number'])
        archive=(json_value(row['review_annotations_json']) or {}).get('archive',{})
        add(archive.get('prefix'),row['verification_number'])
    return result

def relocate(value,paths,hashes=None):
    if isinstance(value,str):
        for old,target in paths.items():
            if value.startswith(old):return target+value[len(old):]
        if 'CDHC/' in value and value.lstrip().startswith(('{','[')):
            try:doc=json.loads(value)
            except ValueError:return value
            new=relocate(doc,paths,hashes)
            if new!=doc:return dump(new)
        return value
    if isinstance(value,list):return [relocate(item,paths,hashes) for item in value]
    if isinstance(value,dict):
        new={(hashes or {}).get(k,k):relocate(v,paths,hashes) for k,v in value.items()}
        if len(new)!=len(value):raise ValueError('Annotation keys collide during relocation')
        return new
    return value

def edition_keys(row,paths):
    if not row['review_annotations_json']:return {}
    result={}
    for original in json_value(row['original_image_keys_json']) or []:
        def key(convert):
            values=[row['task_id'],row['dispatch_id'],row['last_finished_event_id'],
                    convert(row['result_json_oss_key']),convert(original)]
            return sha('\n'.join('null' if v is None else v for v in values).encode())
        result[key(lambda v:v)]=key(lambda v:relocate(v,paths))
    registered={k for k in json_value(row['review_annotations_json']) if re.fullmatch('[a-f0-9]{64}',k)}
    if not registered.issubset(result):raise ValueError('Unresolved annotation identity: '+row['task_id'])
    return result

def metadata(original,record,paths):
    doc=relocate(original,paths)
    facts=record['document']
    for field in ('taskId','stage','uploadNumber','detectionNumber','verificationNumber'):
        if field not in facts:continue
        if doc.get(field) is not None and doc[field]!=facts[field]:raise ValueError('Conflicting metadata '+field+': '+record['prefix'])
        doc[field]=facts[field]
    old=doc.get('operator') or {}
    current=facts.get('operator') or {}
    if current.get('employeeNumber') and old.get('employeeNumber') and old['employeeNumber']!=current['employeeNumber']:
        if old['employeeNumber'][:4]!=current['employeeNumber'][:4] or int(old['employeeNumber'][4:])!=int(current['employeeNumber'][4:]):
            raise ValueError('Conflicting historical operator')
        old.setdefault('employeeNumberAtOperation',old['employeeNumber'])
    doc['operator']={**old,**current} if old or current else None
    return doc

def checked_update(table,where,changes,jsoncols=(),extra=()):
    if not changes:return []
    def val(k,v):
        literal=hexstr(dump(v) if k in jsoncols and v is not None else v)
        return 'CAST('+literal+' AS JSON)' if k in jsoncols and v is not None else literal
    def equal(k,v):
        return k+' <=> '+val(k,v) if k in jsoncols else 'BINARY '+k+' <=> BINARY '+val(k,v)
    prior=' AND '.join(equal(k,a) for k,(a,b) in changes.items())
    final=' AND '.join(equal(k,b) for k,(a,b) in changes.items())
    sets=','.join([k+'='+val(k,b) for k,(a,b) in changes.items()]+list(extra))
    return ['UPDATE '+table+' SET '+sets+' WHERE '+where+' AND '+prior+';',
            'INSERT INTO layout_guard SELECT COUNT(*)=1 FROM '+table+' WHERE '+where+' AND '+final+';']

def prepare():
    if (PRIVATE/'plan.json').exists():raise ValueError('Use the existing plan and its matching revision')
    sql=folders.local_sql
    records=folders.stage_records(sql,namespace="TASK_STAGE")
    rows=tasks(sql)
    loc=locations(rows,records)
    paths={old:records[number]['prefix'] for old,number in loc.items()}
    backup=folders.remote('capture')
    if backup['bucket']!='handlecatchs' or not backup['old']:raise ValueError('No source objects found')
    files,aliases={},{}
    for key,obj in backup['old'].items():
        if not obj['size']:continue
        matches=[old for old in paths if key.startswith(old)]
        if len(matches)!=1:raise ValueError('Unregistered source object: '+key)
        old=matches[0];target=relocate(key,paths);number=loc[old]
        raw=base64.b64decode(obj['data'],validate=True)
        if sha(raw)!=obj['sha256']:raise ValueError('Source checksum differs: '+key)
        if key==old+'metadata.json':
            raw=dump(metadata(json.loads(raw),records[number],paths)).encode()
        elif not key.startswith(old+'images/'):raise ValueError('Unexpected stage object: '+key)
        if target in files:raise ValueError('Duplicate archive destination: '+target)
        headers=dict(obj['headers']);headers['x-oss-object-acl']=obj['acl']
        files[target]={'data':base64.b64encode(raw).decode(),'sha256':sha(raw),'headers':headers}
        aliases[key]=target
    for old,number in loc.items():
        if old+'metadata.json' not in aliases:raise ValueError('Original archive lacks metadata: '+number)
    statements=['SET NAMES utf8mb4;','DROP TEMPORARY TABLE IF EXISTS layout_guard;',
                'CREATE TEMPORARY TABLE layout_guard(ok TINYINT NOT NULL CHECK(ok=1));','START TRANSACTION;']
    protected={}
    upload_names={r['upload_number']:r['image_folder_name'] for r in rows if r['task_type'] in ('BATCH','BATCH_DIRECT','SINGLE')}
    changed=0
    for row in rows:
        hashes=edition_keys(row,paths)
        name=row['image_folder_name']
        source_leaf=(row['source_oss_prefix'] or '').removesuffix('images/').rstrip('/').rsplit('/',1)[-1]
        if row['task_type']=='OSS_FOLDER' and name==source_leaf:name=upload_names.get(row['upload_number']) or name
        new={k:relocate(row[k],paths,hashes) for k in fields if k.endswith(('_json','_prefix','_key'))}
        new['image_folder_name']=name
        changes={k:(row[k],v) for k,v in new.items() if row[k]!=v}
        if not changes:continue
        changes['version']=(row['version'],row['version']+1)
        statements+=checked_update('detection_task','id='+str(row['id']),changes,{'review_annotations_json'},('updated_at=updated_at',))
        protected[row['task_id']]=(hashes,name,row['version']+1)
        changed+=1
    source_sql="""SELECT JSON_OBJECT('ns',namespace,'owner',owner_id,'scope',scope_key,'state',state_code,'revision',revision,'doc',payload_json)
        FROM runtime_state WHERE namespace IN ('DETECTION_UPLOAD_METADATA','TASK_STAGE') AND CAST(payload_json AS CHAR) LIKE '%CDHC/%'"""
    for line in sql(source_sql).splitlines():
        r=json.loads(line);doc=json_value(r['doc'])
        if r['ns']=='TASK_STAGE':
            if r['state']=='SEALED':continue
            hashes,name,version=protected[doc['taskId']]
            after=relocate(doc,paths,hashes)
            after['snapshot']['imageFolderName']=name
            if 'version' in after['snapshot']:after['snapshot']['version']=version
        else:
            rec=next(row for row in rows if row['task_id']==r['scope'])
            after=metadata(doc,records[rec['upload_number']],paths)
        if after!=doc:
            where='namespace='+hexstr(r['ns'])+' AND owner_id='+str(r['owner'])+' AND scope_key='+hexstr(r['scope'])
            statements+=checked_update('runtime_state',where,{'payload_json':(r['doc'],dump(after)),'revision':(r['revision'],r['revision']+1)})
    for old,new in aliases.items():
        doc=hexstr(dump({'source':old,'target':new}))
        scope=hexstr(sha(old.encode()))
        statements+=["INSERT INTO runtime_state(namespace,owner_id,scope_key,payload_json,created_at,updated_at) VALUES('OSS_KEY_ALIAS',0,"+scope+','+doc+",UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)) ON DUPLICATE KEY UPDATE owner_id=owner_id;",
                     "INSERT INTO layout_guard SELECT COUNT(*)=1 FROM runtime_state WHERE namespace='OSS_KEY_ALIAS' AND owner_id=0 AND scope_key="+scope+' AND CAST(payload_json AS JSON)=CAST('+doc+' AS JSON);']
    statements+=['COMMIT;','DROP TEMPORARY TABLE layout_guard;']
    script='\n'.join(statements)+'\n'
    plan={**backup,'records':records,'roots':folders.owner_directories(records,sql),'files':files,'aliases':aliases,
          'changedTasks':changed,'migrationSha256':sha(script.encode())}
    save(PRIVATE/'migration.sql',script);save(PRIVATE/'plan.json',plan)
    return {'records':len(records),'oldObjects':len(backup['old']),'artifacts':len(files),'changedTasks':changed,
            'migrationSha256':plan['migrationSha256']}

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('op',choices=('prepare','stage','check','retire','retire-markers'))
    op=parser.parse_args().op
    os.umask(0o077);PRIVATE.mkdir(parents=True,exist_ok=True)
    if op=='prepare':print(dump(prepare()));return
    current=subprocess.check_output(['git','rev-parse','HEAD'],cwd=ROOT,text=True).strip()
    plan=json.loads((PRIVATE/'plan.json').read_text())
    verification=json.loads((HERE/'verification.json').read_text())
    mysql=json.loads((HERE/'mysql-verification.json').read_text())
    assert verification['passed'] and verification['revision']==current and mysql['passed'] and mysql['revision']==current
    assert sha((PRIVATE/'migration.sql').read_bytes())==plan['migrationSha256']==mysql['migrationSha256']
    if op=='stage':
        assert folders.stage_records(namespace='TASK_STAGE')==plan['records'],'Ledger changed before copy'
    if op.startswith('retire'):
        live=json.loads((HERE/'live-archive.json').read_text())
        assert live['passed'] and live['revision']==current and live['migrationSha256']==plan['migrationSha256']
    result=folders.remote(op,plan)
    result.update(revision=current,migrationSha256=plan['migrationSha256'],changedTasks=plan['changedTasks'])
    save(HERE/(op+'.json'),result)
    if op.startswith('retire') or op=='check':
        numbers=sorted(plan['records'],key=lambda n:(list(folders.STAGES).index(n[:2]),int(n[3:])))
        save(HERE/'OSS目录清单.txt',''.join(n+'\t'+plan['records'][n]['prefix']+'\n' for n in numbers))
    print(dump(result))


if __name__=='__main__':main()
