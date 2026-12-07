import { productionDispatch } from './workspaceActions.js'

// Presentation metadata only: route guards and API permissions remain authoritative.
const sections = [
  ...Object.values(productionDispatch).map(({path, label, icon}) => [path, label, icon, '产线派单']),
  ['/approvals/todos', '审批待办', 'DocumentChecked', '审批中心'],
  ['/inspection/applications', '任务申请审批', 'DocumentChecked', '审批中心'],
  ['/inspection/my-applications', '我的任务申请', 'DocumentAdd', '我的申请'],
  ['/quality/reports', '检测报告审批', 'DocumentChecked', '审批中心'],
  ['/profile-approvals', '个人资料审批', 'User', '审批中心'],
  ['/personal-profile', '个人信息', 'User', '资源与模型'],
  ['/inspection/tasks', '任务列表', 'Tickets', '检测业务'],
  ['/inspection/uploads', '图片上传记录', 'FolderOpened', '检测业务'],
  ['/inspection/history', '检测记录', 'DocumentCopy', '检测业务'],
  ['/inspection', '检测工作台', 'Picture', '检测业务'],
  ['/device-records', '设备使用记录', 'DocumentCopy', '资源与模型'],
  ['/devices', '设备管理', 'Monitor', '资源与模型'],
  ['/employees', '人员管理', 'User', '资源与模型'],
  ['/organization', '账号与组织', 'User', '资源与模型'],
  ['/models', '检测模型管理', 'Tickets', '资源与模型'],
  ['/operations/identity', '任务归属核对', 'Key', '安全与审计'],
  ['/operations/audit', '系统审计日志', 'DocumentChecked', '安全与审计'],
  ['/agent/chat', '智能对话', 'ChatDotRound', '智能助手'],
  ['/agent/trace', '执行记录', 'Connection', '智能助手'],
  ['/agent/actions', '操作确认', 'CircleCheck', '智能助手'],
  ['/agent/skills', '技能管理', 'DocumentCopy', '智能助手'],
  ['/agent/markets', '资源市场', 'Search', '智能助手'],
  ['/agent/memory', '个人记忆', 'Collection', '智能助手'],
  ['/agent/plugins', '内置插件', 'Operation', '智能助手'],
  ['/agent/mcp', 'MCP 工具', 'Operation', '智能助手'],
  ['/agent/model-config', '模型配置', 'Tickets', '智能助手'],
  ['/agent/model-quotas', '模型额度审批', 'Cpu', '审批中心'],
  ['/agent/model-budgets', '企业模型额度', 'DataAnalysis', '智能助手'],
  ['/upload', '图片上传', 'Upload', '检测业务'],
  ['/home', '首页总览', 'DataAnalysis', '工作空间'],
  ['/test-upload', '上传诊断', 'Upload', '诊断工具']
]

export const detectionPresentation = {
  workspace: { title: '图片检测', icon: 'Picture', description: '支持单图检测、双模型对比，并可快速跳转图片文件夹检测。' },
  history: { title: '检测记录', icon: 'DocumentCopy', description: '按任务编号（如 JC-294）查找检测记录，查看原图、标注和复检结论。' }
}

export function pagePresentation(route) {
  const tab = String(route.query?.tab || route.meta?.detectionTab || 'workspace')
  if (route.path === '/detection' || route.meta?.detectionTab) {
    return { group: '检测与复检', ...(detectionPresentation[tab] || detectionPresentation.workspace) }
  }
  if (route.path === '/agent/model-quotas' && route.query?.hub === 'agent') {
    return { title: '用量统计', icon: 'DataAnalysis', group: '智能助手' }
  }
  const entry = sections.find(([path]) => route.path === path || route.path.startsWith(path + '/'))
  return entry ? { title: route.meta?.title || entry[1], icon: entry[2], group: entry[3] }
    : { title: route.meta?.title || '工作空间', icon: 'Files', group: '工作空间' }
}
