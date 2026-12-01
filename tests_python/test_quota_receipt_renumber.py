import hashlib
import importlib.util
import json
from pathlib import Path

import pytest


@pytest.fixture
def migration(monkeypatch):
    directory = Path(__file__).resolve().parents[1] / 'script/local'
    monkeypatch.syspath_prepend(str(directory))
    spec = importlib.util.spec_from_file_location('normalize_staff', directory / 'normalize-personnel-records.py')
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def plan_for_receipt(migration, monkeypatch, stored_digest):
    decision = {'reason': 'SUP-0001 已审核', 'decision': 'REJECT'}
    body = json.dumps(decision, ensure_ascii=False)
    record = dict(id=97, kind='LLM_QUOTA_APPLICATION', owner_user_id=1, mcp_owner_username=None,
                  payload_json=None, result_json=body, result_sha256=stored_digest)
    tables = {'employee': [dict(id=1, employee_number='SUP-001', employee_type='SUPERVISOR')],
              'workflow_instance': [record]}
    monkeypatch.setattr(migration, 'rows', lambda _read, table, *args: tables.get(table, []))
    return migration.make_plan(lambda _: '')


def test_signed_quota_decision_moves_body_and_digest_together(migration, monkeypatch):
    body = '{"reason": "SUP-0001 已审核", "decision": "REJECT"}'
    original = hashlib.sha256(body.encode()).hexdigest()
    normalized = '{"reason":"SUP-001 已审核","decision":"REJECT"}'
    current = hashlib.sha256(normalized.encode()).hexdigest()
    script, counts = plan_for_receipt(migration, monkeypatch, original)
    update = next(line for line in script.splitlines() if line.startswith('UPDATE workflow_instance SET'))
    changes, match = update.split(' WHERE ')
    assert 'result_json=' + migration.sql(normalized) in changes
    assert 'result_sha256=' + migration.sql(current) in changes
    assert migration.sql(body) in match and migration.sql(original) in match
    assert 'request_sha256' not in update and counts == {'workflow_instance': 1}


def test_staff_renumbering_refuses_unverified_quota_receipts(migration, monkeypatch):
    with pytest.raises(ValueError, match='recorded digest'):
        plan_for_receipt(migration, monkeypatch, '0' * 64)
