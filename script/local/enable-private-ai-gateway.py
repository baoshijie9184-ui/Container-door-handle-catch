#!/usr/bin/env python3
"""Stage private AI infrastructure, verify it, then switch only the local backend transport."""
from pathlib import Path
import gzip
import importlib.util
import ipaddress
import json
import os
import secrets
import shutil
import subprocess
import sys
import time
import requests

ROOT=Path(__file__).resolve().parents[2]
HERE=ROOT/'work/private-ai-gateway-8080'
PRIVATE=HERE/'private'
BASE=ROOT/'work/higress-otel/compose'
COMPOSE=HERE/'compose'
MAIN=ROOT/'work/single-local-8080/main'
ENV=PRIVATE/'gateway.env'
def command(*args):return subprocess.check_output(args,cwd=ROOT,text=True).strip()
def save(path,value,mode=0o600):
    temp=path.with_suffix(path.suffix+'.tmp');temp.write_text(json.dumps(value,ensure_ascii=False,indent=2)+'\n' if not isinstance(value,str) else value);temp.chmod(mode);temp.replace(path)
def config(launcher):return json.loads(command(launcher,'config','--format','json'))
def inspect(name):return json.loads(command('docker','inspect','doorhandle-monolith-'+name+'-1'))[0]
def revision():return command('git','rev-parse','HEAD')
def sql(query):
    spec=importlib.util.spec_from_file_location('accounts',ROOT/'script/local/provision-inspector-accounts.py');a=importlib.util.module_from_spec(spec);spec.loader.exec_module(a);return a.sql(query)
def quiet():
    assert sql("SELECT (SELECT COUNT(*) FROM agent_run WHERE active_slot IS NOT NULL)+(SELECT COUNT(*) FROM agent_connector WHERE status='INSTALLING')+(SELECT COUNT(*) FROM detection_task WHERE status='UPLOADING')")[0][0]=='0','Wait for current runs/installations/uploads'
def prepare():
    HERE.mkdir(parents=True,exist_ok=True);HERE.chmod(0o700);PRIVATE.mkdir(exist_ok=True);PRIVATE.chmod(0o700)
    assert not (HERE/'prepared.json').exists(),'Keep the original activation/recovery inputs'
    before=config(BASE);env=before['services']['backend']['environment'];assert env['AGENT_MCP_TRANSPORT']=='STDIO' and not env.get('AGENT_MODEL_GATEWAY_BASE_URL')
    assert before['name']=='doorhandle-monolith' and 'higress' not in before['services']
    save(PRIVATE/'before-compose.json',before);save(PRIVATE/'main-before.sh',MAIN.read_text(),0o700)
    # This host uses an existing network proxy. Deny its observed egress and all host IPv4 addresses,
    # in addition to Squid's complete private/special address rules. No endpoint is published externally.
    public=str(ipaddress.ip_address(requests.get('https://api.ipify.org',timeout=15).text.strip()));assert ipaddress.ip_address(public).is_global
    addresses={public}
    for interface in json.loads(command('ip','-j','-4','address')):
        addresses.update(str(ipaddress.ip_address(a['local'])) for a in interface.get('addr_info',[]))
    values={'AGENT_MCP_GATEWAY_SECRET':secrets.token_hex(32),'AGENT_MCP_GATEWAY_KEY':secrets.token_hex(32),
            'MCP_DOCKER_GID':str(os.stat('/var/run/docker.sock').st_gid),'MCP_SERVER_PUBLIC_IPS':','.join(sorted(addresses)),
            'AI_GATEWAY_OTEL_HOST':'doorhandle-traces.local','AI_GATEWAY_MODEL_PROXY_URL':env.get('AGENT_MODEL_PROXY_URL',''),
            'MCP_EGRESS_PARENT_PROXY_URL':env.get('AGENT_MODEL_PROXY_URL',''),
            'AGENT_RESPONSES_BASE_URL':env['AGENT_RESPONSES_BASE_URL'],'DEEPSEEK_BASE_URL':env['DEEPSEEK_BASE_URL'],'DASHSCOPE_BASE_URL':env['DASHSCOPE_BASE_URL'],
            'AGENT_MCP_EXECUTION_RECEIPTS_ENABLED':'true'}
    for key,file in [('MCP_FETCH_IMAGE','runner.iid'),('MCP_EGRESS_IMAGE','egress.iid'),('AI_GATEWAY_IMAGE','gateway.iid')]:values[key]=(HERE/file).read_text().strip()
    save(ENV,''.join(k+'='+v+'\n' for k,v in values.items()))
    save(COMPOSE,'#!/bin/sh\nset -eu\nwork=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)\nexec "$work/../higress-otel/compose" --env-file "$work/private/gateway.env" -f "$work/../../deploy/compose/compose.ai-gateway.yml" -f "$work/../../deploy/compose/compose.ai-gateway.local.yml" "$@"\n',0o700)
    after=config(COMPOSE)
    assert set(after['services'])-set(before['services'])=={'higress-seed','higress-config','higress','mcp-runner','mcp-egress'}
    for name,value in before['services'].items():
        if name!='backend':assert after['services'][name]==value,name
    assert after['services']['backend']['image']==before['services']['backend']['image']
    for name in ('higress','mcp-runner','mcp-egress'):assert not after['services'][name].get('ports')
    assert 'higress' not in after['services']['nginx']['depends_on']
    snapshots={n:{'id':inspect(n)['Id'],'image':inspect(n)['Image']} for n in ('backend','nginx','detection-worker','mem0','otel-collector','redis','qdrant','kafka')}
    connectors=sql("SELECT JSON_OBJECT('owner',owner_user_id,'status',status,'enabled',enabled,'revision',revision,'operationId',operation_id,'transport',JSON_UNQUOTE(JSON_EXTRACT(manifest_json,'$.transport'))) FROM agent_connector ORDER BY owner_user_id")
    save(HERE/'prepared.json',{'revisionBefore':revision(),'before':snapshots,'connectors':[json.loads(r[0]) for r in connectors],'databaseUnchanged':True})
    print('Prepared fixed images, private credentials, unchanged Nginx configuration and recovery inputs')
def fixed():
    assert not command('git','status','--porcelain');return revision()
def infrastructure():
    rev=fixed();assert (HERE/'unit-verification.json').exists();receipt=json.loads((HERE/'unit-verification.json').read_text());assert receipt['passed'] and receipt['revision']==rev
    subprocess.run([COMPOSE,'up','-d','--no-build','--pull','never','--wait','--wait-timeout','180','higress','mcp-runner','mcp-egress'],cwd=ROOT,check=True)
    save(HERE/'infrastructure.json',{'revision':rev,'ready':True,'hostPorts':[]})
def activate():
    rev=fixed();gate=json.loads((HERE/'infrastructure-verification.json').read_text());assert gate['passed'] and gate['revision']==rev
    prepared=json.loads((HERE/'prepared.json').read_text());quiet()
    for name,before in prepared['before'].items():assert inspect(name)['Id']==before['id'],name
    backup=PRIVATE/'database-before.sql.gz';assert not backup.exists()
    with gzip.open(backup,'wb') as output,subprocess.Popen(['docker','exec','doorhandle-lab-340e254220','sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump --protocol=socket -uroot --single-transaction --skip-lock-tables --no-tablespaces --set-gtid-purged=OFF doorhandle_compact_candidate_340e254220'],stdout=subprocess.PIPE) as process:
        shutil.copyfileobj(process.stdout,output);assert process.wait()==0
    backup.chmod(0o600);assert backup.stat().st_size>4096
    started=time.monotonic()
    try:
        subprocess.run([COMPOSE,'up','-d','--no-deps','--no-build','--pull','never','--wait','--wait-timeout','150','backend'],cwd=ROOT,check=True)
        subprocess.run(['docker','exec','doorhandle-monolith-nginx-1','nginx','-s','reload'],check=True)
        session=requests.Session();session.trust_env=False
        for path in ('/','/agent-ui/','/nginx-health'):assert session.get('http://127.0.0.1:8080'+path,timeout=10).status_code==200
        for name,before in prepared['before'].items():
            if name!='backend':assert inspect(name)['Id']==before['id'],name
        save(MAIN,'#!/bin/sh\nset -eu\nwork=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)\nexec "$work/../private-ai-gateway-8080/compose" "$@"\n',0o700)
        save(HERE/'deployment.json',{'revision':rev,'passed':True,'site':'http://127.0.0.1:8080','modelTransport':'HIGRESS','mcpTransport':'STREAMABLE_HTTP','backendImage':inspect('backend')['Image'],'nginxUnchanged':True,'seconds':round(time.monotonic()-started,3)})
    except BaseException:
        # No account installation has started yet. Restore transport on the same database; never restore a database snapshot.
        result=subprocess.run([BASE,'up','-d','--no-deps','--no-build','--pull','never','--wait','--wait-timeout','150','backend'],cwd=ROOT)
        subprocess.run(['docker','exec','doorhandle-monolith-nginx-1','nginx','-s','reload'])
        save(MAIN,(PRIVATE/'main-before.sh').read_text(),0o700);save(HERE/'activation-failure.json',{'revision':rev,'transportRecoveryExit':result.returncode,'databaseRestored':False});raise
    print('Private Higress transport active; Nginx continues to own 8080')
if __name__=='__main__':{'prepare':prepare,'infrastructure':infrastructure,'activate':activate}[sys.argv[1]]()
