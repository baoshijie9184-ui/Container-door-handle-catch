#!/usr/bin/env python3
"""Verify optional infrastructure before any business account is migrated."""
from pathlib import Path
import hashlib
import json
import subprocess
import time

ROOT=Path(__file__).resolve().parents[2];HERE=ROOT/'work/private-ai-gateway-8080'
def command(*args):return subprocess.check_output(args,cwd=ROOT,text=True).strip()
revision=command('git','rev-parse','HEAD');assert not command('git','status','--porcelain')
receipt={'revision':revision,'passed':False,'checks':{}}
try:
    for script,output,extra in [('deploy/mcp/acceptance.py','mcp-infrastructure.log',['doorhandle-monolith']),('deploy/mcp/egress-acceptance.py','mcp-egress.log',[])]:
        with (HERE/output).open('w') as log:
            result=subprocess.run(['python',script,str(HERE/'private/gateway.env'),*extra],cwd=ROOT,stdout=log,stderr=subprocess.STDOUT,timeout=150)
        assert result.returncode==0,output
        receipt['checks'][script]={'passed':True,'sha256':hashlib.sha256((HERE/output).read_bytes()).hexdigest()}
    # No provider key or paid request is used for infrastructure connectivity checks.
    probe="""
import json,httpx
results={}
with httpx.Client(trust_env=False,timeout=25) as client:
 for name,path in [('openai','/v1/models'),('deepseek','/models'),('dashscope','/compatible-mode/v1/models')]:
  response=client.get('http://higress:8080/llm/'+name+path)
  assert response.status_code==401,(name,response.status_code)
  assert isinstance(response.json(),dict)
  results[name]={'providerAuthenticationRequired':True,'viaHigress':True}
 for path in ['/','/api/auth/check']:
  assert client.get('http://higress:8080'+path).status_code==404
print(json.dumps(results))
"""
    response=command('docker','exec','doorhandle-monolith-mcp-runner-1','/opt/fetch/.venv/bin/python','-c',probe)
    receipt['checks']['modelProviders']=json.loads(response)
    dump=json.loads(command('docker','exec','doorhandle-monolith-higress-1','curl','-fsS','http://127.0.0.1:15000/config_dump'))
    clusters=[r['cluster'] for config in dump['configs'] for r in config.get('dynamic_active_clusters',[])]
    selected=[c for c in clusters if c.get('name') in {f'outbound|443||{p}.dns' for p in ('openai','deepseek','dashscope')}]
    assert len(selected)==3
    assert all(c.get('transport_socket',{}).get('name')=='envoy.transport_sockets.tls' for c in selected)
    listeners=[r['active_state']['listener'] for config in dump['configs'] for r in config.get('dynamic_listeners',[]) if r.get('active_state')]
    tunnels=[l for l in listeners if l['name'].startswith('doorhandle-model-connect-')]
    assert len(tunnels)==3 and all(l['address']['socket_address']['address']=='127.0.0.1' for l in tunnels)
    for cluster in selected:
        tls=cluster['transport_socket']['typed_config']
        assert tls['common_tls_context']['validation_context']['trusted_ca']['filename']=='/etc/ssl/certs/ca-certificates.crt'
        address=cluster['load_assignment']['endpoints'][0]['lb_endpoints'][0]['endpoint']['address']
        listener=next(l for l in tunnels if l['address']==address)
        assert listener['filter_chains'][0]['filters'][0]['typed_config']['tunneling_config']['hostname']==tls['sni']+':443'
    receipt['checks']['fixedTlsProxyClusters']=len(selected)
    before=json.loads((HERE/'prepared.json').read_text())
    for name,prior in before['before'].items():assert json.loads(command('docker','inspect','doorhandle-monolith-'+name+'-1'))[0]['Id']==prior['id'],name
    receipt['passed']=True
finally:
    (HERE/'infrastructure-verification.json').write_text(json.dumps(receipt,ensure_ascii=False,indent=2)+'\n')
print(json.dumps(receipt,ensure_ascii=False))
