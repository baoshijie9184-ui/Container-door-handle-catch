<template>
  <section class="mcp-page cc-surface">
    <header class="cc-page-header mcp-topbar">
      <div class="cc-page-title-wrap">
        <span class="cc-page-icon" aria-hidden="true"><AppIcon name="Connection" :size="18" /></span>
        <h2>MCP</h2>
      </div>
      <div class="cc-page-actions">
        <button
          type="button"
          class="mcp-ghost-btn"
          :disabled="busy || loading || !canProbe"
          @click="probe"
        >
          <AppIcon name="Monitor" :size="14" />
          <span>检查连通性</span>
        </button>
        <button
          type="button"
          class="mcp-primary-btn"
          :disabled="busy || loading || !state || state.writesEnabled === false || hasPendingExits || !canInstallOrUpgrade"
          @click="openInstall"
        >
          <AppIcon name="Plus" :size="14" />
          <span>{{ state?.status === 'INSTALLED' && state?.upgradeAvailable ? '升级 MCP' : '添加 MCP' }}</span>
        </button>
        <el-dropdown trigger="click" @command="handleTopMenu">
          <button type="button" class="mcp-icon-btn" aria-label="更多操作" title="更多操作">
            <AppIcon name="MoreFilled" :size="16" />
          </button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="refresh" :disabled="loading">刷新状态</el-dropdown-item>
              <el-dropdown-item command="copy-json" :disabled="!state">复制为 mcpServers JSON</el-dropdown-item>
              <el-dropdown-item command="details" :disabled="!state" divided>详情与运维记录</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </header>

    <div class="mcp-toolbar">
      <label class="mcp-search-box">
        <AppIcon name="Search" :size="14" />
        <input
          v-model.trim="keyword"
          type="search"
          placeholder="搜索名称、命令或地址"
          aria-label="搜索名称、命令或地址"
        />
      </label>
      <span class="mcp-count">{{ filteredRows.length }} 个 MCP</span>
      <span v-if="probeResult" class="mcp-inline-notice" role="status">{{ probeResult }}</span>
      <span v-if="state?.writesEnabled === false" class="mcp-inline-warn" role="status">新安装与执行已暂停</span>
      <span v-if="hasPendingExits" class="mcp-inline-warn" role="status">
        存在待核对执行回执
        <button type="button" class="mcp-link-btn" @click="openDetails('receipts')">去核对</button>
      </span>
    </div>

    <p v-if="error && state" class="mcp-error" role="alert">{{ error }}</p>
    <CollectionEmptyState v-if="!state" :loading="loading" :error="error" empty-title="暂无 MCP 数据" @retry="refresh" />

    <template v-if="state">
      <div class="mcp-table-card">
        <div class="mcp-table-head" role="row">
          <span class="col-name">名称</span>
          <span class="col-status">状态</span>
          <span class="col-enable">启用</span>
          <span class="col-ops">操作</span>
        </div>

        <div v-if="!pagedRows.length" class="mcp-table-empty">没有匹配的 MCP</div>

        <div v-for="row in pagedRows" :key="row.id" class="mcp-table-row" role="row">
          <div class="col-name">
            <div class="mcp-name-line">
              <span class="mcp-dot" :class="row.dotClass" aria-hidden="true" />
              <strong class="mcp-name">{{ row.name }}</strong>
              <span v-if="row.version" class="mcp-version-tag">v{{ row.version }}</span>
            </div>
            <div class="mcp-subline" :title="row.command">{{ row.command }}</div>
            <p v-if="row.errorText" class="mcp-row-error">{{ row.errorText }}</p>
          </div>

          <div class="col-status">
            <StatusBadge domain="mcpInstallation" :code="row.status" :label="statusLabel(row.status)" />
          </div>

          <div class="col-enable">
            <el-switch
              :model-value="row.enabled"
              :disabled="busy || row.status !== 'INSTALLED' || (!row.enabled && (state.writesEnabled === false || hasPendingExits || state.requiresMigration))"
              :aria-label="`切换 ${row.name} 启用状态`"
              @change="toggle"
            />
          </div>

          <div class="col-ops">
            <button
              v-if="row.status === 'INSTALLING' && state.operationId"
              type="button"
              class="mcp-mini-btn"
              :disabled="busy"
              @click="cancelInstallation"
            >取消安装</button>
            <button
              v-else-if="canInstallOrUpgrade"
              type="button"
              class="mcp-mini-btn primary"
              :disabled="busy || state.writesEnabled === false || hasPendingExits"
              @click="openInstall"
            >{{ row.status === 'INSTALLED' ? '升级' : '安装' }}</button>
            <button
              type="button"
              class="mcp-icon-btn"
              title="查看详情与运维记录"
              aria-label="查看详情与运维记录"
              @click="openDetails('versions')"
            >
              <AppIcon name="EditPen" :size="15" />
            </button>
            <el-dropdown trigger="click" @command="handleRowMenu">
              <button type="button" class="mcp-icon-btn" aria-label="更多" title="更多">
                <AppIcon name="MoreFilled" :size="15" />
              </button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="probe" :disabled="busy || !canProbe">检查连通性</el-dropdown-item>
                  <el-dropdown-item command="copy-json">复制 JSON 配置</el-dropdown-item>
                  <el-dropdown-item v-if="state.sourceUrl" command="source">查看源地址</el-dropdown-item>
                  <el-dropdown-item command="details">详情与审计记录</el-dropdown-item>
                  <el-dropdown-item
                    v-if="state.status === 'INSTALLED' && state.operationId && state.registrationRemovalSupported === true"
                    command="remove"
                    :disabled="busy || state.enabled || hasPendingExits"
                    divided
                  >移除安装登记</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
        </div>
      </div>

      <AppPagination
        v-if="rowsTotal > 0"
        :current-page="rowsPage"
        :page-size="rowsPageSize"
        :total="rowsTotal"
        :loading="loading"
        :scroll-to-top="false"
        compact
        @current-change="setRowsPage"
        @size-change="setRowsPageSize"
      />
    </template>

    <!-- 详情与运维抽屉（收纳版本、回执、文件清单、操作审计与共享镜像） -->
    <el-drawer v-model="detailsOpen" :title="`${state?.name || 'MCP'} 详情`" size="min(680px, 94vw)" append-to-body>
      <el-tabs v-if="state" v-model="detailsTab">
        <el-tab-pane v-if="state.lifecycle?.supported" label="版本与存储" name="versions">
          <dl class="storage-metrics">
            <div><dt>实际文件</dt><dd>{{ bytesLabel(state.lifecycle.storedBytes) }}</dd></div>
            <div><dt>计入额度</dt><dd>{{ bytesLabel(state.lifecycle.chargedBytes) }} / {{ bytesLabel(state.lifecycle.quotaBytes) }}</dd></div>
            <div><dt>待核对预留</dt><dd>{{ bytesLabel(state.lifecycle.reservedBytes) }}</dd></div>
          </dl>
          <p v-if="state.releaseCatalog?.image" class="drawer-meta">镜像：<code>{{ state.releaseCatalog.image }}</code></p>
          <el-empty v-if="!state.lifecycle.items?.length" description="暂无版本记录" />
          <div v-else class="execution-list">
            <article v-for="item in pagedLifecycleItems" :key="item.installationId" class="execution-card">
              <div class="execution-heading">
                <strong>{{ item.packageVersion || '未记录版本' }}</strong>
                <div class="mcp-version-state">
                  <span v-if="item.current === true" class="mcp-version-pointer">当前</span>
                  <span v-else-if="item.retainedForRollback === true" class="mcp-version-pointer">回退保留</span>
                  <StatusBadge domain="mcpVersion" :code="item.state" />
                </div>
              </div>
              <p class="drawer-meta">{{ item.installationId }} · {{ protocolLabel(item.transport) }}</p>
              <p v-if="item.writerEvidenceCode" class="drawer-meta">{{ writerEvidenceLabel(item.writerEvidenceCode) }}</p>
              <div class="execution-footer">
                <time>{{ beijingDateTime(item.updatedAt) }}</time>
                <div class="actions">
                  <el-button v-if="state.lifecycle.writerReconciliationSupported && !item.writerExitVerified && ['NEEDS_REVIEW','READY'].includes(item.state)" size="small" :disabled="busy" @click="versionAction(item,'reconcile-writer')">核对退出</el-button>
                  <el-button v-if="item.retainedForRollback && !item.current && item.state === 'READY'" size="small" :disabled="busy || state.status === 'INSTALLING'" @click="versionAction(item,'rollback')">回退</el-button>
                  <el-button v-if="item.retainedForRollback && !item.current" size="small" :disabled="busy || state.status === 'INSTALLING'" @click="versionAction(item,'release-retention')">释放保留</el-button>
                  <el-button v-if="canClean(item)" size="small" :disabled="busy" @click="versionAction(item,'cleanup')">清理文件</el-button>
                </div>
              </div>
            </article>
          </div>
          <AppPagination v-if="lifecycleTotal > 0" :current-page="lifecyclePage" :page-size="lifecyclePageSize" :total="lifecycleTotal" :loading="loading" :scroll-to-top="false" compact @current-change="setLifecyclePage" @size-change="setLifecyclePageSize" />
        </el-tab-pane>

        <el-tab-pane v-if="state.executionReceipts?.supported" :label="`执行回执${knownCount(state.executionReceipts.pendingCount) > 0 ? ` (${knownCount(state.executionReceipts.pendingCount)})` : ''}`" name="receipts">
          <CollectionEmptyState v-if="!Array.isArray(state.executionReceipts.items) || !state.executionReceipts.items.length" empty-title="暂无执行回执" />
          <div v-else class="execution-list">
            <article v-for="item in pagedExecutionReceipts" :key="item.executionId" class="execution-card" :class="{ 'needs-review': item.state === 'NEEDS_REVIEW' }">
              <div class="execution-heading">
                <strong>{{ item.purpose === 'INSTALL_PROBE' ? '安装检查' : item.purpose === 'PROBE' ? '连接检查' : ['CALL','FETCH'].includes(item.purpose) ? '网页抓取' : '执行记录' }}</strong>
                <StatusBadge domain="mcpExecution" :code="item.state" />
              </div>
              <p class="drawer-meta">{{ item.executionId }} · {{ protocolLabel(item.transport || state.executionReceipts.transport) }}</p>
              <div class="execution-footer">
                <time>{{ beijingDateTime(item.updatedAt) }}</time>
                <el-button v-if="!item.cleanupConfirmed" size="small" :disabled="busy" @click="reconcile(item)">{{ ['OPENING','RUNNING'].includes(item.state) ? '终止并核对' : '核对清理' }}</el-button>
              </div>
            </article>
          </div>
          <AppPagination v-if="receiptsTotal > 0" :current-page="receiptsPage" :page-size="receiptsPageSize" :total="receiptsTotal" :loading="loading" :scroll-to-top="false" compact @current-change="setReceiptsPage" @size-change="setReceiptsPageSize" />
        </el-tab-pane>

        <el-tab-pane v-if="state.manifest" label="文件清单" name="manifest">
          <p class="drawer-meta">SHA-256：<code>{{ state.manifest.packageSha256 || '未记录' }}</code></p>
          <el-table :scrollbar-tabindex="0" :data="pagedManifestArtifacts" size="small">
            <el-table-column prop="name" label="依赖" min-width="140" />
            <el-table-column prop="version" label="版本" width="110" />
            <el-table-column prop="path" label="路径" min-width="200" />
          </el-table>
          <AppPagination v-if="artifactsTotal > 0" :current-page="artifactsPage" :page-size="artifactsPageSize" :total="artifactsTotal" :loading="loading" :scroll-to-top="false" compact @current-change="setArtifactsPage" @size-change="setArtifactsPageSize" />
        </el-tab-pane>

        <el-tab-pane label="操作记录" name="audit">
          <AgentOperationHistory :records="state.audit" kind="mcp" label="MCP 操作记录" />
        </el-tab-pane>

        <el-tab-pane v-if="state.sharedImageManagementSupported === true" label="共享镜像" name="images">
          <SharedFetchImages />
        </el-tab-pane>
      </el-tabs>
    </el-drawer>

    <!-- 安装确认弹窗 -->
    <el-dialog v-model="installOpen" append-to-body class="local-mcp-dialog" title="安装 MCP" width="min(520px, 94vw)" :close-on-click-modal="false" :show-close="!busy">
      <template v-if="state">
        <p class="dialog-line"><strong>名称</strong>：{{ state.name }} ({{ state.version }})</p>
        <p class="dialog-line"><strong>目录</strong>：<code>{{ state.directory }}/installs</code></p>
        <p class="dialog-line">
          <a href="https://pypi.org/project/mcp-server-fetch/2026.10.10/" target="_blank" rel="noopener noreferrer" referrerpolicy="no-referrer">核对版本与 MIT 许可证</a>
        </p>
        <el-checkbox v-model="licenseAccepted" :disabled="busy">确认安装此固定版本并已核对许可证</el-checkbox>
      </template>
      <p v-if="dialogError" class="mcp-error" role="alert">{{ dialogError }}</p>
      <template #footer>
        <el-button :disabled="busy" @click="installOpen = false">取消</el-button>
        <el-button type="primary" :disabled="!licenseAccepted" :loading="busy" @click="install">确认安装</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<script setup>
import AgentOperationHistory from '@/components/chat/AgentOperationHistory.vue'
import SharedFetchImages from '@/components/SharedFetchImages.vue'
import { computed, ref, onMounted, onBeforeUnmount } from 'vue'
import { beijingDateTime as renderBeijingTime } from '@/utils/beijingTime'
import { knownCount } from '@/utils/countPresentation'
import CollectionEmptyState from '@/components/CollectionEmptyState.vue'
import AppPagination from '@/components/AppPagination.vue'
import { useClientPagination } from '@/composables/useClientPagination'
import { ElMessage, ElMessageBox } from 'element-plus'
import { captureAccountRequest } from '@/api/request'
import { protocolLabel } from '@/utils/ccSwitchProviders'
import '@/assets/cc-switch-hub.css'

const request = captureAccountRequest()
const state = ref(null)
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const dialogError = ref('')
const probeResult = ref('')
const installOpen = ref(false)
const licenseAccepted = ref(false)
const keyword = ref('')
const detailsOpen = ref(false)
const detailsTab = ref('versions')

const hasPendingExits = computed(() => knownCount(state.value?.executionReceipts?.pendingCount) > 0)
const canProbe = computed(() => state.value?.status === 'INSTALLED' && !state.value?.requiresMigration && state.value?.writesEnabled !== false)
const canInstallOrUpgrade = computed(() => {
  const s = state.value
  if (!s || s.status === 'INSTALLING') return false
  return ['NOT_INSTALLED', 'PENDING_CONFIRM', 'ERROR', 'CANCELLED', 'UNINSTALLED'].includes(s.status) || Boolean(s.requiresMigration || s.upgradeAvailable)
})

const mcpRows = computed(() => {
  const s = state.value
  if (!s) return []
  const transport = protocolLabel(s.lifecycle?.items?.find(i => i.current)?.transport || s.executionReceipts?.transport || 'stdio')
  const cmd = [s.directory ? `${s.directory}/installs` : '', s.version ? `mcp-server-fetch@${s.version}` : '', transport].filter(Boolean).join(' · ')
  const dotClass = s.status === 'INSTALLED' && s.enabled ? 'is-active' : s.status === 'INSTALLING' ? 'is-warn' : s.status === 'ERROR' ? 'is-error' : ''
  const errorText = s.requiresMigration
    ? '运行环境已更新，请重新确认版本后启用'
    : s.errorCode
      ? `${s.errorCode}`
      : ''
  return [{
    id: s.name || 'fetch',
    name: s.name || 'Fetch MCP',
    version: s.version || '',
    command: cmd || s.sourceUrl || 'stdio',
    status: s.status,
    enabled: Boolean(s.status === 'INSTALLED' && s.enabled),
    dotClass,
    errorText
  }]
})

const filteredRows = computed(() => {
  const q = keyword.value.toLowerCase()
  if (!q) return mcpRows.value
  return mcpRows.value.filter(r =>
    r.name.toLowerCase().includes(q) ||
    r.command.toLowerCase().includes(q) ||
    (state.value?.sourceUrl || '').toLowerCase().includes(q)
  )
})

const { page: rowsPage, pageSize: rowsPageSize, total: rowsTotal, items: pagedRows, setPage: setRowsPage, setPageSize: setRowsPageSize } = useClientPagination(() => filteredRows.value)
const { page: lifecyclePage, pageSize: lifecyclePageSize, total: lifecycleTotal, items: pagedLifecycleItems, setPage: setLifecyclePage, setPageSize: setLifecyclePageSize } = useClientPagination(() => state.value?.lifecycle?.items || [])
const { page: receiptsPage, pageSize: receiptsPageSize, total: receiptsTotal, items: pagedExecutionReceipts, setPage: setReceiptsPage, setPageSize: setReceiptsPageSize } = useClientPagination(() => state.value?.executionReceipts?.items || [])
const { page: artifactsPage, pageSize: artifactsPageSize, total: artifactsTotal, items: pagedManifestArtifacts, setPage: setArtifactsPage, setPageSize: setArtifactsPageSize } = useClientPagination(() => Array.isArray(state.value?.manifest?.artifacts) ? state.value.manifest.artifacts : [])

const headers = { 'X-MCP-Action': 'update' }
const beijingDateTime = value => (value ? renderBeijingTime(value) || '时间格式未知' : '未记录')
let generation = 0
let timer = null
let requestId = ''
let mounted = true
let cancelPromptOpen = false
let removePromptOpen = false
let reconcilePromptOpen = false
let lifecyclePromptOpen = false

const statusLabel = value => ({
  NOT_INSTALLED: '未安装',
  PENDING_CONFIRM: '待确认',
  INSTALLING: '安装中',
  INSTALLED: '已安装',
  ERROR: '安装失败',
  CANCELLED: '已取消',
  UNINSTALLED: '已移除'
}[value] || value)

const bytesLabel = value => (knownCount(value) == null ? '未知' : `${(knownCount(value) / 1048576).toFixed(2)} MiB`)
const canClean = item => item.current === false && item.retainedForRollback === false && item.writerExitVerified === true && ['READY', 'CACHED', 'CLEANUP_REVIEW'].includes(item.state)
const nativeWriterEvidence = {
  INSTALL_NEVER_DISPATCHED: '排队任务在领取前撤销',
  NATIVE_INSTALL_TREE_STOPPED: '已核对安装进程退出',
  NATIVE_INSTALLER_UNVERIFIED: '安装进程退出待核对',
  INSTALL_PROBE_EXIT_UNVERIFIED: '连接检查进程待核对'
}
const writerEvidenceLabel = value => nativeWriterEvidence[value] || ({
  WRITER_RETURNED: '已确认安装写入结束',
  CONTROLLER_EXIT_CONFIRMED: '已确认原执行进程退出',
  CONTROLLER_GENERATION_REPLACED: '已确认原服务代次结束',
  CONTROLLER_CONTAINER_EXITED: '已确认原容器代次结束',
  NO_CONTROLLER_EVIDENCE: '无写入者身份记录',
  CONTROLLER_NAMESPACE_CHANGED: '执行节点已变化',
  CONTROLLER_STILL_ALIVE: '原服务仍在运行',
  CONTROLLER_CONTAINER_UNVERIFIED: '原容器退出未核实',
  CONTROLLER_PROOF_UNAVAILABLE: '退出证明暂不可用'
}[value] || '安装退出待核对')

function openDetails(tab = 'versions') {
  if (tab === 'versions' && !state.value?.lifecycle?.supported) {
    detailsTab.value = state.value?.executionReceipts?.supported ? 'receipts' : 'audit'
  } else {
    detailsTab.value = tab
  }
  detailsOpen.value = true
}

async function copyMcpJson() {
  if (!state.value) return
  const payload = {
    mcpServers: {
      [state.value.name || 'fetch']: {
        command: 'mcp-server-fetch',
        version: state.value.version || '',
        enabled: Boolean(state.value.enabled)
      }
    }
  }
  try {
    await navigator.clipboard.writeText(JSON.stringify(payload, null, 2))
    ElMessage.success('已复制 mcpServers JSON')
  } catch {
    ElMessage.warning('复制失败，请检查浏览器剪贴板权限')
  }
}

function handleTopMenu(command) {
  if (command === 'refresh') refresh()
  else if (command === 'copy-json') copyMcpJson()
  else if (command === 'details') openDetails('versions')
}

function handleRowMenu(command) {
  if (command === 'probe') probe()
  else if (command === 'copy-json') copyMcpJson()
  else if (command === 'details') openDetails('versions')
  else if (command === 'remove') removeRegistration()
  else if (command === 'source' && state.value?.sourceUrl) window.open(state.value.sourceUrl, '_blank', 'noopener,noreferrer')
}

async function versionAction(item, action) {
  if (busy.value) return
  const operation = item.installationId
  const expectedRevision = action === 'rollback' ? state.value.revision : item.revision
  const reqId = crypto.randomUUID()
  const options = {
    rollback: ['回退到此版本', '恢复此版本的安装登记并保持停用，后续需手动启用。'],
    'release-retention': ['释放回退保留', '解除此版本的回退保留，之后可单独清理文件。'],
    cleanup: ['清理无引用文件', '删除此安装的无引用文件，历史审计保留。'],
    'reconcile-writer': ['核对安装退出', '核对原安装写入者是否已结束，不会重新安装或启用。']
  }[action]
  if (!options) return
  busy.value = true; error.value = ''; clearTimeout(timer); generation++; loading.value = false; lifecyclePromptOpen = true
  try {
    await ElMessageBox.confirm(options[1], options[0], { confirmButtonText: options[0], cancelButtonText: '取消', closeOnClickModal: false })
    lifecyclePromptOpen = false
    if (!mounted) return
    const path = action === 'cleanup' ? `storage/${encodeURIComponent(operation)}/cleanup` : `versions/${encodeURIComponent(operation)}/${action}`
    await request.post(`/api/agent/mcp/fetch/${path}`, { expectedRevision, requestId: reqId, confirmed: true }, { headers, timeout: 45000 })
    if (mounted) { probeResult.value = ''; await refresh() }
  } catch (e) {
    if (mounted && e !== 'cancel' && e !== 'close') {
      await refresh()
      error.value = e.response?.data?.message || '操作结果待核对，请刷新状态'
    }
  } finally {
    lifecyclePromptOpen = false
    if (mounted) busy.value = false
  }
}

async function refresh() {
  if (!mounted) return
  const current = ++generation
  loading.value = true
  error.value = ''
  clearTimeout(timer)
  const read = () => request.get('/api/agent/mcp/fetch')
  try {
    let result
    try {
      result = await read()
    } catch (first) {
      if (first.response?.status !== 503) throw first
      await new Promise(resolve => setTimeout(resolve, 400))
      if (current !== generation) return
      result = await read()
    }
    if (current !== generation) return
    const value = result.data
    if (!value || typeof value.name !== 'string' || typeof value.status !== 'string' || !Number.isSafeInteger(value.revision) || value.revision < 0) {
      throw Error('MCP 状态响应不完整')
    }
    state.value = value
    if (value.status === 'INSTALLING') timer = setTimeout(refresh, 4000)
  } catch (e) {
    if (current !== generation) return
    state.value = null
    error.value = e.response?.status === 503 ? '暂时无法读取 MCP 状态，请刷新重试' : e.response?.data?.message || 'MCP 状态暂不可读取'
  } finally {
    if (current === generation) loading.value = false
  }
}

function openInstall() {
  if (hasPendingExits.value) return
  licenseAccepted.value = false
  dialogError.value = ''
  requestId = crypto.randomUUID()
  installOpen.value = true
}

async function install() {
  if (busy.value || hasPendingExits.value) return
  busy.value = true
  dialogError.value = ''
  try {
    state.value = (await request.post('/api/agent/mcp/fetch/install', {
      expectedRevision: state.value.revision,
      requestId,
      licenseAccepted: licenseAccepted.value
    }, { headers })).data
    installOpen.value = false
    await refresh()
  } catch (e) {
    dialogError.value = e.response?.data?.message || '安装结果待核对，请刷新状态'
  } finally {
    busy.value = false
  }
}

async function probe() {
  if (!canProbe.value || busy.value) return
  busy.value = true
  probeResult.value = ''
  try {
    const result = await request.post('/api/agent/mcp/fetch/probe', null, { headers, timeout: 30000 })
    probeResult.value = result.data.connected ? '连通正常' : '连接未完成'
    if (result.data.connected) ElMessage.success('MCP 连通性检查通过')
    await refresh()
  } catch (e) {
    error.value = e.response?.data?.message || 'MCP 连通性检查失败'
  } finally {
    busy.value = false
  }
}

async function reconcile(item) {
  if (busy.value || item.cleanupConfirmed) return
  const executionId = item.executionId
  const expectedRevision = item.revision
  const reqId = crypto.randomUUID()
  busy.value = true; error.value = ''; clearTimeout(timer); generation++; loading.value = false; reconcilePromptOpen = true
  try {
    await ElMessageBox.confirm('终止并核对该执行的退出及清理回执。', '核对执行状态', { confirmButtonText: '终止并核对', cancelButtonText: '取消', closeOnClickModal: false })
    reconcilePromptOpen = false
    if (!mounted) return
    await request.post(`/api/agent/mcp/fetch/executions/${encodeURIComponent(executionId)}/reconcile`, { expectedRevision, requestId: reqId, confirmed: true }, { headers, timeout: 45000 })
    if (mounted) await refresh()
  } catch (e) {
    if (mounted && e !== 'cancel' && e !== 'close') {
      await refresh()
      error.value = e.response?.data?.message || '退出核对失败，请刷新状态'
    }
  } finally {
    reconcilePromptOpen = false
    if (mounted) busy.value = false
  }
}

async function cancelInstallation() {
  if (busy.value || state.value?.status !== 'INSTALLING' || !state.value.operationId) return
  const operationId = state.value.operationId
  const expectedRevision = state.value.revision
  busy.value = true; error.value = ''; clearTimeout(timer); generation++; loading.value = false; cancelPromptOpen = true
  try {
    await ElMessageBox.confirm('确认撤销本次安装并中断后台进程？', '取消安装', { confirmButtonText: '确认取消', cancelButtonText: '继续等待', closeOnClickModal: false })
    cancelPromptOpen = false
    if (!mounted) return
    await request.post('/api/agent/mcp/fetch/install/cancel', { operationId, expectedRevision, confirmed: true }, { headers })
    if (mounted) await refresh()
  } catch (e) {
    if (mounted && e !== 'cancel' && e !== 'close') error.value = e.response?.data?.message || '取消结果待核对，请刷新状态'
  } finally {
    cancelPromptOpen = false
    if (mounted) {
      busy.value = false
      if (state.value?.status === 'INSTALLING') timer = setTimeout(refresh, 4000)
    }
  }
}

async function removeRegistration() {
  if (busy.value || hasPendingExits.value || state.value?.status !== 'INSTALLED' || state.value.enabled || !state.value.operationId || state.value.registrationRemovalSupported !== true) return
  const operationId = state.value.operationId
  const expectedRevision = state.value.revision
  busy.value = true; error.value = ''; clearTimeout(timer); generation++; loading.value = false; removePromptOpen = true
  try {
    await ElMessageBox.confirm('移除后助手将无法调用此 MCP，历史审计保留。', '移除安装登记', { confirmButtonText: '确认移除', cancelButtonText: '取消', closeOnClickModal: false })
    removePromptOpen = false
    if (!mounted) return
    await request.post('/api/agent/mcp/fetch/registration/remove', { operationId, expectedRevision, confirmed: true }, { headers })
    if (mounted) { probeResult.value = ''; await refresh() }
  } catch (e) {
    if (mounted && e !== 'cancel' && e !== 'close') error.value = e.response?.data?.message || '移除结果待核对，请刷新状态'
  } finally {
    removePromptOpen = false
    if (mounted) busy.value = false
  }
}

async function toggle() {
  if (!state.value || state.value.status !== 'INSTALLED' || busy.value) return
  const enabled = !state.value.enabled
  if (enabled && hasPendingExits.value) return
  try {
    await ElMessageBox.confirm(enabled ? '确认启用此 MCP？' : '确认停用此 MCP？', '状态变更', {
      confirmButtonText: enabled ? '启用' : '停用',
      cancelButtonText: '取消'
    })
    busy.value = true
    state.value = (await request.post('/api/agent/mcp/fetch/enabled', { expectedRevision: state.value.revision, enabled }, { headers })).data
    await refresh()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') error.value = e.response?.data?.message || '状态变更待核对，请刷新'
  } finally {
    busy.value = false
  }
}

onMounted(refresh)
onBeforeUnmount(() => {
  mounted = false
  generation++
  clearTimeout(timer)
  if (cancelPromptOpen || removePromptOpen || reconcilePromptOpen || lifecyclePromptOpen) ElMessageBox.close()
})
</script>

<style scoped>
.mcp-page {
  padding: 20px 24px;
  border-radius: 14px;
  background: #fff;
  border: 1px solid #e5e7eb;
}
.mcp-topbar {
  padding-bottom: 16px;
  border-bottom: 1px solid #f1f5f9;
  margin-bottom: 16px;
}
.mcp-ghost-btn,
.mcp-primary-btn,
.mcp-icon-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 34px;
  border-radius: 8px;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition: background 0.15s ease, border-color 0.15s ease, opacity 0.15s ease;
}
.mcp-ghost-btn {
  padding: 0 12px;
  border: 1px solid transparent;
  background: transparent;
  color: #334155;
}
.mcp-ghost-btn:hover:not(:disabled) {
  background: #f1f5f9;
}
.mcp-primary-btn {
  padding: 0 14px;
  border: 1px solid #f97316;
  background: #f97316;
  color: #fff;
}
.mcp-primary-btn:hover:not(:disabled) {
  background: #ea580c;
  border-color: #ea580c;
}
.mcp-icon-btn {
  width: 32px;
  height: 32px;
  padding: 0;
  border: 1px solid transparent;
  background: transparent;
  color: #64748b;
}
.mcp-icon-btn:hover:not(:disabled) {
  background: #f1f5f9;
  color: #0f172a;
}
.mcp-ghost-btn:disabled,
.mcp-primary-btn:disabled,
.mcp-icon-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.mcp-toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: nowrap;
  margin-bottom: 14px;
}
.mcp-search-box {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  width: 260px;
  height: 34px;
  padding: 0 11px;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  background: #fff;
  color: #94a3b8;
}
.mcp-search-box:focus-within {
  border-color: #94a3b8;
}
.mcp-search-box input {
  width: 100%;
  border: none;
  outline: none;
  background: transparent;
  font-size: 13px;
  color: #0f172a;
}
.mcp-count {
  font-size: 13px;
  color: #64748b;
  white-space: nowrap;
}
.mcp-inline-notice {
  font-size: 12px;
  color: #15803d;
  background: #f0fdf4;
  border: 1px solid #bbf7d0;
  padding: 2px 10px;
  border-radius: 999px;
}
.mcp-inline-warn {
  font-size: 12px;
  color: #b45309;
  background: #fffbeb;
  border: 1px solid #fde68a;
  padding: 2px 10px;
  border-radius: 999px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.mcp-link-btn {
  border: none;
  background: transparent;
  color: #2563eb;
  font-size: 12px;
  cursor: pointer;
  padding: 0;
  text-decoration: underline;
}
.mcp-error {
  margin: 0 0 12px;
  font-size: 13px;
  color: #b42318;
}
.mcp-table-card {
  border: 1px solid #e5e7eb;
  border-radius: 10px;
  overflow: hidden;
  background: #fff;
}
.mcp-table-head,
.mcp-table-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 110px 84px 128px;
  align-items: center;
  gap: 12px;
  padding: 12px 16px;
}
.mcp-table-head {
  background: #f8fafc;
  border-bottom: 1px solid #e5e7eb;
  font-size: 12px;
  font-weight: 600;
  color: #64748b;
}
.mcp-table-row {
  border-bottom: 1px solid #f1f5f9;
  transition: background 0.12s ease;
}
.mcp-table-row:last-child {
  border-bottom: none;
}
.mcp-table-row:hover {
  background: #fafbfc;
}
.mcp-table-empty {
  padding: 36px 16px;
  text-align: center;
  font-size: 13px;
  color: #94a3b8;
}
.mcp-name-line {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.mcp-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #94a3b8;
  flex-shrink: 0;
}
.mcp-dot.is-active { background: #16a34a; }
.mcp-dot.is-warn { background: #f59e0b; }
.mcp-dot.is-error { background: #dc2626; }
.mcp-name {
  font-size: 14px;
  font-weight: 600;
  color: #0f172a;
}
.mcp-version-tag {
  font-size: 11px;
  color: #64748b;
  background: #f1f5f9;
  padding: 1px 6px;
  border-radius: 999px;
}
.mcp-subline {
  margin-top: 3px;
  padding-left: 16px;
  font-size: 12px;
  color: #64748b;
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.mcp-row-error {
  margin: 4px 0 0 16px;
  font-size: 12px;
  color: #b42318;
}
.col-status,
.col-enable {
  display: flex;
  align-items: center;
}
.col-ops {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 4px;
}
.mcp-mini-btn {
  height: 28px;
  padding: 0 10px;
  border-radius: 6px;
  border: 1px solid #e2e8f0;
  background: #fff;
  color: #334155;
  font-size: 12px;
  cursor: pointer;
}
.mcp-mini-btn.primary {
  border-color: #f97316;
  color: #ea580c;
  background: #fff7ed;
}
.mcp-mini-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.storage-metrics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  margin: 0 0 14px;
}
.storage-metrics > div {
  padding: 10px 12px;
  border: 1px solid #e5e7eb;
  border-radius: 8px;
  background: #f8fafc;
}
.storage-metrics dt { font-size: 12px; color: #64748b; }
.storage-metrics dd { margin: 4px 0 0; font-size: 14px; font-weight: 600; color: #0f172a; }
.drawer-meta {
  margin: 4px 0 10px;
  font-size: 12px;
  color: #64748b;
  overflow-wrap: anywhere;
}
.execution-list { display: grid; gap: 10px; }
.execution-card {
  padding: 12px 14px;
  border: 1px solid #e5e7eb;
  border-radius: 10px;
  background: #fff;
}
.execution-card.needs-review {
  border-color: #fde68a;
  background: #fffdf7;
}
.execution-heading,
.execution-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
}
.execution-footer { margin-top: 8px; }
.execution-footer time { font-size: 12px; color: #64748b; }
.mcp-version-state { display: inline-flex; align-items: center; gap: 6px; }
.mcp-version-pointer {
  font-size: 11px;
  color: #2563eb;
  background: #eff6ff;
  padding: 1px 6px;
  border-radius: 999px;
}
.actions { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.dialog-line { margin: 0 0 10px; font-size: 13px; color: #334155; }
.dialog-line a { color: #2563eb; }
@media (max-width: 720px) {
  .mcp-page { padding: 14px; }
  .mcp-table-head { display: none; }
  .mcp-table-row { grid-template-columns: 1fr auto; }
  .storage-metrics { grid-template-columns: 1fr; }
}
</style>
