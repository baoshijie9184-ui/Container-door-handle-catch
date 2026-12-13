"""Offline, copy-only migration. Run with a migration principal, never the worker user."""
import argparse
import os
import re
from pathlib import Path

import pymysql

FIELDS = ('workflow_id,resource_id,run_id,request_id,request_sha256,claim_token,fence,revision,'
          'status,payload_version,payload_json,result_version,result_json,result_sha256,created_at,'
          'updated_at,finished_at')


def migrate(db, source, target, server_uuid, copy):
    if not all(re.fullmatch(r'[a-zA-Z0-9_]{1,64}', name) for name in (source, target)) or source.lower() == target.lower():
        raise ValueError('Require distinct business and receipt schemas')
    old = f'`{source}`.workflow_instance'
    new = f'`{target}`.detection_receipt'
    with db.cursor() as cursor:
        cursor.execute('SELECT @@server_uuid, DATABASE()')
        if cursor.fetchone() != (server_uuid, target):
            raise ValueError('Wrong MySQL server or schema')
        cursor.execute('SHOW TABLES')
        tables = cursor.fetchall()
        if not tables and copy:
            cursor.execute((Path(__file__).resolve().parents[2] / 'sql/mysql/vision/receipt.sql').read_text())
        elif tables != (('detection_receipt',),):
            raise ValueError('Expected a dedicated receipt schema')
        db.begin()
        cursor.execute(f"SELECT COUNT(*) FROM {old} WHERE kind='DETECTION_WORKER'")
        count = cursor.fetchone()[0]
        cursor.execute(f'SELECT COUNT(*) FROM {new}')
        size = cursor.fetchone()[0]
        if copy:
            if size:
                raise ValueError('Refusing to overwrite existing receipts')
            cursor.execute(f"INSERT INTO {new} ({FIELDS}) SELECT {FIELDS} FROM {old} WHERE kind='DETECTION_WORKER'")
            size = cursor.rowcount
        same = ' AND '.join(f'(BINARY s.{name} <=> BINARY t.{name})' for name in FIELDS.split(','))
        cursor.execute(f"SELECT COUNT(*) FROM {old} s JOIN {new} t ON s.workflow_id=t.workflow_id "
                       f"WHERE s.kind='DETECTION_WORKER' AND {same}")
        if count != size or cursor.fetchone()[0] != count:
            raise ValueError('Receipt readback failed; do not start or roll back the worker')
        db.commit()
        return count


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', required=True)
    parser.add_argument('--target', required=True)
    parser.add_argument('--server-uuid', required=True)
    parser.add_argument('--copy-offline', action='store_true', help='After quiescing writers and backing up the source')
    args = parser.parse_args()
    with pymysql.connect(host=os.environ['MYSQL_HOST'], port=int(os.getenv('MYSQL_PORT', '3306')),
                         user=os.environ['MYSQL_USER'], password=os.environ['MYSQL_PASSWORD'],
                         database=args.target, charset='utf8mb4') as connection:
        count = migrate(connection, args.source, args.target, args.server_uuid, args.copy_offline)
        print(f'verified={count} source={args.source} target={args.target} server={args.server_uuid}')
