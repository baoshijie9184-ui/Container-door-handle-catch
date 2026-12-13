"""单体模块边界守卫：模块划分与未来微服务边界一致。

服务边界（单体阶段的 Maven 模块映射）：
- 资源服务：doorhandle-module-system、doorhandle-module-device
- 检修服务：doorhandle-module-detection、doorhandle-module-model（模型台账）
- 报告服务：doorhandle-module-report
- 智能体服务：doorhandle-module-ai
- 平台能力：doorhandle-module-infra（对象存储、文件与操作审计），各业务服务可复用
- 共享库：doorhandle-common、doorhandle-framework、doorhandle-contracts
- 装配：doorhandle-server（唯一允许依赖全部模块）

跨服务协作只经 doorhandle-contracts；测试作用域可以装配其他模块做跨域集成测试。
"""
import re
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
NS = {'m': 'http://maven.apache.org/POM/4.0.0'}
SHARED = {'doorhandle-common', 'doorhandle-framework', 'doorhandle-contracts'}

SERVICE_OF = {
    'doorhandle-module-system': 'resource',
    'doorhandle-module-device': 'resource',
    'doorhandle-module-detection': 'inspection',
    'doorhandle-module-model': 'inspection',
    'doorhandle-module-report': 'report',
    'doorhandle-module-ai': 'agent',
    'doorhandle-module-infra': 'platform',
}

# 主代码（compile 作用域）允许的直接模块依赖。
ALLOWED_COMPILE = {
    'doorhandle-module-system': SHARED,
    'doorhandle-module-device': SHARED,
    'doorhandle-module-infra': SHARED,
    'doorhandle-module-model': SHARED,
    'doorhandle-module-detection': SHARED | {'doorhandle-module-infra', 'doorhandle-module-model'},
    'doorhandle-module-report': SHARED | {'doorhandle-module-infra'},
    'doorhandle-module-ai': SHARED,
}

PACKAGE_MODULE = {
    'system': 'doorhandle-module-system',
    'device': 'doorhandle-module-device',
    'infra': 'doorhandle-module-infra',
    'model': 'doorhandle-module-model',
    'detection': 'doorhandle-module-detection',
    'report': 'doorhandle-module-report',
    'ai': 'doorhandle-module-ai',
}


def reactor_modules():
    pom = ET.parse(ROOT / 'pom.xml').getroot()
    return [node.text for node in pom.findall('./m:modules/m:module', NS)]


def compile_dependencies(module):
    pom = ET.parse(ROOT / module / 'pom.xml').getroot()
    result = set()
    for dep in pom.findall('./m:dependencies/m:dependency', NS):
        artifact = dep.findtext('m:artifactId', namespaces=NS)
        scope = dep.findtext('m:scope', default='compile', namespaces=NS)
        kind = dep.findtext('m:type', default='jar', namespaces=NS)
        if artifact and artifact.startswith('doorhandle-') and scope in ('compile', 'runtime') and kind == 'jar':
            result.add(artifact)
    return result


def test_reactor_matches_service_layout():
    modules = reactor_modules()
    assert 'doorhandle-module-app' not in modules
    assert not (ROOT / 'doorhandle-module-app').exists()
    for module in SERVICE_OF:
        assert module in modules, module
    # 装配模块最后构建，报告模块在检修模块之后。
    assert modules[-1] == 'doorhandle-server'
    assert modules.index('doorhandle-module-detection') < modules.index('doorhandle-module-report')


def test_domain_modules_only_depend_on_shared_libraries_and_declared_transitions():
    violations = []
    for module, allowed in ALLOWED_COMPILE.items():
        extra = compile_dependencies(module) - allowed
        if extra:
            violations.append(f'{module} -> {sorted(extra)}')
    assert not violations, violations


def test_main_code_does_not_import_other_service_implementations():
    pattern = re.compile(r'com\.ruanzhu\.doorhandle\.module\.([a-z]+)\.')
    violations = []
    for module, allowed in ALLOWED_COMPILE.items():
        for source in sorted((ROOT / module / 'src/main/java').rglob('*.java')):
            text = source.read_text(encoding='utf-8')
            for package in set(pattern.findall(text)):
                target = PACKAGE_MODULE.get(package)
                if target and target != module and target not in allowed:
                    violations.append(f'{source.relative_to(ROOT)} -> {target}')
    assert not violations, violations


def test_agent_module_owns_conversations_and_server_owns_global_wiring():
    ai = ROOT / 'doorhandle-module-ai/src/main/java/com/ruanzhu/doorhandle/module/ai/assistant'
    for name in ('controller/ChatAssistantController.java', 'service/impl/ChatSessionServiceImpl.java',
                 'service/Mem0Client.java', 'service/QdrantRagStoreService.java'):
        assert (ai / name).is_file(), name
    server = ROOT / 'doorhandle-server/src/main/java/com/ruanzhu/doorhandle/server/config'
    for name in ('SecurityConfig.java', 'WebMvcConfig.java', 'DotenvEnvironmentPostProcessor.java'):
        assert (server / name).is_file(), name
    factories = (ROOT / 'doorhandle-server/src/main/resources/META-INF/spring.factories').read_text(encoding='utf-8')
    assert 'com.ruanzhu.doorhandle.server.config.DotenvEnvironmentPostProcessor' in factories


def test_report_subdomain_is_extracted_from_inspection():
    detection = ROOT / 'doorhandle-module-detection/src/main/java'
    leftovers = [p.name for p in detection.rglob('*.java') if re.search(r'QualityReport|ReportEvent|ReportWorkflow', p.name)]
    assert not leftovers, leftovers
    report = ROOT / 'doorhandle-module-report/src/main/java/com/ruanzhu/doorhandle/module/report'
    for name in ('controller/QualityReportController.java', 'service/QualityReportService.java',
                 'event/ReportEventDispatcher.java', 'repository/ReportWorkflowRepository.java'):
        assert (report / name).is_file(), name


def test_identity_and_cross_domain_ports_live_in_shared_libraries():
    framework = ROOT / 'doorhandle-framework/src/main/java/com/ruanzhu/doorhandle/framework/security'
    for name in ('TenantPrincipal.java', 'TenantContext.java', 'SensitiveDataSanitizer.java'):
        assert (framework / name).is_file(), name
    contracts = ROOT / 'doorhandle-contracts/src/main/java/com/ruanzhu/doorhandle/contracts/detection'
    for name in ('DetectionNotificationPort.java', 'CollectionUploadRegister.java'):
        assert (contracts / name).is_file(), name


def test_report_and_worker_do_not_query_inspection_tables():
    for source in (ROOT / 'doorhandle-module-report/src/main').rglob('*.java'):
        assert not re.search(r'\b(detection_task|detection_work_unit|BATCH_STAGE|STAGE_ARCHIVE_FOLDER)\b', source.read_text()), source
    for source in (ROOT / 'python/worker').glob('*.py'):
        assert not re.search(r'\b(workflow_instance|detection_task)\b', source.read_text()), source
