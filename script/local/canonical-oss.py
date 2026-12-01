"""Conditional OSS copy, readback and retirement for the local business-number migration."""
import hashlib
import io
import json
import re
import sys
import tarfile
from concurrent.futures import ThreadPoolExecutor
from threading import local
from time import sleep

import oss2
from kafka_detection_worker import create_oss_bucket
from kafka_settings import KafkaWorkerSettings

settings = KafkaWorkerSettings.from_env()
thread = local()
PROPERTIES = {'content-type', 'content-disposition', 'cache-control', 'content-encoding',
              'content-language', 'expires', 'x-oss-storage-class', 'x-oss-server-side-encryption',
              'x-oss-server-side-encryption-key-id'}

def bucket():
    if not hasattr(thread, 'bucket'):
        thread.bucket = create_oss_bucket(settings)
    return thread.bucket

def valid(key):
    return key.startswith(('CDHC/', 'detection/')) and not any(p in ('.', '..') for p in key.split('/'))

def digest(data):
    return hashlib.sha256(data).hexdigest()

def properties(response):
    return {k.lower():v for k,v in response.headers.items()
            if k.lower() in PROPERTIES or k.lower().startswith('x-oss-meta-')}

def get(key, tag=None):
    if not valid(key):raise ValueError('Key outside the business archive')
    for attempt in range(4):
        try:
            response = bucket().get_object(key, headers={'If-Match':'"'+tag+'"'} if tag else {})
            raw = response.read()
            return raw, response.etag, properties(response), bucket().get_object_acl(key).acl
        except (oss2.exceptions.RequestError, oss2.exceptions.ServerError) as e:
            if isinstance(e,oss2.exceptions.ServerError) and e.status not in (429,500,502,503,504):
                raise
            if attempt==3:raise
            sleep(2**attempt)

def snapshot(item):
    key,tag=item
    body,etag,headers,acl=get(key,tag)
    return key,body,dict(etag=etag,headers=headers,acl=acl,sha=digest(body),size=len(body))

def record(tar,name,body):
    info=tarfile.TarInfo(name);info.size=len(body);info.mode=0o600
    tar.addfile(info,io.BytesIO(body))

def backup():
    entries=list(json.load(sys.stdin).items()); manifest={}
    with tarfile.open(fileobj=sys.stdout.buffer,mode='w|') as archive, ThreadPoolExecutor(max_workers=12) as pool:
        for start in range(0,len(entries),48):
            for key,body,row in pool.map(snapshot,entries[start:start+48]):
                member=digest(key.encode());record(archive,member,body)
                manifest[key]={**row,'member':member}
        record(archive,'manifest.json',json.dumps(manifest,ensure_ascii=False).encode())

def head(key):
    try:return bucket().head_object(key)
    except oss2.exceptions.ServerError as e:
        if e.status==404:return None
        raise

def action(entry):
    import base64
    old,new=entry['old'],entry['new']
    if not valid(old) or not valid(new):raise ValueError('Invalid archive path')
    previous,expected=entry['before'],entry['after']
    props,acl=entry['headers'],entry['acl']
    def verify(key,value):
        body,etag,headers,access=get(key)
        if digest(body)!=value or access!=acl or any(headers.get(k)!=v for k,v in props.items()):
            raise ValueError('Archived object differs from the verified plan: '+key)
        return etag
    if op=='retire':
        if old==new:return
        verify(new,expected)
        current=head(old)
        if current is not None:
            if current.etag!=entry['etag']:raise ValueError('Source changed before retirement: '+old)
            verify(old,previous)
            bucket().delete_object(old,headers={'If-Match':'"'+current.etag+'"'})
        return
    if op=='verify':
        verify(new,expected);return
    current=head(new)
    if current is not None:
        raw,tag,headers,access=get(new,current.etag)
        if digest(raw)==expected:
            verify(new,expected);return
        if old!=new or tag!=entry['etag'] or digest(raw)!=previous or headers!=props or access!=acl:
            raise ValueError('Destination has unrelated contents: '+new)
    if 'body' in entry:
        desired=base64.b64decode(entry['body'],validate=True)
        if digest(desired)!=expected:raise ValueError('Incorrect new JSON')
    else:
        desired,*_=get(old,entry['etag'])
        if digest(desired)!=previous or previous!=expected:raise ValueError('Source bytes have changed')
    if current is not None:
        bucket().delete_object(new,headers={'If-Match':'"'+current.etag+'"'})
    try:
        bucket().put_object(new,desired,headers={**props,'x-oss-object-acl':acl,'x-oss-forbid-overwrite':'true'})
    except oss2.exceptions.ServerError as e:
        if e.code!='FileAlreadyExists':raise
    verify(new,expected)

if __name__=='__main__':
    op=sys.argv[1]
    if op=='backup':backup()
    elif op in ('stage','verify','retire'):
        entries=json.load(sys.stdin)
        with ThreadPoolExecutor(max_workers=10) as pool:list(pool.map(action,entries))
        print(json.dumps({'operation':op,'objects':len(entries)}))
    else:raise SystemExit('Unknown operation')
