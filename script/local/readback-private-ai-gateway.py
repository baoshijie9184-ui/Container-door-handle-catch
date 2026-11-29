#!/usr/bin/env python3
"""Verify live account execution ownership, gateway routes and redacted observations."""
from pathlib import Path
import importlib.util
import json
import re
import subprocess
import time

ROOT=Path(__file__).resolve().parents[2];HERE=ROOT/'work/private-ai-gateway-8080'
def command(*args):return subprocess.check_output(args,cwd=ROOT,text=True).strip()
def source(path,name):
    spec=importlib.util.spec_from_file_location(name,ROOT/path);m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m);return m
report=json.loads((HERE/'business-receipt.json').read_text());assert report['passed']
revision=command('git','rev-parse','HEAD');assert report['revision']==revision
accounts=source('script/local/provision-inspector-accounts.py','accounts')
for account in report['accounts']:
    agent=account['agent'];assert all(re.fullmatch(r'[a-f0-9-]{36}',agent[k]) for k in ('runId','executionId'))
    expected='SUP-001' if account['role']=='SUPERVISOR' else 'DET-001'
    rows=accounts.sql("SELECT u.username,w.run_id,w.mcp_transport,w.status,w.mcp_exit_verified,w.mcp_cleanup_confirmed FROM workflow_instance w JOIN users u ON u.id=w.owner_user_id WHERE w.kind='MCP_EXECUTION' AND w.resource_id='"+agent['executionId']+"'")
    assert rows==[[expected,agent['runId'],'STREAMABLE_HTTP','REMOVED','1','1']],rows
shared=ROOT/'work/local-agent-observability/observe.py';ns={'__file__':str(shared)}
exec(compile(shared.read_text().split("if sys.argv[1]=='baseline':",1)[0],str(shared),'exec'),ns)
def observed():
    result=[]
    for account in report['accounts']:
        run=account['agent']['runId'];flt=[{'type':'stringObject','column':'metadata','key':'run_id','operator':'=','value':run}]
        rows=ns['recent'](report['fromStartTime'],filter=json.dumps(flt))
        providers=[r for r in rows if (r.get('metadata') or {}).get('attributes.doorhandle.observation.kind')=='provider_attempt' and r.get('model')]
        if not providers:return None
        assert all(not r.get('input') and not r.get('output') for r in rows)
        result.append({'role':account['role'],'runId':run,'modelObservations':len(providers),'payloadRedacted':True})
    gateways=ns['recent'](report['fromStartTime'],name='higress.request')
    if not gateways:return None
    assert all(not r.get('input') and not r.get('output') for r in gateways)
    return {'accounts':result,'gatewaySpans':len(gateways)}
until=time.monotonic()+55;traces=None
while time.monotonic()<until:
    traces=observed()
    if traces:break
    time.sleep(2)
assert traces,'Agent model or Higress observations not available'
health=ns['uptime']();assert health
assert isinstance(report['gatewayAccessOffset'],int) and report['gatewayAccessOffset']>=0
assert report['gatewayAccessLog']=='/var/log/higress/gateway.log'
logs=subprocess.check_output(['docker','exec','doorhandle-monolith-higress-1','cat',report['gatewayAccessLog']])[report['gatewayAccessOffset']:].decode()
routes=[]
for line in logs.splitlines():
    try:entry=json.loads(line)
    except ValueError:continue
    if isinstance(entry,dict) and 'route' in entry:
        entry['status']=int(entry['status']);routes.append(entry)
assert any('llm-openai' in r['route'] and r['status']==200 for r in routes),'No successful model route in gateway access receipts'
assert any('mcp-fetch' in r['route'] and r['status']==200 for r in routes),'No successful MCP route in gateway access receipts'
for service in ('higress','mcp-runner','mcp-egress'):
    row=json.loads(command('docker','inspect','doorhandle-monolith-'+service+'-1'))[0]
    assert row['State']['Running'] and not row['HostConfig']['PortBindings']
nginx=json.loads(command('docker','inspect','doorhandle-monolith-nginx-1'))[0]
before=json.loads((HERE/'prepared.json').read_text());assert nginx['Id']==before['before']['nginx']['id'] and nginx['Image']==before['before']['nginx']['image']
assert not command('docker','ps','-aq','--filter','label=doorhandle.mcp.managed=true')
receipt={'revision':revision,'passed':True,'observability':traces,'prometheus':health,'gatewayRouteCounts':{name:sum(name in r['route'] and r['status']==200 for r in routes) for name in ('llm-openai','mcp-fetch')},'accountExecutionOwnershipVerified':True,'temporaryFetchContainersRemoved':True,'nginxContainerAndImageUnchanged':True,'gatewayHostPorts':[]}
(HERE/'readback.json').write_text(json.dumps(receipt,ensure_ascii=False,indent=2)+'\n');print(json.dumps(receipt,ensure_ascii=False))
