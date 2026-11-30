"""Backfill the numbered business archive from exact task and object evidence on local 8080."""
import argparse
import base64
from collections import Counter, defaultdict
import hashlib
import json
import os
from pathlib import Path
import runpy
import subprocess

ROOT = Path(__file__).resolve().parents[2]
STAGES = runpy.run_path(str(ROOT/'script/local/backfill-oss-stage-folders.py'))
SQL = STAGES['local_sql']
WORKER = ROOT/'script/local/numbered-folder-objects.py'
FIELDS = ('id','version','task_id','task_type','status','source_oss_prefix','result_oss_prefix','result_json_oss_key',
          'upload_number','detection_number','verification_number','original_image_keys_json','preview_image_keys_json')
EXT = ('.jpg','.jpeg','.png','.bmp','.webp','.tif','.tiff','.gif')


def pack(value):
    return json.dumps(value, ensure_ascii=False, separators=(',', ':'))


def digest(data):
    return hashlib.sha256(data).hexdigest()


def literal(value):
    return "CONVERT(X'"+str(value).encode().hex()+"' USING utf8mb4)"


def remote(op, data):
    # If the normal worker is quiesced for publication, a one-shot instance uses precisely its service configuration.
    compose = ROOT/'work/single-local-8080/main'
    running = subprocess.check_output(['docker','inspect','doorhandle-monolith-detection-worker-1','--format','{{.State.Running}}'],text=True).strip()=='true'
    command = ['docker','exec','-i','doorhandle-monolith-detection-worker-1'] if running else [str(compose),'run','--rm','-T','--no-deps','--entrypoint','python','detection-worker']
    source = WORKER.read_text()
    if running: command.append('python')
    result = subprocess.run(command+['-c',source,op], input=pack(data), text=True, stdout=subprocess.PIPE)
    if result.returncode:
        raise RuntimeError('OSS operation failed: ' + op)
    return json.loads(result.stdout)


def write(path, data):
    temp = path.with_suffix('.tmp')
    temp.write_text(pack(data)+'\n');temp.replace(path)


def rows():
    fields = ','.join("'"+c+"',"+c for c in FIELDS)
    return [json.loads(line) for line in SQL('SELECT JSON_OBJECT('+fields+') FROM detection_task ORDER BY id').splitlines()]


def members(row, field):
    value = row[field] or []
    return json.loads(value) if isinstance(value,str) else value


def plan(directory):
    snapshot = rows()
    tasks = {t['task_id']:t for t in snapshot}
    stages = STAGES['stage_records']()
    inventory = remote('inventory', {})
    attached = Counter()
    for number,stage in stages.items():
        t=tasks[stage['document']['taskId']]
        key=t['source_oss_prefix' if number.startswith('SC-') else 'result_oss_prefix']
        if key and not number.startswith('JY-'): attached[number[:2],key.rstrip('/')+'/']+=1
    task_prefix_count=Counter(t['source_oss_prefix'] for t in snapshot)
    metadata_keys=set()
    folders={}; copies={}; moves=[]; missing=Counter()
    for number, stage in stages.items():
        st=number[:2]; root=stage['prefix']; t=tasks[stage['document']['taskId']]
        destdoc=root+'metadata.json'
        if destdoc not in inventory: raise ValueError('Missing registered stage '+number)
        metadata_keys.add(destdoc)
        existing={k[len(root):] for k in inventory if k.startswith(root+'images/') and not k.endswith('/')}
        f={'number':number,'id':t['id'],'identity':stage['document'],'images':sorted(existing)}
        folders[root]=f
        if st=='JY':continue
        field,srcfield=('original_image_keys_json','source_oss_prefix') if st=='SC' else ('preview_image_keys_json','result_oss_prefix')
        declared=members(t,field); raw=t[srcfield] or ''
        if not raw.startswith('detection/'):continue
        src=raw.rstrip('/')+'/'
        if src=='detection/':raise ValueError('Unscoped source folder')
        unique=attached[st,src]==1
        # Explicit manifests govern membership; a shared prefix alone cannot assign a photo to a batch.
        image_keys=list(dict.fromkeys(k for k in declared if isinstance(k,str) and k.startswith('detection/') and k in inventory))
        missing[st]+=sum(isinstance(k,str) and k.startswith('detection/') and k not in inventory for k in declared)
        if not declared and unique:
            image_keys=[k for k in inventory if k.startswith(src) and k.lower().endswith(EXT)]
        new={}
        for old in image_keys:
            relative=old[len(src):] if old.startswith(src) else old.rsplit('/',1)[-1]
            if not relative or any(v in ('','.','..') for v in relative.split('/')) or '\\' in relative:
                raise ValueError('Invalid image member')
            dest=root+'images/'+relative
            if dest in copies and copies[dest][0]!=old:raise ValueError('Different sources for '+dest)
            copies[dest]=[old,dest,inventory[old]];new[old]=dest;existing.add('images/'+relative)
        f['images']=sorted(existing)
        options=[src.removesuffix('images/')+'metadata.json'] if st=='SC' else [t['result_json_oss_key'],src+'metadata.json']
        prior=next((k for k in options if k and k.startswith('detection/') and k in inventory),None)
        if prior and (unique or prior==t['result_json_oss_key']):
            f['priorMetadata']=prior;metadata_keys.add(prior)
        if (st=='SC' and t['task_type']=='BATCH' and t['status']=='UPLOADED' and not t['detection_number']
                and task_prefix_count[raw]==1 and unique and declared and set(declared)==new.keys()):
            moves.append({'id':t['id'],'task':t['task_id'],'version':t['version'],'number':number,'prefix':raw,
                          'target':root,'keys':declared,'mapping':new,'metadata':prior})
    documents=remote('metadata',{k:inventory[k] for k in metadata_keys})
    write(directory/'metadata-before.json',documents)
    for root,f in folders.items():
        dest=root+'metadata.json'; original=base64.b64decode(documents[dest],validate=True)
        current=json.loads(original);f['beforeSha256']=digest(original);f['etag']=inventory[dest][1]
        source=f.get('priorMetadata');identity=f.pop('identity')
        if current.get('taskId')!=identity['taskId']:raise ValueError('Wrong ledger owner: '+root)
        if current.get('archiveType')=='STAGE_RECORD' and (f['images'] or source):
            document={**current,'archiveImages':f['images']}
            if source:
                previous=json.loads(base64.b64decode(documents[source],validate=True))
                if isinstance(previous,dict) and previous.get('taskId') in (None,identity['taskId']):
                    document['sourceMetadata']=previous
            f['document']=document
    return {'folders':folders,'copies':list(copies.values()),'moves':moves,'missingListedImages':missing,
            'inputRows':len(snapshot),'revision':subprocess.check_output(['git','rev-parse','HEAD'],cwd=ROOT,text=True).strip()}


def catalog(plan):
    statements=['SET NAMES utf8mb4;','CREATE TEMPORARY TABLE folder_guard(ok TINYINT NOT NULL CHECK(ok=1));','START TRANSACTION;']
    def guard(expr):statements.append('INSERT INTO folder_guard SELECT ('+expr+');')
    for root,f in plan['folders'].items():
        id=f['id'];n=literal(f['number']);p=literal(root);data=literal(pack({'images':f['images']}))
        guard(f"SELECT COUNT(*)=1 FROM runtime_state WHERE namespace='BATCH_STAGE' AND owner_id={id} AND scope_key={n}")
        statements.append("INSERT INTO runtime_state(namespace,owner_id,scope_key,current_ref,payload_json,created_at) "+
                          f"VALUES('STAGE_ARCHIVE_FOLDER',{id},{n},{p},{data},UTC_TIMESTAMP(6)) ON DUPLICATE KEY UPDATE owner_id=owner_id;")
        guard(f"SELECT COUNT(*)=1 FROM runtime_state WHERE namespace='STAGE_ARCHIVE_FOLDER' AND owner_id={id} AND scope_key={n} AND BINARY current_ref=BINARY {p} AND BINARY payload_json=BINARY {data}")
    for m in plan['moves']:
        id=m['id']; t=literal(m['task']);n=literal(m['number']);old=literal(m['prefix']);new=literal(m['target']+'images/')
        array=literal(pack([m['mapping'][k] for k in m['keys']]));oldarray=literal(pack(m['keys']));v=m['version']
        base=f"id={id} AND BINARY task_id=BINARY {t} AND BINARY upload_number=BINARY {n} AND detection_number IS NULL AND status='UPLOADED'"
        verified=f"BINARY source_oss_prefix=BINARY {new} AND JSON_CONTAINS(original_image_keys_json,{array}) AND JSON_LENGTH(original_image_keys_json)=JSON_LENGTH({array})"
        statements.append("UPDATE detection_task SET source_oss_prefix="+new+",original_image_keys_json="+array+
                          f",version=version+1,updated_at=updated_at WHERE {base} AND version={v} AND BINARY source_oss_prefix=BINARY {old} "+
                          f"AND JSON_CONTAINS(original_image_keys_json,{oldarray}) AND JSON_LENGTH(original_image_keys_json)=JSON_LENGTH({oldarray}) "+
                          f"AND NOT EXISTS(SELECT 1 FROM quality_report WHERE BINARY task_id=BINARY {t});")
        guard(f"SELECT COUNT(*)=1 FROM detection_task WHERE {base} AND {verified} AND version={v+1}")
        statements.append(f"UPDATE runtime_state SET payload_json=JSON_SET(payload_json,'$.snapshot.sourceOssPrefix',{new},'$.snapshot.originalImageKeysJson',{array},'$.snapshot.version',{v+1}),revision=revision+1,updated_at=updated_at "+
                          f"WHERE namespace='BATCH_STAGE' AND owner_id={id} AND scope_key={n} AND state_code='ACTIVE' AND BINARY(payload_json->>'$.snapshot.sourceOssPrefix')=BINARY {old};")
        guard(f"SELECT COUNT(*)=1 FROM runtime_state WHERE namespace='BATCH_STAGE' AND owner_id={id} AND scope_key={n} AND BINARY(payload_json->>'$.snapshot.sourceOssPrefix')=BINARY {new}")
        aliases=dict(m['mapping'])
        if m['metadata']:aliases[m['metadata']]=m['target']+'metadata.json'
        for k,dest in aliases.items():
            key=literal(k);target=literal(dest)
            statements.append("INSERT INTO runtime_state(namespace,owner_id,scope_key,payload_json) "+
                              f"VALUES('OSS_KEY_ALIAS',0,SHA2({key},256),JSON_OBJECT('source',{key},'target',{target})) ON DUPLICATE KEY UPDATE owner_id=owner_id;")
            guard(f"SELECT COUNT(*)=1 FROM runtime_state WHERE namespace='OSS_KEY_ALIAS' AND owner_id=0 AND scope_key=SHA2({key},256) AND BINARY(payload_json->>'$.source')=BINARY {key} AND BINARY(payload_json->>'$.target')=BINARY {target}")
    return '\n'.join([*statements,'COMMIT;','DROP TEMPORARY TABLE folder_guard;',''])


def main():
    p=argparse.ArgumentParser()
    p.add_argument('op',choices=['prepare','copy','finish','verify','catalog'])
    p.add_argument('directory',type=Path)
    args=p.parse_args();d=args.directory
    os.umask(0o077);d.mkdir(parents=True,exist_ok=True)
    target=d/'plan.json'
    if args.op=='prepare':
        if target.exists():raise ValueError('Reuse the existing plan or choose a new evidence directory')
        result=plan(d);write(target,result)
        (d/'catalog.sql').write_text(catalog(result))
        print(pack({'folders':len(result['folders']),'copies':len(result['copies']),'moves':len(result['moves']),'missingListedImages':result['missingListedImages']}));return
    data=json.loads(target.read_bytes());sha=digest(target.read_bytes())
    if args.op=='copy':
        write(d/'copies.json',{'plan':sha,'objects':remote('copy',data['copies'])});return
    copied=json.loads((d/'copies.json').read_bytes())
    if copied['plan']!=sha or set(copied['objects'])!={x[1] for x in data['copies']}:raise ValueError('Invalid copy receipt')
    if args.op=='finish':
        print(remote('finish',data['folders']));return
    if args.op=='verify':
        result=remote('verify',{'folders':data['folders'],'copied':copied['objects']})
        write(d/'verified-oss.json',{'plan':sha,**result});print(pack(result));return
    if json.loads((d/'verified-oss.json').read_bytes())['plan']!=sha:raise ValueError('Missing archive readback')
    if subprocess.check_output(['git','rev-parse','HEAD'],cwd=ROOT,text=True).strip()!=data['revision']:
        raise ValueError('Deployment revision differs from plan')
    source=catalog(data)
    if (d/'catalog.sql').read_text()!=source:raise ValueError('Unexpected database migration')
    sql=(ROOT/'sql/mysql/compact/022-stage-folder-number.sql').read_text()+source
    subprocess.run(['docker','exec','-i','doorhandle-lab-340e254220','sh','-c',
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --protocol=socket -uroot --default-character-set=utf8mb4 "$1"',
        'mysql','doorhandle_compact_candidate_340e254220'],input=sql,text=True,check=True)


if __name__=='__main__':
    main()
