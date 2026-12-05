"""MySQL execution fences: an uncertain detection is never automatically replayed.

Only short receipt transactions hold locks. CPU inference and OSS/Kafka I/O run
outside them. There is deliberately no lease that can reclaim a RUNNING write.
"""
import hashlib
import json
import re
import uuid
from contextlib import contextmanager
from dataclasses import asdict, dataclass


class ReceiptPending(RuntimeError):
    def __init__(self):
        super().__init__('Detection execution requires receipt reconciliation')


class ReceiptReclaimable(RuntimeError):
    def __init__(self):
        super().__init__('Abandoned RUNNING receipt exceeded lease timeout and can be reclaimed')


class ReceiptUnavailable(RuntimeError):
    def __init__(self):
        super().__init__('Detection receipt store unavailable or inconsistent')


def digest(value):
    return hashlib.sha256(value.encode('utf-8')).hexdigest()


def task_digest(task):
    data = asdict(task)
    for key in ("upload_number", "detection_number"):
        if data.get(key) is None:
            data.pop(key, None)
    data.pop('event_id')
    data.pop('event_time')
    # Optional destination was absent in previously persisted receipt fingerprints.
    if data.get('result_prefix') is None:
        data.pop('result_prefix', None)
    return digest(json.dumps(data, ensure_ascii=False, sort_keys=True, separators=(',', ':'), allow_nan=False))


@dataclass(frozen=True)
class Claim:
    owner: str = ''
    result: str = None


class MysqlDetectionReceipts:
    def __init__(self, connect, stale_seconds=0):
        self.connect = connect
        self.stale_seconds = max(0, int(stale_seconds or 0))

    @classmethod
    def from_settings(cls, settings):
        import os
        import pymysql
        stale = int(os.getenv('DETECTION_STALE_RECEIPT_SECONDS', '0') or '0')
        return cls(lambda: pymysql.connect(
            host=settings.receipt_db_host, port=settings.receipt_db_port,
            database=settings.receipt_db_database, user=settings.receipt_db_user,
            password=settings.receipt_db_password, charset='utf8mb4',
            connect_timeout=5, read_timeout=10, write_timeout=10, autocommit=False,
            cursorclass=pymysql.cursors.DictCursor,
            init_command="SET time_zone = '+08:00'"), stale_seconds=stale)

    @contextmanager
    def transaction(self):
        connection = None
        try:
            connection = self.connect()
            with connection.cursor() as cursor:
                yield cursor
            connection.commit()
        except (ReceiptPending, ReceiptReclaimable, ReceiptUnavailable):
            if connection is not None:
                connection.rollback()
            raise
        except Exception:
            if connection is not None:
                try:
                    connection.rollback()
                except Exception:
                    pass
            raise ReceiptUnavailable() from None
        finally:
            if connection is not None:
                connection.close()

    def folder_progress(self, task, processed, successful, failed):
        with self.transaction() as cursor:
            cursor.execute("""UPDATE detection_task SET status='DETECTING',stage='DETECTING',
                processed_images=%s,successful_images=%s,failed_images=%s,started_at=COALESCE(started_at,NOW())
                WHERE task_id=%s AND dispatch_id=%s AND task_type='OSS_FOLDER'
                AND status IN ('QUEUED','DETECTING') AND COALESCE(processed_images,0)<=%s""",
                (processed, successful, failed, task.task_id, task.dispatch_id, processed))

    def validate_schema(self):
        with self.transaction() as cursor:
            cursor.execute('SELECT workflow_id,kind,resource_id,run_id,request_id,request_sha256,claim_token,'
                           'fence,status,payload_version,payload_json,result_json,result_sha256 '
                           'FROM workflow_instance LIMIT 0')

    @staticmethod
    def workflow_id(task):
        identity = json.dumps([task.task_id, task.dispatch_id], ensure_ascii=False,
                              separators=(',', ':'), allow_nan=False)
        return 'det-worker:' + digest(identity)[:48]

    @staticmethod
    def receipt_row(row):
        """Only the closed worker protocol may be interpreted as an inference fence."""
        if row is None:
            return None
        try:
            payload = json.loads(row['payload_json'])
            if (row['payload_version'] != 1 or not isinstance(payload, dict)
                    or set(payload) != {'schemaVersion'} or type(payload['schemaVersion']) is not int
                    or payload['schemaVersion'] != 1):
                raise ValueError()
        except (KeyError, ValueError, TypeError):
            raise ReceiptUnavailable() from None
        return row

    @staticmethod
    def select_receipt():
        return ('SELECT workflow_id,resource_id AS task_id,run_id AS dispatch_id,request_id AS event_id,'
                'request_sha256 AS payload_sha256,claim_token AS owner_id,status,result_json,result_sha256,'
                'payload_version,payload_json,'
                'TIMESTAMPDIFF(SECOND, updated_at, UTC_TIMESTAMP(6)) AS idle_seconds '
                'FROM workflow_instance '
                "WHERE kind='DETECTION_WORKER' AND resource_id=%s AND run_id=%s")

    def touch(self, task, owner_id):
        if not owner_id:
            return
        with self.transaction() as cursor:
            cursor.execute("UPDATE workflow_instance SET updated_at=UTC_TIMESTAMP(6) "
                           "WHERE kind='DETECTION_WORKER' AND resource_id=%s AND run_id=%s "
                           "AND claim_token=%s AND status='RUNNING'",
                           (task.task_id, task.dispatch_id, owner_id))

    def _is_stale_running(self, row):
        if self.stale_seconds <= 0 or row is None or row.get('status') != 'RUNNING':
            return False
        idle = row.get('idle_seconds')
        return idle is not None and int(idle) >= self.stale_seconds

    def claim(self, task):
        for value, limit in ((task.task_id, 128), (task.dispatch_id, 64), (task.event_id, 128)):
            if not re.fullmatch(r'[A-Za-z0-9_-]{1,' + str(limit) + '}', value):
                raise ReceiptUnavailable()
        owner = uuid.uuid4().hex
        fingerprint = task_digest(task)
        with self.transaction() as cursor:
            # A duplicate event ID attached to a different task cannot acquire a fence.
            cursor.execute('INSERT INTO workflow_instance '
                           '(workflow_id,kind,idempotency_scope,request_id,request_sha256,owner_user_id,'
                           'resource_type,resource_id,run_id,claim_token,fence,status,payload_version,payload_json,'
                           'created_at,updated_at) '
                           "VALUES (%s,'DETECTION_WORKER','DETECTION_WORKER',%s,%s,0,'DETECTION_TASK',%s,%s,%s,1,"
                           "'RUNNING',1,'{\"schemaVersion\":1}',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)) "
                           'ON DUPLICATE KEY UPDATE id=id',
                           (self.workflow_id(task), task.event_id, fingerprint, task.task_id, task.dispatch_id, owner))
            cursor.execute(self.select_receipt() + ' FOR UPDATE',
                           (task.task_id, task.dispatch_id))
            row = self.receipt_row(cursor.fetchone())
            if (row is None or row['workflow_id'] != self.workflow_id(task)
                    or row['payload_sha256'] != fingerprint or row['event_id'] != task.event_id):
                raise ReceiptUnavailable()
            if row['owner_id'] != owner and self._is_stale_running(row):
                cursor.execute(
                    "UPDATE workflow_instance SET claim_token=%s,fence=fence+1,revision=revision+1,"
                    "updated_at=UTC_TIMESTAMP(6) "
                    "WHERE kind='DETECTION_WORKER' AND resource_id=%s AND run_id=%s "
                    "AND claim_token=%s AND status='RUNNING'",
                    (owner, task.task_id, task.dispatch_id, row['owner_id']))
                if cursor.rowcount == 1:
                    row = dict(row, owner_id=owner)
            if row['owner_id'] == owner and row['status'] == 'RUNNING':
                if task.result_prefix and re.match(r"^CDHC/(?:主管/SUP|员工/DET)-[0-9]{3}/JC/", task.result_prefix):
                    cursor.execute("SELECT id FROM detection_task WHERE task_id=%s AND dispatch_id=%s "
                                   "AND detection_number=%s AND upload_number <=> %s AND BINARY result_oss_prefix=BINARY %s",
                                   (task.task_id,task.dispatch_id,task.detection_number,task.upload_number,task.result_prefix))
                    if cursor.fetchone() is None:
                        raise ReceiptUnavailable()
                return Claim(owner=owner)
            return Claim(result=self.completed_result(task, row))

    def completed(self, task):
        """Waiting-message reconciliation must never create a new execution fence."""
        with self.transaction() as cursor:
            cursor.execute(self.select_receipt(),
                           (task.task_id, task.dispatch_id))
            row = self.receipt_row(cursor.fetchone())
            if self._is_stale_running(row):
                raise ReceiptReclaimable()
            return self.completed_result(task, row)

    def completed_result(self, task, row):
        if (row is None or row['workflow_id'] != self.workflow_id(task)
                or row['payload_sha256'] != task_digest(task) or row['event_id'] != task.event_id):
            raise ReceiptUnavailable()
        if row['status'] != 'COMPLETED':
            raise ReceiptPending()
        if not re.fullmatch(r'[0-9a-f]{64}', row['result_sha256'] or ''):
            raise ReceiptUnavailable()
        self.validate_result(task, row['result_json'], row['result_sha256'])
        return row['result_json']

    @staticmethod
    def validate_result(task, result, expected_digest=None):
        if not isinstance(result, str) or len(result.encode('utf-8')) > 8 * 1024 * 1024:
            raise ReceiptUnavailable()
        try:
            data = json.loads(result)
        except (ValueError, TypeError):
            raise ReceiptUnavailable() from None
        if (not isinstance(data, dict) or data.get('taskId') != task.task_id
                or data.get('dispatchId') != task.dispatch_id
                or data.get('eventId') != f'{task.task_id}-{task.dispatch_id}-finished'
                or data.get('eventType') != 'DETECTION_TASK_FINISHED'
                or data.get('status') not in {'COMPLETED', 'PARTIAL_FAILED', 'FAILED'}
                or expected_digest is not None and digest(result) != expected_digest):
            raise ReceiptUnavailable()

    def complete(self, task, claim, result):
        self.validate_result(task, result)
        with self.transaction() as cursor:
            cursor.execute("UPDATE workflow_instance SET status='COMPLETED',result_version=1,result_json=%s,result_sha256=%s,"
                           'revision=revision+1,updated_at=UTC_TIMESTAMP(6),finished_at=UTC_TIMESTAMP(6) '
                           "WHERE kind='DETECTION_WORKER' AND resource_id=%s AND run_id=%s AND claim_token=%s "
                           "AND request_sha256=%s AND status='RUNNING'",
                           (result, digest(result), task.task_id, task.dispatch_id, claim.owner, task_digest(task)))
            if cursor.rowcount != 1:
                raise ReceiptUnavailable()

    def mark_unknown(self, task, claim):
        with self.transaction() as cursor:
            cursor.execute("UPDATE workflow_instance SET status='NEEDS_REVIEW',revision=revision+1,updated_at=UTC_TIMESTAMP(6) "
                           "WHERE kind='DETECTION_WORKER' AND resource_id=%s AND run_id=%s AND claim_token=%s AND status='RUNNING'",
                           (task.task_id, task.dispatch_id, claim.owner))


def execute_once(task, store, operation, on_claimed=None):
    """Persist the full finished event before it is published or its input committed."""
    claim = store.claim(task)
    if claim.result is not None:
        return claim.result
    if on_claimed is not None:
        on_claimed(claim)
    try:
        result = operation()
        store.complete(task, claim, result)
        return result
    except BaseException:
        # A failed commit may already have succeeded. Never replace COMPLETED or
        # reacquire RUNNING, and never let a reconciliation failure rerun inference.
        try:
            store.mark_unknown(task, claim)
        except Exception:
            pass
        raise
