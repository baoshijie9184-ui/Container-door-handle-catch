"""Run inside the business worker with its normal OSS identity. Object contents never enter console output."""
import hashlib
import json
import sys
from concurrent.futures import ThreadPoolExecutor
from threading import local
from time import sleep

import oss2
from kafka_detection_worker import create_oss_bucket, folder_source_bucket
from kafka_settings import KafkaWorkerSettings

settings = KafkaWorkerSettings.from_env()
reader = folder_source_bucket(create_oss_bucket(settings))
if reader.bucket_name != settings.oss_bucket:
    raise ValueError('Source and archive buckets differ')
threads = local()


def bucket():
    if not hasattr(threads, 'bucket'):
        threads.bucket = create_oss_bucket(settings)
    return threads.bucket


def retry(operation):
    def execute(value):
        for attempt in range(5):
            try:
                return operation(value)
            except oss2.exceptions.ServerError as error:
                if error.status not in (429,500,502,503,504) or attempt==4:
                    raise
            except oss2.exceptions.RequestError:
                if attempt==4:
                    raise
            if hasattr(threads, 'bucket'):
                del threads.bucket
            sleep(min(2 ** attempt, 8))
    return execute


@retry
def inventory(prefix):
    return {o.key: [o.size, o.etag] for o in oss2.ObjectIterator(reader, prefix=prefix, max_keys=1000)}


def digest(key, etag):
    stream = bucket().get_object(key, headers={'If-Match': '"' + etag + '"'})
    sha = hashlib.sha256()
    for chunk in iter(lambda: stream.read(128 * 1024), b''):
        sha.update(chunk)
    return sha.hexdigest()


def matches_head(key, value):
    head = bucket().head_object(key)
    if [head.content_length, head.etag] != value:
        raise ValueError('Object changed since inventory: ' + key)


def json_bytes(value):
    return json.dumps(value, ensure_ascii=False, separators=(',', ':')).encode()


@retry
def copy_member(item):
    src, dst, evidence = item
    if not src.startswith('detection/') or not dst.startswith('CDHC/') or '/images/' not in dst:
        raise ValueError('Invalid archive image address')
    matches_head(src, evidence)
    b = bucket()
    acl = b.get_object_acl(src).acl
    if not b.object_exists(dst):
        try:
            b.copy_object(b.bucket_name, src, dst, headers={
                'x-oss-copy-source-if-match': '"' + evidence[1] + '"',
                'x-oss-forbid-overwrite': 'true', 'x-oss-object-acl': acl})
        except oss2.exceptions.ServerError as err:
            if err.code != 'FileAlreadyExists':
                raise
    target = b.head_object(dst)
    source_hash = digest(src, evidence[1])
    if target.content_length != evidence[0] or digest(dst, target.etag) != source_hash or b.get_object_acl(dst).acl != acl:
        raise ValueError('Archived image differs: ' + dst)
    return [dst, source_hash]


@retry
def read_doc(pair):
    key, evidence = pair
    if not (key.startswith(('CDHC/', 'detection/')) and key.endswith('.json') and evidence[0] <= 16 * 1024 * 1024):
        raise ValueError('Unexpected metadata: ' + key)
    raw = bucket().get_object(key, headers={'If-Match': '"' + evidence[1] + '"'}).read()
    import base64
    return key, base64.b64encode(raw).decode()


@retry
def finish(item):
    prefix, row = item
    if not prefix.startswith('CDHC/') or not prefix.endswith('/' + row['number'] + '/'):
        raise ValueError('Unexpected archive prefix')
    b = bucket()
    marker = prefix + 'images/'
    if not b.object_exists(marker):
        try:
            b.put_object(marker, b'', headers={'x-oss-forbid-overwrite': 'true'})
        except oss2.exceptions.ServerError as err:
            if err.code != 'FileAlreadyExists':
                raise
    if b.head_object(marker).content_length:
        raise ValueError('Nonempty directory marker: ' + marker)
    key = prefix + 'metadata.json'
    if row.get('document') is not None:
        body = json_bytes(row['document'])
        current = b.get_object(key)
        previous_etag = current.etag
        previous = current.read()
        if previous != body:
            if hashlib.sha256(previous).hexdigest() != row['beforeSha256'] or previous_etag != row['etag']:
                raise ValueError('Archive metadata changed: ' + key)
            # Only an original ledger placeholder may be enriched. Business writers must be quiesced.
            if json.loads(previous).get('archiveType') != 'STAGE_RECORD':
                raise ValueError('Unexpected live manifest: ' + key)
            acl = b.get_object_acl(key).acl
            b.put_object(key, body, headers={'Content-Type':'application/json', 'x-oss-object-acl':acl})
        if b.get_object(key).read() != body:
            raise ValueError('Archive metadata readback differs: ' + key)
    return prefix


def main():
    op = sys.argv[1]
    req = json.load(sys.stdin)
    with ThreadPoolExecutor(max_workers=8) as pool:
        if op == 'inventory':
            return {**inventory('CDHC/'), **inventory('detection/')}
        if op == 'metadata':
            return dict(pool.map(read_doc, req.items()))
        if op == 'copy':
            return dict(pool.map(copy_member, req))
        if op == 'finish':
            return len(list(pool.map(finish, req.items())))
        if op == 'verify':
            seen = inventory('CDHC/')
            @retry
            def check(item):
                prefix, row = item
                key = prefix + 'metadata.json'
                if seen.get(prefix + 'images/', [-1])[0] != 0 or key not in seen:
                    raise ValueError('Incomplete archive: ' + prefix)
                expected = hashlib.sha256(json_bytes(row['document'])).hexdigest() if row.get('document') is not None else row['beforeSha256']
                if digest(key, seen[key][1]) != expected:
                    raise ValueError('Manifest changed: ' + key)
                members = {k[len(prefix):] for k in seen if k.startswith(prefix + 'images/') and not k.endswith('/')}
                if members != set(row['images']):
                    raise ValueError('Image inventory changed: ' + prefix)
                return len(members)
            counts = list(pool.map(check, req['folders'].items()))
            @retry
            def content(pair):
                key, value = pair
                if digest(key, seen[key][1]) != value:
                    raise ValueError('Image checksum differs: ' + key)
            list(pool.map(content, req['copied'].items()))
            return {'folders':len(counts),'images':sum(counts),'metadata':len(counts),'copiedImagesVerified':len(req['copied'])}
    raise ValueError('Unsupported operation')


if __name__ == '__main__':
    print(json.dumps(main(), ensure_ascii=False))
