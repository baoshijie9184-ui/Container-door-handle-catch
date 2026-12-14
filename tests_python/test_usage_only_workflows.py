import importlib.util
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


def test_staff_renumbering_excludes_retired_workflows(migration, monkeypatch):
    filters = []

    def rows(_read, table, *args):
        if table == 'workflow_instance':
            filters.append(args[-1])
        if table == 'employee':
            return [dict(id=1, employee_number='SUP-001', employee_type='SUPERVISOR')]
        return []

    monkeypatch.setattr(migration, 'rows', rows)
    script, _ = migration.make_plan(lambda _: '')
    assert len(filters) == 1
    assert "kind IN ('MCP_INSTALL_JOB','CONVERSATION_INPUT')" in filters[0]
    assert 'WORKBENCH' in filters[0]
    assert 'QUOTA' not in filters[0] and 'quota_028_digest' not in script


def test_diagnostics_only_seed_business_approvals():
    directory = Path(__file__).resolve().parents[1] / 'script/diagnostics'
    for name in ('seed_dual_supervisor_approvals.py', 'seed_multi_inspectors.py'):
        source = (directory / name).read_text()
        assert 'quality_report' in source and 'detection_work_unit' in source
        assert 'requested_tokens' not in source and 'wf-quota-' not in source
