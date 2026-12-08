import { createRouter, createWebHashHistory } from 'vue-router'
import {systemPageTitle} from '../utils/systemBrand'
import { legacyTraceHistory, productionDispatch } from '../utils/workspaceActions.js'
import { useUserStore } from '../stores/user'
import { recordNavigationFailure, clearNavigationFailure } from '../utils/navigationFeedback'

const routes = [
  {
    path: '/',
    component: () => import('../layout/index.vue'),
    redirect: '/login',
    meta: { requiresAuth: true },
    children: [
      {
        path: '/home',
        name: 'home',
        component: () => import('../views/Home.vue'),
        meta: { title: '首页总览', icon: 'HomeFilled' }
      },
      {
        path: 'upload',
        name: 'upload',
        component: () => import('../views/ImageUpload.vue'),
        meta: { title: '图片上传', requiresAuth: true, icon: 'Upload' }
      },
      {
        path: 'detection',
        name: 'detection',
        component: () => import('../views/ImageDetection.vue'),
        meta: { title: '图像检测', requiresAuth: true, hidden: true, detectionTab: 'workspace' }
      },
      {
        path: 'inspection/uploads', name: 'imageUploadRecords',
        component: () => import('../views/FolderTaskBoard.vue'),
        beforeEnter: to => {
          const { scope, ...query } = to.query
          const mine = scope === 'mine' || (scope !== 'team' && useUserStore().role !== 'SUPERVISOR')
          return { name: mine ? 'myUploadRecords' : 'allUploadRecords', query, hash: to.hash, replace: true }
        },
        meta: { title: '图片上传记录', requiresAuth: true }
      },
      {
        path: 'inspection/uploads/dispatch', name: 'awaitingDetectionDispatch',
        component: () => import('../views/FolderTaskBoard.vue'),
        meta: { title:productionDispatch.detection.label, requiresAuth:true, supervisorOnly:true, uploadScope:'team', awaitingDispatch:true }
      },
      {
        path: 'inspection/uploads/mine', name: 'myUploadRecords',
        component: () => import('../views/FolderTaskBoard.vue'),
        meta: { title: '我的上传记录', requiresAuth: true, uploadScope: 'mine' }
      },
      {
        path: 'inspection/uploads/all', name: 'allUploadRecords',
        component: () => import('../views/FolderTaskBoard.vue'),
        meta: { title: '全部上传记录', requiresAuth: true, uploadScope: 'team' }
      },
      {
        path: 'inspection/uploads/recent',
        redirect: to => ({ path: '/inspection/uploads', query: to.query, hash: to.hash })
      },
      {
        path: 'inspection/tasks', name: 'folderTaskBoard',
        component: () => import('../views/FolderTaskBoard.vue'),
        meta: { title: '任务总表', requiresAuth: true }
      },
      {
        path: 'inspection/tasks/detection',
        redirect: to => ({ path: '/inspection/tasks', query: to.query, hash: to.hash })
      },
      {
        path: 'inspection/tasks/verification', name: 'supervisorVerificationTasks',
        component: () => import('../views/FolderTaskBoard.vue'),
        meta: { title: productionDispatch.verification.label, requiresAuth: true, supervisorOnly: true, taskList: 'verification' }
      },
      {
        path: 'inspection/applications', name: 'detectionApplicationHistory',
        component: () => import('../views/inspection/DetectionApplicationHistory.vue'),
        meta: { title: '任务申请审批', requiresAuth: true, supervisorOnly: true }
      },
      {
        path: 'inspection/my-applications', name: 'myDetectionApplications',
        component: () => import('../views/inspection/MyDetectionApplications.vue'),
        meta: { title: '我的任务申请', requiresAuth: true }
      },
      {
        path: 'inspection/historical-ledger', name: 'historicalDetectionLedger',
        component: () => import('../views/inspection/HistoricalDetectionLedger.vue'),
        meta: { title: '历史检测记录', employeeTitle: '历史检测记录', requiresAuth: true }
      },
      {
        path: 'inspection/workbench',
        name: 'inspectionWorkbench',
        component: () => import('../views/ImageDetection.vue'),
        meta: { title: '图片检测', requiresAuth: true, detectionTab: 'workspace' }
      },
      {
        path: 'inspection/history',
        name: 'inspectionHistory',
        component: () => import('../views/FolderTaskBoard.vue'),
        meta: { title: '检测记录', requiresAuth: true, uploadScope: 'team', historyLedger: true }
      },
      {
        path: 'quality/queue',
        name: 'legacyQualityQueue',
        meta: { requiresAuth: true, hidden: true }
      },
      {
        path: 'quality/reports',
        name: 'qualityReports',
        component: () => import('../views/QualityReports.vue'),
        meta: { title: '报告与审批', requiresAuth: true }
      },
      {
        path: 'quality/work-order-trace',
        name: 'workOrderTrace',
        redirect: to => legacyTraceHistory('work-order-trace', to.query)
      },
      {
        path: 'quality/batch-trace',
        name: 'batchTrace',
        redirect: to => legacyTraceHistory('batch-trace', to.query)
      },
      {
        path: 'devices',
        name: 'devices',
        component: () => import('../views/device/DeviceList.vue'),
        meta: { title: '设备管理', employeeTitle: '设备目录', requiresAuth: true, icon: 'Monitor' }
      },
      {
        path: 'devices/add',
        name: 'deviceAdd',
        component: () => import('../views/device/DeviceForm.vue'),
        meta: { title: '新增设备', requiresAuth: true, supervisorOnly: true, parent: '设备管理', parentPath: '/devices' }
      },
      {
        path: 'devices/:id',
        name: 'deviceDetail',
        component: () => import('../views/device/DeviceDetail.vue'),
        meta: { title: '设备详情', requiresAuth: true, parent: '设备管理', parentPath: '/devices' }
      },
      {
        path: 'devices/edit/:id',
        name: 'deviceEdit',
        component: () => import('../views/device/DeviceForm.vue'),
        meta: { title: '编辑设备', requiresAuth: true, supervisorOnly: true, parent: '设备管理', parentPath: '/devices' }
      },
      {
        path: 'personal-profile',
        name: 'personalProfile',
        component: () => import('../views/employee/PersonalProfile.vue'),
        meta: { title: '个人信息', requiresAuth: true, inspectorOnly: true, icon: 'User' }
      },
      {
        path: 'approvals/todos',
        name: 'approvalTodos',
        component: () => import('../views/ApprovalTodos.vue'),
        meta: { title: '审批待办', requiresAuth: true, supervisorOnly: true, icon: 'DocumentChecked' }
      },
      {
        path: 'profile-approvals',
        name: 'profileApprovals',
        component: () => import('../views/employee/PersonalProfile.vue'),
        meta: { title: '个人资料审批', requiresAuth: true, supervisorOnly: true, icon: 'User' }
      },
      {
        path: 'personnel',
        redirect: '/employees'
      },
      {
        path: 'employees',
        name: 'employees',
        component: () => import('../views/employee/EmployeeList.vue'),
        meta: { title: '人员管理', employeeTitle: '人员目录', requiresAuth: true, icon: 'User' }
      },
      {
        path: 'employees/add',
        name: 'employeeAdd',
        component: () => import('../views/employee/EmployeeForm.vue'),
        meta: { title: '新增人员', requiresAuth: true, supervisorOnly: true, parent: '人员管理', parentPath: '/employees' }
      },
      {
        path: 'organization',
        name: 'organization',
        component: () => import('../views/Organization.vue'),
        meta: { title: '账号与组织', requiresAuth: true, icon: 'User' }
      },
      {
        path: 'employees/:id',
        name: 'employeeDetail',
        component: () => import('../views/employee/EmployeeDetail.vue'),
        meta: { title: '人员详情', requiresAuth: true, parent: '人员管理', parentPath: '/employees' }
      },
      {
        path: 'employees/edit/:id',
        name: 'employeeEdit',
        component: () => import('../views/employee/EmployeeForm.vue'),
        meta: { title: '编辑人员', requiresAuth: true, supervisorOnly: true, parent: '人员管理', parentPath: '/employees' }
      },
      {
        path: 'models',
        name: 'models',
        component: () => import('../views/ModelList.vue'),
        meta: { title: '模型管理', employeeTitle: '检测模型目录', requiresAuth: true, icon: 'Tickets' }
      },
      {
        path: 'models/add',
        alias: '/models/upload',
        name: 'modelAdd',
        component: () => import('../views/ModelAdd.vue'),
        meta: { title: '添加模型', requiresAuth: true, supervisorOnly:true, parent: '模型管理', parentPath: '/models' }
      },
      {
        path: 'device-records',
        name: 'deviceRecords',
        component: () => import('../views/device/DeviceUsageRecordList.vue'),
        meta: { title: '设备使用记录', requiresAuth: true, icon: 'DocumentCopy' }
      },
      {
        path: 'agent/chat',
        name: 'agentChat',
        component: () => import('../views/AgentChat.vue'),
        meta: { title: '智能对话助手', requiresAuth: true, icon: 'Operation' }
      },
      {
        path: 'agent/trace',
        name: 'agentTrace',
        component: () => import('../views/AgentTrace.vue'),
        meta: { title: 'Agent 执行记录', requiresAuth: true, icon: 'Operation' }
      },
      {
        path: 'agent/actions',
        name: 'agentActions',
        component: () => import('../views/AgentActions.vue'),
        meta: { title: '助手操作确认', requiresAuth: true, icon: 'Operation' }
      },
      {
        path: 'agent/skills', name: 'agentSkills', component: () => import('../views/AgentSkills.vue'),
        meta: { title: '技能管理', requiresAuth: true, icon: 'Operation' }
      },
      {
        path: 'agent/markets', name: 'agentMarkets', component: () => import('../views/AgentMarkets.vue'),
        meta: { title: '资源市场', requiresAuth: true, icon: 'Operation' }
      },
      {path:'agent/model-quotas',name:'agentLlmManagement',component:()=>import('../views/AgentLlmManagement.vue'),meta:{title:'模型额度审批',requiresAuth:true}},
      {path:'agent/model-budgets',name:'agentModelBudgets',component:()=>import('../views/AgentModelBudgets.vue'),meta:{title:'企业模型额度',requiresAuth:true,supervisorOnly:true}},
      {path:'agent/model-config',name:'agentModelConfig',component:()=>import('../views/AgentModelConfig.vue'),meta:{title:'Agent 模型配置',requiresAuth:true,supervisorOnly:true,requiresCapability:'agentModelConfig'}},
      {path:'operations/identity',name:'detectionIdentity',component:()=>import('../views/DetectionIdentity.vue'),meta:{title:'任务归属核对',requiresAuth:true,supervisorOnly:true,requiresCapability:'detectionIdentity'}},
      {path:'operations/audit',name:'operationsAudit',component:()=>import('../views/OperationsAudit.vue'),meta:{title:'系统审计日志',requiresAuth:true}},
      {
        path: 'operations/collection-dispatch',
        name: 'collectionDispatch',
        component: () => import('../views/operations/FieldDispatchBoard.vue'),
        meta: { title: productionDispatch.collection.label, requiresAuth: true, supervisorOnly: true, dispatchType: 'COLLECTION' }
      },
      {
        path: 'operations/maintenance-dispatch',
        name: 'maintenanceDispatch',
        component: () => import('../views/operations/FieldDispatchBoard.vue'),
        meta: { title: productionDispatch.maintenance.label, requiresAuth: true, supervisorOnly: true, dispatchType: 'MAINTENANCE' }
      },
      {path:'agent/memory',name:'agentMemory',component:()=>import('../views/AgentMemory.vue'),meta:{title:'个人记忆',requiresAuth:true}},
      {path:'agent/plugins',name:'agentPlugins',component:()=>import('../views/AgentPlugins.vue'),meta:{title:'内置插件',requiresAuth:true,icon:'Operation'}},
      { path:'agent/mcp',name:'agentMcp',component:()=>import('../views/AgentMcp.vue'),meta:{title:'MCP 工具',requiresAuth:true,icon:'Operation'} },
      {
        path: 'test-upload',
        name: 'testUpload',
        component: () => import('../views/TestUpload.vue'),
        meta: { title: '兼容上传诊断', requiresAuth: true, hidden: true }
      },
      {
        path: '/:pathMatch(.*)*',
        name: 'notFound',
        component: () => import('../views/NotFound.vue'),
        meta: { title: '页面未找到', hidden: true }
      }
    ]
  },
  {
    path: '/login',
    name: 'login',
    component: () => import('../views/Login.vue'),
    meta: { title: '登录', requiresAuth: false }
  }
]

const router = createRouter({
  history: createWebHashHistory(import.meta.env.BASE_URL),
  routes
})

const detectionTabTitles = {
  workspace: '图片检测',
  history: '检测记录'
}

// 页面加载进度条
let progressTimer = null
let progressFadeTimer = null
let progressResetTimer = null
function clearProgressTimers() {
  clearInterval(progressTimer)
  clearTimeout(progressFadeTimer)
  clearTimeout(progressResetTimer)
}
function startProgress() {
  clearProgressTimers()
  const bar = document.getElementById('nprogress-bar')
  if (!bar) return
  bar.style.width = '0%'
  bar.style.opacity = '1'
  let width = 0
  progressTimer = setInterval(() => {
    if (width >= 70) { clearInterval(progressTimer); return }
    width += (70 - width) * 0.15 + 2
    bar.style.width = `${Math.min(width, 70)}%`
  }, 120)
}
function finishProgress() {
  clearProgressTimers()
  const bar = document.getElementById('nprogress-bar')
  if (!bar) return
  bar.style.width = '100%'
  progressFadeTimer = setTimeout(() => { bar.style.opacity = '0' }, 200)
  progressResetTimer = setTimeout(() => { bar.style.width = '0%' }, 400)
}

router.beforeEach(async (to, from, next) => {
  const userStore = useUserStore()
  const detectionTitle = to.path === '/detection' ? detectionTabTitles[String(to.query.tab || 'workspace')] : ''

  if (to.meta.requiresAuth && !userStore.isAuthenticated) {
    const authenticated = userStore.hasCheckedAuth ? false : await userStore.checkAuth()
    if (!authenticated) {
      next({ name: 'login', query: { redirect: to.fullPath } })
      return
    }
  }

  const supervisor = ['SUPERVISOR','ADMIN'].includes(userStore.role)
  document.title = systemPageTitle(detectionTitle || (!supervisor && to.meta.employeeTitle) || to.meta.title)
  const tab = to.query.tab || to.meta.detectionTab
  const history = to.meta.detectionTab && legacyTraceHistory(tab, to.query)
  if (history) {
    next({ ...history, replace: true })
    return
  }
  if (to.path === '/detection' && tab === 'history') {
    const { tab: _ignored, ...query } = to.query
    next({ path: '/inspection/history', query, hash: to.hash, replace: true })
    return
  }
  if (to.name === 'legacyQualityQueue' || (to.path === '/detection' && tab === 'quality')) {
    const query = supervisor ? {} : { inbox: '1', kind: 'verification' }
    if (typeof to.query.keyword === 'string') query.keyword = to.query.keyword
    next({ name: supervisor ? 'supervisorVerificationTasks' : 'folderTaskBoard', query, replace: true })
    return
  }
  const taskId = to.query.taskId
  if (to.meta.detectionTab && tab === 'workspace' && typeof taskId === 'string' && /^[A-Za-z0-9_-]{1,128}$/.test(taskId)) {
    const action = ['images', 'review', 'assign'].includes(to.query.boardAction) ? to.query.boardAction : 'trace'
    next({ path: action === 'images' ? '/inspection/uploads/all' : '/inspection/tasks',
      query: { keyword: taskId, taskId, boardAction: action }, replace: true })
    return
  }
  if (to.meta.supervisorOnly && !supervisor) {
    next({name:'home'})
    return
  }
  if (to.meta.inspectorOnly && supervisor) {
    next({name:'profileApprovals'})
    return
  }
  if (from.name) startProgress()
  next()
})

router.afterEach((to, from, failure) => {
  finishProgress()
  if (!failure) clearNavigationFailure()
  if (failure && from.meta?.title) document.title = systemPageTitle(from.meta.title)
})

router.onError((error, to, from) => {
  finishProgress()
  if (from?.meta?.title) document.title = systemPageTitle(from.meta.title)
  recordNavigationFailure(to, error)
})

export default router
