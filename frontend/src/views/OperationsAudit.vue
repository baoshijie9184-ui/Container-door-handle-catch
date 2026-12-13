<template>
  <section class="page-shell operations-page">
    <PageHero icon="DocumentChecked" title="系统审计日志">
      <template #actions>
        <el-button :loading="loading" @click="refresh"><AppIcon name="Refresh" :size="14" />刷新记录</el-button>
      </template>
    </PageHero>
    <ResourceChangeHistory v-if="userStore.capabilities?.changeHistory === true" />
    <section class="toolbar-panel app-panel audit-filters" aria-label="筛选业务操作">
      <form class="audit-filter-form" @submit.prevent="search">
        <label for="audit-domain"><span class="sr-only">业务域</span>
          <el-select id="audit-domain" v-model="domain" filterable allow-create default-first-option clearable placeholder="按业务域筛选（留空查询全部）">
            <el-option v-for="item in auditDomainOptions" :key="item.value" :label="item.label" :value="item.value" />
          </el-select>
        </label>
        <div class="management-filter-actions">
          <el-button type="primary" native-type="submit" :loading="loading"><AppIcon name="Search" :size="14" />查询</el-button>
          <el-button @click="resetDomain"><AppIcon name="Refresh" :size="14" />重置</el-button>
        </div>
      </form>
      <el-alert v-if="filterError" :title="filterError" type="warning" show-icon :closable="false" />
    </section>
    <p v-if="filtersDirty" class="audit-query-note" role="status">筛选待应用 · 当前显示{{ appliedDomain ? auditDomainLabel(appliedDomain) : '全部业务域' }}</p>
    <el-alert v-if="error && rows.length" :title="error" type="error" :closable="false" role="alert" />
    <el-button v-if="error && rows.length" class="audit-retry" :loading="loading" @click="retryBusiness"><AppIcon name="Refresh" :size="14" />重读上次业务请求</el-button>
    <div class="audit-table table-panel">
      <div class="collection-heading">
        <h2><AppIcon name="Document" :size="17" />业务操作记录</h2>
        <span>{{ total !== null ? `共 ${total.toLocaleString('zh-CN')} 条` : '数量尚未核对' }} · {{ loaded ? (appliedDomain ? auditDomainLabel(appliedDomain) : '全部业务域') : '范围尚未读取' }}</span>
      </div>
      <el-table :scrollbar-tabindex="0" role="region" aria-label="业务操作审计" :data="rows" v-loading="loading" row-key="id" border>
        <template #empty>
          <CollectionEmptyState :loading="loading" :error="error" :filtered="!!appliedDomain" empty-title="暂无可查看的业务操作" @retry="retryBusiness" @reset="resetDomain" />
        </template>
        <el-table-column label="业务与动作" min-width="200">
          <template #default="{ row }"><div class="audit-cell"><strong>{{ auditDomainLabel(row.domain) }}</strong><small>{{ auditActionLabel(row.action) }}</small></div></template>
        </el-table-column>
        <el-table-column label="资源" min-width="195">
          <template #default="{ row }"><div class="audit-cell"><strong>{{ row.resource_id || '资源未记录' }}</strong><small><template v-if="row.resource_version != null">版本 {{ row.resource_version }} · </template>{{ auditScopeLabel(row.scope) }}</small></div></template>
        </el-table-column>
        <el-table-column label="操作人" min-width="155">
          <template #default="{ row }">
            <div class="audit-cell">
              <strong>{{ auditActorLabel(row) }}</strong>
              <small v-if="auditActorSublabel(row)">{{ auditActorSublabel(row) }}</small>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="记录结果" min-width="140">
          <template #default="{ row }"><StatusBadge domain="audit" :code="row.result" /></template>
        </el-table-column>
        <el-table-column label="时间" min-width="180">
          <template #default="{ row }">{{ formatTime(row.created_at) }}</template>
        </el-table-column>
        <el-table-column label="详情" width="88" fixed="right">
          <template #default="{ row }"><el-button text type="primary" :aria-label="'查看审计 ' + row.id" @click="openRecord(row)"><AppIcon name="Search" :size="14" />查看</el-button></template>
        </el-table-column>
      </el-table>
      <AppPagination
        v-if="total !== null"
        :current-page="page"
        :page-size="pageSize"
        :total="total"
        :loading="loading"
        :error="error"
        @current-change="changeBusinessPage"
        @size-change="changeBusinessSize"
      />
    </div>
    <el-dialog class="operations-audit-dialog" append-to-body v-model="detailOpen" title="业务操作详情" width="min(720px, 94vw)">
      <AuditRecordDetails :key="'audit:' + (selectedRecord?.id ?? '')" :record="selectedRecord" />
      <template #footer><el-button @click="detailOpen = false">关闭详情</el-button></template>
    </el-dialog>
  </section>
</template>
<script setup>
import ResourceChangeHistory from '../components/ResourceChangeHistory.vue'
import { ref, computed, watch, onBeforeUnmount } from 'vue'
import { captureAccountRequest } from '@/api/request'
const request = captureAccountRequest()
import { useUserStore } from '@/stores/user'
import { useDefaultPageSize } from '@/composables/useDefaultPageSize'
import { clampPage, normalizePage } from '@/utils/pagination'
import { knownCount } from '@/utils/countPresentation'
import AppPagination from '@/components/AppPagination.vue'
import CollectionEmptyState from '@/components/CollectionEmptyState.vue'
import { auditDomainOptions, auditDomainLabel, auditScopeLabel, auditActionLabel, auditTime, auditActorLabel, auditActorSublabel } from '@/utils/auditPresentation'
import AuditRecordDetails from '@/components/AuditRecordDetails.vue'

const userStore = useUserStore()
const { defaultPageSize } = useDefaultPageSize()
const actor = computed(() => JSON.stringify([userStore.accountContext || userStore.identity?.userId || userStore.username || '', userStore.role, userStore.isAuthenticated]))

const rows = ref([]), domain = ref(''), error = ref(''), loading = ref(false), filterError = ref(''), appliedDomain = ref(''), loaded = ref(false)
const page = ref(1), pageSize = ref(defaultPageSize.value), total = ref(null)

const detailOpen = ref(false), selectedRecord = ref(null)
const formatTime = auditTime, maximum = '9223372036854775807'
const draftDomain = () => typeof domain.value === 'string' ? domain.value.trim() : ''
const filtersDirty = computed(() => loaded.value && draftDomain() !== appliedDomain.value)

const channel = { rows, loading, error, loaded, page, pageSize, total, version: 0, pending: '', last: null }
let disposed = false

function recordId(value) {
  const text = typeof value === 'number' && Number.isSafeInteger(value) && value > 0
    ? String(value)
    : typeof value === 'string' && /^[1-9]\d*$/.test(value) ? value : ''
  return text && (text.length < maximum.length || (text.length === maximum.length && text <= maximum)) ? text : ''
}
const older = (a, b) => a.length < b.length || (a.length === b.length && a < b)

function validatePagePayload(payload) {
  let list, totalCount
  if (Array.isArray(payload)) {
    list = payload
    totalCount = payload.length
  } else if (payload && Array.isArray(payload.records)) {
    list = payload.records
    totalCount = knownCount(payload.total)
    if (totalCount === null) throw new Error('审计记录总数未完整读取')
  } else {
    throw new Error('审计记录未完整读取')
  }
  const ids = new Set()
  let previous = maximum
  for (const row of list) {
    const id = recordId(row?.id)
    if (!id || ids.has(id) || !older(id, previous)) throw new Error('审计编号或记录顺序未完整读取，请重新核对')
    ids.add(id)
    previous = id
  }
  return { records: list, total: totalCount }
}

function closeDetails() { detailOpen.value = false; selectedRecord.value = null }
function clearChannel() {
  channel.rows.value = []
  channel.total.value = null
  channel.loaded.value = false
  if (detailOpen.value) closeDetails()
}
function openRecord(row) {
  if (!rows.value.some(item => recordId(item.id) === recordId(row?.id))) return
  selectedRecord.value = Object.freeze({ ...row })
  detailOpen.value = true
}

async function readBusiness(spec) {
  if (disposed || !userStore.isAuthenticated) return false
  const safePage = normalizePage(spec.page, 1)
  const safeSize = normalizePage(spec.size, channel.pageSize.value)
  const normalizedSpec = { page: safePage, size: safeSize, query: spec.query || '' }
  const key = JSON.stringify(normalizedSpec), stamp = actor.value
  if (channel.loading.value && channel.pending === key) return false
  if (normalizedSpec.query && (normalizedSpec.query.length > 48 || !/^[A-Za-z0-9_:./-]+$/.test(normalizedSpec.query))) {
    filterError.value = '请选择已有业务域，或填写不超过 48 字符的登记代码（字母、数字、_ : . / -）'
    return false
  }
  filterError.value = ''
  const version = ++channel.version
  const current = () => !disposed && actor.value === stamp && version === channel.version
  channel.pending = key
  channel.last = normalizedSpec
  channel.error.value = ''
  channel.loading.value = true
  if (normalizedSpec.query !== appliedDomain.value) clearChannel()
  try {
    const response = await request.get('/api/operations/audit', {
      params: {
        page: normalizedSpec.page,
        size: normalizedSpec.size,
        ...(normalizedSpec.query ? { domain: normalizedSpec.query } : {})
      }
    })
    if (!current()) return false
    const parsed = validatePagePayload(response.data)
    const clamped = clampPage(normalizedSpec.page, parsed.total, normalizedSpec.size)
    if (clamped !== normalizedSpec.page && parsed.total > 0) {
      channel.loading.value = false
      return readBusiness({ ...normalizedSpec, page: clamped })
    }
    channel.rows.value = parsed.records
    channel.total.value = parsed.total
    channel.page.value = normalizedSpec.page
    channel.pageSize.value = normalizedSpec.size
    channel.loaded.value = true
    appliedDomain.value = normalizedSpec.query
    return true
  } catch (failure) {
    if (!current()) return false
    if ([401, 403].includes(failure.response?.status)) {
      clearChannel()
      appliedDomain.value = ''
    }
    channel.error.value = failure.response?.data?.message || failure.message || '业务审计暂不可读取，请重新核对'
    return false
  } finally {
    if (current()) channel.loading.value = false
  }
}

const search = () => readBusiness({ page: 1, size: pageSize.value, query: draftDomain() })
const refresh = () => readBusiness({ page: page.value, size: pageSize.value, query: loaded.value ? appliedDomain.value : channel.last?.query ?? draftDomain() })
const resetDomain = () => { domain.value = ''; return search() }
const retryBusiness = () => readBusiness(channel.last || { page: page.value, size: pageSize.value, query: draftDomain() })

function changeBusinessPage(nextPage) {
  return readBusiness({ page: nextPage, size: pageSize.value, query: loaded.value ? appliedDomain.value : draftDomain() })
}
function changeBusinessSize(nextSize) {
  pageSize.value = nextSize
  return readBusiness({ page: 1, size: nextSize, query: loaded.value ? appliedDomain.value : draftDomain() })
}

watch(defaultPageSize, nextSize => {
  if (pageSize.value !== nextSize) {
    pageSize.value = nextSize
    if (userStore.isAuthenticated) readBusiness({ page: 1, size: nextSize, query: appliedDomain.value })
  }
})

watch(actor, () => {
  channel.version++
  channel.pending = ''
  channel.last = null
  channel.loading.value = false
  channel.error.value = ''
  channel.page.value = 1
  clearChannel()
  domain.value = ''
  appliedDomain.value = ''
  filterError.value = ''
  closeDetails()
  if (userStore.isAuthenticated) search()
}, { immediate: true, flush: 'sync' })

onBeforeUnmount(() => { disposed = true; channel.version++ })
</script>
<style scoped>
.operations-page { gap: 14px; min-width: 0; }
.audit-filter-form { display: flex; align-items: center; flex-wrap: nowrap; gap: 10px; width: 100%; }
.audit-filter-form > label { flex: 0 1 360px; min-width: 0; display: block; }
.audit-filter-form .el-select { width: 100%; }
.audit-table { min-width: 0; overflow-x: auto; }
.audit-cell { display: grid; gap: 3px; min-width: 0; line-height: 1.5; padding: 3px 0; }
.audit-cell strong { font-size: 13.5px; font-weight: 600; color: var(--app-text); overflow-wrap: anywhere; }
.audit-cell small { font-size: 12px; color: var(--app-text-secondary); overflow-wrap: anywhere; }
.audit-query-note { padding: 9px 14px; border: 1px solid #d4e3fc; background: var(--app-primary-soft); border-radius: 8px; color: var(--app-text-secondary); font-size: 13px; line-height: 1.55; margin: 0; }
.audit-retry { align-self: flex-start; }
@media (max-width: 600px) { .audit-filter-form { grid-template-columns: minmax(0, 1fr); } }
</style>
<style>
.operations-audit-dialog .el-dialog__body { max-height: 70dvh; overflow-y: auto; overscroll-behavior: contain; }
@media (prefers-reduced-motion: reduce) { .operations-audit-dialog, .el-overlay:has(.operations-audit-dialog) { animation: none !important; transition: none !important; } }
</style>
