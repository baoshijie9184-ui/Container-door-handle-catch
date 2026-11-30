"""OSS part of the owner-directory migration. Executed inside the existing business worker."""
import base64
import hashlib
import json
import re
import sys
from concurrent.futures import ThreadPoolExecutor
from threading import local
from time import sleep

import oss2
from kafka_settings import KafkaWorkerSettings
from kafka_detection_worker import create_oss_bucket, folder_source_bucket

settings=KafkaWorkerSettings.from_env()
reader=folder_source_bucket(create_oss_bucket(settings))
if reader.bucket_name!='handlecatchs' or settings.oss_bucket!=reader.bucket_name:
    raise ValueError('Incorrect business bucket')
thread=local()
def writer():
    if not hasattr(thread,'bucket'):
        thread.bucket=create_oss_bucket(settings)
    return thread.bucket

def digest(data):
    return hashlib.sha256(data).hexdigest()

def encode(doc):
    return json.dumps(doc,ensure_ascii=False,separators=(',',':')).encode()

def inventory():
    return {o.key:{'size':o.size,'etag':o.etag} for o in oss2.ObjectIterator(reader,prefix='CDHC/',max_keys=1000)}

def older(key):
    return re.match(r'^CDHC/(?:主管|员工|待归档)/(上传图片|检测图片|质检图片)/',key) is not None

def owner_key(key):
    return re.fullmatch(r'CDHC/(?:主管/(?:SUP|历史账号)-[0-9]{3}|员工/(?:DET|COL|MNT|历史账号)-[0-9]{3}|待归档/(?:待校验|操作人待核实))/(SC|JC|JY)/(?:\1(?:-R(?!1-)[1-9][0-9]{0,5})?-[0-9]{3,}/(?:metadata\.json|images/(?:[^/]+/)*[^/]+)?)?',key) is not None and all(s not in ('.','..') for s in key.split('/'))

def bounded_get(key,etag,expected):
    obj=writer().get_object(key,headers={'If-Match':'"'+etag.strip('"')+'"'})
    data=obj.read(expected+1)
    if len(data)!=expected:
        raise ValueError('Incorrect OSS length: '+key)
    return data,obj.headers

def capture(pair):
    key,row=pair
    if not row['size']:
        return key,row
    if row['size']>26*1024*1024:
        raise ValueError('Unexpected object size: '+key)
    data,headers=bounded_get(key,row['etag'],row['size'])
    preserved={k:v for k,v in headers.items() if k.lower() in (
        'content-type','content-disposition','content-encoding','cache-control','content-language',
        'expires','x-oss-server-side-encryption','x-oss-server-side-encryption-key-id','x-oss-storage-class')
        or k.lower().startswith('x-oss-meta-')}
    acl=writer().get_object_acl(key).acl
    return key,{**row,'data':base64.b64encode(data).decode(),'sha256':digest(data),'headers':preserved,'acl':acl}

def parallel(fn,items):
    with ThreadPoolExecutor(max_workers=8) as pool:
        return list(pool.map(fn,items))

def create(item):
    key,data,headers=item
    if not owner_key(key):
        raise ValueError('Invalid new object key: '+key)
    for attempt in range(3):
        try:
            writer().put_object(key,data,headers={**headers,'x-oss-forbid-overwrite':'true'})
            return
        except oss2.exceptions.ServerError as err:
            if err.status==409 and err.code=='FileAlreadyExists':
                return
            if err.status not in (429,500,502,503,504) or attempt==2:
                raise RuntimeError('OSS PutObject '+str(err.status)+' '+str(err.code)+' '+key) from None
        except oss2.exceptions.RequestError:
            if attempt==2: raise
        sleep(attempt+1)

def verify_source(snapshot,current,allow_missing=False):
    for key,row in snapshot.items():
        if not older(key):
            raise ValueError('Invalid old object key: '+key)
        if allow_missing and key not in current: continue
        if current.get(key)!={'size':row['size'],'etag':row['etag']}:
            raise ValueError('Old object changed: '+key)
    if set(k for k in current if older(k))-snapshot.keys():
        raise ValueError('New old-style objects appeared after the plan was prepared')

def stage(plan,write):
    current=inventory()
    markers=set(plan['roots'])|{r['prefix'] for r in plan['records'].values()}
    if not all(owner_key(k) and k.endswith('/') for k in markers):
        raise ValueError('Invalid stage directory')
    files={k:(base64.b64decode(v['data'],validate=True),v['headers']) for k,v in plan.get('files',{}).items()}
    metadata={}
    for row in plan['records'].values():
        key=row['prefix']+'metadata.json'
        required={k:v for k,v in row['document'].items() if k in ('taskId','uploadNumber','detectionNumber','verificationNumber')}
        metadata[key]=required
        if key not in files and (key not in current or 'old' in plan):
            files[key]=(encode({**row['document'],'archiveType':'STAGE_RECORD'}),{'Content-Type':'application/json'})
    if write:
        todo=[(k,b'',{}) for k in markers if k not in current]
        todo.extend((k,body,headers) for k,(body,headers) in files.items() if k not in current)
        parallel(create,todo)
    after=inventory()
    if any(k not in after or after[k]['size']!=0 for k in markers):
        raise ValueError('Incomplete directory readback')
    def verify(key):
        if not owner_key(key) or key not in after:
            raise ValueError('Missing new object: '+key)
        entry=after[key]
        if entry['size']>26*1024*1024:raise ValueError('Oversize object: '+key)
        data,headers=bounded_get(key,entry['etag'],entry['size'])
        if key in plan.get('files',{}):
            preserved={k.lower():v for k,v in plan['files'][key]['headers'].items()}
            actual={k.lower():v for k,v in headers.items()}
            acl=preserved.pop('x-oss-object-acl')
            if any(actual.get(k)!=v for k,v in preserved.items()) or writer().get_object_acl(key).acl!=acl:
                raise ValueError('Destination object properties differ: '+key)
        if key in files and digest(data)!=digest(files[key][0]):
            raise ValueError('Destination already occupied by different contents: '+key)
        if key in metadata:
            doc=json.loads(data)
            for field,value in metadata[key].items():
                if field not in doc or doc[field]!=value:
                    raise ValueError('Metadata linkage differs: '+key+' '+field)
    parallel(verify,set(files)|metadata.keys())
    for owner in {k.rsplit('/',2)[0]+'/' for k in plan['roots']}:
        stages={k[len(owner):].split('/',1)[0] for k in after if k.startswith(owner) and k!=owner}
        if stages!={'SC','JC','JY'}:raise ValueError('Unexpected employee directories: '+owner)
    return {'bucket':reader.bucket_name,'numberedFolders' :len(plan['records']),'metadataVerified':len(metadata),
            'ownerStageFolders':len(plan['roots']),'imageObjectsVerified':sum('/images/' in k for k in files),
            'existingOldObjects':sum(older(k) for k in after)}

def main():
    plan=json.load(sys.stdin);op=sys.argv[1]
    if op=='capture':
        before=inventory()
        return {'bucket':reader.bucket_name,'old':dict(parallel(capture,((k,v) for k,v in before.items() if older(k))))}
    if op in ('stage','ensure','check'):
        if op=='stage':verify_source(plan['old'],inventory())
        return stage(plan,op!='check')
    if op in ('retire','retire-markers'):
        # Both the private byte backup and the new readable objects must exist before retiring an old key.
        result=stage(plan,False)
        current=inventory();verify_source(plan['old'],current,allow_missing=True)
        for k,v in plan['old'].items():
            if v['size'] and digest(base64.b64decode(v['data']))!=v['sha256']:raise ValueError('Invalid original backup: '+k)
        retired=[k for k in plan['old'] if k in current and (op=='retire' or not plan['old'][k]['size'])]
        def remove(key):
            row=plan['old'][key]
            head=writer().head_object(key)
            if head.etag!=row['etag'] or head.content_length!=row['size']:raise ValueError('Old object changed: '+key)
            writer().delete_object(key,headers={'If-Match':'"'+row['etag'].strip('"')+'"'})
        parallel(remove,retired)
        latest=inventory()
        expected={k for k,v in plan['old'].items() if op=='retire-markers' and v['size']}
        if {k for k in latest if older(k)}!=expected:raise ValueError('Old prefix retirement incomplete')
        return {**result,'retired':len(retired),'remainingOldObjects':len(expected),'totalObjectsUnderCDHC':len(latest)}
    raise ValueError('Unknown OSS operation')

if __name__=='__main__':
    print(json.dumps(main(),ensure_ascii=False))
