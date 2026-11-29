#!/usr/bin/env python3
"""Verify employee creator DDL and real service flows on a disposable local MySQL snapshot."""
from pathlib import Path
import gzip
import hashlib
import json
import re
import secrets
import shutil
import subprocess
import time
import uuid
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[2]
HERE=ROOT/'work/employee-creator-8080'
SOURCE='doorhandle-lab-340e254220'
SCHEMA='doorhandle_compact_candidate_340e254220'
MIGRATION=ROOT/'sql/mysql/compact/017-employee-creator.sql'

def command(*args):return subprocess.check_output(args,cwd=ROOT,text=True).strip()

def main():
    revision=command('git','rev-parse','HEAD')
    assert not command('git','status','--porcelain') and (HERE/'revision').read_text().strip()==revision
    token=uuid.uuid4().hex[:12];name='doorhandle-profile-'+token;network=name+'-net';database='profile_verify_'+token
    image=command('docker','inspect',SOURCE,'--format','{{.Image}}')
    snapshot=HERE/'private/profile-input.sql.gz'
    with gzip.open(snapshot,'wb') as output,subprocess.Popen(['docker','exec',SOURCE,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump --protocol=socket -uroot --single-transaction --skip-lock-tables --no-tablespaces --set-gtid-purged=OFF "$1"','mysql',SCHEMA],stdout=subprocess.PIPE) as process:
        shutil.copyfileobj(process.stdout,output);assert process.wait()==0
    snapshot.chmod(0o600)
    def sql(statement,db=database,check=True):
        result=subprocess.run(['docker','exec','-i',name,'mysql','--protocol=socket','-uroot','-BN','-r','--default-character-set=utf8mb4',db],input=statement,text=True,capture_output=True)
        if check and result.returncode:raise RuntimeError(result.stderr)
        return result.stdout.strip() if check else result
    def facts():
        tables=sql("SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE() AND table_type='BASE TABLE' ORDER BY table_name").splitlines()
        assert len(tables)==29
        result={}
        for table in tables:
            assert re.fullmatch('[a-z_]+',table)
            columns=sql("SELECT column_name FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='"+table+"' AND column_name NOT IN ('created_by_user_id','created_by_username','created_by_employee_number','created_by_name') AND extra NOT LIKE '%VIRTUAL GENERATED%' AND extra NOT LIKE '%STORED GENERATED%' ORDER BY ordinal_position").splitlines()
            assert all(re.fullmatch('[a-z_][a-z0-9_]*',column) for column in columns)
            digest=sql('SELECT SHA2(JSON_ARRAY('+','.join('HEX(CAST(`'+column+'` AS BINARY))' for column in columns)+'),256) FROM `'+table+'` ORDER BY 1')
            result[table]=hashlib.sha256(digest.encode()).hexdigest()
        return result
    # A regular dedicated bridge is needed for host-network Maven to reach the
    # loopback-only published port; Docker internal bridges suppress publishing.
    subprocess.run(['docker','network','create','--label','io.doorhandle.task=employee-creator-8080',network],check=True,stdout=subprocess.DEVNULL)
    try:
        subprocess.run(['docker','run','-d','--name',name,'--network',network,'--label','io.doorhandle.task=employee-creator-8080',
                        '-p','127.0.0.1::3306','--tmpfs','/var/lib/mysql:rw,size=1024m','--env','MYSQL_ALLOW_EMPTY_PASSWORD=yes',image,'--innodb-buffer-pool-size=64m'],check=True,stdout=subprocess.DEVNULL)
        for _ in range(50):
            ready=sql('SELECT @@skip_networking','mysql',False)
            if ready.returncode==0 and ready.stdout.strip()=='0':break
            time.sleep(1)
        else:raise RuntimeError('Disposable MySQL did not become ready')
        sql('CREATE DATABASE '+database+' CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci','mysql')
        with gzip.open(snapshot,'rt') as data:
            ddl=''.join(re.sub(r'DEFINER=`[^`]+`@`[^`]+`','DEFINER=CURRENT_USER',line) if line.startswith('/*!') else line for line in data)
            sql(ddl)
        before=facts();sql(MIGRATION.read_text());assert facts()==before
        creators=sql('SELECT id,created_by_user_id,created_by_username,created_by_employee_number,created_by_name FROM employee ORDER BY id')
        sql(MIGRATION.read_text());assert facts()==before
        assert sql('SELECT id,created_by_user_id,created_by_username,created_by_employee_number,created_by_name FROM employee ORDER BY id')==creators
        assert sql("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='workflow_instance' AND index_name='uk_workflow_profile_pending'")=='1'
        password=secrets.token_hex(24)
        sql("CREATE USER 'profile_verify'@'%' IDENTIFIED BY '"+password+"'; GRANT ALL ON "+database+".* TO 'profile_verify'@'%';",'mysql')
        port=int(command('docker','port',name,'3306/tcp').split(':')[-1])
        config=dict(scope='local-disposable-profile',database=database,username='profile_verify',password=password,
                    url=f'jdbc:mysql://127.0.0.1:{port}/{database}?sslMode=DISABLED&allowPublicKeyRetrieval=true&serverTimezone=UTC',serverUuid=sql('SELECT @@server_uuid'))
        private=HERE/'private/mysql-test.json';private.write_text(json.dumps(config));private.chmod(0o600)
        subprocess.run(['docker','build','--network=host','-f',str(HERE/'Dockerfile.backend'),'--target','profile-mysql-reports',
                        '--build-arg','MAVEN_MIRROR_URL=https://maven.aliyun.com/repository/public','--build-arg','PROFILE_CHECK_REVISION='+revision,
                        '--secret','id=profile_mysql,src='+str(private),'--output','type=local,dest='+str(HERE/'mysql-reports'),'.'],cwd=ROOT,check=True)
        counts={key:0 for key in ('tests','failures','errors','skipped')}
        reports=list((HERE/'mysql-reports').glob('TEST-*.xml'));assert reports
        for report in reports:
            root=ET.parse(report).getroot()
            for key in counts:counts[key]+=int(root.attrib.get(key,0))
        assert counts['tests']>=86 and counts['failures']==counts['errors']==counts['skipped']==0,counts
        receipt=dict(revision=revision,passed=True,migrationSha256=hashlib.sha256(MIGRATION.read_bytes()).hexdigest(),
                     migrationIdempotent=True,all29TablesBusinessFactsPreserved=True,mysql=counts,fixture=name,scope='local-disposable-profile',creatorRows=creators.splitlines())
        (HERE/'mysql-verification.json').write_text(json.dumps(receipt,indent=2)+'\n');print(json.dumps(receipt))
    finally:
        subprocess.run(['docker','rm','-f',name],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        subprocess.run(['docker','network','rm',network],check=True,stdout=subprocess.DEVNULL)


def prepare():
    HERE.mkdir(parents=True,exist_ok=True);HERE.chmod(0o700)
    (HERE/'private').mkdir(exist_ok=True);(HERE/'private').chmod(0o700)
    dockerfile=(ROOT/'deploy/backend/Dockerfile').read_text()
    dockerfile=dockerfile.replace('maven:3.9.9-eclipse-temurin-17@','m.daocloud.io/docker.io/library/maven@').replace('eclipse-temurin:17-jre-noble@','m.daocloud.io/docker.io/library/eclipse-temurin@')
    dockerfile+=r"""
FROM build AS compile-check
COPY sql/mysql sql/mysql
COPY doorhandle-framework/src/test doorhandle-framework/src/test
COPY doorhandle-module-system/src/test doorhandle-module-system/src/test
COPY doorhandle-module-device/src/test doorhandle-module-device/src/test
COPY doorhandle-module-detection/src/test doorhandle-module-detection/src/test
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    mvn -s /tmp/maven-settings.xml -B -ntp -pl doorhandle-module-detection -am -DskipTests test-compile
FROM compile-check AS profile-mysql-check
ARG PROFILE_CHECK_REVISION
RUN --mount=type=cache,target=/root/.m2,sharing=locked --mount=type=secret,id=profile_mysql,required=true \
    test -n "$PROFILE_CHECK_REVISION" && mvn -s /tmp/maven-settings.xml -B -ntp -pl doorhandle-module-detection -am \
    -Dtest=EmployeeCreatorMySqlTest,EmployeeNumbersTest,EmployeeCreationPolicyTest,EmployeeHireDateTest,DeviceUsageHistoryServiceTest,ManagementAuthorizationTest,LoginEligibilityServiceTest,BusinessUserDirectoryImplTest \
    -Ddoorhandle.profile.mysql.config=/run/secrets/profile_mysql -Dsurefire.failIfNoSpecifiedTests=false test
RUN mkdir -p /reports && find . -path '*/surefire-reports/TEST-*.xml' -exec cp -t /reports/ {} +
FROM scratch AS profile-mysql-reports
COPY --from=profile-mysql-check /reports/ /
"""
    (HERE/'Dockerfile.backend').write_text(dockerfile)

if __name__=='__main__':
    import sys
    prepare() if '--prepare' in sys.argv else main()
