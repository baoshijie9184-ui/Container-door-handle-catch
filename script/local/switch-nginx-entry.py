#!/usr/bin/env python3
"""Fixed-revision handoff of local 8080 from the old ingress to Nginx, preserving backend/data/telemetry."""
from pathlib import Path
import hashlib
import json
import os
import subprocess
import sys
import time
import requests

ROOT=Path(__file__).resolve().parents[2]
HERE=ROOT/'work/nginx-entry-8080'
PRIVATE=HERE/'private'
COMPOSE=ROOT/'work/higress-otel/compose'
PIN=ROOT/'work/single-local-8080/private/main-candidate.env'
OVERLAY=ROOT/'deploy/compose/compose.local-edge.yml'

def command(*args):return subprocess.check_output(args,cwd=ROOT,text=True).strip()
def save(path,value):
    path.parent.mkdir(parents=True,exist_ok=True);temporary=path.with_suffix(path.suffix+'.tmp')
    temporary.write_text(json.dumps(value,ensure_ascii=False,indent=2)+'\n' if not isinstance(value,str) else value);temporary.chmod(0o600);temporary.replace(path)
def inspect(service):return json.loads(command('docker','inspect','doorhandle-monolith-'+service+'-1'))[0]
def config(*extra):return json.loads(command(COMPOSE,*extra,'config','--format','json'))
def revision():return command('git','rev-parse','HEAD')
def prepare():
    assert not (HERE/'manifest.json').exists(),'Keep the existing receipt; do not overwrite recovery inputs'
    HERE.mkdir(parents=True,exist_ok=True);HERE.chmod(0o700);PRIVATE.mkdir(exist_ok=True);PRIVATE.chmod(0o700)
    # The active old overlay is available at HEAD until the new candidate is fixed.
    old=command('git','show','HEAD:deploy/compose/compose.local-edge.yml')+'\n';assert 'LOCAL_HIGRESS_PORT' in old
    save(PRIVATE/'edge-before.yml',old)
    before=json.loads(command(ROOT/'work/single-local-8080/main.pre-edge','--env-file',ROOT/'work/higress-otel/private/edge.env','-f',PRIVATE/'edge-before.yml','config','--format','json'));after=config()
    assert before['name']==after['name']=='doorhandle-monolith'
    original={name:inspect(name) for name in before['services'] if name in ('backend','nginx','higress','mem0','otel-collector','detection-worker','prometheus','langfuse-web')}
    for name,row in original.items():assert row['State']['Running'] and row['Image']==command('docker','image','inspect',before['services'][name]['image'],'--format','{{.Id}}'),name
    assert set(before['services'])-set(after['services'])=={'higress'}
    for name,value in after['services'].items():
        if name!='nginx':assert value==before['services'][name],name
    expected=json.loads(json.dumps(before['services']['nginx']));expected['ports']=after['services']['nginx']['ports'];expected['networks']=after['services']['nginx']['networks'];assert expected==after['services']['nginx']
    assert before['services']['higress']['ports'][0]['published']=='8080' and not before['services']['nginx'].get('ports')
    assert after['services']['nginx']['ports']==[{'mode':'ingress','host_ip':'127.0.0.1','target':80,'published':'8080','protocol':'tcp'}]
    env=after['services']['backend']['environment'];assert env.get('AGENT_MCP_TRANSPORT')=='STDIO' and not env.get('AGENT_MODEL_GATEWAY_BASE_URL')
    save(PRIVATE/'compose-before.json',before);save(PRIVATE/'pin-before.env',PIN.read_text())
    save(PRIVATE/'rollback.yml','services:\n  nginx:\n    ports: !reset []\n    image: '+original['nginx']['Image']+'\n')
    save(HERE/'manifest.json',{'sourceRevision':revision(),'before':{k:{'id':v['Id'],'image':v['Image'],'startedAt':v['State']['StartedAt']} for k,v in original.items()},'schemaChanged':False,'modelTransport':'DIRECT','mcpTransport':'STDIO','gatewayEnabled':False})
    save(HERE/'base-web.iid',original['nginx']['Image']+'\n');save(HERE/'backend.iid',original['backend']['Image']+'\n')
    print('Prepared configuration recovery inputs; only Nginx and the retired ingress may change.')

def available():
    session=requests.Session();session.trust_env=False
    for _ in range(45):
        try:
            for path in ('/','/agent-ui/','/nginx-health'):
                assert session.get('http://127.0.0.1:8080'+path,timeout=3).status_code==200
            assert session.get('http://127.0.0.1:8080/api/auth/check',timeout=3).status_code in (401,403)
            return
        except (requests.RequestException,AssertionError):time.sleep(1)
    raise RuntimeError('Nginx entry is unavailable')

def deploy():
    rev=revision();assert not command('git','status','--porcelain')
    receipt=json.loads((HERE/'verification.json').read_text());assert receipt['passed'] and receipt['revision']==rev
    state=json.loads((HERE/'manifest.json').read_text());candidate=(HERE/'web.iid').read_text().strip()
    assert receipt['image']==candidate and command('docker','image','inspect',candidate,'--format','{{.Id}}')==candidate
    for name,old in state['before'].items():assert inspect(name)['Id']==old['id'],name
    # Preserve active streams and owned installer processes before removing their entry.
    import importlib.util
    spec=importlib.util.spec_from_file_location('accounts',ROOT/'script/local/provision-inspector-accounts.py');a=importlib.util.module_from_spec(spec);spec.loader.exec_module(a)
    busy=a.sql("SELECT (SELECT COUNT(*) FROM agent_run WHERE active_slot IS NOT NULL)+(SELECT COUNT(*) FROM agent_connector WHERE status='INSTALLING')+(SELECT COUNT(*) FROM detection_task WHERE status='UPLOADING')")[0][0]
    assert busy=='0','Wait for active Agent runs/installations/uploads before the entry handoff'
    current=PIN.read_text();assert current==(PRIVATE/'pin-before.env').read_text();old=state['before']['nginx']['image']
    entry='LOCAL_WEB_IMAGE='+old;assert current.splitlines().count(entry)==1
    save(PIN,current.replace(entry,'LOCAL_WEB_IMAGE='+candidate,1))
    old_gateway=state['before']['higress']['id'];started=time.monotonic()
    try:
        subprocess.run(['docker','stop','--time','30',old_gateway],check=True,stdout=subprocess.DEVNULL)
        subprocess.run([COMPOSE,'up','-d','--no-deps','--no-build','--pull','never','--wait','--wait-timeout','90','nginx'],check=True,cwd=ROOT)
        available();assert inspect('nginx')['Image']==candidate
        for name,prior in state['before'].items():
            if name not in ('nginx','higress'):assert inspect(name)['Id']==prior['id'],name
    except BaseException:
        save(PIN,(PRIVATE/'pin-before.env').read_text())
        recovery=subprocess.run([COMPOSE,'-f',str(PRIVATE/'rollback.yml'),'up','-d','--no-deps','--no-build','--pull','never','--wait','--wait-timeout','90','nginx'],cwd=ROOT).returncode
        gateway=subprocess.run(['docker','start',old_gateway],stdout=subprocess.DEVNULL).returncode
        save(HERE/'deployment-failure.json',{'revision':rev,'nginxRecoveryExit':recovery,'oldGatewayRestartExit':gateway,'databaseAndBackendUnchanged':True})
        raise
    save(HERE/'deployment.json',{'revision':rev,'status':'healthy','image':candidate,'site':'http://127.0.0.1:8080','entry':'nginx','gatewayEnabled':False,'backendAndDataUnchanged':True,'handoffSeconds':round(time.monotonic()-started,3)})
    print('Nginx owns 8080; backend, data, model/MCP transports and observability containers are unchanged.')

if __name__=='__main__':
    {'prepare':prepare,'deploy':deploy}[sys.argv[1]]()
