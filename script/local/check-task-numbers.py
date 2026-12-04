#!/usr/bin/env python3
"""One fixed revision: regression tests, isolated MySQL migration/service checks and Python metadata compatibility."""
from pathlib import Path
import importlib.util,json,subprocess,sys,time,xml.etree.ElementTree as ET
ROOT=Path(__file__).resolve().parents[2]
INDEPENDENT='--independent-review' in sys.argv
OWNER_LAYOUT='--oss-owner-layout' in sys.argv
BATCH_STAGES='--batch-stages' in sys.argv
HERE=ROOT/('work/batch-stage-8080' if BATCH_STAGES else 'work/oss-owner-layout-8080' if OWNER_LAYOUT else 'work/independent-verification-8080' if INDEPENDENT else 'work/task-numbers-8080')
def load(name,file):
 s=importlib.util.spec_from_file_location(name,ROOT/file);m=importlib.util.module_from_spec(s);s.loader.exec_module(m);return m
flow=load('task_number_flow','script/local/check-agent-business-flow.py')
flow.HERE=HERE
flow.TESTS=','.join(('TaskNumberContractTest','DetectionAgentReadApiImplTest','DetectionTaskAccessPolicyTest','BusinessToolkitFactoryTest','FastActionIntentTest','FolderTaskBoardTest','DetectionUploadMetadataStoreTest','ReviewImageArchiveTest','AgentReportGatewayTest','ReportToolsTest'))
flow.FRONTEND=('task-numbers','task-board-stages','task-board-navigation','trace-references','quality-contracts','agent-actions','workspace-actions','conversation-control')
if OWNER_LAYOUT or BATCH_STAGES:
 flow.TESTS+=',UploadFoldersTest,DetectionTaskUploadTest,OssPreviewAuthorizationServiceTest,OssPreviewFailureTest'
 flow.FRONTEND+=('image-folder-label',)
if BATCH_STAGES:
 flow.TESTS+=',QualityReportApprovalPagingTest,QualityReportControllerTest'
if INDEPENDENT or OWNER_LAYOUT or BATCH_STAGES:
 flow.TESTS+=',DetectionAssignmentApiImplTest,DetectionTaskQualityTest,ReviewAnnotationsTest,DetectionClaimCandidatesTest'
def prepare():
 flow.prepare()
 f=HERE/'Dockerfile.backend'
 f.write_text(f.read_text()+'''
FROM compile-check AS stage-mysql-check
ARG STAGE_CHECK_REVISION
RUN --mount=type=cache,target=/root/.m2,sharing=locked --mount=type=secret,id=stage_mysql \
 test -n "$STAGE_CHECK_REVISION" && mvn -s /tmp/maven-settings.xml -B -ntp -pl doorhandle-module-report,doorhandle-module-ai -am \
 -Ddoorhandle.tasknumbers.mysql.config=/run/secrets/stage_mysql -Ddoorhandle.action.mysql.config=/run/secrets/stage_mysql -Ddoorhandle.tasknumbers.action.local=true -Dtest=TaskStageMySqlTest,AgentActionServiceTest -Dmaven.test.failure.ignore=true -Dsurefire.failIfNoSpecifiedTests=false test
RUN mkdir /stage-reports && find . -path '*/surefire-reports/TEST-*.xml' -exec cp -t /stage-reports/ {} +
FROM scratch AS stage-mysql-reports
COPY --from=stage-mysql-check /stage-reports/ /
''')
 current=flow.command('docker','inspect','doorhandle-monolith-detection-worker-1','--format','{{.Image}}')
 if INDEPENDENT:
  (HERE/'worker.iid').write_text(current+'\n')
  return
 tag='doorhandle-build/worker:task-numbers-base'
 subprocess.run(['docker','tag',current,tag],check=True)
 (HERE/'worker-base.iid').write_text(current+'\n')
 (HERE/'Dockerfile.worker').write_text('FROM '+tag+' AS worker-runtime\nCOPY --chown=10001:10001 python/worker/kafka_event_models.py python/worker/detection_worker_receipts.py python/worker/kafka_detection_worker.py python/worker/oss_result_uploader.py /app/\nFROM worker-runtime AS worker-check-env\nUSER root\nRUN pip install --no-cache-dir --index-url https://pypi.org/simple pytest==8.3.5\n')
def verify():
 revision=flow.command('git','rev-parse','HEAD');assert not flow.command('git','status','--porcelain')
 stages={}
 checks=[('regression',[sys.executable,__file__,'--regressions']),('mysql',[sys.executable,str(ROOT/'script/local/check-task-number-mysql.py')]),('python',['docker','run','--rm','--network','none','--mount','type=bind,src='+str(ROOT)+',dst=/workspace,readonly','--mount','type=bind,src='+str(HERE)+',dst=/reports','-w','/workspace','-e','PYTHONPATH=/workspace/python/worker:/workspace','--entrypoint','python',(HERE/('worker.iid' if INDEPENDENT else 'worker-check.iid')).read_text().strip(),'-m','pytest','-q','-p','no:cacheprovider','tests_python/test_kafka_event_models.py','tests_python/test_kafka_detection_worker.py','--junitxml=/reports/python-results.xml'])]
 if INDEPENDENT:
  checks=[(name,[*command,'--independent-review']) for name,command in checks if name!='python']
 if BATCH_STAGES:
  checks=[(name,[*command[:-1],'tests_python/test_batch_stage_archive.py',command[-1]] if name=='python' else command) for name,command in checks]
 if OWNER_LAYOUT or BATCH_STAGES:
  checks=[(name,command if name=='python' else [*command,'--batch-stages' if BATCH_STAGES else '--oss-owner-layout']) for name,command in checks]
 for name,command in checks:
  start=time.monotonic()
  with (HERE/(name+'-check.log')).open('w') as log:r=subprocess.run(command,cwd=ROOT,stdout=log,stderr=subprocess.STDOUT)
  stages[name]={'exitCode':r.returncode,'seconds':round(time.monotonic()-start,2)}
  print(name,stages[name],flush=True)
 receipt=json.loads((HERE/'verification.json').read_text()) if (HERE/'verification.json').exists() else {'revision':revision}
 receipt['stagesAll']=stages;receipt['passed']=receipt.get('passed',False) and all(v['exitCode']==0 for v in stages.values());receipt.pop('unavailableFixtures',None)
 (HERE/'verification.json').write_text(json.dumps(receipt,indent=2)+'\n');assert receipt['passed'],'Collect failures from all logs before batch repair'
if __name__=='__main__':
 if '--prepare' in sys.argv:prepare()
 elif '--regressions' in sys.argv:flow.verify()
 else:verify()
