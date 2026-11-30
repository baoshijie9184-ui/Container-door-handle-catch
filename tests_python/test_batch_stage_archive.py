import base64
import hashlib
import importlib.util
from pathlib import Path
from types import SimpleNamespace

import pytest

spec=importlib.util.spec_from_file_location("batch_archive",Path(__file__).resolve().parents[1]/"script/local/oss-batch-number-objects.py")
archive=importlib.util.module_from_spec(spec)
spec.loader.exec_module(archive)

def test_oss_conditional_creation_and_recovery_of_an_interrupted_replacement(monkeypatch):
    prefix="CDHC/员工/DET-001/JC/"
    first,new,obsolete=[prefix+s+"/metadata.json" for s in ("JC-161","JC-R2-161","JC-312")]
    old={first:b"original metadata",obsolete:b"old copy"}
    target={first:b"corrected metadata",new:b"second run"}
    data=dict(old)
    etag=lambda body:hashlib.md5(body).hexdigest()
    sha=lambda body:hashlib.sha256(body).hexdigest()
    def objects(raw):
        return {key:dict(size=len(body),etag=etag(body),sha256=sha(body),data=base64.b64encode(body).decode()) for key,body in raw.items()}
    def inventory():
        return {key:dict(size=len(body),etag=etag(body)) for key,body in data.items()}
    def read(key,expected,size):
        assert expected==etag(data[key]) and size==len(data[key])
        return data[key],{}
    class Bucket:
        def head_object(self,key):return SimpleNamespace(etag=etag(data[key]),content_length=len(data[key]))
        def delete_object(self,key,headers):
            assert headers=={'If-Match':'"'+etag(data[key])+'"'}
            del data[key]
    def create(item):
        key,body,_=item
        if key not in data:data[key]=body
    for name,value in dict(inventory=inventory,digest=sha,bounded_get=read,parallel=lambda fn,items:[fn(i) for i in items],
                           writer=Bucket,create=create,owner_key=lambda key:key.startswith(prefix),base64=base64).items():
        monkeypatch.setattr(archive,name,value,raising=False)
    plan=dict(objects=objects(old),targets=objects(target),artifacts={})
    archive.apply_batch(plan,'precopy')
    assert data[first]==old[first]
    archive.apply_batch(plan,'baseline')
    archive.apply_batch(plan,'install')
    assert data[first]==target[first]
    archive.apply_batch(plan,'install')
    del data[first]  # interruption between conditional delete and destination creation
    archive.apply_batch(plan,'restore')
    assert data==old
    archive.apply_batch(plan,'precopy')
    data[first]=b'concurrent owner change'
    with pytest.raises(ValueError):archive.apply_batch(plan,'install')
    assert data[first]==b'concurrent owner change'
    data[first]=old[first]
    archive.apply_batch(plan,'install')
    archive.apply_batch(plan,'retire')
    assert data==target
