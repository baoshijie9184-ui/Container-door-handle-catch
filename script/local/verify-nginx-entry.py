#!/usr/bin/env python3
"""Verify the built Nginx entry on an isolated Docker network, without a second business environment."""
from pathlib import Path
import hashlib
import json
import os
import subprocess
import time
import uuid
import requests

ROOT=Path(__file__).resolve().parents[2];HERE=ROOT/'work/nginx-entry-8080'
def command(*args):return subprocess.check_output(args,cwd=ROOT,text=True).strip()
def main():
    revision=command('git','rev-parse','HEAD');assert not command('git','status','--porcelain')
    image=(HERE/'web.iid').read_text().strip();base=(HERE/'base-web.iid').read_text().strip();backend=(HERE/'backend.iid').read_text().strip()
    prefix='doorhandle-nginx-'+uuid.uuid4().hex[:10];network=prefix+'-net';names=[prefix+'-backend',prefix+'-web'];checks=[]
    report={'revision':revision,'image':image,'passed':False,'checks':checks,'fixture':prefix}
    client=requests.Session();client.trust_env=False
    try:
        subprocess.run(['docker','network','create','--internal','--label','io.doorhandle.task=nginx-entry-8080',network],check=True,stdout=subprocess.DEVNULL)
        subprocess.run(['docker','run','-d','--name',names[0],'--network',network,'--network-alias','backend','--read-only','--cap-drop','ALL','--security-opt','no-new-privileges:true',
                        '--label','io.doorhandle.task=nginx-entry-8080','-v',str(ROOT/'script/local/nginx-entry-probe.py')+':/probe.py:ro','--entrypoint','python3',backend,'/probe.py'],check=True,stdout=subprocess.DEVNULL)
        subprocess.run(['docker','run','-d','--name',names[1],'--network',network,'--label','io.doorhandle.task=nginx-entry-8080','-e','OSS_UPLOAD_HOST=backend',image],check=True,stdout=subprocess.DEVNULL)
        ip=json.loads(command('docker','inspect',names[1]))[0]['NetworkSettings']['Networks'][network]['IPAddress'];url='http://'+ip
        for _ in range(60):
            try:
                if client.get(url+'/nginx-health',timeout=1).status_code==200:break
            except requests.RequestException:pass
            time.sleep(.2)
        else:raise RuntimeError('Isolated Nginx did not become ready')
        for path,marker in [('/', 'id="app"'),('/agent-ui/','id="root"'),('/agent-ui/history/deep-link','id="root"')]:
            response=client.get(url+path,timeout=3);assert response.status_code==200 and marker in response.text;checks.append(path+' serves frontend')
        for path in ['/assets/not-present.js','/actuator/health','/llm/openai/v1/responses','/mcp/fetch/mcp','/llm','/mcp']:
            assert client.get(url+path,timeout=3).status_code==404;checks.append(path+' not exposed')
        request_id=str(uuid.uuid4());trace='00-'+uuid.uuid4().hex+'-'+uuid.uuid4().hex[:16]+'-01'
        headers={'X-Request-ID':request_id,'X-Account-Context':'isolated-account-context','X-XSRF-TOKEN':'isolated-csrf','Cookie':'isolated=cookie',
                 'traceparent':trace,'X-Forwarded-For':'192.0.2.9','Forwarded':'for=192.0.2.9;proto=https','X-Forwarded-Proto':'https'}
        value=client.get(url+'/api/echo?sample=1',headers=headers,timeout=3).json();received={k.lower():v for k,v in value['headers'].items()}
        for key in ('X-Request-ID','X-Account-Context','X-XSRF-TOKEN','Cookie','traceparent'):assert received[key.lower()]==headers[key]
        assert received['x-forwarded-for']!='192.0.2.9' and ',' not in received['x-forwarded-for'] and 'forwarded' not in received and received['x-forwarded-proto']=='http'
        checks.append('API identity, CSRF, cookie, request ID and trace context preserved; untrusted forwarding headers replaced')
        response=client.get(url+'/api/error',timeout=3);assert response.status_code==503 and response.headers['Content-Type'].startswith('application/json');checks.append('backend failure is not replaced by SPA HTML')
        for path in ('/api/chat-assistant/messages/stream','/api/realtime/changes','/agui/run'):
            started=time.monotonic()
            with client.get(url+path,stream=True,timeout=4) as response:
                lines=response.iter_lines(chunk_size=1);assert next(lines)==b'data: first';first=time.monotonic()-started
                assert first<.9 and b'data: last' in list(lines) and time.monotonic()-started>=1
            checks.append({'stream':path,'firstEventSeconds':round(first,3)})
        # Check the complete frontend asset inventory; only Nginx configuration may differ.
        inventories=[]
        for candidate in (base,image):
            content=command('docker','run','--rm','--network','none','--entrypoint','sh',candidate,'-c','find /usr/share/nginx/html -type f -exec sha256sum {} \\;')
            inventories.append(hashlib.sha256('\n'.join(sorted(content.splitlines())).encode()).hexdigest())
        assert inventories[0]==inventories[1];report['unchangedFrontendSha256']=inventories[0]
        env={**os.environ,'AGENT_MCP_GATEWAY_SECRET':'fixture-'+'s'*40,'AGENT_MCP_GATEWAY_KEY':'fixture-'+'k'*40,
             'MCP_FETCH_IMAGE':'sha256:'+'a'*64,'MCP_EGRESS_IMAGE':'sha256:'+'b'*64,'MCP_DOCKER_GID':'1000','MCP_SERVER_PUBLIC_IPS':'203.0.113.8'}
        optional=json.loads(subprocess.check_output([ROOT/'work/higress-otel/compose','-f',ROOT/'deploy/compose/compose.ai-gateway.yml','config','--format','json'],cwd=ROOT,text=True,env=env))['services']
        assert not optional['higress'].get('ports') and not optional['mcp-runner'].get('ports') and not optional['mcp-egress'].get('ports')
        assert 'higress' not in optional['nginx']['depends_on'] and optional['nginx']['ports'][0]['published']=='8080'
        assert optional['backend']['environment']['AGENT_MODEL_GATEWAY_BASE_URL']=='http://higress:8080'
        assert optional['backend']['environment']['AGENT_MCP_GATEWAY_URL']=='http://higress:8080/mcp/fetch';checks.append('optional AI overlay remains internal and independent of Nginx')
        report['passed']=True
    except BaseException as error:
        report['error']=str(error)
        for name in names:
            result=subprocess.run(['docker','logs',name],text=True,capture_output=True);(HERE/(name+'.log')).write_text(result.stdout+result.stderr)
        raise
    finally:
        for name in reversed(names):subprocess.run(['docker','rm','-f',name],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        subprocess.run(['docker','network','rm',network],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        report['temporaryContainersRemoved']=all(subprocess.run(['docker','inspect',n],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL).returncode!=0 for n in names)
        (HERE/'proxy-verification.json').write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n')
    print(json.dumps({'passed':report['passed'],'checks':len(checks),'temporaryContainersRemoved':report['temporaryContainersRemoved']}))
if __name__=='__main__':main()
