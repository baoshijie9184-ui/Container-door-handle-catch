<template>
  <div
    class="layout-shell"
    :class="{ 'sidebar-collapsed': collapsed, 'agent-rail-expanded': isAgentSection && !agentRailCollapsed, 'is-resizing-sidebar': isResizingSidebar, 'is-agent-section': isAgentSection, 'is-agent-workspace': isAgentChatRoute, 'is-trace-workspace': route.path === '/agent/trace' }"
    :style="layoutShellStyle"
  >
    <button class="skip-link" type="button" @click="skipToMainContent">跳到主要内容</button>
    <nav v-if="isAgentSection" class="agent-app-rail" aria-label="Agent 导航">
      <div class="agent-rail-head">
        <router-link to="/home" class="agent-rail-brand" aria-label="返回业务系统" title="返回业务系统"><el-icon><HomeFilled /></el-icon></router-link>
        <span class="agent-rail-title">智能体中心</span>
      </div>
      <button type="button" class="rail-find" aria-label="查找功能" title="查找功能" @click="finder.open()"><AppIcon name="Search" /><span>查找功能</span></button>
      <div class="agent-rail-links">
        <template v-if="agentProviderNavigation.length">
          <div class="agent-rail-group-label">供应商</div>
          <router-link v-for="item in agentProviderNavigation" :key="item.path" :to="item.path" class="agent-rail-link"
            :class="{ selected: route.path === item.path }" :aria-current="route.path === item.path ? 'page' : undefined"
            :aria-label="item.label" :title="item.label">
            <AppIcon :name="item.icon" /><span class="rail-item-name">{{ item.label }}</span>
          </router-link>
          <div class="agent-rail-divider" aria-hidden="true" />
        </template>
        <router-link v-for="item in agentCoreNavigation" :key="item.path" :to="item.query ? { path: item.path, query: item.query } : item.path" class="agent-rail-link"
          :class="{ selected: route.path === item.path }" :aria-current="route.path === item.path ? 'page' : undefined"
          :aria-label="item.label" :title="item.label">
          <AppIcon :name="item.icon" /><span class="rail-item-name">{{ item.label }}</span>
        </router-link>
        <template v-if="agentExtraNavigation.length">
          <div class="agent-rail-divider" aria-hidden="true" />
          <router-link v-for="item in agentExtraNavigation" :key="item.path" :to="item.path" class="agent-rail-link"
            :class="{ selected: route.path === item.path }" :aria-current="route.path === item.path ? 'page' : undefined"
            :aria-label="item.label" :title="item.label">
            <AppIcon :name="item.icon" /><span class="rail-item-name">{{ item.label }}</span>
          </router-link>
        </template>
      </div>
      <div class="agent-rail-footer">
        <router-link to="/home" class="agent-rail-foot-link" title="返回业务控制台"><AppIcon name="HomeFilled" :size="15" /><span>返回业务台</span></router-link>
      </div>
      <AppAccountMenu compact :username="userStore.username" :role="accountPresentation.role" :department="userStore.identity?.departmentName" :scope="accountPresentation.scope" @home="router.push('/home')" @logout="handleLogout" />
    </nav>
    <aside v-else id="system-sidebar" class="layout-sidebar app-panel" aria-label="系统导航">
      <div class="brand-block">
        <button
          class="brand-mark"
          type="button"
          :aria-label="collapsed ? '展开菜单' : '收起菜单'"
          :title="collapsed ? '展开菜单' : '收起菜单'"
          :aria-expanded="isMobile ? mobileNavVisible : !collapsed"
          aria-controls="system-sidebar"
          @click="toggleNavigation"
        >
          <img src="/favicon.svg" width="36" height="36" alt="" />
        </button>
        <div v-show="!collapsed" class="brand-text" :title="SYSTEM_NAME" :aria-label="SYSTEM_NAME">
          <div class="brand-title">{{ SYSTEM_SHORT_NAME }}</div>
        </div>
      </div>

      <button type="button" class="sidebar-finder" aria-label="查找功能" title="查找功能" @click="finder.open()">
        <AppIcon name="Search" :size="17" /><span v-if="!collapsed">查找功能</span><kbd v-if="!collapsed">{{ finderShortcut }}</kbd>
      </button>
      <WorkspaceNavigation :groups="sidebarNavGroups" :home-group="isSupervisor ? 'approval' : 'inspection'" :active="activeMenu" :collapsed="collapsed" />

      <ChatAssistantLauncher v-if="!isMobile" :compact="collapsed" @open="handleOpenAssistant" />
    </aside>

    <div
      v-if="canResizeSidebar"
      class="sidebar-resize-handle"
      :class="{ 'is-dragging': isResizingSidebar }"
      role="separator"
      aria-orientation="vertical"
      aria-label="拖拽调整导航栏宽度"
      :aria-valuenow="activeSidebarWidth"
      :aria-valuemin="activeSidebarBounds.min"
      :aria-valuemax="activeSidebarBounds.max"
      tabindex="0"
      title="拖拽调整导航栏宽度，双击恢复默认"
      @pointerdown="startSidebarResize"
      @dblclick="resetSidebarWidth"
      @keydown="handleSidebarResizeKeydown"
    >
      <span class="sidebar-resize-grip" aria-hidden="true" />
    </div>

    <el-drawer v-model="mobileNavVisible" title="工作空间导航" direction="ltr" size="min(310px, 88vw)" class="mobile-system-navigation">
      <div class="mobile-nav-scope"><AppIcon name="User" />{{ accountPresentation.role }} · {{ accountPresentation.scope }}</div>
      <button type="button" class="sidebar-finder drawer-assistant" @click="mobileNavVisible=false;handleOpenAssistant()"><AppIcon name="ChatDotRound" />打开侧边助手</button>
      <WorkspaceNavigation id="mobile-system-menu" :groups="sidebarNavGroups" :home-group="isSupervisor ? 'approval' : 'inspection'" :active="activeMenu" :collapsed="false" @navigate="mobileNavVisible = false" />
    </el-drawer>

    <div ref="layoutMainEl" class="layout-main">
      <header v-if="!isAgentChatRoute" class="layout-header">
        <div class="header-left">
          <button v-if="!isAgentSection"
            class="collapse-btn"
            type="button"
            @click="toggleNavigation"
            :title="isMobile ? '打开系统导航' : collapsed ? '展开菜单' : '收起菜单'"
            :aria-label="isMobile ? '打开系统导航' : collapsed ? '展开菜单' : '收起菜单'"
            :aria-expanded="isMobile ? mobileNavVisible : !collapsed"
            :aria-controls="isMobile ? 'mobile-system-menu' : 'system-sidebar'"
          >
            <AppIcon :name="isMobile ? 'Menu' : collapsed ? 'Expand' : 'Fold'" :size="20" />
          </button>
          <button v-if="isMobile && !isAgentSection" type="button" class="mobile-find" aria-label="查找功能" @click="finder.open()"><AppIcon name="Search" /></button>
          <AppBreadcrumbs v-if="breadcrumbs.length" :items="breadcrumbs" />
          <div v-else>
            <div class="header-caption">工业视觉检测平台</div>
            <span class="header-title">{{ currentPageTitle }}</span>
          </div>
        </div>

        <div class="header-actions">
          <BeijingClock v-if="!isMobile" />
          <span class="workspace-scope"><AppIcon name="User" :size="14" />{{ accountPresentation.scope }}</span>
          <AppAccountMenu :username="userStore.username" :role="accountPresentation.role" :department="userStore.identity?.departmentName" :scope="accountPresentation.scope" @home="router.push('/home')" @logout="handleLogout" />
        </div>
      </header>

      <main id="main-content" class="layout-content" tabindex="-1">
        <router-view v-slot="{ Component }">
          <transition name="page-slide" mode="out-in">
            <component v-if="hasCapability(route.meta.requiresCapability)" :is="Component" :key="route.path" />
            <PageHero v-else :key="route.name" :title="route.meta.title" description="本站未启用此功能。">
              <template #actions><router-link to="/home">返回首页</router-link></template>
            </PageHero>
          </transition>
        </router-view>
      </main>

      <!-- 回到顶部按钮 -->
      <button v-show="showBackTop" class="back-top-btn" type="button" @click="scrollToTop" title="回到顶部" aria-label="回到顶部">
        <AppIcon name="ArrowUp" :size="19" />
      </button>
    </div>

    <WorkspaceFinder ref="finder" :groups="visibleNavGroups" :role="userStore.role" />
    <ChatAssistantEdgeHandle v-if="!isAgentChatRoute" :open="chatAssistantStore.visible" @open="handleOpenAssistant" />
    <ChatAssistantDrawer v-if="!isAgentChatRoute" />
  </div>
</template>

<script setup>
import BeijingClock from '@/components/BeijingClock.vue'
import {SYSTEM_NAME,SYSTEM_SHORT_NAME} from '@/utils/systemBrand'
import { computed, ref, watch, onMounted, onBeforeUnmount } from 'vue'
import { useUserStore } from '@/stores/user'
import { useRouter, useRoute } from 'vue-router'
import { useChatAssistantStore } from '@/stores/chatAssistant'
import '@/assets/agent-section.css'
import '@/assets/agent-unified.css'
import ChatAssistantDrawer from '@/components/chat/ChatAssistantDrawer.vue'
import ChatAssistantEdgeHandle from '@/components/chat/ChatAssistantEdgeHandle.vue'
import ChatAssistantLauncher from '@/components/chat/ChatAssistantLauncher.vue'
import WorkspaceFinder from '@/components/WorkspaceFinder.vue'
import { productionDispatch } from '@/utils/workspaceActions.js'
import {
  AGENT_RAIL_COLLAPSED_STORAGE_KEY,
  AGENT_RAIL_COLLAPSED_WIDTH,
  AGENT_RAIL_DEFAULT_WIDTH,
  AGENT_RAIL_MAX_WIDTH,
  AGENT_RAIL_MIN_WIDTH,
  AGENT_RAIL_STORAGE_KEY,
  SIDEBAR_COLLAPSED_WIDTH,
  SIDEBAR_DEFAULT_WIDTH,
  SIDEBAR_MIN_WIDTH,
  SIDEBAR_STORAGE_KEY,
  clampAgentRailWidth,
  clampSidebarWidth,
  maxSidebarWidth,
  readStoredBoolean,
  readStoredSidebarWidth,
  resolveAgentRailDrag,
  resolveSidebarDrag,
  saveStoredBoolean,
  saveStoredSidebarWidth
} from '@/utils/sidebarWidth.js'
import WorkspaceNavigation from '@/components/WorkspaceNavigation.vue'
import AppAccountMenu from '@/components/AppAccountMenu.vue'
import AppBreadcrumbs from '@/components/AppBreadcrumbs.vue'
import {
  HomeFilled,
  Tickets,
  Picture,
  ChatDotRound,
  Operation,
  Checked,
  DocumentAdd,
  DocumentChecked
} from '@element-plus/icons-vue'

const finder = ref(null)
const finderShortcut = /Mac|iPad|iPhone/.test(navigator.platform) ? '⌘ K' : 'Ctrl K'
const userStore = useUserStore()
const chatAssistantStore = useChatAssistantStore()
const router = useRouter()
const route = useRoute()
const hasCapability = name => !name || userStore.capabilities?.[name] === true

const navigationSize = () => window.innerWidth <= 640 ? 'MOBILE' : window.innerWidth <= 1024 ? 'COMPACT' : 'DESKTOP'
const viewportWidth = ref(window.innerWidth)
const navigationRange = ref(navigationSize())
const collapsed = ref(navigationRange.value === 'COMPACT')
const isMobile = computed(() => navigationRange.value === 'MOBILE')
const mobileNavVisible = ref(false)
const sidebarWidth = ref(readStoredSidebarWidth(window.localStorage, SIDEBAR_STORAGE_KEY, SIDEBAR_DEFAULT_WIDTH))
const agentRailWidth = ref(readStoredSidebarWidth(window.localStorage, AGENT_RAIL_STORAGE_KEY, AGENT_RAIL_DEFAULT_WIDTH))
const agentRailCollapsed = ref(readStoredBoolean(window.localStorage, AGENT_RAIL_COLLAPSED_STORAGE_KEY, window.innerWidth < 1050))
const isResizingSidebar = ref(false)
const layoutMainEl = ref(null)
let activeResizePointerId = null
let mainResizeObserver = null
let layoutReflowFrame = 0
let lastObservedMainWidth = 0

function scheduleViewportReflow() {
  if (layoutReflowFrame) cancelAnimationFrame(layoutReflowFrame)
  layoutReflowFrame = requestAnimationFrame(() => {
    layoutReflowFrame = 0
    window.dispatchEvent(new Event('resize'))
  })
}

function handleFullscreenChange() {
  updateNavigationWidth()
  scheduleViewportReflow()
}

const updateNavigationWidth = () => {
  viewportWidth.value = window.innerWidth
  const next = navigationSize()
  if (next === navigationRange.value) return
  navigationRange.value = next
  if (next !== 'MOBILE') collapsed.value = next === 'COMPACT'
  mobileNavVisible.value = false
}
const toggleNavigation = () => {
  if (isMobile.value) mobileNavVisible.value = !mobileNavVisible.value
  else collapsed.value = !collapsed.value
}
watch(() => route.fullPath, () => { mobileNavVisible.value = false })
// Each business destination starts with its title, actions and search controls.
watch(() => route.path, () => {
  document.getElementById('main-content')?.scrollTo({top:0,left:0,behavior:'instant'})
}, {flush:'post'})
const showBackTop = ref(false)
const isAgentChatRoute = computed(() => route.path === '/agent/chat')
const isAgentSection = computed(() => route.path.startsWith('/agent/') && (route.path !== '/agent/model-quotas' || route.query.hub === 'agent'))
const effectiveSidebarWidth = computed(() => clampSidebarWidth(sidebarWidth.value, viewportWidth.value))
const effectiveAgentRailWidth = computed(() => clampAgentRailWidth(agentRailWidth.value, viewportWidth.value))
const canResizeSidebar = computed(() => isAgentSection.value ? viewportWidth.value >= 480 : !isMobile.value)
const activeSidebarWidth = computed(() => isAgentSection.value
  ? (agentRailCollapsed.value ? AGENT_RAIL_COLLAPSED_WIDTH : effectiveAgentRailWidth.value)
  : (collapsed.value ? SIDEBAR_COLLAPSED_WIDTH : effectiveSidebarWidth.value))
const activeSidebarBounds = computed(() => isAgentSection.value
  ? {
      min: AGENT_RAIL_MIN_WIDTH,
      max: maxSidebarWidth(viewportWidth.value, { minWidth: AGENT_RAIL_MIN_WIDTH, maxLimit: AGENT_RAIL_MAX_WIDTH, minMainWidth: 360 })
    }
  : {
      min: SIDEBAR_MIN_WIDTH,
      max: maxSidebarWidth(viewportWidth.value)
    })
const layoutShellStyle = computed(() => ({
  '--sidebar-width': `${collapsed.value ? SIDEBAR_COLLAPSED_WIDTH : effectiveSidebarWidth.value}px`,
  '--agent-rail-width': `${effectiveAgentRailWidth.value}px`,
  '--agent-rail-active-width': `${agentRailCollapsed.value ? AGENT_RAIL_COLLAPSED_WIDTH : effectiveAgentRailWidth.value}px`,
  '--resize-handle-left': `${activeSidebarWidth.value}px`
}))

function onSidebarPointerMove(event) {
  if (!isResizingSidebar.value) return
  if (activeResizePointerId !== null && event.pointerId !== activeResizePointerId) return
  if (isAgentSection.value) {
    const next = resolveAgentRailDrag(event.clientX, viewportWidth.value)
    agentRailCollapsed.value = next.collapsed
    if (!next.collapsed) {
      agentRailWidth.value = next.width
    }
    return
  }
  const next = resolveSidebarDrag(event.clientX, viewportWidth.value)
  collapsed.value = next.collapsed
  if (!next.collapsed) {
    sidebarWidth.value = next.width
  }
}

function stopSidebarResize() {
  if (!isResizingSidebar.value) return
  isResizingSidebar.value = false
  activeResizePointerId = null
  document.body.style.cursor = ''
  document.body.style.userSelect = ''
  window.removeEventListener('pointermove', onSidebarPointerMove)
  window.removeEventListener('pointerup', stopSidebarResize)
  window.removeEventListener('pointercancel', stopSidebarResize)
  if (isAgentSection.value) {
    saveStoredBoolean(window.localStorage, AGENT_RAIL_COLLAPSED_STORAGE_KEY, agentRailCollapsed.value)
    if (!agentRailCollapsed.value) {
      saveStoredSidebarWidth(window.localStorage, AGENT_RAIL_STORAGE_KEY, effectiveAgentRailWidth.value)
    }
  } else if (!collapsed.value) {
    saveStoredSidebarWidth(window.localStorage, SIDEBAR_STORAGE_KEY, effectiveSidebarWidth.value)
  }
}

function startSidebarResize(event) {
  if (!canResizeSidebar.value) return
  if (event.pointerType === 'mouse' && event.button !== 0) return
  event.preventDefault()
  event.currentTarget?.focus?.({ preventScroll: true })
  isResizingSidebar.value = true
  activeResizePointerId = event.pointerId ?? null
  document.body.style.cursor = 'col-resize'
  document.body.style.userSelect = 'none'
  window.addEventListener('pointermove', onSidebarPointerMove)
  window.addEventListener('pointerup', stopSidebarResize)
  window.addEventListener('pointercancel', stopSidebarResize)
}

function resetSidebarWidth() {
  if (!canResizeSidebar.value) return
  if (isAgentSection.value) {
    agentRailCollapsed.value = false
    agentRailWidth.value = AGENT_RAIL_DEFAULT_WIDTH
    saveStoredBoolean(window.localStorage, AGENT_RAIL_COLLAPSED_STORAGE_KEY, false)
    saveStoredSidebarWidth(window.localStorage, AGENT_RAIL_STORAGE_KEY, AGENT_RAIL_DEFAULT_WIDTH)
    return
  }
  collapsed.value = false
  sidebarWidth.value = SIDEBAR_DEFAULT_WIDTH
  saveStoredSidebarWidth(window.localStorage, SIDEBAR_STORAGE_KEY, SIDEBAR_DEFAULT_WIDTH)
}

function handleSidebarResizeKeydown(event) {
  if (!canResizeSidebar.value || event.altKey || event.ctrlKey || event.metaKey) return
  if (event.key === 'Enter' || event.key === '0') {
    event.preventDefault()
    resetSidebarWidth()
    return
  }
  if (!['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) return
  event.preventDefault()
  const step = event.shiftKey ? 48 : 16
  if (isAgentSection.value) {
    const { min, max } = activeSidebarBounds.value
    if (agentRailCollapsed.value && event.key === 'ArrowRight') {
      agentRailCollapsed.value = false
      agentRailWidth.value = min
    } else if (event.key === 'Home') {
      agentRailCollapsed.value = false
      agentRailWidth.value = min
    } else if (event.key === 'End') {
      agentRailCollapsed.value = false
      agentRailWidth.value = max
    } else {
      agentRailCollapsed.value = false
      agentRailWidth.value = clampAgentRailWidth(effectiveAgentRailWidth.value + (event.key === 'ArrowRight' ? step : -step), viewportWidth.value)
    }
    saveStoredBoolean(window.localStorage, AGENT_RAIL_COLLAPSED_STORAGE_KEY, agentRailCollapsed.value)
    saveStoredSidebarWidth(window.localStorage, AGENT_RAIL_STORAGE_KEY, agentRailWidth.value)
    return
  }
  const { min, max } = activeSidebarBounds.value
  if (collapsed.value && event.key === 'ArrowRight') {
    collapsed.value = false
    sidebarWidth.value = min
  } else if (event.key === 'Home') {
    collapsed.value = false
    sidebarWidth.value = min
  } else if (event.key === 'End') {
    collapsed.value = false
    sidebarWidth.value = max
  } else {
    collapsed.value = false
    sidebarWidth.value = clampSidebarWidth(effectiveSidebarWidth.value + (event.key === 'ArrowRight' ? step : -step), viewportWidth.value)
  }
  saveStoredSidebarWidth(window.localStorage, SIDEBAR_STORAGE_KEY, sidebarWidth.value)
}

const isSupervisor = computed(() => ['SUPERVISOR', 'ADMIN'].includes(userStore.role))

const navGroups = [
  {
    key: 'overview',
    label: '运营总览',
    icon: HomeFilled,
    desc: '全局态势',
    items: [
      { path: '/home', label: '首页总览', employeeLabel: '我的工作台', desc: '查看工作台与当前待办' }
    ]
  },
  {
    key: 'inspection',
    label: '检测业务',
    icon: Picture,
    items: [
      { path: '/inspection/tasks', label: '我的任务', desc: '受派检测和复检', inspectorOnly: true },
      { path: '/upload', label: '上传图片', desc: '批量上传原图', detectionEmployeeOnly: true },
      { path: '/inspection/workbench', label: '图片检测', desc: '单图检测与图片文件夹检测入口' }
    ]
  },
  {
    key: 'records',
    label: '记录中心',
    icon: Tickets,
    items: [
      { path: '/inspection/uploads/all', label: '上传记录', desc: '按员工工号查找全部上传记录', supervisorOnly: true },
      { path: '/inspection/uploads/mine', label: '上传记录', desc: '查看本人上传的图片文件夹', inspectorOnly: true },
      { path: '/inspection/history', label: '检测记录', desc: '历史检测结果与明细' },
      { path: '/device-records', label: '设备使用记录', desc: '设备调用与维护记录' }
    ]
  },
  {
    key: 'fieldDispatch',
    label: '产线派单',
    icon: Operation,
    items: Object.values(productionDispatch)
  },
  {
    key: 'approval',
    label: '审批中心',
    icon: Checked,
    items: [
      { path: '/approvals/todos', label: '审批待办', desc: '汇总查看上传批次、检测报告、模型额度与个人资料待办', supervisorOnly: true },
      { path: '/quality/reports', label: '检测报告审批', desc: '审批员工提交的检测报告', supervisorOnly: true },
      { path: '/agent/model-quotas', label: '模型额度审批', desc: '查看用量、预算并审批员工模型额度申请', supervisorOnly: true },
      { path: '/profile-approvals', label: '个人资料审批', desc: '审批员工个人信息修改申请', supervisorOnly: true }
    ]
  },
  {
    key: 'applications',
    label: '我的申请',
    icon: DocumentAdd,
    items: [
      { path: '/quality/reports', label: '我的检测报告', desc: '编写个人草稿并提交主管审批', inspectorOnly: true },
      { path: '/agent/model-quotas', label: '我的模型额度', desc: '查看本人调用用量、个人限额并申请追加', inspectorOnly: true }
    ]
  },
  {
    key: 'agent',
    label: '智能助手',
    icon: ChatDotRound,
    items: [
      { path: '/agent/chat', label: '对话', icon: 'ChatDotRound', desc: '与智能助手对话' },
      { path: '/agent/memory', label: '个人记忆', icon: 'User', advanced: true, desc: '本人记忆与保存设置' },
      { path: '/agent/plugins', label: '内置插件', icon: 'Operation', advanced: true, desc: '查看内置会话插件、工具与 Agent 预设' }
    ]
  },
  {
    key: 'agentCapabilities',
    label: '助手能力',
    icon: Operation,
    advanced: true,
    items: [
      { path: '/agent/skills', label: '技能管理', icon: 'Collection', advanced: true, desc: '经验提炼、安装与审核发布' },
      { path: '/agent/mcp', label: 'MCP 工具', icon: 'Connection', advanced: true, desc: '安装和管理本人 Fetch 工具' },
      { path: '/agent/markets', label: '资源市场', icon: 'Compass', advanced: true, desc: '发现 Agent、MCP 与 Skill' }
    ]
  },
  {
    key: 'agentModels',
    label: '模型与额度配置',
    icon: Tickets,
    advanced: true,
    items: [
      { path: '/agent/model-budgets', label: '企业额度', icon: 'Tickets', advanced: true, desc: '企业用量与供应商核对', supervisorOnly: true },
      { path: '/agent/model-config', label: '模型配置', icon: 'Setting', advanced: true, desc: '版本策略与连接凭证', supervisorOnly: true }
    ]
  },
  {
    key: 'resources',
    label: '资源与模型',
    icon: Operation,
    items: [
      { path: '/models', label: '检测模型管理', employeeLabel: '检测模型目录', desc: '图像检测模型及其版本' },
      { path: '/devices', label: '设备管理', employeeLabel: '设备目录', desc: '图像采集设备' },
      { path: '/employees', label: '人员管理', employeeLabel: '人员目录', desc: '采集、检测、维修人员' },
      { path: '/personal-profile', label: '个人信息', desc: '查看本人资料并申请修改', inspectorOnly: true },
      { path: '/organization', label: '账号与组织', desc: '个人身份与账号关联' }
    ]
  },
  {
    key: 'governance',
    label: '安全与审计',
    icon: DocumentChecked,
    items: [
      { path: '/operations/audit', label: '系统审计日志', desc: '业务变更与交付记录' },
      { path: '/operations/identity', label: '任务归属核对', desc: '历史身份核对与迁移', supervisorOnly: true }
    ]
  }
]

const visibleNavGroups = computed(()=>{
  const supervisor = isSupervisor.value
  return navGroups.map(group=>({...group,items:group.items
    .filter(item=>supervisor ? !item.inspectorOnly : !item.supervisorOnly)
    .filter(item=>supervisor || !item.detectionEmployeeOnly || userStore.identity?.employeeType === 'DETECTION')
    .filter(item=>hasCapability(router.resolve(item.path).meta.requiresCapability))
    .map(item=>!supervisor && item.employeeLabel ? {...item,label:item.employeeLabel} : item)
  })).filter(group=>group.items.length)
})
const sidebarNavGroups = computed(() => visibleNavGroups.value
  .filter(group => !group.advanced)
  .map(group => group.key === 'agent'
    ? { ...group, items: group.items.filter(item => !item.advanced).map(item => item.path === '/agent/chat' ? { ...item, label: '智能助手' } : item) }
    : group))
const agentItems = computed(() => visibleNavGroups.value
  .filter(group => ['agent', 'agentCapabilities', 'agentModels'].includes(group.key))
  .flatMap(group => group.items))
const agentNavigation = computed(() => {
  const byPath = new Map(visibleNavGroups.value.flatMap(group => group.items).map(item => [item.path, item]))
  const pick = (path, label, icon, alwaysAllow = false, query = undefined) => {
    const found = byPath.get(path)
    if (!found && !alwaysAllow) return null
    return { path, label: label || found?.label || path, icon: icon || found?.icon || 'Operation', query }
  }
  const providers = [
    pick('/agent/model-config', '供应商', 'Key')
  ].filter(Boolean)
  const core = [
    pick('/agent/mcp', 'MCP 工具', 'Connection'),
    pick('/agent/skills', '技能管理', 'Collection'),
    pick('/agent/plugins', '插件', 'Operation'),
    pick('/agent/memory', '个人记忆', 'Document'),
    pick('/agent/chat', '会话', 'ChatDotRound'),
    pick('/agent/model-quotas', '用量统计', 'DataAnalysis', false, { hub: 'agent' })
  ].filter(Boolean)
  const extra = [
    pick('/agent/trace', '执行记录', 'Tickets', true),
    pick('/agent/actions', '操作确认', 'Finished', true),
    pick('/agent/model-budgets', '企业额度', 'Cpu')
  ].filter(Boolean)
  return { providers, core, extra }
})
const agentProviderNavigation = computed(() => agentNavigation.value.providers)
const agentCoreNavigation = computed(() => agentNavigation.value.core)
const agentExtraNavigation = computed(() => agentNavigation.value.extra)
const menuTitleMap = computed(() => Object.fromEntries(visibleNavGroups.value
  .flatMap(group => group.items.map(item => [item.path, { ...item, group: group.label }]))))

const activeMenu = computed(() => {
  const path = route.path
  const tab = route.query.tab ? String(route.query.tab) : ''
  if (path === '/detection' && tab) {
    const legacyMap = {
      workspace: '/inspection/workbench',
      history: '/inspection/history'
    }
    return legacyMap[tab] || '/inspection/workbench'
  }
  if (path === '/detection') return '/inspection/workbench'
  if (path.startsWith('/inspection/')) return path
  if (path.startsWith('/quality/')) return path
  if (path === '/device-records') return '/device-records'
  if (path.startsWith('/devices')) return '/devices'
  if (path.startsWith('/employees')) return '/employees'
  if (path.startsWith('/models')) return '/models'
  return path
})

const currentNavItem = computed(() => menuTitleMap.value[activeMenu.value])
const currentPageTitle = computed(() => (route.meta.parent ? route.meta.title : currentNavItem.value?.label) || route.meta.title || '数据总览')
const accountPresentation = computed(() => {
  if(userStore.role==='SUPERVISOR')return {role:'企业主管',scope:'企业业务',workspace:'企业质量工作空间',description:'查看企业任务，安排复检与处置'}
  if(['INSPECTOR','OPERATOR'].includes(userStore.role))return {role:({DETECTION:'检测员工',COLLECTION:'采集员工',MAINTENANCE:'维修员工'})[userStore.identity?.employeeType]||'业务员工',scope:'本人及分派任务',workspace:'我的检测工作空间',description:'查看本人及分派任务，跟进检测结果'}
  return {role:userStore.role==='ADMIN'?'管理员':'角色尚未确认',scope:'按账号授权范围',workspace:'当前账号工作空间',description:'资料范围和可用操作以当前账号授权为准'}
})

// 面包屑导航
const breadcrumbs = computed(() => {
  const crumbs = [{ label: '首页', path: '/home' }]
  const meta = route.meta
  if (route.path === '/home') return []
  if (meta.parent) {
    const parent=menuTitleMap.value[meta.parentPath] || Object.values(menuTitleMap.value).find(item=>item.label===meta.parent)
    if(parent?.group)crumbs.push({label:parent.group})
    crumbs.push({label:parent?.label||meta.parent,path:meta.parentPath||parent?.path})
    if(meta.title&&meta.title!==meta.parent)crumbs.push({label:meta.title})
    return crumbs
  }
  if (currentNavItem.value) {
    crumbs.push({ label: currentNavItem.value.group })
    crumbs.push({ label: currentNavItem.value.label })
    return crumbs
  }
  if (meta.title && meta.title !== meta.parent) {
    crumbs.push({ label: meta.title })
  }
  return crumbs.length > 1 ? crumbs : []
})

const handleLogout = () => {
  userStore.logout()
  router.push('/login')
}

const handleOpenAssistant = () => {
  chatAssistantStore.open()
}

// 回到顶部
function handleScroll() {
  const main = document.querySelector('.layout-content')
  if (main) {
    showBackTop.value = main.scrollTop > 300
  }
}

function scrollToTop() {
  const main = document.querySelector('.layout-content')
  if (main) {
    main.scrollTo({ top: 0, behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth' })
  }
}

function skipToMainContent() {
  const main = document.querySelector('.layout-content')
  const mainContent = document.getElementById('main-content')
  if (!main || !mainContent) return
  mainContent.focus({ preventScroll: true })
  main.scrollTo({ top: 0, behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth' })
}

onMounted(() => {
  window.addEventListener('resize', updateNavigationWidth)
  document.addEventListener('fullscreenchange', handleFullscreenChange)
  document.addEventListener('webkitfullscreenchange', handleFullscreenChange)
  if (typeof ResizeObserver !== 'undefined' && layoutMainEl.value) {
    lastObservedMainWidth = Math.round(layoutMainEl.value.getBoundingClientRect().width)
    mainResizeObserver = new ResizeObserver(entries => {
      const nextWidth = Math.round(entries[0]?.contentRect?.width || 0)
      if (!nextWidth || nextWidth === lastObservedMainWidth) return
      lastObservedMainWidth = nextWidth
      scheduleViewportReflow()
    })
    mainResizeObserver.observe(layoutMainEl.value)
  }
  const main = document.querySelector('.layout-content')
  if (main) main.addEventListener('scroll', handleScroll, { passive: true })
})

onBeforeUnmount(() => {
  stopSidebarResize()
  if (layoutReflowFrame) {
    cancelAnimationFrame(layoutReflowFrame)
    layoutReflowFrame = 0
  }
  mainResizeObserver?.disconnect()
  mainResizeObserver = null
  window.removeEventListener('resize', updateNavigationWidth)
  document.removeEventListener('fullscreenchange', handleFullscreenChange)
  document.removeEventListener('webkitfullscreenchange', handleFullscreenChange)
  const main = document.querySelector('.layout-content')
  if (main) main.removeEventListener('scroll', handleScroll)
})
</script>

<style scoped>
.layout-shell { position:relative; display:grid; grid-template-columns:var(--sidebar-width, 276px) minmax(0,1fr); width:100%; max-width:100vw; height:100vh; height:100dvh; overflow:hidden; background:var(--app-bg); transition:grid-template-columns var(--app-transition-base); }
.layout-shell.sidebar-collapsed { grid-template-columns:68px minmax(0,1fr); }
.layout-shell.is-resizing-sidebar { transition:none; user-select:none; }
.sidebar-resize-handle { position:absolute; top:0; bottom:0; left:calc(var(--resize-handle-left, 276px) - 5px); width:10px; z-index:25; display:flex; align-items:center; justify-content:center; cursor:col-resize; touch-action:none; outline:none; }
.sidebar-resize-handle::before { content:''; position:absolute; top:0; bottom:0; left:50%; width:2px; transform:translateX(-50%); background:transparent; transition:background-color .16s ease; }
.sidebar-resize-grip { width:4px; height:36px; border-radius:999px; background:transparent; transition:background-color .16s ease,transform .16s ease; }
.sidebar-resize-handle:hover::before,.sidebar-resize-handle.is-dragging::before,.sidebar-resize-handle:focus-visible::before { background:var(--app-primary); }
.sidebar-resize-handle:hover .sidebar-resize-grip,.sidebar-resize-handle.is-dragging .sidebar-resize-grip,.sidebar-resize-handle:focus-visible .sidebar-resize-grip { background:var(--app-primary); }
.sidebar-resize-handle.is-dragging .sidebar-resize-grip { transform:scaleY(1.18); }
.sidebar-resize-handle:focus-visible { outline:2px solid var(--app-primary); outline-offset:-2px; border-radius:4px; }
.layout-sidebar { display:flex; flex-direction:column; height:100%; min-height:0; padding:16px 12px 14px; overflow-y:auto; overflow-x:hidden; --nav-label:var(--app-text-secondary); --nav-muted:var(--app-text-muted); --nav-hover:var(--app-surface-muted);
  --nav-selected:var(--app-primary-soft); --nav-accent:var(--app-primary);
  background:white; border:0; border-right:1px solid var(--app-border); border-radius:0; box-shadow:none; }
.layout-sidebar::before { content:none; }
.brand-block { display:flex; align-items:center; gap:10px; min-height:42px; padding:0 6px; margin-bottom:14px; }
.brand-mark { display:grid; place-items:center; flex:0 0 34px; height:34px; padding:0; border:0; border-radius:9px; color:white; background:transparent; cursor:pointer; }
.brand-mark:hover { box-shadow:0 0 0 2px var(--nav-accent); }
.brand-mark:focus-visible { outline:2px solid var(--nav-accent); }
.brand-text { min-width:0; overflow:hidden; white-space:nowrap; }
.brand-title { font-size:19px; font-weight:650; letter-spacing:-.02em; color:var(--app-text); }
.sidebar-collapsed .brand-block { justify-content:center; padding:0; }
.sidebar-collapsed .layout-sidebar { padding-inline:7px; }
.layout-main { display:flex; flex-direction:column; position:relative; min-width:0; min-height:0; overflow:hidden; }
.layout-header { display:grid; grid-template-columns:minmax(0,1fr) auto; align-items:center; flex:0 0 auto; min-height:64px; padding:8px var(--app-page-gutter); gap:14px; background:var(--app-surface); border-bottom:1px solid var(--app-border); }
.header-left,.header-actions { display:flex; align-items:center; gap:12px; min-width:0; }
.header-actions { flex:0 0 auto; }
.collapse-btn { display:grid; place-items:center; flex:0 0 34px; width:34px; height:34px; border:0; border-radius:6px; padding:0; color:var(--app-text-muted); background:transparent; cursor:pointer; }
.collapse-btn:hover { background:var(--app-surface-hover); color:var(--app-text); }
.header-caption { display:none; }
.header-title { margin:0; color:var(--app-text-secondary); font-size:19px; font-weight:550; }
.workspace-scope { display:inline-flex; align-items:center; gap:6px; padding-right:12px; border-right:1px solid var(--app-border); font-size:17px; color:var(--app-text-muted); white-space:nowrap; }
.assistant-entry-link { display:inline-flex; align-items:center; gap:7px; padding:6px 10px; border:1px solid var(--app-border); border-radius:6px; font-size:16px; font-weight:550; color:var(--app-text-secondary); background:white; white-space:nowrap; }
.assistant-entry-link:hover { color:var(--app-primary); background:var(--app-primary-soft); border-color:var(--app-border-focus); }
.layout-content { flex:1; min-width:0; min-height:0; padding:22px var(--app-page-gutter) 64px; overflow-y:auto; overscroll-behavior-y:contain; scroll-behavior:smooth; scrollbar-gutter:stable; }
.layout-content:focus { outline:none; }
.layout-content:focus-visible { outline:2px solid var(--app-primary); outline-offset:-2px; }
.is-agent-workspace .layout-content,.is-trace-workspace .layout-content { padding:0; overflow:hidden; }
.back-top-btn { display:grid; place-items:center; position:absolute; bottom:82px; right:24px; width:36px; height:36px; border:1px solid var(--app-border); border-radius:9px; background:white; color:var(--app-text-secondary); box-shadow:var(--app-shadow-sm); cursor:pointer; }
.back-top-btn:hover { background:var(--app-primary-soft); color:var(--app-primary); }
@media(max-width:1100px) { .workspace-scope { display:none; } .header-actions { gap:8px; } }
@media (min-width:641px) and (max-width:960px) {
  .layout-header { grid-template-columns:minmax(0,1fr) auto; gap:3px 12px; }
  .layout-header > .header-actions { grid-column:2; grid-row:1; }
}
@media (max-width: 640px) {
  .layout-shell,.layout-shell.sidebar-collapsed { grid-template-columns:minmax(0,1fr); }
  .layout-sidebar { display:none; }
  .layout-header { grid-template-columns:minmax(0,1fr) auto; min-height:54px; padding:9px 14px; gap:6px 8px; }
  .header-left { grid-column:1; grid-row:1; gap:8px; }
  .header-actions { grid-column:2; grid-row:1; gap:4px; }
  .assistant-entry-link { padding:6px; width:30px; height:30px; justify-content:center; }
  .assistant-entry-link > span { display:none; }
  .layout-content { padding:22px 16px 78px; }
  .is-agent-workspace .layout-content,.is-trace-workspace .layout-content { padding:0; }
  .back-top-btn { bottom:78px; right:20px; }
}
@media(prefers-reduced-motion:reduce) { .layout-shell,.brand-mark { transition:none; } .brand-mark:hover { transform:none; } .layout-content { scroll-behavior:auto; } }
.sidebar-finder,.mobile-find,.rail-find {font:inherit;cursor:pointer;color:var(--app-text-secondary);border:1px solid var(--app-border);background:var(--app-surface-muted);border-radius:8px}
.sidebar-finder {display:flex;align-items:center;gap:10px;padding:10px 12px;margin:0 2px 14px;font-size:17px;text-align:left;min-width:0;overflow:hidden}
.sidebar-finder > span {min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.sidebar-finder kbd {flex-shrink:0;margin-left:auto;padding:2px 7px;border:1px solid var(--app-border);border-radius:4px;font:14.5px/1.45 system-ui;background:white}
.mobile-find,.rail-find {display:grid;place-items:center;min-width:34px;min-height:36px}
.rail-find {flex-shrink:0;padding:6px;gap:3px}
.rail-find span,.rail-item-name {display:none}
.sidebar-collapsed .sidebar-finder {justify-content:center;padding:9px 0}
:is(.rail-find,.sidebar-finder,.mobile-find):hover {color:var(--app-primary);border-color:var(--app-border-focus)}
:is(.rail-find,.sidebar-finder,.mobile-find):focus-visible {outline:2px solid var(--app-primary);outline-offset:2px}
.agent-rail-head {display:flex;align-items:center;justify-content:center;gap:9px;width:100%}
.agent-rail-title,.agent-rail-group-label,.agent-rail-foot-link span {display:none}
.agent-rail-divider {height:1px;width:100%;margin:5px 0;background:#e5e7eb}
.agent-rail-footer {display:flex;flex-direction:column;gap:4px;width:100%;padding-top:8px;border-top:1px solid #e5e7eb}
.agent-rail-foot-link {display:grid;place-items:center;min-height:34px;border-radius:8px;color:#52525b;text-decoration:none;font-size:13px;font-weight:500;transition:background-color .14s ease,color .14s ease}
.agent-rail-foot-link:hover,.agent-rail-foot-link.selected {background:#e8eaef;color:#18181b}
.agent-rail-expanded .agent-app-rail {align-items:stretch;gap:6px;padding:14px 10px 12px}
.agent-rail-expanded .agent-rail-head {justify-content:flex-start;padding:2px 6px 6px}
.agent-rail-expanded .agent-app-rail .agent-rail-brand {margin-bottom:0;width:30px;height:30px;border-radius:8px;font-size:16px}
.agent-rail-expanded .agent-rail-title {display:inline;font-size:15px;font-weight:700;color:#18181b;letter-spacing:-.01em;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.agent-rail-expanded .agent-app-rail :deep(.app-account-menu) {align-self:center;margin-top:2px}
.agent-rail-expanded .agent-rail-group-label {display:block;padding:6px 10px 2px;font-size:11.5px;font-weight:600;color:#71717a;letter-spacing:.02em;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.agent-rail-expanded .rail-find,.agent-rail-expanded .agent-rail-link {display:flex;align-items:center;justify-content:flex-start;gap:9px;padding:7px 10px;width:100%;min-height:36px;height:auto;border-radius:8px;box-sizing:border-box;font-size:14px}
.agent-rail-expanded .rail-find span,.agent-rail-expanded .rail-item-name {display:inline;font-size:13.5px;font-weight:500;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.agent-rail-expanded .agent-rail-links {gap:2px}
.agent-rail-expanded .agent-rail-foot-link {display:inline-flex;align-items:center;justify-content:center;gap:6px;padding:6px 10px;width:100%}
.agent-rail-expanded .agent-rail-foot-link span {display:inline;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
</style>
