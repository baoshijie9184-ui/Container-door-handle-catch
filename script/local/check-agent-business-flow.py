#!/usr/bin/env python3
"""Build first, then collect fixed-revision Agent regressions for local 8080."""
from pathlib import Path
import json
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
HERE = ROOT / 'work/agent-business-flow-8080'
TESTS = ','.join(('AgentReportGatewayTest', 'ReportToolsTest', 'AgentActionPageTest',
    'AgentScopeChatServiceImplTest', 'ConversationInboxServiceTest',
    'WorkbenchDispatchClockTest', 'AgentToolAccessTest', 'ConversationApprovalModeControllerTest',
    'ConversationControlControllerTest', 'AgentWorkbenchControllerTest', 'PersonalMemoryControllerTest',
    'SkillEvolutionTest', 'SkillSourcePolicyTest', 'SkillEvolutionControllerTest'))
FRONTEND = ('agent-actions', 'workspace-actions', 'conversation-control', 'composer-resources',
    'agent-workbench', 'chat-file-references', 'skill-commands', 'memory-management', 'agent-trace')

def command(*args):
    return subprocess.check_output(args, cwd=ROOT, text=True).strip()

def prepare():
    HERE.mkdir(parents=True, exist_ok=True); HERE.chmod(0o700)
    (HERE / 'private').mkdir(exist_ok=True); (HERE / 'private').chmod(0o700)
    dockerfile = (ROOT / 'deploy/backend/Dockerfile').read_text().replace(
        'maven:3.9.9-eclipse-temurin-17@', 'm.daocloud.io/docker.io/library/maven@').replace(
        'eclipse-temurin:17-jre-noble@', 'm.daocloud.io/docker.io/library/eclipse-temurin@')
    dockerfile += '\nFROM build AS compile-check\nCOPY sql/mysql sql/mysql\n'
    for module in sorted(ROOT.glob('doorhandle-*')):
        if (module / 'src/test').is_dir():
            dockerfile += f'COPY {module.name}/src/test {module.name}/src/test\n'
    dockerfile += '''RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    mvn -s /tmp/maven-settings.xml -B -ntp -pl doorhandle-module-report,doorhandle-module-ai -am -DskipTests test-compile
FROM compile-check AS flow-check
ARG FLOW_CHECK_REVISION
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    test -n "$FLOW_CHECK_REVISION" && mvn -s /tmp/maven-settings.xml -B -ntp -pl doorhandle-module-report,doorhandle-module-ai -am \
    -Dtest=''' + TESTS + ''' -Dmaven.test.failure.ignore=true -Dsurefire.failIfNoSpecifiedTests=false test
RUN mkdir /reports && find . -path '*/surefire-reports/TEST-*.xml' -exec cp -t /reports/ {} +
FROM scratch AS flow-reports
COPY --from=flow-check /reports/ /
'''
    (HERE / 'Dockerfile.backend').write_text(dockerfile)
    # Existing local bases are the previously verified, digest-pinned Dockerfile inputs.
    bases = [('node:24-alpine@sha256:44fce696f38ba8c987c4db89954051000bbd05ffd8d8659ba15ed4a8602e937f',
              'doorhandle-build/node:pinned-44fce696f38b','sha256:b842533ff06352670de854fcbd6939f01dd0f1a0fe4fd40d8e60a943626ee58b'),
             ('nginx:1.30-alpine@sha256:970364228b1e4f932abc22d321932816782cca8a20b85a77552a7cfe9acfb3b5',
              'doorhandle-build/nginx:pinned-970364228b1e','sha256:0d831f5435ede3eeaba5768270c9e6f542d58306f69bb61f148e5c2374b57c56')]
    web = (ROOT / 'deploy/nginx/Dockerfile').read_text()
    for original, tag, identity in bases:
        assert command('docker','image','inspect',tag,'--format','{{.Id}}') == identity
        web = web.replace(original,tag)
    (HERE / 'Dockerfile.web').write_text(web)

def verify():
    revision = command('git', 'rev-parse', 'HEAD')
    assert not command('git', 'status', '--porcelain'), 'Commit the complete candidate first'
    assert (HERE / 'revision').read_text().strip() == revision
    results = {}; started = time.monotonic()
    cmds = {
        'java': ['docker', 'build', '--network=host', '-f', str(HERE/'Dockerfile.backend'),
            '--target', 'flow-reports', '--build-arg', 'MAVEN_MIRROR_URL=https://maven.aliyun.com/repository/public',
            '--build-arg', 'FLOW_CHECK_REVISION='+revision, '--output', 'type=local,dest='+str(HERE/'java-reports'), '.'],
        'frontend': ['docker','run','--rm','--network','none','--mount','type=bind,src='+str(ROOT)+',dst=/workspace,readonly',
            '-w','/workspace','sha256:b842533ff06352670de854fcbd6939f01dd0f1a0fe4fd40d8e60a943626ee58b',
            'node', '--test', *['frontend/tests/'+name+'.test.cjs' for name in FRONTEND]]}
    for name, cmd in cmds.items():
        start = time.monotonic()
        with (HERE / (name+'-verification.log')).open('w') as log:
            result = subprocess.run(cmd, cwd=ROOT, stdout=log, stderr=subprocess.STDOUT)
        results[name] = dict(exitCode=result.returncode, seconds=round(time.monotonic()-start, 2))
    counts = dict(tests=0, failures=0, errors=0, skipped=0)
    for report in (HERE/'java-reports').glob('TEST-*.xml'):
        for key in counts: counts[key] += int(ET.parse(report).getroot().attrib.get(key, 0))
    passed = all(x['exitCode']==0 for x in results.values()) and counts['tests']>0 and not any(counts[k] for k in ('failures','errors','skipped'))
    receipt = dict(revision=revision, passed=passed, stages=results, java=counts, seconds=round(time.monotonic()-started,2),
        unavailableFixtures={'AgentWorkbenchServiceTest':'48 cases require an isolated MySQL fixture; not run or counted as passed. Local workbench exercised by browser acceptance.'})
    (HERE/'verification.json').write_text(json.dumps(receipt,indent=2)+'\n')
    print(json.dumps(receipt)); assert passed, 'Read the original reports before repairing the complete failure set'

if __name__ == '__main__':
    prepare() if '--prepare' in sys.argv else verify()
