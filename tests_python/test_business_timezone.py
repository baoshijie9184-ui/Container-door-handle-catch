"""Verify the actual Unix container launcher under an inherited UTC host setting."""
import os
from pathlib import Path
import subprocess
import tempfile
import yaml
import shutil
import pytest

def git_bash():
    if os.name == 'nt':
        git = shutil.which('git')
        if git:
            candidate = Path(git).resolve().parents[1] / 'bin/bash.exe'
            if candidate.is_file():
                return str(candidate)
        pytest.skip('Git Bash required for the Linux deployment helper test')
    return shutil.which('bash') or pytest.skip('Bash not installed')

ROOT=Path(__file__).resolve().parents[1]

def test_launcher_forces_business_timezone_without_evaluating_java_options():
    entry=ROOT/'deploy/backend/entrypoint.sh'
    # exec bypasses shell functions: put a real fake executable first on PATH.
    (ROOT/'work').mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='timezone-test-',dir=ROOT/'work') as folder:
        fake=Path(folder)/'java';fake.write_text('#!/bin/sh\nprintf "%s\\n" "$TZ" "$@"\n',encoding='utf8');fake.chmod(0o755)
        script='cd "$FAKE_BIN"; PATH="$PWD:$PATH"; . "$ENTRYPOINT"'
        env={**os.environ,'TZ':'UTC','JAVA_OPTS':'-Xmx128m -Duser.timezone=UTC','ENTRYPOINT':entry.as_posix(),'FAKE_BIN':Path(folder).as_posix()}
        r=subprocess.run([git_bash(),'-c',script],env=env,text=True,capture_output=True,timeout=15,check=True)
    lines=r.stdout.splitlines()
    assert lines[0]=='Asia/Shanghai'
    assert lines.index('-Duser.timezone=Asia/Shanghai')>lines.index('-Duser.timezone=UTC')
    assert lines[-2:]==['-jar','/app/app.jar']

def test_jdbc_session_and_mysql_defaults_use_same_offset_without_multistatement_sql():
    settings=yaml.safe_load((ROOT/'doorhandle-server/src/main/resources/application.yml').read_text(encoding='utf8'))
    sql=settings['spring']['datasource']['hikari']['connection-init-sql']
    assert "time_zone = '+08:00'" in sql and ';' not in sql
    assert all(charset in sql for charset in ('character_set_client','character_set_connection','character_set_results'))
    cloud=yaml.safe_load((ROOT/'deploy/compose/compose.cloud.yml').read_text(encoding='utf8'))
    assert '--default-time-zone=+08:00' in cloud['services']['mysql']['command']


@pytest.mark.parametrize('failed_service,allow,succeeds', [('backend',True,True),('mem0',True,True),('backend',False,False),('mysql',True,False)])
def test_runtime_snapshot_keeps_the_database_health_gate(tmp_path, monkeypatch, failed_service, allow, succeeds):
    import importlib.util
    file=Path(__file__).resolve().parents[1]/'script/docker/mcp-runtime.py'
    spec=importlib.util.spec_from_file_location('runtime_snapshot_fixture',file)
    runtime=importlib.util.module_from_spec(spec);spec.loader.exec_module(runtime)
    state=tmp_path/'state';state.mkdir()
    monkeypatch.setattr(runtime.common,'private_state',lambda value:state)
    def container(project, service, **kwargs):
        if service=='mcp-runner': return None
        return {'Image':'sha256:'+'a'*64,'State':{'Running':service!=failed_service,'Health':{'Status':'healthy'}}}
    monkeypatch.setattr(runtime.common,'container',container)
    monkeypatch.setattr(runtime.common,'environment',lambda row:{})
    monkeypatch.setattr(runtime.guard,'capability',lambda image:(None,1))
    monkeypatch.setattr(runtime.common,'image',lambda image:(None,{'json':1}))
    outputs=[];monkeypatch.setattr(runtime.common,'write_json',lambda path,value:outputs.append(value))
    if succeeds:
        runtime.snapshot(state,state/'previous-images.yml','all',allow)
        assert outputs[0]['services']['mysql']['image']=='sha256:'+'a'*64
    else:
        with pytest.raises(runtime.common.GuardError,match='healthy'):
            runtime.snapshot(state,state/'previous-images.yml','all',allow)
        assert not outputs
