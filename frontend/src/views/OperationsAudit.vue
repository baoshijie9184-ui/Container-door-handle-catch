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
        <label for="audit-domain">业务域
          <el-select id="audit-domain" v-model="domain" filterable allow-create default-first-option clearable placeholder="选择业务域，留空查询全部">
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
    <el-alert v-if="error && rows.length" :title="error + '；下方保留先前读取的记录，请重新查询核对。'" type="error" :closable="false" role="alert" />
    <el-button v-if="error && rows.length" class="audit-retry" :loading="loading" @click="retryBusiness"><AppIcon name="Refresh" :size="14" />重读上次业务请求</el-button>
    <div class="audit-table table-panel">
      <div class="collection-heading">
        <h2><AppIcon name="Document" :size="17" />业务操作记录</h2>
        <span>{{ total !== null ? `共 ${total.toLocaleString('zh-CN')} 条` : '数量尚未核对' }} · {{ loaded ? (appliedDomain ? auditDomainLabel(appliedDomain) : '全部业务域') : '范围尚未读取' }}</span>
      </div>
      <TableReadHint v-if="rows.length" />
      <el-table :scrollbar-tabindex="0" role="region" aria-label="业务操作审计" :data="rows" v-loading="loading" row-key="id">
        <template #empty>
          <CollectionEmptyState :loading="loading" :error="error" :filtered="!!appliedDomain" empty-title="暂无可查看的业务操作" empty-description="这里只展示当前账号有权限读取的已登记审计记录。" @retry="retryBusiness" @reset="resetDomain" />
        </template>
        <el-table-column label="业务与动作" min-width="200">
          <template #default="{ row }"><div class="audit-cell"><strong>{{ auditDomainLabel(row.domain) }}</strong><small>{{ auditActionLabel(row.action) }}</small></div></template>
        </el-table-column>
        <el-table-column label="资源" min-width="195">
          <template #default="{ row }"><div class="audit-cell"><strong>{{ row.resource_id || '资源未记录' }}</strong><small>版本 {{ row.resource_version ?? '未知' }} · {{ auditScopeLabel(row.scope) }}</small></div></template>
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
        <el-table-column label="详情" width="88">
          <template #default="{ row }"><el-button text type="primary" :aria-label="'查看审计 ' + row.id" @click="openRecord(row, false)"><AppIcon name="Search" :size="14" />查看</el-button></template>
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
    <details ref="deliveryHistory" class="audit-explanation" @toggle="readDeliveryHistory">
      <summary><AppIcon name="DocumentChecked" :size="15" />文件交付记录</summary>
      <section class="delivery-section" aria-label="文件交付记录">
        <header>
          <p>{{ deliveryTotal !== null ? `共 ${deliveryTotal.toLocaleString('zh-CN')} 条交付记录` : '按当前账号范围查询' }}</p>
          <el-button :loading="deliveryLoading" @click="loadDeliveries(1)"><AppIcon name="Refresh" :size="14" />刷新交付状态</el-button>
        </header>
        <el-alert v-if="deliveryError && deliveries.length" :title="deliveryError + '；以下保留先前读取的交付记录。'" type="error" :closable="false" role="alert" />
        <el-button v-if="deliveryError && deliveries.length" class="audit-retry" :loading="deliveryLoading" @click="retryDelivery"><AppIcon name="Refresh" :size="14" />重读上次交付请求</el-button>
        <div class="audit-table">
          <el-table :scrollbar-tabindex="0" role="region" aria-label="文件交付记录" :data="deliveries" v-loading="deliveryLoading" row-key="delivery_id">
            <template #empty>
              <CollectionEmptyState :loading="deliveryLoading || (!deliveryLoaded && !deliveryError)" :error="deliveryError" empty-title="当前范围暂无文件交付记录" empty-description="" @retry="retryDelivery" />
            </template>
            <el-table-column label="业务资源" min-width="210">
              <template #default="{ row }"><div class="audit-cell"><strong>{{ auditDomainLabel(row.domain) }}</strong><small>{{ row.resource_id || '资源未记录' }}</small></div></template>
            </el-table-column>
            <el-table-column label="操作人" min-width="150">
              <template #default="{ row }"><div class="audit-cell"><strong>{{ auditActorLabel(row) }}</strong><small v-if="auditActorSublabel(row)">{{ auditActorSublabel(row) }}</small></div></template>
            </el-table-column>
            <el-table-column label="交付状态" min-width="180">
              <template #default="{ row }"><StatusBadge domain="delivery" :code="row.state" /></template>
            </el-table-column>
            <el-table-column label="服务端写出下界" min-width="145">
              <template #default="{ row }">{{ deliveryBytes(row) }}</template>
            </el-table-column>
            <el-table-column label="HTTP 状态" width="105">
              <template #default="{ row }">{{ row.http_status ?? '未知' }}</template>
            </el-table-column>
            <el-table-column label="更新时间" min-width="185">
              <template #default="{ row }">{{ formatTime(row.updated_at) }}</template>
            </el-table-column>
            <el-table-column label="详情" width="88">
              <template #default="{ row }"><el-button text type="primary" :aria-label="'查看文件响应 ' + row.delivery_id" @click="openRecord(row, true)"><AppIcon name="Search" :size="14" />查看</el-button></template>
            </el-table-column>
          </el-table>
          <AppPagination
            v-if="deliveryTotal !== null"
            :current-page="deliveryPage"
            :page-size="deliveryPageSize"
            :total="deliveryTotal"
            :loading="deliveryLoading"
            :error="deliveryError"
            :scroll-to-top="false"
            @current-change="changeDeliveryPage"
            @size-change="changeDeliverySize"
          />
        </div>
        <p class="audit-page-note">响应编号、文件编号、请求编号和预计内容大小可在详情核对。此处不会重新发起文件下载。</p>
      </section>
    </details>
    <details class="audit-explanation">
      <summary><AppIcon name="Document" :size="15" />审计范围与文件响应说明</summary>
      <p class="note">主管查看企业业务和本人私有审计，员工查看本人记录。服务端响应完成不代表浏览器收到文件；写出字节是服务端已返回的写调用计数，不用于流量计费。OSS 重定向仅表示授权签发，HEAD 无文件正文，206 为部分或多段响应；计数可能包含多段边界或错误响应内容，不等于文件净字节。</p>
    </details>
    <el-dialog class="operations-audit-dialog" append-to-body v-model="detailOpen" :title="detailDelivery ? '文件交付详情' : '业务操作详情'" width="min(720px, 94vw)">
      <AuditRecordDetails :key="(detailDelivery ? 'delivery:' : 'audit:') + (selectedRecord?.id ?? '')" :record="selectedRecord" :delivery="detailDelivery" />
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
import { auditDomainOptions, auditDomainLabel, auditScopeLabel, auditActionLabel, auditTime, deliveryBytes, auditActorLabel, auditActorSublabel } from '@/utils/auditPresentation'
import AuditRecordDetails from '@/components/AuditRecordDetails.vue'

const userStore = useUserStore()
const { defaultPageSize } = useDefaultPageSize()
const actor = computed(() => JSON.stringify([userStore.accountContext || userStore.identity?.userId || userStore.username || '', userStore.role, userStore.isAuthenticated]))

const rows = ref([]), domain = ref(''), error = ref(''), loading = ref(false), filterError = ref(''), appliedDomain = ref(''), loaded = ref(false)
const page = ref(1), pageSize = ref(defaultPageSize.value), total = ref(null)

const deliveryHistory = ref(null)
const deliveries = ref([]), deliveryLoading = ref(false), deliveryError = ref(''), deliveryLoaded = ref(false)
const deliveryPage = ref(1), deliveryPageSize = ref(defaultPageSize.value), deliveryTotal = ref(null)

const detailOpen = ref(false), selectedRecord = ref(null), detailDelivery = ref(false)
const formatTime = auditTime, maximum = '9223372036854775807'
const draftDomain = () => typeof domain.value === 'string' ? domain.value.trim() : ''
const filtersDirty = computed(() => loaded.value && draftDomain() !== appliedDomain.value)

const channels = {
  business: { rows, loading, error, loaded, page, pageSize, total, version: 0, pending: '', last: null },
  delivery: { rows: deliveries, loading: deliveryLoading, error: deliveryError, loaded: deliveryLoaded, page: deliveryPage, pageSize: deliveryPageSize, total: deliveryTotal, version: 0, pending: '', last: null }
}
let disposed = false

function recordId(value) {
  const text = typeof value === 'number' && Number.isSafeInteger(value) && value > 0
    ? String(value)
    : typeof value === 'string' && /^[1-9]\d*$/.test(value) ? value : ''
  return text && (text.length < maximum.length || (text.length === maximum.length && text <= maximum)) ? text : ''
}
const older = (a, b) => a.length < b.length || (a.length === b.length && a < b)

function validatePagePayload(payload, delivery) {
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
  const ids = new Set(), deliveryIds = new Set()
  let previous = maximum
  for (const row of list) {
    const id = recordId(row?.id)
    if (!id || ids.has(id) || !older(id, previous)) throw new Error('审计编号或记录顺序未完整读取，请重新核对')
    ids.add(id)
    previous = id
    if (delivery) {
      const key = row.delivery_id
      if (typeof key !== 'string' || !key.trim() || deliveryIds.has(key)) throw new Error('文件响应编号未完整读取')
      deliveryIds.add(key)
    }
  }
  return { records: list, total: totalCount }
}

function closeDetails() { detailOpen.value = false; selectedRecord.value = null }
function clearChannel(kind) {
  const channel = channels[kind]
  channel.rows.value = []
  channel.total.value = null
  channel.loaded.value = false
  if (detailOpen.value && detailDelivery.value === (kind === 'delivery')) closeDetails()
}
function openRecord(row, delivery) {
  const list = delivery ? deliveries.value : rows.value
  if (!list.some(item => recordId(item.id) === recordId(row?.id))) return
  selectedRecord.value = Object.freeze({ ...row })
  detailDelivery.value = delivery
  detailOpen.value = true
}

async function readChannel(kind, spec) {
  if (disposed || !userStore.isAuthenticated) return false
  const channel = channels[kind]
  const safePage = normalizePage(spec.page, 1)
  const safeSize = normalizePage(spec.size, channel.pageSize.value)
  const normalizedSpec = { page: safePage, size: safeSize, query: spec.query || '' }
  const key = JSON.stringify(normalizedSpec), stamp = actor.value
  if (channel.loading.value && channel.pending === key) return false
  if (kind === 'business') {
    if (normalizedSpec.query && (normalizedSpec.query.length > 48 || !/^[A-Za-z0-9_:./-]+$/.test(normalizedSpec.query))) {
      filterError.value = '请选择已有业务域，或填写不超过 48 字符的登记代码（字母、数字、_ : . / -）；尚未执行新查询。'
      return false
    }
    filterError.value = ''
  }
  const version = ++channel.version
  const current = () => !disposed && actor.value === stamp && version === channel.version
  channel.pending = key
  channel.last = normalizedSpec
  channel.error.value = ''
  channel.loading.value = true
  if (kind === 'business' && normalizedSpec.query !== appliedDomain.value) clearChannel(kind)
  try {
    const response = await request.get(kind === 'delivery' ? '/api/operations/audit/deliveries' : '/api/operations/audit', {
      params: {
        page: normalizedSpec.page,
        size: normalizedSpec.size,
        ...(kind === 'business' && normalizedSpec.query ? { domain: normalizedSpec.query } : {})
      }
    })
    if (!current()) return false
    const parsed = validatePagePayload(response.data, kind === 'delivery')
    const clamped = clampPage(normalizedSpec.page, parsed.total, normalizedSpec.size)
    if (clamped !== normalizedSpec.page && parsed.total > 0) {
      channel.loading.value = false
      return readChannel(kind, { ...normalizedSpec, page: clamped })
    }
    channel.rows.value = parsed.records
    channel.total.value = parsed.total
    channel.page.value = normalizedSpec.page
    channel.pageSize.value = normalizedSpec.size
    channel.loaded.value = true
    if (kind === 'business') appliedDomain.value = normalizedSpec.query
    return true
  } catch (failure) {
    if (!current()) return false
    if ([401, 403].includes(failure.response?.status)) {
      clearChannel(kind)
      if (kind === 'business') appliedDomain.value = ''
    }
    channel.error.value = failure.response?.data?.message || failure.message || (kind === 'delivery' ? '交付审计暂不可读取，未重新下载文件' : '业务审计暂不可读取，请重新核对')
    return false
  } finally {
    if (current()) channel.loading.value = false
  }
}

const search = () => readChannel('business', { page: 1, size: pageSize.value, query: draftDomain() })
const refresh = () => readChannel('business', { page: page.value, size: pageSize.value, query: loaded.value ? appliedDomain.value : channels.business.last?.query ?? draftDomain() })
const resetDomain = () => { domain.value = ''; return search() }
const retryBusiness = () => readChannel('business', channels.business.last || { page: page.value, size: pageSize.value, query: draftDomain() })
const retryDelivery = () => readChannel('delivery', channels.delivery.last || { page: deliveryPage.value, size: deliveryPageSize.value, query: '' })

function changeBusinessPage(nextPage) {
  return readChannel('business', { page: nextPage, size: pageSize.value, query: loaded.value ? appliedDomain.value : draftDomain() })
}
function changeBusinessSize(nextSize) {
  pageSize.value = nextSize
  return readChannel('business', { page: 1, size: nextSize, query: loaded.value ? appliedDomain.value : draftDomain() })
}
function loadDeliveries(targetPage = deliveryPage.value) {
  return readChannel('delivery', { page: targetPage, size: deliveryPageSize.value, query: '' })
}
function changeDeliveryPage(nextPage) {
  return readChannel('delivery', { page: nextPage, size: deliveryPageSize.value, query: '' })
}
function changeDeliverySize(nextSize) {
  deliveryPageSize.value = nextSize
  return readChannel('delivery', { page: 1, size: nextSize, query: '' })
}
function readDeliveryHistory() {
  if (deliveryHistory.value?.open && !deliveryLoaded.value && !deliveryError.value) loadDeliveries(1)
}

watch(defaultPageSize, nextSize => {
  if (pageSize.value !== nextSize) {
    pageSize.value = nextSize
    if (userStore.isAuthenticated) readChannel('business', { page: 1, size: nextSize, query: appliedDomain.value })
  }
  if (deliveryPageSize.value !== nextSize) {
    deliveryPageSize.value = nextSize
    if (userStore.isAuthenticated && deliveryHistory.value?.open) readChannel('delivery', { page: 1, size: nextSize, query: '' })
  }
})

watch(actor, () => {
  for (const kind of ['business', 'delivery']) {
    const channel = channels[kind]
    channel.version++
    channel.pending = ''
    channel.last = null
    channel.loading.value = false
    channel.error.value = ''
    channel.page.value = 1
    clearChannel(kind)
  }
  domain.value = ''
  appliedDomain.value = ''
  filterError.value = ''
  closeDetails()
  if (userStore.isAuthenticated) {
    search()
    readDeliveryHistory()
  }
}, { immediate: true, flush: 'sync' })

onBeforeUnmount(() => { disposed = true; channels.business.version++; channels.delivery.version++ })
</script>
<style scoped>
.operations-page { gap: 14px; min-width: 0; }
.audit-filter-form { display: grid; grid-template-columns: minmax(220px, 420px) minmax(0, 1fr); align-items: end; gap: 12px 18px; }
.audit-filter-form > label { display: grid; gap: 6px; min-width: 0; color: var(--app-text-secondary); font-size: 13px; line-height: 1.5; }
.audit-filter-form .el-select { width: 100%; }
.audit-table { min-width: 0; overflow-x: auto; }
.audit-cell { display: grid; gap: 3px; min-width: 0; line-height: 1.5; padding: 3px 0; }
.audit-cell strong { font-size: 13.5px; font-weight: 600; color: var(--app-text); overflow-wrap: anywhere; }
.audit-cell small { font-size: 12px; color: var(--app-text-secondary); overflow-wrap: anywhere; }
.audit-query-note { padding: 9px 14px; border: 1px solid #d4e3fc; background: var(--app-primary-soft); border-radius: 8px; color: var(--app-text-secondary); font-size: 13px; line-height: 1.55; margin: 0; }
.audit-page-note { font-size: 12.5px; color: var(--app-text-secondary); line-height: 1.6; margin: 0; overflow-wrap: anywhere; }
.audit-retry { align-self: flex-start; }
.delivery-section { display: grid; gap: 14px; margin-top: 12px; min-width: 0; }
.delivery-section > header { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 10px 18px; }
.delivery-section header p { color: var(--app-text-secondary); font-size: 13px; margin: 0; }
.delivery-section .audit-table { border: 1px solid var(--app-border); border-radius: 10px; background: #fff; overflow: hidden; }
.audit-explanation { border-top: 1px solid var(--app-border); padding-top: 14px; }
.audit-explanation summary { display: flex; align-items: center; gap: 7px; width: fit-content; color: var(--app-text-secondary); font-size: 13px; line-height: 1.6; cursor: pointer; }
.audit-explanation summary::after { content: '展开'; color: var(--app-primary); margin-left: 6px; }
.audit-explanation[open] summary::after { content: '收起'; }
.audit-explanation summary:focus-visible { outline: 2px solid var(--app-primary); outline-offset: 3px; border-radius: 3px; }
.note { max-width: 80ch; color: var(--app-text-secondary); font-size: 13px; line-height: 1.7; margin: 10px 0 0; }
@media (max-width: 600px) { .audit-filter-form { grid-template-columns: minmax(0, 1fr); } }
</style>
<style>
.operations-audit-dialog .el-dialog__body { max-height: 70dvh; overflow-y: auto; overscroll-behavior: contain; }
@media (prefers-reduced-motion: reduce) { .operations-audit-dialog, .el-overlay:has(.operations-audit-dialog) { animation: none !important; transition: none !important; } }
</style>
