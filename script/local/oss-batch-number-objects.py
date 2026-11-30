"""Executed in the OSS worker with the existing inventory, capture, digest and conditional-write helpers."""
def batch_capture():
    objects=inventory()
    if any(not owner_key(key) for key in objects):
        raise ValueError('Unrecognized key in the CDHC archive; inspect before renumbering')
    return {'bucket':reader.bucket_name,'objects':dict(parallel(capture,objects.items()))}

def apply_batch(plan,op):
    before=plan['objects']; target=plan['targets']
    actual=inventory()
    if set(actual)-before.keys()-target.keys():
        raise ValueError('New objects appeared since the archive backup')
    def content(key,obj):
        raw=base64.b64decode(obj.get('data',''),validate=True)
        if len(raw)!=obj['size'] or digest(raw)!=obj.get('sha256',digest(b'')):
            raise ValueError('Invalid archived bytes: '+key)
        return raw
    def matches(key,obj):
        entry=actual.get(key)
        if not entry or entry['size']!=obj['size']:return False
        if not obj['size']:return True
        return digest(bounded_get(key,entry['etag'],entry['size'])[0])==obj['sha256']
    def put(item):
        key,obj=item
        if not owner_key(key):raise ValueError('Invalid target '+key)
        if matches(key,obj):return
        old=before.get(key)
        headers=dict(obj.get('headers',{}))
        if obj.get('acl'):headers['x-oss-object-acl']=obj['acl']
        raw=content(key,obj)
        if key not in actual:
            create((key,raw,headers));return
        if not old or actual[key]!={'size':old['size'],'etag':old['etag']}:
            raise ValueError('Concurrent archive modification: '+key)
        # The business writers are stopped while an existing catalog entry changes.
        writer().put_object(key,raw,headers={**headers,'If-Match':'"'+old['etag'].strip('"')+'"'})
    if op=='restore':
        for key,obj in before.items():
            if matches(key,obj):continue
            if key not in actual or key not in target or not matches(key,target[key]):
                raise ValueError('Unexpected object during recovery: '+key)
            headers=dict(obj.get('headers',{}))
            if obj.get('acl'):headers['x-oss-object-acl']=obj['acl']
            writer().put_object(key,content(key,obj),headers={**headers,'If-Match':'"'+actual[key]['etag'].strip('"')+'"'})
        for key in actual.keys()-before.keys():
            if key not in target or not matches(key,target[key]):raise ValueError('Unexpected new object: '+key)
            writer().delete_object(key,headers={'If-Match':'"'+actual[key]['etag'].strip('"')+'"'})
        actual=inventory()
        if actual.keys()!=before.keys() or not all(parallel(lambda item:matches(*item),before.items())):
            raise ValueError('Source archive recovery incomplete')
        return {'restored':len(before)}
    if op=='install':
        for key,obj in before.items():
            if actual.get(key)=={'etag':obj['etag'],'size':obj['size']}:continue
            if key not in target or not matches(key,target[key]):raise ValueError('Source object changed since backup: '+key)
        parallel(put,target.items())
        actual=inventory()
    def readback(item):
        key,obj=item
        if not matches(key,obj):raise ValueError('Unverified destination '+key)
        if obj.get('acl') and (key in plan['artifacts'] or op=='restore'):
            if writer().get_object_acl(key).acl!=obj['acl']:raise ValueError('OSS ACL changed: '+key)
    parallel(readback,target.items())
    if op=='retire':
        def remove(key):
            if not owner_key(key):raise ValueError(key)
            row=before[key]
            if actual.get(key)!={'size':row['size'],'etag':row['etag']}:raise ValueError('Old object changed: '+key)
            content(key,row)
            writer().delete_object(key,headers={'If-Match':'"'+row['etag'].strip('"')+'"'})
        parallel(remove,(before.keys()-target.keys())&actual.keys())
        actual=inventory()
    extra=set(actual)-target.keys()
    if op in ('retire','final') and extra:raise ValueError('Unexpected old objects remain')
    return {'verified':len(target),'metadata':sum(k.endswith('/metadata.json') for k in target),
            'images':sum('/images/' in k and not k.endswith('/') for k in target),'remainingOldOnly':len(extra)}

request=json.load(sys.stdin)
print(json.dumps(batch_capture() if sys.argv[1]=='capture' else apply_batch(request,sys.argv[1]),ensure_ascii=False))
