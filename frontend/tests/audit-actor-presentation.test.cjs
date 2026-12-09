const test = require('node:test')
const assert = require('node:assert/strict')
const { readFrontendFile, readProjectFile } = require('./helpers/project-source.cjs')

const moduleUrl = code => 'data:text/javascript;base64,' + Buffer.from(code).toString('base64')
const auditPresentationModule = import(moduleUrl(
  readFrontendFile('src', 'utils', 'auditPresentation.js')
    .replace("'./beijingTime'", JSON.stringify(moduleUrl(readFrontendFile('src', 'utils', 'beijingTime.js'))))
    .replace("'./countPresentation'", JSON.stringify(moduleUrl(readFrontendFile('src', 'utils', 'countPresentation.js'))))
))

test('auditActor presentation shows human-readable identity and never exposes raw numeric IDs', async () => {
  const { auditActorLabel, auditActorSublabel, auditActorFullLabel } = await auditPresentationModule

  const full = {
    actor_user_id: 19,
    actor_display_name: '张主管',
    actor_employee_number: 'EMP-001',
    actor_username: 'sup01'
  }
  assert.equal(auditActorLabel(full), '张主管')
  assert.equal(auditActorSublabel(full), 'EMP-001 · sup01')
  assert.equal(auditActorFullLabel(full), '张主管（EMP-001 · sup01）')

  const usernameOnly = {
    actor_user_id: 19,
    actor_username: 'sup01'
  }
  assert.equal(auditActorLabel(usernameOnly), 'sup01')
  assert.equal(auditActorSublabel(usernameOnly), '')
  assert.equal(auditActorFullLabel(usernameOnly), 'sup01')

  const legacyUnresolved = { actor_user_id: 19 }
  assert.equal(auditActorLabel(legacyUnresolved), '历史账号')
  assert.equal(auditActorSublabel(legacyUnresolved), '')
  assert.equal(auditActorFullLabel(legacyUnresolved), '历史账号')
  assert.ok(!auditActorFullLabel(legacyUnresolved).includes('19'))

  const systemRow = { actor_user_id: null }
  assert.equal(auditActorLabel(systemRow), '系统执行')
  assert.equal(auditActorFullLabel(systemRow), '系统执行')
})

test('audit and account views no longer render raw numeric account ID columns or labels', () => {
  const operationsAudit = readFrontendFile('src', 'views', 'OperationsAudit.vue')
  assert.ok(!operationsAudit.includes('label="账号 ID"'))
  assert.ok(!operationsAudit.includes('row.actor_user_id'))
  assert.ok(operationsAudit.includes('auditActorLabel(row)'))

  const auditDetails = readFrontendFile('src', 'components', 'AuditRecordDetails.vue')
  assert.ok(!auditDetails.includes("'账号 ID'"))
  assert.ok(!auditDetails.includes('row.actor_user_id'))
  assert.ok(auditDetails.includes('auditActorFullLabel(row)'))

  const changeHistory = readFrontendFile('src', 'components', 'ResourceChangeHistory.vue')
  assert.ok(!changeHistory.includes('操作账号 ID'))
  assert.ok(changeHistory.includes('操作人 / 账号'))
  assert.ok(changeHistory.includes('filters.actor'))

  const accessEditor = readFrontendFile('src', 'components', 'AccountAccessEditor.vue')
  assert.ok(!accessEditor.includes('账号 {{ account.userId }}'))

  const detectionIdentity = readFrontendFile('src', 'views', 'DetectionIdentity.vue')
  assert.ok(!detectionIdentity.includes('记录账号 ID {{ row.source.actor_user_id }}'))
  assert.ok(!detectionIdentity.includes('（ID ${row.userId}，'))
})

test('operations audit removes file delivery records and system UI suppresses explanatory disclosures', () => {
  const operationsAudit = readFrontendFile('src', 'views', 'OperationsAudit.vue')
  for (const removed of ['文件交付记录', '审计范围与文件响应说明', '不用于流量计费', '/api/operations/audit/deliveries', 'changeDeliveryPage']) {
    assert.ok(!operationsAudit.includes(removed), `OperationsAudit must not include ${removed}`)
  }

  const auditDetails = readFrontendFile('src', 'components', 'AuditRecordDetails.vue')
  assert.ok(!auditDetails.includes('如何理解写出字节'))
  assert.ok(!auditDetails.includes('audit-detail-guidance'))

  const pageHero = readFrontendFile('src', 'components', 'PageHero.vue')
  assert.doesNotMatch(pageHero.match(/<template>[\s\S]*<\/template>/)[0], /page-hero-text/)

  const tableReadHint = readFrontendFile('src', 'components', 'TableReadHint.vue')
  assert.ok(!tableReadHint.includes('横向滚动或用方向键查看更多列'))

  const lifecycleGuide = readFrontendFile('src', 'components', 'chat', 'AgentLifecycleGuide.vue')
  assert.ok(!lifecycleGuide.includes('操作流程说明'))

  const vueControls = readFrontendFile('src', 'components', 'chat', 'ConversationControls.vue')
  const reactControls = readProjectFile('frontend-agent', 'src', 'ConversationControls.jsx')
  assert.ok(!vueControls.includes('执行说明'))
  assert.ok(!reactControls.includes('执行说明'))
})
