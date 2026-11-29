#!/usr/bin/env python3
"""Read back Langfuse/Prometheus after browser acceptance without generating model traffic."""
from pathlib import Path
import json
import subprocess
import time

ROOT=Path(__file__).resolve().parents[2];HERE=ROOT/'work/nginx-entry-8080'
shared=ROOT/'work/local-agent-observability/observe.py'
namespace={'__file__':str(shared)}
exec(compile(shared.read_text().split("if sys.argv[1]=='baseline':",1)[0],str(shared),'exec'),namespace)
report=json.loads((HERE/'business-receipt.json').read_text());assert report['passed']
assert report['revision']==subprocess.check_output(['git','rev-parse','HEAD'],cwd=ROOT,text=True).strip()
def probe():
    result=[]
    for trace in report['traceIds']:
        rows=namespace['recent'](report['fromStartTime'],traceId=trace)
        app=[r for r in rows if r['name']=='http.server.request' and (r.get('metadata') or {}).get('resourceAttributes.service.name')=='doorhandle-main-agent']
        if not app:return None
        assert not any((r.get('metadata') or {}).get('resourceAttributes.service.name')=='doorhandle-higress' for r in rows)
        assert all(not r.get('input') and not r.get('output') for r in rows)
        result.append({'traceId':trace,'httpSpans':len(app),'withoutGatewaySpan':True,'payloadRedacted':True})
    return result
until=time.monotonic()+55;traces=None
while time.monotonic()<until:
    traces=probe()
    if traces:break
    time.sleep(2)
assert traces,'Application trace was not observed in Langfuse'
health=namespace['uptime']();assert health,'Prometheus targets are not all up'
manifest=json.loads((HERE/'manifest.json').read_text())
for name,old in manifest['before'].items():
    if name in ('nginx','higress'):continue
    actual=json.loads(subprocess.check_output(['docker','inspect','doorhandle-monolith-'+name+'-1'],text=True))[0]
    assert actual['Id']==old['id'] and actual['State']['Running'],name
receipt={'revision':report['revision'],'passed':True,'traces':traces,'prometheus':health,'backendAndTelemetryContainersUnchanged':True}
(HERE/'observability.json').write_text(json.dumps(receipt,ensure_ascii=False,indent=2)+'\n');print(json.dumps(receipt,ensure_ascii=False))
