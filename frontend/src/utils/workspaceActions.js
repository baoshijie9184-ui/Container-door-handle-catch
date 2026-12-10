export const productionDispatch = {
  collection: { path: '/operations/collection-dispatch', label: '采集派单', icon: 'Picture', desc: '向采集员分派图片采集任务', supervisorOnly: true },
  detection: { path: '/inspection/uploads/dispatch', label: '检测派单', icon: 'FolderOpened', desc: '从可派单记录分配初次检测任务与复检任务', supervisorOnly: true },
  verification: { path: '/inspection/tasks/verification', label: '复检派单', icon: 'CircleCheck', desc: '将检测结果交给另一名检测员复检', supervisorOnly: true, query: { phase: 'WAITING_CHECK' } },
  maintenance: { path: '/operations/maintenance-dispatch', label: '维修派单', icon: 'Setting', desc: '向维修人员分派采集设备维修工单', supervisorOnly: true }
}

// The visible navigation groups are the source of pages for the current account.
const keywords = {
  '/inspection/tasks': '个人检测任务 我的任务 接单 派发检测 复检任务 待我复检 OSS 图片文件夹推理 进度',
  '/operations/collection-dispatch': '图片采集 采集派发任务',
  '/inspection/uploads/dispatch': '可派单 分配初次检测任务 分配复检任务 派发检测 批次审批 批准使用',
  '/inspection/tasks/verification': '个人检测任务 复检任务 复检派单 办理复检 复检列表 核对模型结果',
  '/operations/maintenance-dispatch': '设备维修派发 维修工单',
  '/inspection/uploads/mine': '我的上传 个人上传记录 我上传的图片 我的上传历史 本人上传',
  '/inspection/uploads/all': '图片上传记录 全部上传 按工号查询 上传历史 已上传图片 OSS 原图文件夹 上传批次 上传人',
  '/upload': '批量上传 上传图片 上传文件夹 图像采集 创建任务',
  '/inspection/workbench': '单图检测 开始检测 检测图片 阈值',
  '/inspection/history': '看图 浏览图片 历史任务 检测结果 原图 标注 工单号 批次号',
  '/quality/reports': '编写报告 检测报告 查看报告',
  '/employees': '查人 查员工 员工名册 查工号 人员目录',
  '/personal-profile': '个人信息 我的资料 修改姓名 修改联系方式 修改申请',
  '/approvals/todos': '审批待办 待审报告 协同审批',
  '/profile-approvals': '个人资料审核 资料审批 员工信息修改申请',
  '/devices': '找设备 设备台账 设备目录 查设备',
  '/models': '检测模型 模型版本',
  '/agent/chat': '问助手 聊天 AI 对话',
  '/agent/model-quotas': '用量统计 我的用量 使用量 token 成本 请求日志 大模型',
  '/agent/model-config': '配置连接 密钥 API'
}

const actions = {
  browse: { label:'浏览检测图片', icon:'Picture', path:'/inspection/history' },
  upload: { label:'批量上传图片', icon:'Upload', path:'/upload' },
  detect: { label:'单图检测', icon:'Search', path:'/inspection/workbench' },
  reports: { label:'查看检测报告', icon:'DocumentChecked', path:'/quality/reports' },
  quotas: { label:'查看用量统计', icon:'DataAnalysis', path:'/agent/model-quotas' },
  budgets: { label:'模型用量统计', keywords:'用量统计 调用消耗 请求日志 token', icon:'DataAnalysis', path:'/agent/model-quotas' },
  approve: { label:'审批检测报告', keywords:'审批报告 审核报告 待审批', icon:'DocumentChecked', path:'/quality/reports', query:{status:'SUBMITTED',awaitingMyApproval:'1'} }
}
export function folderInferenceLocation(supervisor) {
  return supervisor
    ? { path: '/inspection/tasks' }
    : { path: '/inspection/tasks', query: { inbox: '1', kind: 'detection' } }
}

export function uploadBatchLocation(number) {
  return { name:'allUploadRecords', query:{keyword:number} }
}

export function detectionHistoryLocation(number) {
  const keyword = typeof number === 'string' ? number.trim() : ''
  return { path: '/inspection/history', query: keyword ? { keyword } : {} }
}

export function legacyTraceHistory(tab, query) {
  if (tab !== 'work-order-trace' && tab !== 'batch-trace') return null
  const number = tab === 'work-order-trace' ? query.workOrderNo : query.batchNo
  return detectionHistoryLocation(typeof number === 'string' && number.trim() ? number : query.keyword)
}

export function inspectionActions(supervisor) {
  const upload = { key:'upload', label:'上传图片', icon:'Upload', path:'/upload' }
  const records = supervisor
    ? { key:'records', ...productionDispatch.detection }
    : { key:'records', label:'上传记录', icon:'FolderOpened', path:'/inspection/uploads/mine' }
  const detection = supervisor
    ? { key:'detection', label:'查看记录', icon:'Tickets', path:'/inspection/history' }
    : { key:'detection', label:'待我检测', icon:'Tickets', ...folderInferenceLocation(false) }
  const verification = supervisor
    ? { key:'verification', ...productionDispatch.verification }
    : { key:'verification', label:'待我复检', icon:'CircleCheck', path:'/inspection/tasks', query:{inbox:'1',kind:'verification'} }
  return supervisor ? [upload,records,verification,detection] : [detection,verification,upload,records]
}
export function homeActions(supervisor) {
  return (supervisor ? ['approve','budgets','browse'] : ['upload','browse','reports']).map(key => actions[key])
}
export function actionLocation(item) {
  return { path:item.path, query:item.query }
}
export function findWorkspaceActions(groups, role, search) {
  const terms = search.trim().replaceAll('质检报告', '检测报告').replaceAll('质检', '复检').toLowerCase().split(/\s+/).filter(Boolean)
  const pages = groups.flatMap(group => group.items.map(item => ({
    ...item, group:group.label, symbol:group.icon, keywords:keywords[item.path] || ''
  })))
  const visible = new Map(pages.map(page => [page.path,page]))
  const inspectionShortcuts = inspectionActions(role==='SUPERVISOR').filter(item => visible.get(item.path)?.label !== item.label)
  const extra = [...inspectionShortcuts,...homeActions(role==='SUPERVISOR'),actions.detect,actions.quotas]
  if (role==='SUPERVISOR') {
    extra.push({label:'新增人员',icon:'User',path:'/employees/add',parent:'/employees',keywords:'登记员工 添加人员'},
               {label:'新增设备',icon:'Monitor',path:'/devices/add',parent:'/devices',keywords:'登记设备 添加设备'})
  }
  const shortcuts = extra.filter(item => visible.has(item.parent || item.path)).map(item => ({...item,group:'常用操作'}))
  const matches = item => {
    const text = [item.label,item.group,item.desc,item.keywords].filter(Boolean).join(' ').toLowerCase()
    return terms.every(term => text.includes(term))
  }
  return [...shortcuts,...pages].filter(matches)
}
