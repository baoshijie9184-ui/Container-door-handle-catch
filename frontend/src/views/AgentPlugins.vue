<template>
  <section
    ref="pluginsShellEl"
    class="plugins-shell app-panel"
    :class="{ 'is-resizing-sidebar': pluginsSidebarResize.isResizing.value }"
    :style="{ '--plugins-sidebar-width': `${pluginsSidebarResize.effectiveWidth.value}px` }"
    aria-label="插件与能力"
  >
    <aside class="plugins-sidebar" aria-label="能力分类">
      <div class="plugins-sidebar-title">插件与能力</div>
      <nav class="plugins-nav">
        <button
          v-for="tab in tabs"
          :key="tab.key"
          type="button"
          class="plugins-nav-item"
          :class="{ active: activeTab === tab.key }"
          @click="activeTab = tab.key"
        >
          <AppIcon :name="tab.icon" :size="16" />
          <span>{{ tab.label }}</span>
        </button>
      </nav>
    </aside>

    <div
      class="plugins-resize-handle"
      :class="{ 'is-dragging': pluginsSidebarResize.isResizing.value }"
      role="separator"
      aria-orientation="vertical"
      aria-label="拖拽调整插件导航栏宽度"
      :aria-valuenow="pluginsSidebarResize.effectiveWidth.value"
      :aria-valuemin="pluginsSidebarResize.bounds.value.min"
      :aria-valuemax="pluginsSidebarResize.bounds.value.max"
      tabindex="0"
      title="拖拽调整左侧栏宽度，双击恢复默认"
      @pointerdown="pluginsSidebarResize.startResize"
      @dblclick="pluginsSidebarResize.resetWidth"
      @keydown="pluginsSidebarResize.handleKeydown"
    >
      <span class="plugins-resize-grip" aria-hidden="true" />
    </div>

    <div class="plugins-content">
      <header class="plugins-header">
        <div>
          <h2>{{ currentTabMeta.title }}</h2>
        </div>
        <div class="plugins-header-actions">
          <el-button :loading="loading" @click="loadAll">
            <AppIcon name="Refresh" :size="15" />刷新
          </el-button>
        </div>
      </header>

      <el-alert v-if="error" :title="error" type="warning" :closable="false" class="plugins-alert" />

      <!-- 1. 内置插件 -->
      <template v-if="activeTab === 'plugins'">
        <div class="plugins-search-row">
          <el-input
            v-model="query"
            clearable
            placeholder="搜索插件"
            aria-label="搜索插件"
            class="plugins-search-input"
          >
            <template #prefix><AppIcon name="Search" :size="16" /></template>
          </el-input>
        </div>

        <!-- 会话插件分组 -->
        <section class="plugin-group">
          <div class="plugin-group-header">
            <button type="button" class="plugin-group-toggle" @click="sessionOpen = !sessionOpen">
              <AppIcon :name="sessionOpen ? 'ArrowDown' : 'ArrowRight'" :size="14" />
              <span class="plugin-group-title">会话插件</span>
            </button>
            <el-select v-model="modeFilter" size="small" class="plugin-mode-select" aria-label="插件模式筛选">
              <el-option label="标准模式 (默认)" value="standard" />
              <el-option label="全部插件" value="all" />
              <el-option label="仅看已启用" value="enabled" />
              <el-option label="仅看已停用" value="disabled" />
            </el-select>
          </div>

          <div v-if="sessionOpen" class="plugin-grid">
            <article
              v-for="plugin in pagedSessionPlugins"
              :key="plugin.id"
              class="plugin-card"
              :class="{ 'is-disabled': !plugin.enabled, 'is-expanded': expanded[plugin.id] }"
            >
              <button
                type="button"
                class="plugin-card-head"
                :aria-expanded="!!expanded[plugin.id]"
                @click="toggleExpand(plugin.id)"
              >
                <div class="plugin-card-title-row">
                  <strong class="plugin-card-title">{{ plugin.title }}</strong>
                  <div class="plugin-card-meta">
                    <span v-if="!plugin.enabled" class="plugin-status-pill is-off">已停用</span>
                    <AppIcon :name="expanded[plugin.id] ? 'ArrowUp' : 'ArrowDown'" :size="14" class="plugin-chevron" />
                  </div>
                </div>
                <p class="plugin-card-desc">{{ plugin.description }}</p>
                <div class="plugin-card-footer">
                  <code class="plugin-id-pill">{{ plugin.id }}</code>
                </div>
              </button>
              <div v-if="expanded[plugin.id]" class="plugin-card-detail">
                <div class="plugin-detail-row"><span>状态</span><strong>{{ plugin.enabled ? '已启用' : '已停用' }}</strong></div>
                <div class="plugin-detail-row"><span>作用域</span><span>{{ plugin.scope }}</span></div>
                <div class="plugin-detail-row"><span>说明</span><span>{{ plugin.detail }}</span></div>
              </div>
            </article>
          </div>
          <AppPagination v-if="sessionOpen && sessionPluginsTotal > 0" :current-page="sessionPluginsPage" :page-size="sessionPluginsPageSize" :total="sessionPluginsTotal" :scroll-to-top="false" compact unit="个" @current-change="setSessionPluginsPage" @size-change="setSessionPluginsPageSize" />
          <p v-if="sessionOpen && !filteredSessionPlugins.length" class="plugin-empty">未找到匹配的会话插件</p>
        </section>

        <!-- 内置工具插件分组 -->
        <section class="plugin-group">
          <div class="plugin-group-header">
            <button type="button" class="plugin-group-toggle" @click="toolsOpen = !toolsOpen">
              <AppIcon :name="toolsOpen ? 'ArrowDown' : 'ArrowRight'" :size="14" />
              <span class="plugin-group-title">内置工具插件</span>
              <span class="plugin-group-count">{{ filteredToolPlugins.length }}</span>
            </button>
            <span class="plugin-status-pill">{{ isSupervisor ? '当前角色：主管授权工具' : '当前角色：员工授权工具' }}</span>
          </div>

          <div v-if="toolsOpen" class="plugin-grid" v-loading="loading && !toolPlugins.length">
            <article
              v-for="tool in pagedToolPlugins"
              :key="tool.id"
              class="plugin-card"
              :class="{ 'is-expanded': expanded[tool.id] }"
            >
              <button
                type="button"
                class="plugin-card-head"
                :aria-expanded="!!expanded[tool.id]"
                @click="toggleExpand(tool.id)"
              >
                <div class="plugin-card-title-row">
                  <strong class="plugin-card-title">{{ tool.title }}</strong>
                  <div class="plugin-card-meta">
                    <AppIcon :name="expanded[tool.id] ? 'ArrowUp' : 'ArrowDown'" :size="14" class="plugin-chevron" />
                  </div>
                </div>
                <p class="plugin-card-desc">{{ tool.description }}</p>
                <div class="plugin-card-footer">
                  <code class="plugin-id-pill">{{ tool.id }}</code>
                </div>
              </button>
              <div v-if="expanded[tool.id]" class="plugin-card-detail">
                <div class="plugin-detail-row"><span>工具标识</span><code>{{ tool.id }}</code></div>
                <div class="plugin-detail-row"><span>类别</span><span>{{ tool.category }}</span></div>
                <div v-if="tool.schemaText" class="plugin-schema-box">
                  <span class="plugin-schema-label">参数 Schema（结构定义）</span>
                  <pre class="plugin-schema-pre">{{ tool.schemaText }}</pre>
                </div>
              </div>
            </article>
          </div>
          <AppPagination v-if="toolsOpen && toolPluginsTotal > 0" :current-page="toolPluginsPage" :page-size="toolPluginsPageSize" :total="toolPluginsTotal" :scroll-to-top="false" compact unit="个" @current-change="setToolPluginsPage" @size-change="setToolPluginsPageSize" />
          <p v-if="toolsOpen && !loading && !filteredToolPlugins.length" class="plugin-empty">未找到匹配的内置工具插件</p>
        </section>
      </template>

      <!-- 2. 技能与 MCP -->
      <template v-else-if="activeTab === 'extensions'">
        <section class="plugin-group">
          <div class="plugin-group-header">
            <span class="plugin-group-title">已发布斜杠技能</span>
            <router-link to="/agent/skills" class="plugin-manage-link">前往技能管理 →</router-link>
          </div>
          <div class="plugin-grid">
            <article v-for="cmd in pagedCommands" :key="cmd.name" class="plugin-card">
              <div class="plugin-card-head is-static">
                <div class="plugin-card-title-row">
                  <strong class="plugin-card-title">{{ cmd.title || cmd.name }}</strong>
                  <span class="plugin-status-pill">{{ cmd.kind === 'BUILTIN' ? '内置命令' : '技能' }}</span>
                </div>
                <p class="plugin-card-desc">{{ cmd.description || '已授权斜杠技能命令' }}</p>
                <div class="plugin-card-footer">
                  <code class="plugin-id-pill">/{{ cmd.name }}</code>
                </div>
              </div>
            </article>
          </div>
          <AppPagination v-if="commandsTotal > 0" :current-page="commandsPage" :page-size="commandsPageSize" :total="commandsTotal" :scroll-to-top="false" compact unit="项" @current-change="setCommandsPage" @size-change="setCommandsPageSize" />
          <p v-if="!commands.length" class="plugin-empty">暂无可用技能命令</p>
        </section>

        <section class="plugin-group">
          <div class="plugin-group-header">
            <span class="plugin-group-title">MCP（工具协议）外部工具连接</span>
            <router-link to="/agent/mcp" class="plugin-manage-link">前往 MCP（工具协议）配置 →</router-link>
          </div>
          <div class="plugin-grid">
            <article class="plugin-card" :class="{ 'is-disabled': !mcpEnabled }">
              <div class="plugin-card-head is-static">
                <div class="plugin-card-title-row">
                  <strong class="plugin-card-title">Fetch（网页抓取）工具</strong>
                  <span class="plugin-status-pill" :class="{ 'is-off': !mcpEnabled }">{{ mcpEnabled ? '已启用' : '已停用' }}</span>
                </div>
                <p class="plugin-card-desc">允许智能体按用户明确提供的公开网页地址读取页面内容。</p>
                <div class="plugin-card-footer">
                  <code class="plugin-id-pill">mcp-fetch</code>
                </div>
              </div>
            </article>
          </div>
        </section>
      </template>

      <!-- 3. 模型概览 -->
      <template v-else-if="activeTab === 'models'">
        <section class="plugin-group">
          <div class="plugin-group-header">
            <span class="plugin-group-title">当前可用对话模型</span>
            <router-link to="/agent/model-quotas" class="plugin-manage-link">{{ isSupervisor ? '查看用量统计 →' : '查看我的用量 →' }}</router-link>
          </div>
          <div class="plugin-grid">
            <article v-for="m in pagedModels" :key="m.id || m.modelId" class="plugin-card" :class="{ 'is-disabled': m.available === false }">
              <div class="plugin-card-head is-static">
                <div class="plugin-card-title-row">
                  <strong class="plugin-card-title">{{ m.label || m.model || m.id }}</strong>
                  <span v-if="m.available === false" class="plugin-status-pill is-off">暂不可用</span>
                </div>
                <p class="plugin-card-desc">{{ m.provider || '系统托管模型' }} · {{ m.reason || '可用于当前会话对话与工具调用' }}</p>
                <div class="plugin-card-footer">
                  <code class="plugin-id-pill">{{ m.id || m.modelId }}</code>
                </div>
              </div>
            </article>
          </div>
          <AppPagination v-if="modelsTotal > 0" :current-page="modelsPage" :page-size="modelsPageSize" :total="modelsTotal" :scroll-to-top="false" compact unit="个" @current-change="setModelsPage" @size-change="setModelsPageSize" />
          <p v-if="!models.length" class="plugin-empty">暂无可用模型记录</p>
        </section>
      </template>

      <!-- 4. Agent 预设 -->
      <template v-else-if="activeTab === 'presets'">
        <section class="plugin-group">
          <div class="plugin-group-header">
            <span class="plugin-group-title">主助手与专业子智能体</span>
          </div>
          <div class="plugin-grid">
            <article v-if="catalog?.mainAgent" class="plugin-card">
              <div class="plugin-card-head is-static">
                <div class="plugin-card-title-row">
                  <strong class="plugin-card-title">{{ isSupervisor ? '主管工作助手（主控）' : '员工工作助手（主控）' }}</strong>
                  <span class="plugin-status-pill">主智能体</span>
                </div>
                <p class="plugin-card-desc">负责对话编排、上下文管理、技能调度以及向专业子智能体发起委派。</p>
                <div class="plugin-card-footer">
                  <code class="plugin-id-pill">{{ catalog.mainAgent }}</code>
                </div>
              </div>
            </article>
            <article v-for="sp in specialists" :key="sp.id" class="plugin-card">
              <div class="plugin-card-head is-static">
                <div class="plugin-card-title-row">
                  <strong class="plugin-card-title">{{ sp.name || sp.id }}</strong>
                  <span class="plugin-status-pill">专业子智能体</span>
                </div>
                <p class="plugin-card-desc">{{ sp.description || sp.role || '负责专项业务数据分析与工具调用' }}</p>
                <div class="plugin-card-footer">
                  <code class="plugin-id-pill">{{ sp.id }}</code>
                </div>
              </div>
            </article>
          </div>
        </section>
      </template>
    </div>
  </section>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { captureAccountRequest } from '@/api/request'
import { useUserStore } from '@/stores/user'
import { useResizablePanel } from '@/composables/useResizablePanel'
import { useClientPagination } from '@/composables/useClientPagination'
import AppPagination from '@/components/AppPagination.vue'
import {
  PLUGINS_SIDEBAR_DEFAULT_WIDTH,
  PLUGINS_SIDEBAR_MAX_WIDTH,
  PLUGINS_SIDEBAR_MIN_WIDTH,
  PLUGINS_SIDEBAR_STORAGE_KEY
} from '@/utils/sidebarWidth.js'
import { toolTitle } from '@/utils/toolExecution'

const request = captureAccountRequest()
const pluginsSidebarResize = useResizablePanel({
  storageKey: PLUGINS_SIDEBAR_STORAGE_KEY,
  defaultWidth: PLUGINS_SIDEBAR_DEFAULT_WIDTH,
  minWidth: PLUGINS_SIDEBAR_MIN_WIDTH,
  maxLimit: PLUGINS_SIDEBAR_MAX_WIDTH,
  minMainWidth: 360
})
const pluginsShellEl = pluginsSidebarResize.containerEl

const userStore = useUserStore()
const isSupervisor = computed(() => userStore.role === 'SUPERVISOR')

const tabs = [
  { key: 'plugins', label: '内置插件', icon: 'Operation', title: '内置插件', subtitle: '查看内置部署的插件列表' },
  { key: 'extensions', label: '技能与 MCP（工具协议）', icon: 'Connection', title: '技能与 MCP（工具协议）', subtitle: '查看当前账号已加载的斜杠技能与 MCP（模型上下文协议）扩展' },
  { key: 'models', label: '模型', icon: 'Cpu', title: '模型', subtitle: '查看当前账号可用对话模型与用量统计' },
  { key: 'presets', label: '智能体预设', icon: 'ChatDotRound', title: '智能体预设', subtitle: '查看当前角色的主助手与专业子智能体组合' }
]

const activeTab = ref('plugins')
const currentTabMeta = computed(() => tabs.find(t => t.key === activeTab.value) || tabs[0])

const query = ref('')
const modeFilter = ref('standard')
const sessionOpen = ref(true)
const toolsOpen = ref(true)
const expanded = reactive({})

const loading = ref(false)
const error = ref('')
const catalog = ref(null)
const toolSchemaMap = ref({})
const commands = ref([])
const models = ref([])
const mcpEnabled = ref(false)

function toggleExpand(id) {
  expanded[id] = !expanded[id]
}

const sessionPlugins = computed(() => {
  const caps = catalog.value?.capabilities || {}
  const roleLabel = isSupervisor.value ? '主管助手预设' : '员工助手预设'
  return [
    {
      id: 'persona',
      title: '智能体角色设定',
      description: '为当前智能体提供组合中定义的角色与行为说明。',
      enabled: true,
      scope: roleLabel,
      detail: '根据当前登录身份自动注入业务权限边界、回答规范与安全约束。'
    },
    {
      id: 'time-context',
      title: '时间感知',
      description: '每一步把当前北京时间与会话时间上下文告诉模型。',
      enabled: true,
      scope: '全局会话',
      detail: '帮助模型准确理解“今天 / 本周 / 近7天”等业务查询时间范围。'
    },
    {
      id: 'long-term-memory',
      title: '长期记忆检索',
      description: '按个人记忆设置检索并注入历史偏好与业务背景。',
      enabled: true,
      scope: '本人长期记忆',
      detail: '受「个人记忆」页面中的读取与自动保存开关控制，默认以简体中文提炼。'
    },
    {
      id: 'context-compaction',
      title: '上下文压缩',
      description: '支持 /compact 手动压缩与长对话自动精简历史上下文。',
      enabled: true,
      scope: '当前对话线程',
      detail: '在保持关键结论的前提下释放上下文窗口，并在「轨迹」视图展示压缩摘要。'
    },
    {
      id: 'skill-loader',
      title: '业务技能加载',
      description: '支持通过 /技能名 加载已发布的标准作业技能指令。',
      enabled: caps.evolution !== false,
      scope: '角色授权技能',
      detail: '技能内容以 <skill_content> 上下文块注入，可在轨迹检查器中核对原文。'
    },
    {
      id: 'subagent-delegation',
      title: '子智能体委派',
      description: '将检测、复检、报告与设备分析委派给专业子智能体协同完成。',
      enabled: specialists.value.length > 0,
      scope: roleLabel,
      detail: '委派过程实时同步至右侧「子智能体」面板与「轨迹」视图。'
    },
    {
      id: 'trajectory-journal',
      title: '执行轨迹记录',
      description: '记录模型请求、思考摘要、工具入参与耗时统计。',
      enabled: true,
      scope: '当前对话线程',
      detail: '支持在「轨迹」视图按轮次检查每次工具调用的 Schema、参数与结果。'
    },
    {
      id: 'mcp-bridge',
      title: 'MCP 扩展桥接',
      description: '让智能体按当前账号配置调用外部受控 MCP 工具。',
      enabled: mcpEnabled.value,
      scope: '本人 MCP 配置',
      detail: mcpEnabled.value ? '当前账号已启用 Fetch MCP 工具服务。' : '当前未启用外部 MCP 服务，可在「技能与 MCP」中前往开启。'
    }
  ]
})

function readableToolTitle(name) {
  if (name.startsWith('delegate_')) {
    const map = {
      delegate_detection_quality: '委派 · 检测与复检管理',
      delegate_resource_management: '委派 · 人员与设备管理',
      delegate_model_ops: '委派 · 检测模型运维',
      delegate_department_analytics: '委派 · 部门数据分析',
      delegate_system_admin: '委派 · 组织账号与审计',
      delegate_report_assistant: '委派 · 质检报告助手',
      delegate_detection_task: '委派 · 检测任务执行',
      delegate_quality_review: '委派 · 人工复检办理',
      delegate_device_status: '委派 · 设备使用查询',
      delegate_personal_analytics: '委派 · 个人工作统计',
      delegate_personal_account: '委派 · 个人资料与审计',
      delegate_detection_specialist: '委派 · 检测分析专家',
      delegate_quality_specialist: '委派 · 检测报告专家',
      delegate_device_specialist: '委派 · 设备运维专家',
      delegate_task_specialist: '委派 · 任务调度专家',
      delegate_dispatch_specialist: '委派 · 产线派单专家'
    }
    return map[name] || `委派 · ${name.replace(/^delegate_/, '').replace(/_/g, ' ')}`
  }
  if (name === 'load_skill') return '加载业务技能'
  if (name === 'save_memory') return '提炼长期记忆'
  const mapped = toolTitle(name)
  if (mapped && mapped !== '调用工具') return mapped
  return name.replace(/_/g, ' ')
}

const toolPlugins = computed(() => {
  const entries = Object.entries(toolSchemaMap.value || {})
  return entries.map(([key, schema]) => {
    const name = schema?.name || key
    const desc = schema?.description || '内置业务与系统工具'
    const params = schema?.parameters
    return {
      id: name,
      title: readableToolTitle(name),
      description: desc,
      category: name.startsWith('delegate_') ? '子智能体委派工具' : name === 'load_skill' ? '技能加载工具' : '业务查询 / 操作工具',
      schemaText: params ? JSON.stringify(params, null, 2) : ''
    }
  })
})

const filteredSessionPlugins = computed(() => {
  const q = query.value.trim().toLowerCase()
  return sessionPlugins.value.filter(item => {
    if (modeFilter.value === 'enabled' && !item.enabled) return false
    if (modeFilter.value === 'disabled' && item.enabled) return false
    if (!q) return true
    return item.title.toLowerCase().includes(q)
      || item.description.toLowerCase().includes(q)
      || item.id.toLowerCase().includes(q)
  })
})

const filteredToolPlugins = computed(() => {
  const q = query.value.trim().toLowerCase()
  if (modeFilter.value === 'disabled') return []
  return toolPlugins.value.filter(item => {
    if (!q) return true
    return item.title.toLowerCase().includes(q)
      || item.description.toLowerCase().includes(q)
      || item.id.toLowerCase().includes(q)
  })
})

const specialists = computed(() => {
  if (Array.isArray(catalog.value?.agents)) return catalog.value.agents
  if (Array.isArray(catalog.value?.specialists)) return catalog.value.specialists
  return []
})

const { page: sessionPluginsPage, pageSize: sessionPluginsPageSize, total: sessionPluginsTotal, items: pagedSessionPlugins, setPage: setSessionPluginsPage, setPageSize: setSessionPluginsPageSize, resetPage: resetSessionPluginsPage } = useClientPagination(filteredSessionPlugins)
const { page: toolPluginsPage, pageSize: toolPluginsPageSize, total: toolPluginsTotal, items: pagedToolPlugins, setPage: setToolPluginsPage, setPageSize: setToolPluginsPageSize, resetPage: resetToolPluginsPage } = useClientPagination(filteredToolPlugins)
const { page: commandsPage, pageSize: commandsPageSize, total: commandsTotal, items: pagedCommands, setPage: setCommandsPage, setPageSize: setCommandsPageSize } = useClientPagination(commands)
const { page: modelsPage, pageSize: modelsPageSize, total: modelsTotal, items: pagedModels, setPage: setModelsPage, setPageSize: setModelsPageSize } = useClientPagination(models)
watch([query, modeFilter], () => { resetSessionPluginsPage(); resetToolPluginsPage() })

async function loadAll() {
  loading.value = true
  error.value = ''
  try {
    const [catRes, schemaRes, cmdRes, modelRes, mcpRes] = await Promise.allSettled([
      request.get('/agui/catalog'),
      request.get('/api/agent/tool-schemas'),
      request.get('/api/agent/commands'),
      request.get('/agui/models'),
      request.get('/api/agent/mcp/fetch')
    ])
    if (catRes.status === 'fulfilled') catalog.value = catRes.value.data || null
    if (schemaRes.status === 'fulfilled') toolSchemaMap.value = schemaRes.value.data || {}
    if (cmdRes.status === 'fulfilled') {
      const data = cmdRes.value.data
      const builtins = Array.isArray(data?.commands)
        ? data.commands.map(c => ({
            name: String(c.value || c.name || '').replace(/^\//, '').trim(),
            title: c.label || c.title || c.value || c.name,
            description: c.description || '内置斜杠命令',
            kind: 'BUILTIN'
          }))
        : []
      const skills = Array.isArray(data?.skills)
        ? data.skills.map(s => ({
            name: String(s.name || s.skillId || '').replace(/^\//, '').trim(),
            title: s.title || s.name || s.skillId,
            description: s.description || '已发布业务技能',
            kind: 'SKILL'
          }))
        : []
      commands.value = [...skills, ...builtins].filter(c => c.name)
    }
    if (modelRes.status === 'fulfilled') {
      const data = modelRes.value.data
      models.value = Array.isArray(data?.models) ? data.models : Array.isArray(data) ? data : []
    }
    if (mcpRes.status === 'fulfilled') {
      mcpEnabled.value = Boolean(mcpRes.value.data?.enabled)
    }
  } catch (e) {
    error.value = e?.response?.data?.message || '部分插件目录读取失败，请点击刷新重试'
  } finally {
    loading.value = false
  }
}

onMounted(loadAll)
</script>

<style scoped>
.plugins-shell {
  position: relative;
  display: grid;
  grid-template-columns: var(--plugins-sidebar-width, 210px) minmax(0, 1fr);
  min-height: calc(100vh - 110px);
  background: #fff;
  border-radius: 14px;
  border: 1px solid #e5e7eb;
  overflow: hidden;
}

.plugins-shell.is-resizing-sidebar {
  user-select: none;
}

.plugins-resize-handle {
  position: absolute;
  top: 0;
  bottom: 0;
  left: calc(var(--plugins-sidebar-width, 210px) - 5px);
  width: 10px;
  z-index: 15;
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: col-resize;
  touch-action: none;
  outline: none;
}

.plugins-resize-handle::before {
  content: '';
  position: absolute;
  top: 0;
  bottom: 0;
  left: 50%;
  width: 2px;
  transform: translateX(-50%);
  background: transparent;
  transition: background-color 150ms ease;
}

.plugins-resize-grip {
  width: 4px;
  height: 36px;
  border-radius: 999px;
  background: transparent;
  transition: background-color 150ms ease, transform 150ms ease;
}

.plugins-resize-handle:hover::before,
.plugins-resize-handle.is-dragging::before,
.plugins-resize-handle:focus-visible::before,
.plugins-resize-handle:hover .plugins-resize-grip,
.plugins-resize-handle.is-dragging .plugins-resize-grip,
.plugins-resize-handle:focus-visible .plugins-resize-grip {
  background: var(--app-primary, #2563eb);
}

.plugins-resize-handle.is-dragging .plugins-resize-grip {
  transform: scaleY(1.18);
}

.plugins-sidebar {
  padding: 16px 10px;
  border-right: 1px solid #e5e7eb;
  background: #f6f7f9;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.plugins-sidebar-title {
  padding: 2px 10px;
  font-size: 15px;
  font-weight: 700;
  color: #18181b;
}

.plugins-nav {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.plugins-nav-item {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 9px 12px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: #4b5563;
  font: inherit;
  font-size: 14px;
  font-weight: 500;
  text-align: left;
  cursor: pointer;
  transition: background-color 0.15s ease, color 0.15s ease;
}

.plugins-nav-item:hover {
  background: #eff1f5;
  color: #18181b;
}

.plugins-nav-item.active {
  background: #e8eaef;
  color: #18181b;
  font-weight: 600;
}

.plugins-content {
  padding: 22px 28px 32px;
  display: flex;
  flex-direction: column;
  gap: 18px;
  min-width: 0;
}

.plugins-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding-bottom: 14px;
  border-bottom: 1px solid #e5e7eb;
}

.plugins-header h2 {
  margin: 0;
  font-size: 18px;
  font-weight: 700;
  color: #18181b;
  letter-spacing: -0.015em;
}

.plugins-header p {
  margin: 4px 0 0;
  font-size: 12.5px;
  color: #71717a;
}

.plugins-search-row {
  max-width: 100%;
}

.plugins-search-input :deep(.el-input__wrapper) {
  border-radius: 10px;
  box-shadow: 0 0 0 1px #e5e7eb inset;
  padding-block: 4px;
}

.plugin-group {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.plugin-group-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.plugin-group-toggle {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 0;
  border: 0;
  background: transparent;
  color: #1f2937;
  font: inherit;
  cursor: pointer;
}

.plugin-group-title {
  font-size: 15px;
  font-weight: 600;
  color: #1f2937;
}

.plugin-group-count {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 22px;
  height: 20px;
  padding: 0 6px;
  border-radius: 999px;
  background: #f3f4f6;
  color: #6b7280;
  font-size: 12px;
  font-weight: 500;
}

.plugin-group-desc {
  margin: -4px 0 4px;
  font-size: 13px;
  color: #9ca3af;
}

.plugin-mode-select {
  width: 184px;
}

.plugin-manage-link {
  font-size: 13px;
  color: #ea580c;
  text-decoration: none;
  font-weight: 550;
}

.plugin-manage-link:hover {
  text-decoration: underline;
}

.plugin-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
}

.plugin-card {
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  background: #fff;
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
  overflow: hidden;
}

.plugin-card:hover {
  border-color: #cbd5e1;
  box-shadow: 0 2px 8px rgba(15, 23, 42, 0.04);
}

.plugin-card.is-disabled {
  background: #fafbfc;
}

.plugin-card-head {
  width: 100%;
  padding: 16px 18px;
  border: 0;
  background: transparent;
  text-align: left;
  font: inherit;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.plugin-card-head.is-static {
  cursor: default;
}

.plugin-card-title-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.plugin-card-title {
  font-size: 15px;
  font-weight: 600;
  color: #111827;
  line-height: 1.4;
}

.plugin-card-meta {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.plugin-status-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: 999px;
  background: #fff7ed;
  border: 1px solid #fed7aa;
  color: #c2410c;
  font-size: 11.5px;
  font-weight: 600;
}

.plugin-status-pill.is-off {
  background: #f4f4f5;
  border-color: #e4e4e7;
  color: #71717a;
}

.plugin-chevron {
  color: #9ca3af;
}

.plugin-card-desc {
  margin: 0;
  font-size: 13.5px;
  line-height: 1.55;
  color: #6b7280;
}

.plugin-card-footer {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 2px;
}

.plugin-id-pill {
  display: inline-block;
  padding: 2px 8px;
  border-radius: 6px;
  background: #f3f4f6;
  color: #6b7280;
  font-family: "JetBrains Mono", "Cascadia Code", Consolas, monospace;
  font-size: 12px;
}

.plugin-card-detail {
  padding: 12px 18px 16px;
  border-top: 1px solid #f1f5f9;
  background: #f8fafc;
  display: flex;
  flex-direction: column;
  gap: 8px;
  font-size: 13px;
  color: #475569;
}

.plugin-detail-row {
  display: flex;
  align-items: baseline;
  gap: 12px;
}

.plugin-detail-row > span:first-child {
  flex: 0 0 62px;
  color: #94a3b8;
}

.plugin-schema-box {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-top: 2px;
}

.plugin-schema-label {
  font-size: 12px;
  font-weight: 600;
  color: #64748b;
}

.plugin-schema-pre {
  margin: 0;
  padding: 10px 12px;
  border-radius: 8px;
  background: #fff;
  border: 1px solid #e2e8f0;
  font-family: "JetBrains Mono", "Cascadia Code", Consolas, monospace;
  font-size: 12px;
  line-height: 1.55;
  color: #1e293b;
  max-height: 220px;
  overflow: auto;
}

.plugin-empty {
  margin: 8px 0;
  color: #9ca3af;
  font-size: 13.5px;
}

@media (max-width: 720px) {
  .plugins-shell {
    grid-template-columns: 1fr;
  }
  .plugins-resize-handle {
    display: none;
  }
  .plugins-sidebar {
    border-right: 0;
    border-bottom: 1px solid #eef0f4;
  }
  .plugins-nav {
    flex-direction: row;
    flex-wrap: wrap;
  }
  .plugins-nav-item {
    width: auto;
  }
  .plugin-grid {
    grid-template-columns: 1fr;
  }
}
</style>
