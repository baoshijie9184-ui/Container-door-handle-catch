#!/usr/bin/env python3
"""Reissue stage references by the proven upload lineage, retaining the original ledger and object bytes."""
import argparse
import base64
from collections import defaultdict,Counter
import importlib.util
import json
import os
from pathlib import Path
import subprocess

ROOT=Path(__file__).resolve().parents[2]
HERE=ROOT/'work/batch-stage-8080'
PRIVATE=HERE/'private'
spec=importlib.util.spec_from_file_location('archive_layout',ROOT/'script/local/migrate-oss-owner-layout.py')
layout=importlib.util.module_from_spec(spec)
spec.loader.exec_module(layout)
folders=layout.folders
sha,dump,save,hexstr=layout.sha,layout.dump,layout.save,layout.hexstr
STAGE_FIELDS={'uploadNumber','detectionNumber','verificationNumber','taskNumber'}

def remote(op,payload):
    common=(ROOT/'script/local/oss-owner-objects.py').read_text().rsplit("if __name__=='__main__':",1)[0]
    source=common+(ROOT/'script/local/oss-batch-number-objects.py').read_text()
    worker='doorhandle-monolith-detection-worker-1'
    if subprocess.check_output(['docker','inspect',worker,'--format','{{.State.Running}}'],text=True).strip()=='true':
        cmd=['docker','exec','-i',worker,'python','-c',source,op]
    else:
        cmd=[str(ROOT/'work/single-local-8080/main'),'run','--rm','--no-deps','-T','--entrypoint','python','detection-worker','-c',source,op]
    return json.loads(subprocess.check_output(cmd,input=dump(payload),text=True,cwd=ROOT))

def assign(records,stages,objects):
    groups=defaultdict(list)
    for old,row in records.items():
        doc=row['document']
        group=doc.get('uploadNumber') or doc['detectionNumber']
        groups[group].append(old)
    order=lambda n:(json.loads(stages[n]['doc']).get('snapshot',{}).get('createdAt') or '',stages[n]['owner'],n)
    roots=sorted(groups,key=order)
    owner_of={n:g for g,members in groups.items() for n in members}
    protected=defaultdict(set)
    for key in objects:
        parts=key.split('/')
        if len(parts)>6 and parts[5]=='images':
            protected[int(parts[4].split('-')[-1])].add(owner_of[parts[4]])
    assigned={};used=set()
    def available(value,g):
        return value not in used and (not protected[value] or g in protected[value])
    # Keep published verification references first. Keep an upload or model number when it is still available.
    for stage in ('JY','SC','JC'):
        for g in roots:
            if g in assigned:continue
            choices=sorted((n for n in groups[g] if n.startswith(stage+'-')),key=order)
            for n in choices:
                v=int(n.rsplit('-',1)[1])
                if available(v,g):
                    assigned[g]=v;used.add(v);break
    candidate=1
    for g in roots:
        if g in assigned:continue
        while not available(candidate,g):candidate+=1
        assigned[g]=candidate;used.add(candidate)
    mapping={};rounds={}
    for g in roots:
        tail=f'{assigned[g]:03d}'
        if g.startswith('SC-'):mapping[g]='SC-'+tail
        runs=sorted((n for n in groups[g] if n.startswith('JC-')),key=order)
        if runs:rounds[tail]=len(runs)
        for i,n in enumerate(runs,1):
            mapping[n]=('JC-' if i==1 else f'JC-R{i}-')+tail
        for n in groups[g]:
            if n.startswith('JY-'):mapping[n]='JY'+mapping[stages[n]['parent']][2:]
    if set(mapping)!=set(records) or len(set(mapping.values()))!=len(records):
        raise ValueError('Ambiguous batch numbering')
    return mapping,rounds,len(roots)

def document(value,numbers,paths,hashes=None,field=''):
    if isinstance(value,dict):
        result={(hashes or {}).get(k,k):document(v,numbers,paths,hashes,k) for k,v in value.items()}
        if len(result)!=len(value):raise ValueError('Review edition collision')
        return result
    if isinstance(value,list):return [document(v,numbers,paths,hashes) for v in value]
    if isinstance(value,str):
        if field in STAGE_FIELDS:return numbers.get(value,value)
        if value.startswith('CDHC/'):
            parts=value.split('/',5)
            if len(parts)==6:
                original='/'.join(parts[:5])+'/'
                return paths.get(original,original)+parts[5]
        if value.lstrip().startswith(('{','[')) and ('CDHC/' in value or field.endswith('Json')):
            try:parsed=json.loads(value)
            except ValueError:return value
            new=document(parsed,numbers,paths,hashes)
            if new!=parsed:return dump(new)
    return value

def runtime_rows(sql,where):
    expr="JSON_OBJECT('owner',owner_id,'key',scope_key,'parent',current_ref,'namespace',namespace,'state',state_code,'rev',revision,'doc',payload_json)"
    return [json.loads(x) for x in sql("SELECT "+expr+" FROM runtime_state WHERE "+where+" ORDER BY namespace,owner_id,scope_key").splitlines()]

def prepare():
    sql=folders.local_sql
    if (PRIVATE/'plan.json').exists():raise ValueError('Existing prepared plan must be preserved')
    if sql("SELECT COUNT(*) FROM runtime_state WHERE namespace='BATCH_STAGE'")!='0':raise ValueError('Batch ledger already installed')
    backup=PRIVATE/'oss-before.json'
    if not backup.exists():save(backup,remote('capture',{}))
    captured=json.loads(backup.read_text())
    original=captured['objects']
    source=folders.stage_records(sql,'TASK_STAGE')
    stages={s['key']:s for s in runtime_rows(sql,"namespace='TASK_STAGE'")}
    numbers,rounds,batches=assign(source,stages,original)
    paths={r['prefix']:r['prefix'].rsplit('/',2)[0]+'/'+numbers[n]+'/' for n,r in source.items()}
    targets={};rich={};old_artifacts={}
    for key,obj in original.items():
        new=document(key,numbers,paths)
        if new in targets:raise ValueError('Two files share a destination: '+new)
        out=dict(obj)
        if key.endswith('/metadata.json'):
            raw=base64.b64decode(obj['data'],validate=True)
            doc=json.loads(raw);converted=document(doc,numbers,paths)
            if converted!=doc:
                encoded=dump(converted).encode()
                out.update(size=len(encoded),data=base64.b64encode(encoded).decode(),sha256=sha(encoded))
            if doc.get('archiveType')!='STAGE_RECORD':rich[new]=out;old_artifacts[key]=new
        elif '/images/' in key and not key.endswith('/'):
            rich[new]=out;old_artifacts[key]=new
        targets[new]=out
    if len(source)!=sum(k.endswith('/metadata.json') for k in targets):raise ValueError('Missing stage archives')
    for old,new in old_artifacts.items():
        if old!=new and old in targets:raise ValueError('A published object key would acquire a different owner: '+old)
    records={numbers[n]:{'prefix':paths[r['prefix']],'document':document(r['document'],numbers,paths)} for n,r in source.items()}
    fields=layout.fields
    pairs=','.join("'"+f+"',"+f for f in fields)
    rows=[json.loads(s) for s in sql("SELECT JSON_OBJECT("+pairs+") FROM detection_task ORDER BY id").splitlines()]
    statements=[(ROOT/'sql/mysql/compact/020-batch-stage-numbers.sql').read_text(),
        'DROP TEMPORARY TABLE IF EXISTS layout_guard;','CREATE TEMPORARY TABLE layout_guard(ok TINYINT NOT NULL CHECK(ok=1));',
        'START TRANSACTION;',f"INSERT INTO layout_guard SELECT COUNT(*)={len(stages)} FROM runtime_state WHERE namespace='TASK_STAGE';"]
    open_reports=set(sql("SELECT DISTINCT task_id FROM quality_report WHERE status IN ('DRAFT','SUBMITTED')").splitlines())
    identities={};changed=0;file_rows=0
    def report_projection(changes):
        fields=[]
        for column in changes:
            if column.endswith('_number'):continue  # the entity excludes public references from signed JSON
            words=column.split('_');name=words[0]+''.join(w.title() for w in words[1:])
            value="CAST(review_annotations_json AS CHAR CHARACTER SET utf8mb4)" if column=='review_annotations_json' else column
            fields.extend(["'"+name+"'",value])
        return "JSON_OBJECT("+','.join(fields)+")"
    for row in rows:
        obj=row['review_annotations_json']
        if obj and (row['source_oss_prefix'] or '').startswith('CDHC/'):hashes=layout.edition_keys(row,paths)
        else:hashes={}
        vals={k:document(row[k],numbers,paths,hashes,k) for k in fields if k.endswith(('_json','_key','_prefix'))}
        vals.update({k:numbers[row[k]] if row[k] else None for k in ('upload_number','detection_number','verification_number')})
        changes={k:(row[k],v) for k,v in vals.items() if row[k]!=v}
        version=row['version']
        if changes:
            changed+=1
            if any(k.endswith(('_key','_prefix')) for k in changes):file_rows+=1
            changes['version']=(version,version+1);version+=1
            if row['task_id'] in open_reports:
                projection=report_projection(changes);key=hexstr(row['task_id'])
                statements.append("INSERT INTO runtime_state(namespace,owner_id,scope_key,payload_json) "+
                    f"SELECT 'REPORT_SOURCE_RENUMBER',0,{key},JSON_OBJECT('before',{projection}) FROM detection_task "+
                    f"WHERE id={row['id']} AND version={row['version']} ON DUPLICATE KEY UPDATE owner_id=owner_id;")
            statements+=layout.checked_update('detection_task' ,'id='+str(row['id']),changes,{'review_annotations_json'},('updated_at=updated_at',))
            if row['task_id'] in open_reports:
                where=f"namespace='REPORT_SOURCE_RENUMBER' AND owner_id=0 AND scope_key={key}"
                statements.append(f"UPDATE runtime_state SET payload_json=JSON_SET(payload_json,'$.after',(SELECT {projection} FROM detection_task WHERE id={row['id']})) WHERE {where} AND JSON_EXTRACT(payload_json,'$.after') IS NULL;")
                statements.append(f"INSERT INTO layout_guard SELECT COUNT(*)=1 FROM runtime_state WHERE {where} AND payload_json->>'$.before.version'={row['version']} AND payload_json->>'$.after.version'={version};")
        identities[row['id']]=(hashes,version)
    for n,s in stages.items():
        orig=json.loads(s['doc'])
        hashes,version=identities[s['owner']]
        doc=document(orig,numbers,paths,hashes)
        if s['state']=='ACTIVE' and 'version' in doc['snapshot']:doc['snapshot']['version']=version
        doc['previousNumber']=n
        data=hexstr(dump(doc));new=hexstr(numbers[n])
        parent=hexstr(numbers[s['parent']] if s['parent'] else None)
        where=f"namespace='TASK_STAGE' AND owner_id={s['owner']} AND scope_key={hexstr(n)} AND revision={s['rev']} AND SHA2(payload_json,256)='{sha(s['doc'].encode())}'"
        statements+=[
          "INSERT INTO runtime_state(namespace,owner_id,scope_key,current_ref,state_code,payload_version,payload_json,revision,created_at,updated_at) "+
          f"SELECT 'BATCH_STAGE',owner_id,{new},{parent},state_code,payload_version,{data},revision,created_at,updated_at FROM runtime_state AS src WHERE {where} ON DUPLICATE KEY UPDATE owner_id=runtime_state.owner_id;",
          f"INSERT INTO layout_guard SELECT COUNT(*)=1 FROM runtime_state WHERE namespace='BATCH_STAGE' AND scope_key={new} AND owner_id={s['owner']} AND current_ref<=>{parent} AND SHA2(payload_json,256)='{sha(dump(doc).encode())}';"]
    aliases={}
    for s in runtime_rows(sql,"namespace IN ('DETECTION_UPLOAD_METADATA','OSS_KEY_ALIAS')"):
        before=json.loads(s['doc'])
        if s['namespace']=='OSS_KEY_ALIAS':
            after={**before,'target':document(before['target'],numbers,paths)}
            if after['target'] in rich:aliases[before['source']]=after['target']
        else:after=document(before,numbers,paths)
        if after!=before:
            statements+=layout.checked_update('runtime_state','namespace='+hexstr(s['namespace'])+' AND owner_id='+str(s['owner'])+' AND scope_key='+hexstr(s['key']),
                 {'payload_json':(s['doc'],dump(after)),'revision':(s['rev'],s['rev']+1)})
    for old,new in old_artifacts.items():
        if old==new:continue
        data=hexstr(dump({'source':old,'target':new}));key=hexstr(sha(old.encode()))
        statements+=[f"INSERT INTO runtime_state(namespace,owner_id,scope_key,payload_json) VALUES('OSS_KEY_ALIAS',0,{key},{data}) ON DUPLICATE KEY UPDATE owner_id=owner_id;",
          f"INSERT INTO layout_guard SELECT COUNT(*)=1 FROM runtime_state WHERE namespace='OSS_KEY_ALIAS' AND owner_id=0 AND scope_key={key} AND BINARY payload_json=BINARY {data};"]
        aliases[old]=new
    high=max(max(int(n.rsplit('-',1)[1]) for n in numbers.values()),int(sql("SELECT MAX(counter_value) FROM runtime_state WHERE namespace='TASK_NUMBER_SEQUENCE'")))
    for seq,value in {'BATCH':high,**{'ROUND-'+k:v for k,v in rounds.items()}}.items():
        statements.append(f"INSERT INTO runtime_state(namespace,owner_id,scope_key,counter_value) VALUES('TASK_NUMBER_SEQUENCE',0,{hexstr(seq)},{value}) ON DUPLICATE KEY UPDATE counter_value=GREATEST(counter_value,{value});")
    statements+=['COMMIT;','DROP TEMPORARY TABLE layout_guard;']
    migration='\n'.join(statements)+'\n'
    plan={'revisionSource':'TASK_STAGE','bucket':captured['bucket'],'objects':original,'targets':targets,'artifacts':rich,
        'records':records,'aliases':aliases,'numbers':numbers,'batches':batches,'rounds':rounds,'changedTasks':changed,
        'fileTasks':file_rows,'highWater':high,'migrationSha256':sha(migration.encode())}
    save(PRIVATE/'migration.sql',migration);save(PRIVATE/'plan.json',plan)
    return {'batches':batches,'stages':len(numbers),'changedTasks':changed,'secondRuns':sum(x-1 for x in rounds.values()),
            'example':[numbers[k] for k in ('SC-296','JC-312','JY-161')],'migrationSha256':plan['migrationSha256']}

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('op',choices=('prepare','precopy','baseline','install','restore','retire','final'))
    op=parser.parse_args().op
    os.umask(0o077);PRIVATE.mkdir(parents=True,exist_ok=True)
    if op=='prepare':print(dump(prepare()));return
    plan=json.loads((PRIVATE/'plan.json').read_text())
    revision=subprocess.check_output(['git','rev-parse','HEAD'],cwd=ROOT,text=True).strip()
    verified=json.loads((HERE/'mysql-verification.json').read_text())
    regression=json.loads((HERE/'verification.json').read_text())
    assert regression['passed'] and regression['revision']==revision and verified['passed'] and verified['revision']==revision
    assert sha((PRIVATE/'migration.sql').read_bytes())==plan['migrationSha256']==verified['migrationSha256']
    if op=='retire':
        live=json.loads((HERE/'live-archive.json').read_text())
        assert live['passed'] and live['revision']==revision and live['migrationSha256']==plan['migrationSha256']
    receipt=remote(op,plan)
    receipt.update(revision=revision,migrationSha256=verified['migrationSha256'])
    save(HERE/(op+'.json'),receipt)
    if op=='final':
        live_records=folders.stage_records()
        assert live_records==plan['records'],'Database and OSS stage identities differ'
        save(HERE/'批次目录清单.txt',''.join(n+'\t'+r['prefix']+'\n' for n,r in sorted(live_records.items(),key=lambda i:(int(i[0].rsplit('-',1)[1]),list(folders.STAGES).index(i[0][:2]),i[0]))))
    print(dump(receipt))

if __name__=='__main__':main()
