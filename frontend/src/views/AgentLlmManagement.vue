<template>
  <div class="operation-page llm-management cc-usage-page cc-surface">
    <header class="cc-usage-header">
      <div class="cc-usage-title-wrap">
        <span class="cc-usage-icon" aria-hidden="true"><AppIcon name="DataAnalysis" :size="18" /></span>
        <div>
          <h1>{{ supervisor ? '用量统计' : '我的用量与额度' }}</h1>
          <p>{{ supervisor ? '按供应商与模型统计调用消耗、已登记模型及成员额度审批' : '查看本人模型用量趋势、个人限额与追加申请' }}</p>
        </div>
      </div>
      <div class="cc-usage-actions">
        <router-link v-if="supervisor && user.capabilities?.agentModelConfig === true" to="/agent/model-config" class="cc-btn">
          <AppIcon name="Key" :size="14" />
          <span>供应商</span>
        </router-link>
        <router-link v-if="supervisor" to="/agent/model-budgets" class="cc-btn">
          <AppIcon name="Tickets" :size="14" />
          <span>企业额度</span>
        </router-link>
        <button type="button" class="cc-btn" :disabled="busy || refreshing" @click="refresh">
          <AppIcon name="Refresh" :size="14" />
          <span>{{ refreshing ? '同步中…' : '刷新统计' }}</span>
        </button>
        <button v-if="!supervisor" type="button" class="cc-btn cc-btn-primary" :disabled="busy || !applyModels.length" @click="openApply()">
          <AppIcon name="Plus" :size="14" />
          <span>申请额度</span>
        </button>
      </div>
    </header>

    <div class="cc-usage-filterbar" role="region" aria-label="视图与供应商筛选">
      <div class="cc-segmented" role="tablist" aria-label="页面分区">
        <button type="button" role="tab" :aria-selected="activeSection === 'all'" :class="{ active: activeSection === 'all' }" @click="activeSection = 'all'">总览</button>
        <button type="button" role="tab" :aria-selected="activeSection === 'usage'" :class="{ active: activeSection === 'usage' }" @click="activeSection = 'usage'">用量趋势</button>
        <button type="button" role="tab" :aria-selected="activeSection === 'budgets'" :class="{ active: activeSection === 'budgets' }" @click="activeSection = 'budgets'">模型与限额</button>
        <button type="button" role="tab" :aria-selected="activeSection === 'applications'" :class="{ active: activeSection === 'applications' }" @click="activeSection = 'applications'">
          {{ supervisor ? '额度审批' : '我的申请' }}
          <span v-if="pendingApplicationCount > 0" class="cc-tab-badge">{{ pendingApplicationCount }}</span>
        </button>
      </div>
      <div v-if="activeSection !== 'applications'" class="cc-provider-pills" role="group" aria-label="按供应商筛选模型">
        <button type="button" class="cc-pill-btn" :class="{ active: providerFilter === 'all' }" :aria-pressed="providerFilter === 'all'" @click="providerFilter = 'all'">全部</button>
        <button
          v-for="p in ccProviders"
          :key="p.key"
          type="button"
          class="cc-pill-btn"
          :class="{ active: providerFilter === p.key }"
          :aria-pressed="providerFilter === p.key"
          @click="providerFilter = p.key"
        >
          <span class="cc-provider-badge" :style="{ color: p.color, background: p.bg, borderColor: p.border }">{{ p.code }}</span>
          <span>{{ p.shortLabel }}</span>
        </button>
      </div>
    </div>

    <div v-show="activeSection === 'all' || activeSection === 'usage'">
      <ModelQuotaInsights ref="insights" :scope="listScope" :provider="providerFilter" @pending="showPending" @reset-provider="providerFilter = 'all'" />
    </div>

    <section v-if="visibleSharedModels.length && (activeSection === 'all' || activeSection === 'budgets')" class="operation-panel llm-shared cc-card-surface" aria-labelledby="gemini-shared-title">
      <header><h2 id="gemini-shared-title">Gemini（谷歌）免费模型</h2><p>全员可用 · Google（谷歌）按项目限流</p></header>
      <ul><li v-for="model in visibleSharedModels" :key="model.modelId">{{ model.model }}</li></ul>
    </section>
    <el-alert v-if="quotaChanged" title="额度或申请资料可能已更新 当前未提交内容已保留" type="warning" :closable="false"><el-button text @click="refreshQuotaLatest">核对最新记录</el-button></el-alert>

    <el-alert v-if="notice" :title="notice" type="success" :closable="true" @close="notice = ''" />
    <section v-if="command && !dialogVisible" class="operation-toolbar" role="status">
      <span>上次操作尚未确认结果，请使用原请求编号继续核对</span>
      <el-button :disabled="busy" @click="dialogVisible = true">继续处理</el-button>
    </section>

    <section v-if="activeSection === 'all' || activeSection === 'budgets'" aria-labelledby="llm-models-title" :aria-busy="modelsLoading">
      <div class="llm-section-heading">
        <div><h2 id="llm-models-title">{{ supervisor ? '已登记模型' : '模型与个人额度' }}</h2></div>
        <el-switch v-model="showUnconfigured" active-text="显示未配置模型" @change="showUnconfiguredTouched = true" />
      </div>
      <p v-if="!supervisor" class="operation-muted llm-quota-note">调用受企业额度、个人限额和有效期约束。</p>
      <p v-if="modelsLoading && models.length" class="operation-muted" role="status">正在刷新，下方为上次读取的额度</p>
      <el-alert v-if="modelsError && models.length" :title="modelsError + '；下方为上次读取的记录'" type="warning" :closable="false" />
      <TransitionGroup name="quota-record" tag="div" class="operation-cards llm-model-cards">
        <article v-for="model in visibleModels" :key="model.modelId" class="operation-card llm-model-card cc-card-surface">
          <div class="llm-model-heading">
            <span class="cc-provider-badge lg" :style="modelBadgeStyle(model.modelId)" aria-hidden="true">{{ providerMeta(model.modelId).code }}</span>
            <div><h3>{{ model.model || model.modelId }}</h3><p>{{ model.provider || providerMeta(model.modelId).label }} · {{ model.modelId }}</p></div>
          </div>
          <el-tag v-if="supervisor" :type="model.configured === true ? 'success' : 'info'" size="small">{{ model.configured === true ? '已启用' : '未配置密钥' }}</el-tag>
          <el-tag v-else :type="quotaStatus(model).tone">{{ quotaStatus(model).label }}</el-tag>
          <el-alert v-if="enterpriseQuotaBlock(model)" class="llm-enterprise-block" :title="enterpriseQuotaBlock(model)" type="warning" :closable="false" />
          <template v-if="!supervisor">
          <LlmQuotaBar v-if="model.hasPersonalQuota === true" label="个人额度进度" :limit="model.totalTokens" :spent="model.spentTokens" :reserved="model.reservedTokens" :available="model.availableTokens" unit="Tokens" />
          <div v-if="model.hasPersonalQuota !== false" class="operation-metrics">
            <div><strong>{{ personalQuotaValue(model, 'totalTokens') }}</strong><span>个人总额度</span></div>
            <div><strong>{{ personalQuotaValue(model, 'availableTokens') }}</strong><span>个人可用额度</span></div>
            <div><strong>{{ personalQuotaValue(model, 'reservedTokens') }}</strong><span>个人额度已预留</span></div>
            <div><strong>{{ personalQuotaValue(model, 'spentTokens') }}</strong><span>个人额度已使用</span></div>
          </div>
          <p v-if="model.hasPersonalQuota === false">个人限额未设置</p>
          <p v-else-if="model.hasPersonalQuota === true && model.totalTokens === null">个人额度无上限</p>
          <p v-if="quotaNumber(model.availableTokens) !== null && Number(model.availableTokens) < 0">额度已超用，追加后须覆盖本次调用预留。</p>
          <p v-if="model.hasPersonalQuota === true">个人额度到期时间 {{ model.expiresAt === null ? '未设置' : utcDisplay(model.expiresAt) }}</p>
          <div class="operation-actions"><el-button type="primary" plain :disabled="busy || modelsLoading || !!modelsError || !canApplyForQuota(model)" @click="openApply(model)">申请追加额度</el-button><router-link v-if="user.capabilities?.changeHistory && model.quotaId" :to="resourceHistoryLink('LLM_PERSONAL_QUOTA',model.quotaId,'MODEL_BUDGET')">个人额度修改记录</router-link></div>
          </template>
        </article>
      </TransitionGroup>
      <CollectionEmptyState v-if="!visibleModels.length && (!sharedModels.length || quotaModels.length)" :loading="modelsLoading" :error="modelsError" :empty-title="models.length ? '当前没有已配置的模型' : '当前模型目录为空'" :empty-description="supervisor ? '可在模型连接与备用配置中登记模型。' : '主管配置模型连接后，可在这里查看个人额度并申请使用。'" @retry="loadModels" />
    </section>

    <section v-show="activeSection === 'all' || activeSection === 'applications'" class="operation-panel llm-applications cc-card-surface" aria-labelledby="llm-applications-title">
      <div class="llm-section-heading"><div><h2 id="llm-applications-title" ref="applicationsTitle" tabindex="-1">{{ supervisor ? '员工额度申请' : '我的申请' }}</h2></div></div>
      <div class="llm-list-toolbar"><div class="llm-list-filters"><el-select v-model="activeList.status" aria-label="申请状态" :disabled="busy" @change="changeStatus"><el-option label="全部状态" :value="allApplicationStatuses" /><el-option v-for="(label, status) in quotaApplicationLabels" :key="status" :label="label" :value="status" /></el-select><el-button :loading="activeList.loading" :disabled="busy" @click="loadApplications(listScope)">刷新申请</el-button></div></div>
      <el-alert v-if="activeList.error && activeList.items.length" :title="activeList.error" type="error" :closable="false" />
      <TransitionGroup name="quota-record" tag="div" class="llm-application-list" :aria-busy="activeList.loading">
        <article v-for="application in activeList.items" :key="application.id" class="operation-chunk llm-application">
          <div class="llm-application-heading"><h3>{{ application.modelId }}</h3><el-tag :type="quotaApplicationTones[application.status]">{{ quotaApplicationLabels[application.status] }}</el-tag></div>
          <p class="llm-requested"><strong>+{{ quotaCount(application.requestedTokens) }}</strong> token</p>
          <p v-if="listScope === 'team'" class="operation-muted">申请人账号编号 {{ application.applicantUserId ?? '未记录' }}</p>
          <p class="llm-reason">{{ application.reason || '申请说明未记录' }}</p>
          <p v-if="application.decisionReason" class="llm-reason">审批说明：{{ application.decisionReason }}</p>
          <p class="operation-muted">提交 {{ utcDisplay(application.createdAt) }}<template v-if="application.finishedAt"> · 处理 {{ utcDisplay(application.finishedAt) }}</template></p>
          <ResourceMutationSummary v-if="user.capabilities?.changeHistory" :latest="applicationChanges[application.id]" :revision="application.version" resource-type="LLM_QUOTA_APPLICATION" :resource-id="application.id" domain="LLM_QUOTA_APPLICATION" />
          <div v-if="application.status === 'PENDING'" class="operation-actions">
            <template v-if="listScope === 'team' && supervisor">
              <el-button type="primary" :disabled="busy || activeList.loading || !!activeList.error" @click="openDecision(application, 'APPROVE')">批准</el-button>
              <el-button :disabled="busy || activeList.loading || !!activeList.error" @click="openDecision(application, 'REJECT')">拒绝</el-button>
            </template>
            <el-button v-if="listScope === 'mine'" :disabled="busy || activeList.loading || !!activeList.error" @click="openCancel(application)">取消申请</el-button>
          </div>
        </article>
      </TransitionGroup>
      <CollectionEmptyState
        v-if="!activeList.items.length"
        :loading="activeList.loading"
        :error="activeList.error"
        :filtered="activeList.status !== allApplicationStatuses"
        :filtered-title="activeList.status === 'PENDING' ? '暂无待审批的额度申请' : '暂无符合所选状态的额度申请'"
        filtered-description="清空筛选后可查看全部状态。"
        :empty-title="listScope === 'mine' ? '还没有额度申请' : '暂无企业额度申请'"
        :empty-description="listScope === 'mine' ? '从上方模型选择申请，提交后由本企业主管审批。' : '成员提交后会在这里显示申请与处理状态。'"
        @retry="loadApplications(listScope)"
        @reset="changeStatus()"
      />
      <el-button v-if="activeList.nextCursor !== null" class="llm-load-more" :loading="activeList.loading" :disabled="busy" @click="loadApplications(listScope, true)">加载更早的申请</el-button>
    </section>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="min(560px,94vw)" :close-on-click-modal="!busy" :close-on-press-escape="!busy" :before-close="closeDialog">
      <form class="operation-form" @submit.prevent="submitCommand">
        <template v-if="dialogMode === 'apply'">
          <label>申请模型<el-select v-model="draft.modelId" :disabled="locked" placeholder="选择已配置的模型"><el-option v-for="model in applyModels" :key="model.modelId" :label="(model.model || model.modelId) + ' · ' + model.modelId" :value="model.modelId" /></el-select></label>
          <label>追加额度 · token<el-input-number v-model="draft.requestedTokens" :min="1" :max="1000000000000" :precision="0" :disabled="locked" /></label>
          <p class="operation-muted">申请的是新增个人额度。批准后保留已用与预留记录，模型使用仍需符合连接与企业额度条件。</p>
        </template>
        <template v-else>
          <p class="llm-command-summary">{{ selectedApplication?.modelId }} · 申请追加 {{ quotaCount(selectedApplication?.requestedTokens) }} token</p>
          <p class="llm-reason">{{ selectedApplication?.reason }}</p>
          <p v-if="dialogMode === 'cancel'" class="operation-muted">确认取消这条尚未审批的申请？取消后如需额度，可重新提交新申请。</p>
          <p v-else-if="dialogMode === 'decision'" class="operation-muted">{{ draft.decision === 'APPROVE' ? '批准后追加该成员的个人额度，已有消耗与预留保持不变。' : '拒绝后保留申请与审批记录，成员可重新申请。' }}</p>
        </template>
        <label v-if="dialogMode !== 'cancel' && dialogMode !== 'view'">{{ dialogMode === 'apply' ? '申请说明' : '审批说明' }}<el-input v-model="draft.reason" type="textarea" :rows="4" maxlength="500" show-word-limit :disabled="locked" :placeholder="dialogMode === 'apply' ? '说明使用场景和预计用量' : '填写本次审批依据'" /></label>
        <el-alert v-if="formError" :title="formError" type="error" :closable="false" />
        <p v-if="selectedApplication"><router-link :to="resourceHistoryLink('LLM_QUOTA_APPLICATION',selectedApplication.id,'LLM_QUOTA_APPLICATION')">核对本申请修改记录</router-link></p>
        <el-alert v-if="quotaConflict" title="申请版本已变化 未提交说明已保留 需要明确核对新版本后再次确认" type="warning" :closable="false"><el-button text @click="reloadQuotaApplication">重新核对当前申请</el-button></el-alert>
        <p v-if="command" class="operation-muted">本次请求编号 {{ command.requestId }}。结果未确认时重试沿用该编号与原内容，避免重复追加额度。</p>
        <div class="operation-actions"><el-button :disabled="busy" @click="dialogVisible = false">{{ command ? '稍后处理' : '返回' }}</el-button><el-button v-if="dialogMode!=='view'" type="primary" native-type="submit" :loading="busy" :disabled="!canSubmit">{{ command ? '重试原操作' : dialogMode === 'apply' ? '提交申请' : dialogMode === 'cancel' ? '确认取消' : draft.decision === 'APPROVE' ? '确认批准' : '确认拒绝' }}</el-button></div>
      </form>
    </el-dialog>
  </div>
</template>

<script setup>
import { useRoute } from 'vue-router'
import { useResourceChanges } from '../composables/useResourceChanges'
import { resourceHistoryLink } from '../utils/changeHistory'
import { useLatestChanges } from '../composables/useLatestChanges'
import ResourceMutationSummary from '../components/ResourceMutationSummary.vue'
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { captureAccountRequest } from '../api/request'
const request=captureAccountRequest()
import { useUserStore } from '../stores/user'
import { useAccountOperationScope } from '../composables/useAccountOperationScope'
import { operationData, operationError, utcDisplay } from '../utils/qualityOperations'
import { createUiRequestId } from '../utils/requestIdentity'
import { canApplyForQuota, enterpriseQuotaBlock, personalQuotaValue, quotaApplicationLabels, quotaApplicationTones, quotaCount, quotaNumber, quotaStatus, readQuotaApplications, readQuotaModels } from '../utils/modelQuotaPresentation'
import AppIcon from '../components/AppIcon.vue'
import LlmQuotaBar from '../components/LlmQuotaBar.vue'
import ModelQuotaInsights from '../components/ModelQuotaInsights.vue'
const insights = ref(null), applicationsTitle = ref(null)
import CollectionEmptyState from '../components/CollectionEmptyState.vue'
import { CC_PROVIDER_ORDER, CC_PROVIDERS, providerKeyFromModelId, providerMeta } from '../utils/ccSwitchProviders'
import '../assets/quality-operations.css'
import '../assets/cc-switch-hub.css'

const user = useUserStore()
const supervisor = computed(() => ['SUPERVISOR', 'ADMIN'].includes(user.role))
const base = '/api/agent/model-quotas', headers = { 'X-Budget-Action': 'update' }
const models = ref([]), modelsLoading = ref(false), modelsError = ref(''), showUnconfigured = ref(supervisor.value), showUnconfiguredTouched = ref(false)
watch(supervisor, value => { if (!showUnconfiguredTouched.value) showUnconfigured.value = value })
const activeSection = ref('all'), providerFilter = ref('all')
const ccProviders = computed(() => {
  const seen = new Set(CC_PROVIDER_ORDER)
  const list = CC_PROVIDER_ORDER.map(key => CC_PROVIDERS[key])
  for (const row of models.value) {
    const key = providerKeyFromModelId(row.modelId)
    if (key && key !== 'other' && !seen.has(key)) {
      seen.add(key)
      list.push(providerMeta(key))
    }
  }
  return list
})
function modelBadgeStyle(id) {
  const m = providerMeta(id)
  return { color: m.color, background: m.bg, borderColor: m.border }
}
const route=useRoute(),quotaConflict=ref(false)
const listScope = computed(()=>supervisor.value ? 'team' : 'mine'), busy = ref(false), notice = ref('')
const allApplicationStatuses = 'ALL'
const emptyList = () => ({ items: [], nextCursor: null, loading: false, error: '', loaded: false, status: allApplicationStatuses })
const lists = reactive({ mine: emptyList(), team: emptyList() })
if (Object.hasOwn(quotaApplicationLabels, route.query.status)) lists[listScope.value].status = route.query.status
const dialogVisible = ref(false), dialogMode = ref('apply'), selectedApplication = ref(null), formError = ref(''), command = ref(null)
const draft = reactive({ modelId: '', requestedTokens: undefined, reason: '', decision: 'APPROVE' })
const scope = useAccountOperationScope(() => {
  models.value = []; modelsLoading.value = false; modelsError.value = ''
  showUnconfiguredTouched.value = false; showUnconfigured.value = supervisor.value
  Object.assign(lists, { mine: emptyList(), team: emptyList() })
  busy.value = false; notice.value = ''; dialogVisible.value = false; selectedApplication.value = null
  command.value = null; formError.value = ''; Object.assign(draft, { modelId: '', requestedTokens: undefined, reason: '', decision: 'APPROVE' })
})
const modelRead = scope.channel(), listReads = { mine: scope.channel(), team: scope.channel() }
const sharedModels = computed(() => models.value.filter(row => row.sharedFreeTier === true && row.configured === true))
const visibleSharedModels = computed(() => providerFilter.value === 'all' || providerFilter.value === 'gemini' ? sharedModels.value : [])
const quotaModels = computed(() => models.value.filter(row => row.sharedFreeTier !== true || row.configured !== true))
const visibleModels = computed(() => {
  const baseRows = showUnconfigured.value ? quotaModels.value : quotaModels.value.filter(row => row.configured === true)
  if (providerFilter.value === 'all') return baseRows
  return baseRows.filter(row => providerKeyFromModelId(row.modelId) === providerFilter.value)
})
const applyModels = computed(() => modelsLoading.value || modelsError.value ? [] : models.value.filter(canApplyForQuota))
const activeList = computed(() => lists[listScope.value])
const pendingApplicationCount = computed(() => activeList.value.items.filter(item => item.status === 'PENDING').length)
const {latest:applicationChanges}=useLatestChanges(computed(()=>activeList.value.items),'LLM_QUOTA_APPLICATION','LLM_QUOTA_APPLICATION','id')
const refreshing = computed(() => modelsLoading.value || activeList.value.loading)
const locked = computed(() => busy.value || !!command.value)
const dialogTitle = computed(() => {
  if (dialogMode.value === 'view') return '额度申请详情'
  if (dialogMode.value === 'apply') return '申请个人模型额度'
  if (dialogMode.value === 'cancel') return '取消额度申请'
  return draft.decision === 'APPROVE' ? '批准额度申请' : '拒绝额度申请'
})
const canSubmit = computed(() => {
  if(quotaConflict.value || dialogMode.value==='view')return false
  if (busy.value) return false
  if (command.value) return true
  if (dialogMode.value === 'cancel') return selectedApplication.value?.status === 'PENDING'
  if (!draft.reason.trim() || draft.reason.length > 500) return false
  return dialogMode.value === 'decision' ? supervisor.value && selectedApplication.value?.status === 'PENDING' : applyModels.value.some(row => row.modelId === draft.modelId) && Number.isSafeInteger(draft.requestedTokens) && draft.requestedTokens > 0 && draft.requestedTokens <= 1000000000000
})

async function loadModels() {
  const token = modelRead.begin(); modelsLoading.value = true; modelsError.value = ''
  try {
    const data = readQuotaModels(operationData(await request.get(base + '/mine', { signal: token.signal })))
    if (modelRead.current(token)) models.value = data
  } catch (error) { if (modelRead.current(token)) modelsError.value = operationError(error, true) }
  finally { if (modelRead.current(token)) modelsLoading.value = false }
}

async function loadApplications(which = 'mine', more = false) {
  if (which !== 'mine' && which !== 'team' || which === 'team' && !supervisor.value) return
  const list = lists[which]
  if (more && (list.loading || list.nextCursor === null)) return
  const token = listReads[which].begin(), before = more ? list.nextCursor : undefined
  const status = list.status === allApplicationStatuses ? undefined : list.status
  list.loading = true; list.error = ''
  try {
    const data = readQuotaApplications(operationData(await request.get(base + '/applications', { params: { scope: which, limit: 20, before, status }, signal: token.signal })))
    if (!listReads[which].current(token)) return
    if (more && data.nextCursor !== null && Number(data.nextCursor) >= Number(before)) throw new Error('申请分页游标未推进，请刷新后重新读取')
    list.items = more ? [...list.items, ...data.items.filter(row => !list.items.some(existing => existing.id === row.id))] : data.items
    list.nextCursor = data.nextCursor; list.loaded = true
  } catch (error) { if (listReads[which].current(token)) list.error = operationError(error, true) }
  finally { if (listReads[which].current(token)) list.loading = false }
}

async function refresh() { await Promise.allSettled([loadModels(), loadApplications(listScope.value), insights.value?.load()]) }
function showPending() {
  activeSection.value = 'applications'
  changeStatus('PENDING')
  applicationsTitle.value?.focus({ preventScroll: true })
  applicationsTitle.value?.scrollIntoView({ block: 'start' })
}
function changeStatus(status = allApplicationStatuses) {
  activeList.value.status = status
  activeList.value.items = []
  activeList.value.nextCursor = null
  return loadApplications(listScope.value)
}
function reopenPending() { if (!command.value) return false; dialogVisible.value = true; return true }
function openApply(model) {
  if (supervisor.value || busy.value || reopenPending()) return
  const selected = model || applyModels.value[0]
  if (!canApplyForQuota(selected)) return
  dialogMode.value = 'apply'; selectedApplication.value = null
  Object.assign(draft, { modelId: selected.modelId, requestedTokens: undefined, reason: '', decision: 'APPROVE' })
  quotaConflict.value=false;formError.value = ''; dialogVisible.value = true
}
function openDecision(application, decision) {
  if (busy.value || !supervisor.value || reopenPending()) return
  quotaConflict.value=false
  dialogMode.value = 'decision'; selectedApplication.value = { ...application }; draft.reason = ''; draft.decision = decision
  formError.value = ''; dialogVisible.value = true
}
function openCancel(application) {
  if (busy.value || reopenPending()) return
  quotaConflict.value=false
  dialogMode.value = 'cancel'; selectedApplication.value = { ...application }; formError.value = ''; dialogVisible.value = true
}
function closeDialog(done) { if (!busy.value) done() }

async function submitCommand() {
  if (!canSubmit.value) return
  const token = scope.stamp(); busy.value = true; formError.value = ''; notice.value = ''
  try {
    if (!command.value) {
      const requestId = createUiRequestId()
      if (dialogMode.value === 'apply') command.value = { path: '/applications', requestId, body: { modelId: draft.modelId, requestedTokens: draft.requestedTokens, reason: draft.reason.trim(), requestId } }
      else {
        const suffix = dialogMode.value === 'cancel' ? 'cancel' : 'decision'
        const body = { expectedVersion: selectedApplication.value.version, requestId }
        if (suffix === 'decision') Object.assign(body, { decision: draft.decision, reason: draft.reason.trim() })
        command.value = { path: '/applications/' + encodeURIComponent(selectedApplication.value.id) + '/' + suffix, requestId, body }
      }
    }
    const pending = command.value
    const data = operationData(await request.post(base + pending.path, pending.body, { headers }))
    if (!scope.current(token)) return
    // A successful HTTP response without the actual receipt remains unresolved and uses the same key on retry.
    readQuotaApplications({ items: [data], nextCursor: null })
    notice.value = '操作已确认：' + quotaApplicationLabels[data.status] + '。额度与申请状态以下方最新读取结果为准'
    command.value = null; dialogVisible.value = false
    await refresh()
  } catch (error) {
    if (!scope.current(token)) return
    const status = error.response?.status || error.httpStatus
    formError.value = operationError(error)
    if(status===409 && error.response?.data?.code!=='REQUEST_CONTENT_CONFLICT'){command.value=null;quotaConflict.value=true;return}
    if ([400, 403, 404, 409, 422].includes(status)) {
      command.value = null
      if (dialogMode.value !== 'apply' || status === 403) {
        dialogVisible.value = false
        lists[listScope.value].error = formError.value
        await refresh()
        if (scope.current(token)) lists[listScope.value].error = formError.value + '；请核对最新记录后重新操作'
      } else await loadModels()
    } else if (command.value) formError.value += '；结果尚未确认，请使用本次原请求重试'
  } finally { if (scope.current(token)) busy.value = false }
}

const {changed:quotaChanged}=useResourceChanges({domains:['LLM_QUOTA_APPLICATION','MODEL_BUDGET'],isEditing:()=>dialogVisible.value||busy.value||!!command.value,refresh})
async function refreshQuotaLatest(){if(dialogVisible.value||command.value){notice.value='未提交内容已保留 请在当前申请中明确核对新版本';return}await refresh();quotaChanged.value=false}
async function reloadQuotaApplication(){
 await refresh()
 const row=[...lists.mine.items,...lists.team.items].find(item=>item.id===selectedApplication.value?.id)
 if(!row){formError.value='当前列表已无此申请 请退出编辑并重新查询权限与状态';return}
 selectedApplication.value={...row};command.value=null;quotaConflict.value=false;quotaChanged.value=false
 if(row.status!=='PENDING'){quotaConflict.value=true;formError.value='申请已处理，不能再提交本次决定'}else formError.value='已读取新版本 请核对原说明后重新确认 将生成新的请求编号'
}
onMounted(async()=>{await refresh();if(route.query.applicationId){const row=lists[listScope.value].items.find(item=>item.id===route.query.applicationId);if(row){dialogMode.value='view';selectedApplication.value={...row};formError.value='';dialogVisible.value=true}}})
watch(() => JSON.stringify([user.username, user.role, user.identity?.userId, user.isAuthenticated]), () => { if (user.isAuthenticated) refresh() })
</script>

<style scoped>
.cc-usage-page { display:flex; flex-direction:column; gap:16px; }
.cc-usage-header { display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:12px 16px; padding:16px 20px; background:#ffffff; border:1px solid #e5e7eb; border-radius:12px; }
.cc-usage-title-wrap { display:flex; align-items:center; gap:12px; min-width:0; }
.cc-usage-icon { display:inline-grid; place-items:center; width:36px; height:36px; border-radius:10px; background:#fff7ed; border:1px solid #fed7aa; color:#ea580c; flex-shrink:0; }
.cc-usage-title-wrap h1 { margin:0; font-size:18px; font-weight:700; color:#18181b; letter-spacing:-0.015em; }
.cc-usage-title-wrap p { margin:2px 0 0; font-size:12.5px; color:#71717a; }
.cc-usage-actions { display:flex; align-items:center; flex-wrap:wrap; gap:8px; }
.cc-usage-filterbar { display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:10px 14px; }
.cc-tab-badge { display:inline-grid; place-items:center; min-width:18px; height:18px; padding:0 5px; border-radius:999px; background:#f97316; color:#fff; font-size:11px; font-weight:700; font-variant-numeric:tabular-nums; }
.cc-provider-pills { display:flex; align-items:center; flex-wrap:wrap; gap:4px; padding:3px; border:1px solid #e5e7eb; border-radius:10px; background:#ffffff; }
.cc-pill-btn { display:inline-flex; align-items:center; gap:5px; padding:4px 10px; border:0; border-radius:7px; background:transparent; color:#52525b; font:inherit; font-size:12.5px; font-weight:500; cursor:pointer; transition:background-color 140ms ease, color 140ms ease; }
.cc-pill-btn:hover { background:#f4f4f5; color:#18181b; }
.cc-pill-btn.active { background:#e8eaef; color:#18181b; font-weight:600; }
.cc-card-surface { background:#ffffff; border:1px solid #e5e7eb; border-radius:12px; box-shadow:none; }
.llm-shared { display:flex; flex-wrap:wrap; align-items:center; justify-content:space-between; gap:8px 20px; padding:15px 22px; }
#llm-applications-title { scroll-margin-top:90px; }
.llm-shared h2 { margin:0; font-size:1.13rem; }
.llm-shared p { margin:4px 0 0; font-size:13px; color:var(--el-text-color-secondary); }
.llm-shared ul { display:flex; flex-wrap:wrap; gap:8px; list-style:none; padding:0; margin:0; }
.llm-shared li { padding:6px 12px; border:1px solid var(--el-border-color-light); border-radius:6px; color:var(--el-text-color-primary); background:var(--el-fill-color-light); font-family:var(--el-font-family); }

.llm-section-heading { display:flex; justify-content:space-between; align-items:flex-start; flex-wrap:wrap; gap:14px; margin-bottom:18px; }
.llm-section-heading h2 { margin:0; font-size:17px; font-weight:600; color:var(--app-text); }
.llm-section-heading p { margin:7px 0 0; color:var(--app-text-muted); font-size:12px; line-height:1.8; }
.llm-admin { gap:16px 24px; }
.llm-admin > span,.llm-admin a { display:inline-flex; align-items:center; gap:7px; font-size:13px; }
.llm-admin a { color:var(--app-primary); text-decoration:none; }
.llm-admin a:hover { text-decoration:underline; }
.llm-quota-note { margin:0 0 18px; }
.llm-model-cards { position:relative; grid-template-columns:repeat(auto-fill,minmax(min(370px,100%),1fr)); }
.llm-model-heading { display:flex; gap:12px; align-items:flex-start; margin-bottom:16px; }
.llm-model-heading h3 { margin:0; }
.llm-model-heading p { margin:3px 0 0; }
.llm-model-icon { display:grid; place-items:center; flex:none; width:36px; height:36px; border:1px solid var(--app-border); border-radius:9px; color:var(--app-primary); background:var(--app-primary-soft); }
.llm-model-card .operation-metrics strong { font-size:clamp(18px,2.1vw,26px); }
.llm-model-card .operation-actions { margin-top:auto; }
.llm-model-card { display:flex; flex-direction:column; }
.llm-model-card > .el-tag { align-self:flex-start; }
.llm-enterprise-block { margin-top:8px; }
.llm-list-toolbar,.llm-application-heading { display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:12px; }
.llm-list-toolbar { margin:0 0 12px; }
.llm-list-toolbar p { margin:0; }
.llm-list-filters { display:flex; gap:10px; flex-wrap:wrap; }
.llm-list-filters .el-select { width:140px; }
.llm-application-list { position:relative; }
.llm-application-heading h3 { margin:0; overflow-wrap:anywhere; }
.llm-requested { margin:12px 0; font-size:12px; color:var(--app-text-muted); }
.llm-requested strong { font-size:21px; color:var(--app-text); font-variant-numeric:tabular-nums; }
.llm-reason { white-space:pre-wrap; overflow-wrap:anywhere; font-size:13px; line-height:1.85; color:var(--app-text-secondary); }
.llm-command-summary { margin:0; font-weight:600; overflow-wrap:anywhere; }
.llm-load-more { margin-top:20px; }
.quota-record-enter-active,.quota-record-leave-active,.quota-record-move { transition:opacity .18s ease,transform .18s ease; }
.quota-record-enter-from,.quota-record-leave-to { opacity:0; transform:translateY(5px); }
.quota-record-leave-active { position:absolute; }
@media(max-width:560px) { .llm-admin { align-items:flex-start; flex-direction:column; } .llm-model-card .operation-metrics strong { font-size:20px; } }
@media(prefers-reduced-motion:reduce) { .quota-record-enter-active,.quota-record-leave-active,.quota-record-move { transition:none; } .quota-record-enter-from,.quota-record-leave-to { transform:none; } }
</style>
