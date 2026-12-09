<template>
  <section v-if="historyEnabled" class="change-history app-panel" :aria-label="compact ? '当前资源修改记录' : '多人协同修改记录'">
    <header class="change-history-heading">
      <div>
        <h2><AppIcon name="DocumentChecked" :size="17" />{{ compact ? '修改记录' : '多人协同修改记录' }}</h2>
      </div>
      <el-button :loading="loading" @click="reload"><AppIcon name="Refresh" :size="14" />核对最新记录</el-button>
    </header>
    <form v-if="!compact" class="change-history-filters" @submit.prevent="search">
      <label><span class="sr-only">业务域</span><el-select v-model="filters.domain" clearable placeholder="业务域"><el-option v-for="item in auditDomainOptions" :key="item.value" :label="item.label" :value="item.value" /></el-select></label>
      <label><span class="sr-only">资源类型</span><el-input v-model="filters.resourceType" maxlength="64" placeholder="资源类型" clearable /></label>
      <label><span class="sr-only">资源编号</span><el-input v-model="filters.resourceId" maxlength="128" placeholder="资源编号" clearable /></label>
      <label v-if="supervisor"><span class="sr-only">操作人 / 账号</span><el-input v-model="filters.actor" maxlength="64" placeholder="操作人 / 账号" clearable /></label>
      <label v-if="supervisor"><span class="sr-only">操作时角色</span><el-select v-model="filters.actorRole" clearable placeholder="角色"><el-option label="主管" value="SUPERVISOR" /><el-option label="检测人员" value="INSPECTOR" /></el-select></label>
      <label><span class="sr-only">操作</span><el-input v-model="filters.action" maxlength="48" clearable placeholder="操作动作" /></label>
      <label><span class="sr-only">开始时间</span><el-date-picker v-model="filters.from" type="datetime" value-format="YYYY-MM-DDTHH:mm" placeholder="开始时间" clearable /></label>
      <label><span class="sr-only">结束时间</span><el-date-picker v-model="filters.to" type="datetime" value-format="YYYY-MM-DDTHH:mm" placeholder="结束时间" clearable /></label>
      <div class="change-filter-actions">
        <el-button type="primary" native-type="submit" :loading="loading">查询</el-button>
        <el-button @click="reset">重置</el-button>
      </div>
    </form>
    <el-alert v-if="error" :title="error" type="warning" :closable="false" show-icon />
    <div v-if="changed" class="change-new-records" role="status">
      <span>有新的修改记录 当前历史位置已保留</span>
      <el-button text type="primary" @click="reload">读取新记录</el-button>
    </div>
    <p v-if="loaded" class="change-history-note">已读取 {{ rows.length }} 条{{ compact ? '当前资源记录' : '授权记录' }}{{ nextCursor ? ' · 可继续加载更早历史' : '' }}</p>
    <ol v-if="pagedRows.length" class="change-timeline" aria-label="修改时间线">
      <li v-for="row in pagedRows" :key="row.id">
        <div class="change-timeline-heading">
          <strong>{{ historyActorName(row) }}</strong>
          <span>{{ historyActorRole(row) }}</span>
          <time>{{ auditTime(row.occurredAt) }}</time>
        </div>
        <p v-if="row.source?.type === 'SYSTEM'" class="change-history-note">原发起人 {{ historyInitiator(row) }} · 实际由系统执行</p>
        <div class="change-timeline-body">
          <span>{{ auditDomainLabel(row.domain) }} · {{ row.action || '动作未记录' }}</span>
          <strong v-if="row.resourceId">{{ row.resourceId }}</strong>
          <span>版本 {{ row.beforeVersion ?? '未知' }} → {{ row.afterVersion ?? '未知' }}</span>
          <el-button text type="primary" :disabled="row.diffAvailable !== true" @click="open(row)">{{ row.diffAvailable ? '查看字段对比' : '历史未记录或无权读取字段对比' }}</el-button>
        </div>
      </li>
    </ol>
    <CollectionEmptyState v-else :loading="loading" :error="error" empty-title="暂无可查看的修改记录" @retry="reload" />
    <AppPagination
      v-if="loaded && rows.length > 0"
      :current-page="historyPage"
      :page-size="historyPageSize"
      :total="historyTotal"
      :loading="loading"
      :compact="compact"
      :scroll-to-top="false"
      @current-change="setHistoryPage"
      @size-change="setHistoryPageSize"
    />
    <div v-if="nextCursor" class="change-history-more">
      <el-button size="small" :loading="loading" @click="load(true)">加载更早历史记录</el-button>
    </div>
    <el-dialog v-model="detailOpen" title="变更记录与字段对比" width="min(860px, 94vw)" append-to-body>
      <p v-if="detailLoading" role="status">正在核对当前资源与字段权限</p>
      <el-alert v-if="detailError" :title="detailError" type="warning" :closable="false" />
      <template v-if="detail">
        <p class="change-detail-actor"><strong>{{ historyActorName(detail) }}</strong> · {{ historyActorRole(detail) }} · {{ auditTime(detail.occurredAt) }}</p>
        <p v-if="detail.source?.type === 'SYSTEM'">原发起人 {{ historyInitiator(detail) }} · 系统执行来源与原发起人分别记录</p>
        <p>{{ detail.resourceType }} {{ detail.resourceId }} · {{ detail.action }} · 版本 {{ detail.beforeVersion ?? '未知' }} → {{ detail.afterVersion ?? '未知' }}</p>
        <div v-if="detail.diffAvailable && detail.changes?.length" class="change-diff-list">
          <section v-for="change in detail.changes" :key="change.field" class="change-diff">
            <h3>{{ change.label || change.field }}<small>{{ change.operation }}</small></h3>
            <div>
              <section><h4>修改前</h4><pre tabindex="0">{{ changeValue(change, 'before') }}</pre></section>
              <section><h4>修改后</h4><pre tabindex="0">{{ changeValue(change, 'after') }}</pre></section>
            </div>
          </section>
        </div>
        <p v-else>历史未记录字段对比 或本次没有可展示的字段变化</p>
        <details><summary>核对事件与请求编号</summary><p>事件 {{ detail.eventId }}<br>请求 {{ detail.requestId || '未记录' }}</p></details>
      </template>
      <template #footer><el-button @click="detailOpen = false">关闭详情</el-button></template>
    </el-dialog>
  </section>
</template>
<script setup>
import { ref, reactive, computed, watch, onBeforeUnmount } from 'vue'
import { useRoute } from 'vue-router'
import { captureAccountRequest } from '../api/request'
const request = captureAccountRequest()
import { useUserStore } from '../stores/user'
import { useResourceChanges } from '../composables/useResourceChanges'
import { useAccountOperationScope } from '../composables/useAccountOperationScope'
import { useClientPagination } from '../composables/useClientPagination'
import { auditDomainOptions, auditDomainLabel, auditTime } from '../utils/auditPresentation'
import { historyActorName, historyActorRole, historyInitiator, changeValue, readChangePage } from '../utils/changeHistory'
import AppPagination from './AppPagination.vue'
import CollectionEmptyState from './CollectionEmptyState.vue'

const props = defineProps({ resourceType: String, resourceId: [String, Number], domain: String, compact: Boolean })
const route = useRoute(), user = useUserStore(), supervisor = computed(() => user.role === 'SUPERVISOR')
const historyEnabled = computed(() => user.isAuthenticated && user.capabilities?.changeHistory === true)
const empty = () => ({ domain: props.domain || '', resourceType: props.resourceType || '', resourceId: String(props.resourceId || ''), actor: '', actorRole: '', action: '', from: '', to: '' })
const filters = reactive(empty()), applied = ref({}), rows = ref([]), nextCursor = ref(null), loaded = ref(false), loading = ref(false), error = ref('')
const detail = ref(null), detailOpen = ref(false), detailLoading = ref(false), detailError = ref('')

const {
  page: historyPage,
  pageSize: historyPageSize,
  total: historyTotal,
  items: pagedRows,
  setPage: setHistoryPage,
  setPageSize: setHistoryPageSize,
  resetPage: resetHistoryPage
} = useClientPagination(rows)

function clearHistory() {
  rows.value = []; nextCursor.value = null; loaded.value = false; loading.value = false; error.value = ''
  detail.value = null; detailOpen.value = false; detailLoading.value = false; detailError.value = ''
  resetHistoryPage()
}
const scope = useAccountOperationScope(clearHistory)
const listRead = scope.channel(), detailRead = scope.channel()
const { changed } = useResourceChanges({ resourceType: computed(() => props.resourceType), resourceId: computed(() => props.resourceId), isEditing: () => rows.value.length > 0, refresh: () => load(false), revalidate: validateDetailAccess })

function query() {
  const values = { ...filters, actor: typeof filters.actor === 'string' ? filters.actor.trim() : '' }
  if (!!values.resourceType !== !!values.resourceId) throw new Error('资源类型和编号需要同时填写')
  if (values.actor.length > 64) throw new Error('操作人关键词不超过 64 个字符')
  if (values.from && values.to && values.from > values.to) throw new Error('开始时间不能晚于结束时间')
  return Object.fromEntries(Object.entries({
    ...values, from: undefined, to: undefined,
    occurredFrom: values.from ? new Date(values.from + ':00+08:00').toISOString() : undefined,
    occurredTo: values.to ? new Date(values.to + ':00+08:00').toISOString() : undefined
  }).filter(([, v]) => v !== '' && v !== undefined))
}
async function load(append = false) {
  if (!historyEnabled.value) return
  const token = listRead.begin(); loading.value = true; error.value = ''
  try {
    const result = readChangePage(await request.get('/api/operations/audit/changes', { params: { ...applied.value, size: 50, ...(append && nextCursor.value ? { before: nextCursor.value } : {}) }, signal: token.signal }))
    if (!historyEnabled.value || !listRead.current(token)) return
    const existing = append ? rows.value : [], seen = new Set(existing.map(row => row.id))
    rows.value = [...existing, ...result.items.filter(row => !seen.has(row.id))]
    nextCursor.value = result.nextCursor
    loaded.value = true
    changed.value = false
    if (!append) resetHistoryPage()
  } catch (failure) {
    if (!historyEnabled.value || !listRead.current(token)) return
    if ([401, 403, 404].includes(failure.response?.status)) { rows.value = []; detail.value = null; detailOpen.value = false }
    error.value = failure.response?.data?.message || failure.message || '修改记录暂不可读取'
  } finally {
    if (listRead.current(token)) loading.value = false
  }
}
function search() { try { applied.value = query(); rows.value = []; nextCursor.value = null; resetHistoryPage(); return load(false) } catch (failure) { error.value = failure.message } }
function reset() { Object.assign(filters, empty()); return search() }
const reload = () => load(false)
async function open(row) {
  if (!historyEnabled.value) return
  const token = detailRead.begin(); detailOpen.value = true; detail.value = null; detailError.value = ''; detailLoading.value = true
  try {
    const response = await request.get('/api/operations/audit/changes/' + encodeURIComponent(row.id), { signal: token.signal })
    if (detailRead.current(token)) {
      const value = response.data?.code === 200 ? response.data.data : response.data
      if (value?.id !== row.id) throw new Error('返回的修改记录不匹配')
      detail.value = value
    }
  } catch (failure) {
    if (detailRead.current(token)) { detail.value = null; detailError.value = failure.response?.data?.message || failure.message || '当前无权读取字段详情' }
  } finally {
    if (detailRead.current(token)) detailLoading.value = false
  }
}
watch(() => [historyEnabled.value, user.accountEpoch, props.resourceType, props.resourceId, props.domain, route.query.resourceType, route.query.resourceId, route.query.domain], () => {
  if (!historyEnabled.value) { clearHistory(); return }
  Object.assign(filters, empty(), props.compact ? {} : { resourceType: String(route.query.resourceType || ''), resourceId: String(route.query.resourceId || ''), domain: String(route.query.domain || '') })
  search()
}, { immediate: true })
onBeforeUnmount(() => { detail.value = null })
async function validateDetailAccess() {
  if (!historyEnabled.value || !detailOpen.value || !detail.value?.id) return
  const id = detail.value.id, token = scope.stamp()
  try {
    const response = await request.get('/api/operations/audit/changes/' + encodeURIComponent(id))
    if (!scope.current(token) || detail.value?.id !== id) return
    const value = response.data?.code === 200 ? response.data.data : response.data
    detail.value = value
  } catch (failure) {
    if (scope.current(token) && [401, 403, 404].includes(failure.response?.status)) {
      detail.value = null; detailOpen.value = false; rows.value = []; nextCursor.value = null
      error.value = '当前资源权限已变化 已清除旧详情 请重新查询'
    }
  }
}
</script>
<style scoped>
.change-history { padding: 18px 20px; margin: 14px 0; }
.change-history-heading { display: flex; justify-content: space-between; align-items: flex-start; gap: 14px; }
.change-history h2 { display: flex; align-items: center; gap: 7px; font-size: 16px; margin: 0; }
.change-history-heading p, .change-history-note { color: var(--app-text-secondary); font-size: 12.5px; line-height: 1.6; }
.change-history-filters { display: flex; align-items: center; flex-wrap: nowrap; gap: 8px; margin: 12px 0; }
.change-history-filters label { flex: 1 1 0; min-width: 0; display: block; }
.change-history-filters :deep(.el-select),
.change-history-filters :deep(.el-input),
.change-history-filters :deep(.el-date-editor) { width: 100%; }
.change-filter-actions { flex: 0 0 auto; display: flex; align-items: center; flex-wrap: nowrap; gap: 6px; }
.change-filter-actions .el-button + .el-button { margin-left: 0; }
@media (max-width: 960px) { .change-history-filters { flex-wrap: wrap; } .change-history-filters label { flex: 1 1 calc(50% - 8px); } }
.change-new-records { display: flex; justify-content: space-between; align-items: center; background: var(--app-primary-light); padding: 8px 14px; border: 1px solid #d4e3fc; border-radius: 8px; font-size: 13px; }
.change-timeline { list-style: none; margin: 12px 0 0; padding: 0; }
.change-timeline > li { padding: 14px 0; border-top: 1px solid var(--app-border); }
.change-timeline-heading { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; font-size: 13.5px; }
.change-timeline-heading span, .change-timeline-heading time { color: var(--app-text-secondary); font-size: 12.5px; }
.change-timeline-heading time { margin-left: auto; }
.change-timeline-body { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-top: 6px; font-size: 13px; color: var(--app-text-secondary); }
.change-timeline-body strong { font-weight: 550; color: var(--app-text); overflow-wrap: anywhere; }
.change-history-more { display: flex; justify-content: flex-end; margin-top: 10px; }
.change-diff { margin: 16px 0; border-top: 1px solid var(--app-border); padding-top: 12px; }
.change-diff h3 { font-size: 14px; margin: 0 0 10px; }
.change-diff h3 small { font-size: 12px; font-weight: 400; color: var(--app-text-secondary); margin-left: 8px; }
.change-diff > div { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.change-diff h4 { font-size: 12.5px; margin: 0 0 5px; color: var(--app-text-secondary); }
.change-diff pre { margin: 0; padding: 10px 12px; background: var(--app-surface-muted); border: 1px solid var(--app-border); border-radius: 6px; max-height: 240px; overflow: auto; white-space: pre-wrap; overflow-wrap: anywhere; font: 13px/1.65 inherit; }
.change-diff pre:focus-visible { outline: 2px solid var(--app-primary); }
@media (max-width: 640px) {
  .change-history { padding: 14px; }
  .change-history-heading { flex-direction: column; }
  .change-diff > div { grid-template-columns: 1fr; }
  .change-timeline-heading time { margin-left: 0; width: 100%; }
}
</style>
