"""Run in the local detection worker. Plan before migration 026; apply with business writers paused."""
import base64
import hashlib
import json
import sys
from concurrent.futures import ThreadPoolExecutor
from threading import local

from personnel_numbers import PersonnelNumbers

import oss2
from kafka_detection_worker import create_oss_bucket
from kafka_settings import KafkaWorkerSettings


def normalize(value, numbers):
    """Update structured equipment fields, keeping image keys, batch identifiers and free text intact."""
    if isinstance(value, list):
        return [normalize(child, numbers) for child in value]
    if not isinstance(value, dict):
        return value
    result = {}
    for key, child in value.items():
        if key in ('deviceCode', 'deviceName', '采集设备') and isinstance(child, str):
            number = numbers.get(child)
            if key != '采集设备' or number:
                result[key] = number
        else:
            result[key] = normalize(child, numbers)
    return result


settings = KafkaWorkerSettings.from_env()
threads = local()


def bucket():
    if not hasattr(threads, 'bucket'):
        threads.bucket = create_oss_bucket(settings)
    return threads.bucket


def metadata_key(key):
    return key.startswith(('CDHC/', 'detection/')) and key.endswith('/metadata.json')


def content(key, etag):
    return bucket().get_object(key, headers={'If-Match': '"' + etag + '"'})


def sha(body):
    return hashlib.sha256(body).hexdigest()


def headers(source):
    keep = {'content-type', 'content-disposition', 'content-encoding', 'cache-control', 'content-language',
            'expires', 'x-oss-server-side-encryption', 'x-oss-server-side-encryption-key-id', 'x-oss-storage-class'}
    return {k: v for k, v in source.items() if k.lower() in keep or k.lower().startswith('x-oss-meta-')}


def make_plan(directory, pool):
    numbers = directory["cameras"]
    staff = PersonnelNumbers(directory["employees"])
    entries = [o for prefix in ('CDHC/', 'detection/') for o in oss2.ObjectIterator(bucket(), prefix=prefix)
               if metadata_key(o.key)]

    def inspect(entry):
        if entry.size > 16 * 1024 * 1024:
            raise ValueError('Oversized metadata: ' + entry.key)
        obj = content(entry.key, entry.etag)
        before = obj.read()
        doc = json.loads(before)
        after = staff.fields(normalize(doc, numbers))
        if after == doc:
            return None
        encoded = json.dumps(after, ensure_ascii=False, separators=(',', ':')).encode()
        return entry.key, {'etag': entry.etag, 'headers': headers(obj.headers), 'acl': bucket().get_object_acl(entry.key).acl,
                           'before': base64.b64encode(before).decode(), 'after': base64.b64encode(encoded).decode(),
                           'beforeHash': sha(before), 'afterHash': sha(encoded)}

    objects = dict(item for item in pool.map(inspect, entries) if item)
    return {'bucket': bucket().bucket_name, 'scanned': len(entries), 'objects': objects}


def update(key, row, operation):
    if not metadata_key(key):
        raise ValueError('Invalid metadata key')
    original = base64.b64decode(row['before'], validate=True)
    desired = base64.b64decode(row['after'], validate=True)
    if sha(original) != row['beforeHash'] or sha(desired) != row['afterHash']:
        raise ValueError('Damaged migration plan')
    if operation == 'restore':
        original, desired = desired, original

    try:
        head = bucket().head_object(key)
    except oss2.exceptions.ServerError as error:
        if error.status != 404:
            raise
        head = None
    if head:
        obj = content(key, head.etag)
        current = obj.read()
        if headers(obj.headers) != row['headers'] or bucket().get_object_acl(key).acl != row['acl']:
            raise ValueError('Metadata properties changed: ' + key)
        if current == desired:
            return
        if current != original or operation == 'verify' or (operation == 'apply' and head.etag != row['etag']):
            raise ValueError('Metadata content changed: ' + key)
        # OSS supports version-conditional deletion and create-if-absent.
        bucket().delete_object(key, headers={'If-Match': '"' + head.etag + '"'})
    elif operation == 'verify':
        raise ValueError('Missing metadata: ' + key)
    try:
        bucket().put_object(key, desired, headers={**row['headers'], 'x-oss-object-acl': row['acl'],
                                                  'x-oss-forbid-overwrite': 'true'})
    except oss2.exceptions.ServerError as error:
        if error.code != 'FileAlreadyExists':
            raise
    check = bucket().get_object(key)
    if check.read() != desired or headers(check.headers) != row['headers'] or bucket().get_object_acl(key).acl != row['acl']:
        raise ValueError('Metadata readback failed: ' + key)


def main():
    operation, = sys.argv[1:]
    body = json.load(sys.stdin)
    with ThreadPoolExecutor(max_workers=8) as pool:
        if operation == 'plan':
            return make_plan(body, pool)
        if operation not in ('apply', 'verify', 'restore') or body['bucket'] != bucket().bucket_name:
            raise ValueError('Invalid migration operation or bucket')
        list(pool.map(lambda item: update(*item, operation), body['objects'].items()))
        return {'operation': operation, 'objects': len(body['objects'])}


if __name__ == '__main__':
    print(json.dumps(main(), ensure_ascii=False))
