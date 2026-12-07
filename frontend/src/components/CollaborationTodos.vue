<template>
  <section class="collaboration-todos app-panel" aria-labelledby="collaboration-todos-title">
    <header>
      <h2 id="collaboration-todos-title">{{ supervisor ? '审批待办' : '等待主管审批' }}</h2>
      <el-button v-if="showRefresh" text type="primary" :loading="loading" @click="refresh">刷新待办</el-button>
    </header>
    <div v-if="!supervisor" class="employee-submissions">
      <details v-for="group in groups" :key="group.key">
        <summary><AppIcon :name="group.icon" :size="17" /><strong>{{ group.label }}</strong><span>{{ group.error ? '读取失败' : group.total === null ? '读取中' : group.total.toLocaleString('zh-CN')+' 笔' }}</span><AppIcon name="ArrowDown" :size="14" /></summary>
        <p v-if="group.error" role="status">{{ group.error }}</p>
        <p v-else-if="group.total === 0">暂无待审批记录。</p>
        <ul v-else-if="group.items.length">
          <li v-for="row in group.items" :key="row.id"><router-link :to="row.to"><strong>{{ row.title }}</strong><small>{{ row.description }}</small></router-link></li>
        </ul>
        <router-link class="submission-all" :to="group.to">{{ group.link }}<AppIcon name="ArrowRight" :size="13" /></router-link>
      </details>
    </div>
    <div v-else class="collaboration-todo-columns">
      <section v-for="group in groups" :key="group.key">
        <h3><AppIcon :name="group.icon" :size="17" />{{ group.label }}<span v-if="!group.error && group.total !== null">共 {{ group.total }} 条</span></h3>
        <p v-if="group.error" role="status">{{ group.error }}</p>
        <ul v-else-if="group.items.length">
          <li v-for="row in group.items" :key="row.id">
            <router-link :to="row.to"><strong>{{ row.title }}</strong><small>{{ row.description }}</small><AppIcon name="ArrowRight" :size="14" /></router-link>
          </li>
        </ul>
        <p v-else>{{ group.total === null ? '正在读取待办' : '暂无待办' }}</p>
        <router-link :to="group.to" class="collaboration-todo-all">
          {{ !group.error && group.total > group.items.length ? group.allLabel : group.link }}
        </router-link>
      </section>
    </div>
  </section>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { useUserStore } from '../stores/user'
import { captureAccountRequest } from '../api/request'
import { useAccountOperationScope } from '../composables/useAccountOperationScope'
import { useResourceChanges } from '../composables/useResourceChanges'
import { knownCount } from '../utils/countPresentation'
import { needsDetectionBatch } from '../utils/workUnitApplications'

const props = defineProps({ showRefresh: { type: Boolean, default: true } })
const user = useUserStore(), supervisor = computed(() => ['SUPERVISOR', 'ADMIN'].includes(user.role)), loading = ref(false)
const request = captureAccountRequest()
const emptyGroup = () => ({ items: [], total: null, error: '' })
const tasks = ref(emptyGroup())
const reports = ref(emptyGroup())
const quota = ref(emptyGroup())
const profiles = ref(emptyGroup())
const scope = useAccountOperationScope(() => {
  tasks.value = emptyGroup()
  reports.value = emptyGroup()
  quota.value = emptyGroup()
  profiles.value = emptyGroup()
})
const read = scope.channel()
const reportQuery = computed(() => ({ status: 'SUBMITTED', ...(supervisor.value ? { awaitingMyApproval: '1' } : {}) }))
const quotaQuery = computed(() => ({ scope: supervisor.value ? 'team' : 'mine', status: 'PENDING' }))
const profileQuery = computed(() => ({ scope: supervisor.value ? 'team' : 'mine', status: 'PENDING' }))

function readPreview(response, field) {
  const data = response.data?.code === 200 ? response.data.data : response.data
  const total = knownCount(data?.total)
  if (!Array.isArray(data?.[field]) || total === null || total < data[field].length || (total > 0 && !data[field].length)) {
    throw new Error('待办未完整读取')
  }
  return { items: data[field], total }
}

async function refresh() {
  const token = read.begin()
  loading.value = true
  const isSup = supervisor.value
  const reportFilter = reportQuery.value
  const quotaFilter = quotaQuery.value
  const profileFilter = profileQuery.value
  const requests = [
    request.get('/api/detection/reports', {
      params: { page: 1, size: 5, ...reportFilter }, signal: token.signal
    }).then(response => {
      const { items, total } = readPreview(response, 'records')
      if (read.current(token)) reports.value = {
        total, error: '', items: items.map(row => ({
          id: row.reportId, title: row.title || row.reportId,
          description: '待审批 · ' + (row.ownerUsername || '编写账号未记录'),
          to: { path: '/quality/reports', query: { ...reportFilter, reportId: row.reportId } }
        }))
      }
    }).catch(() => { if (read.current(token)) reports.value = { ...reports.value, error: '报告待办暂不可读取，请到报告页核对。' } }),
    request.get('/api/agent/model-quotas/applications', {
      params: { ...quotaFilter, includeTotal: true, limit: 5 }, signal: token.signal
    }).then(response => {
      const { items, total } = readPreview(response, 'items')
      if (read.current(token)) quota.value = {
        total, error: '', items: items.map(row => ({
          id: row.id, title: row.modelId, description: '申请追加 ' + (knownCount(row.requestedTokens)?.toLocaleString('zh-CN') ?? '—') + ' token',
          to: { path: '/agent/model-quotas', query: { ...quotaFilter, applicationId: row.id } }
        }))
      }
    }).catch(() => { if (read.current(token)) quota.value = { ...quota.value, error: '额度待办暂不可读取，请到额度页核对。' } }),
    request.get('/api/profile-change-requests', {
      params: { ...profileFilter, page: 1, size: 5 }, signal: token.signal
    }).then(response => {
      const { items, total } = readPreview(response, 'records')
      if (read.current(token)) profiles.value = {
        total, error: '', items: items.map(row => ({
          id: row.id,
          title: (row.applicantName || row.employeeNumber || '员工资料申请') + (row.employeeNumber && row.applicantName ? `（${row.employeeNumber}）` : ''),
          description: row.reason ? `修改说明：${row.reason}` : '个人资料修改待审核',
          to: isSup ? '/profile-approvals' : '/personal-profile'
        }))
      }
    }).catch(() => { if (read.current(token)) profiles.value = { ...profiles.value, error: '个人资料待办暂不可读取，请到审批页核对。' } })
  ]
  if (isSup) {
    requests.push(
      Promise.all([
        request.get('/api/detection/supervisor/work-units/pending', { signal: token.signal }),
        request.get('/api/detection/board/uploads', { params: { scope: 'team', approvalStatus: 'PENDING', page: 1, size: 5 }, signal: token.signal })
      ]).then(([appRes, uploadRes]) => {
        const appRows = appRes.data?.code === 200 && Array.isArray(appRes.data.data) ? appRes.data.data.filter(needsDetectionBatch) : null
        const uploadData = uploadRes.data?.code === 200 ? uploadRes.data.data : null
        const uploadTotal = knownCount(uploadData?.total)
        if (!appRows || !Array.isArray(uploadData?.items) || uploadTotal === null) throw new Error('任务申请待办未完整读取')
        const combined = [
          ...uploadData.items.map(row => ({
            id: 'upload-' + row.taskId,
            title: `${row.creatorName || row.creator}（${row.creator}）`,
            description: `待审批 · ${row.totalImages} 张图片 · ${row.folder || '原图上传'}`,
            to: { path: '/inspection/uploads/dispatch', query: { review: '1', keyword: row.taskId } }
          })),
          ...appRows.map(row => ({
            id: 'app-' + row.workUnitId,
            title: `${row.applicantUserId} · 申请 #${row.id}`,
            description: `${row.status === 'WAITING' ? '待审批' : '待补原图文件夹'} · 最多 ${row.imageCount} 张`,
            to: { path: '/inspection/uploads/dispatch', query: { application: row.workUnitId } }
          }))
        ]
        if (read.current(token)) tasks.value = {
          total: appRows.length + uploadTotal,
          error: '',
          items: combined.slice(0, 5)
        }
      }).catch(() => { if (read.current(token)) tasks.value = { ...tasks.value, error: '任务申请待办暂不可读取，请到任务申请审批页核对。' } })
    )
  }
  await Promise.allSettled(requests)
  if (read.current(token)) loading.value = false
}

useResourceChanges({
  domains: ['QUALITY_REPORT', 'LLM_QUOTA_APPLICATION', 'MODEL_BUDGET', 'WORK_UNIT_APPLICATION', 'DETECTION_TASK', 'EMPLOYEE_PROFILE'],
  refresh
})
onMounted(refresh)
defineExpose({ refresh })

const groups = computed(() => {
  if (!supervisor.value) {
    return [{
      key: 'report', icon: 'DocumentChecked', label: '已提交的报告', ...reports.value,
      to: { path: '/quality/reports', query: reportQuery.value }, link: '查看我的检测报告', allLabel: '查看全部待审批报告'
    }, {
      key: 'quota', icon: 'Cpu', label: '模型额度申请', ...quota.value,
      to: { path: '/agent/model-quotas', query: quotaQuery.value }, link: '查看我的模型额度', allLabel: '查看全部待审批申请'
    }, {
      key: 'profile', icon: 'User', label: '个人资料修改申请', ...profiles.value,
      to: '/personal-profile', link: '查看个人信息', allLabel: '查看全部修改记录'
    }]
  }
  return [{
    key: 'task', icon: 'FolderOpened', label: '待审任务申请', ...tasks.value,
    to: '/inspection/applications', link: '前往任务申请审批', allLabel: '查看全部任务申请审批'
  }, {
    key: 'report', icon: 'DocumentChecked', label: '待审报告', ...reports.value,
    to: { path: '/quality/reports', query: reportQuery.value }, link: '查看待审批报告', allLabel: '查看全部待审批报告'
  }, {
    key: 'quota', icon: 'Cpu', label: '待审额度申请', ...quota.value,
    to: { path: '/agent/model-quotas', query: quotaQuery.value }, link: '前往模型额度审批', allLabel: '查看全部待审批额度申请'
  }, {
    key: 'profile', icon: 'User', label: '待审个人资料', ...profiles.value,
    to: '/profile-approvals', link: '前往个人资料审批', allLabel: '查看全部个人资料审批'
  }]
})
</script>
<style scoped>
.employee-submissions {margin-top:7px}
.employee-submissions details + details {border-top:1px solid var(--app-border)}
.employee-submissions summary {display:flex;align-items:center;gap:9px;min-height:46px;cursor:pointer;font-size:15px}
.employee-submissions summary::-webkit-details-marker {display:none}
.employee-submissions summary .el-icon:first-child {color:var(--app-primary)}
.employee-submissions summary span {margin-left:auto;font-variant-numeric:tabular-nums;color:var(--app-text-secondary)}
.employee-submissions details[open] summary .el-icon:last-child {transform:rotate(180deg)}
.employee-submissions ul {display:grid;gap:6px;margin:0;padding:0;list-style:none}
.employee-submissions li a {display:block;color:var(--app-text);font-size:14px;text-decoration:none}
.employee-submissions li small {display:block;color:var(--app-text-secondary)}
.employee-submissions .submission-all {display:inline-flex;align-items:center;gap:4px;margin:9px 0;color:var(--app-primary-active);font-size:14px}
.employee-submissions summary:focus-visible {outline:2px solid var(--app-primary)}
.collaboration-todos{padding:18px 20px;margin:16px 0}.collaboration-todos>header{display:flex;justify-content:space-between;align-items:center;gap:14px}.collaboration-todos h2{font-size:21.5px;font-weight:650;margin:0;color:var(--app-text)}.collaboration-todos p{font-size:16.5px;color:var(--app-text-secondary);line-height:1.55}.collaboration-todo-columns{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:14px;margin-top:14px}
.collaboration-todo-columns>section{min-width:0;padding:14px 16px;background:var(--app-surface-muted);border-radius:10px}
.collaboration-todo-columns h3>.el-icon{color:var(--app-primary)}
.collaboration-todo-columns h3+p{margin-top:8px}.collaboration-todo-columns h3{display:flex;align-items:center;gap:7px;font-size:19px;font-weight:600;margin:0 0 8px}.collaboration-todo-columns h3 span{font-size:16.5px;color:var(--app-text-secondary);font-weight:500;margin-left:auto}.collaboration-todo-columns ul{list-style:none;padding:0 4px 0 0;margin:0;max-height:310px;overflow-y:auto}.collaboration-todo-columns li{border-top:1px solid var(--app-border)}.collaboration-todo-columns li a{display:grid;grid-template-columns:1fr auto;gap:4px 8px;padding:10px 0;color:var(--app-text);text-decoration:none}.collaboration-todo-columns li strong{font-size:18px;font-weight:550;line-height:1.45}.collaboration-todo-columns li small{grid-row:2;font-size:16px;color:var(--app-text-secondary);line-height:1.45}.collaboration-todo-columns li .el-icon{grid-column:2;grid-row:1/3;align-self:center;color:var(--app-primary)}.collaboration-todo-all{display:inline-flex;margin-top:10px;color:var(--app-primary);font-size:16.5px;font-weight:550}.collaboration-todos a:focus-visible{outline:2px solid var(--app-primary);outline-offset:3px}@media(max-width:650px){.collaboration-todo-columns{grid-template-columns:1fr;gap:10px}.collaboration-todos{padding:14px 16px}}</style>
