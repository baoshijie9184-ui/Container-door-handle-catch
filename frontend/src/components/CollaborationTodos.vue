<template>
  <section class="collaboration-todos app-panel" aria-labelledby="collaboration-todos-title">
    <header v-if="showTitle || showRefresh" class="todos-card-header">
      <h2 v-if="showTitle" id="collaboration-todos-title">{{ supervisor ? '审批待办' : '等待主管审批' }}</h2>
      <span v-else id="collaboration-todos-title" class="todos-summary-label">汇总待审上传批次、检测报告与个人资料待办</span>
      <el-button v-if="showRefresh" size="small" plain :loading="loading" @click="refresh"><AppIcon name="Refresh" :size="14" />刷新待办</el-button>
    </header>
    <div v-if="!supervisor" class="employee-submissions">
      <details v-for="group in groups" :key="group.key" :open="paginated || undefined">
        <summary><AppIcon :name="group.icon" :size="17" /><strong>{{ group.label }}</strong><span>{{ group.error ? '读取失败' : group.total === null ? '读取中' : group.total.toLocaleString('zh-CN') + ' 笔' }}</span><AppIcon name="ArrowDown" :size="14" /></summary>
        <p v-if="group.error" role="status">{{ group.error }}</p>
        <p v-else-if="group.total === 0">暂无待审批记录。</p>
        <ul v-else-if="group.items.length">
          <li v-for="row in group.items" :key="row.id"><router-link :to="row.to"><strong>{{ row.title }}</strong><small>{{ row.description }}</small></router-link></li>
        </ul>
        <AppPagination
          v-if="paginated && group.total !== null && group.total > 0"
          :current-page="group.page"
          :page-size="group.size"
          :total="group.total"
          :loading="loading"
          :scroll-to-top="false"
          compact
          @current-change="next => changeGroupPage(group.key, next)"
          @size-change="next => changeGroupSize(group.key, next)"
        />
        <router-link class="submission-all" :to="group.to">{{ group.link }}<AppIcon name="ArrowRight" :size="13" /></router-link>
      </details>
    </div>
    <div v-else class="collaboration-todo-columns" :class="{ 'is-paginated': paginated }">
      <section v-for="group in groups" :key="group.key">
        <h3><AppIcon :name="group.icon" :size="17" />{{ group.label }}<span v-if="!group.error && group.total !== null">共 {{ group.total }} 条</span></h3>
        <p v-if="group.error" role="status">{{ group.error }}</p>
        <ul v-else-if="group.items.length">
          <li v-for="row in group.items" :key="row.id">
            <router-link :to="row.to"><strong>{{ row.title }}</strong><small>{{ row.description }}</small><AppIcon name="ArrowRight" :size="14" /></router-link>
          </li>
        </ul>
        <p v-else>{{ group.total === null ? '正在读取待办' : '暂无待办' }}</p>
        <AppPagination
          v-if="paginated && group.total !== null && group.total > 0"
          :current-page="group.page"
          :page-size="group.size"
          :total="group.total"
          :loading="loading"
          :scroll-to-top="false"
          compact
          @current-change="next => changeGroupPage(group.key, next)"
          @size-change="next => changeGroupSize(group.key, next)"
        />
        <router-link :to="group.to" class="collaboration-todo-all">
          {{ !group.error && group.total > group.items.length ? group.allLabel : group.link }}
        </router-link>
      </section>
    </div>
  </section>
</template>

<script setup>
import { ref, computed, onMounted, watch } from 'vue'
import { useUserStore } from '../stores/user'
import { captureAccountRequest } from '../api/request'
import { useAccountOperationScope } from '../composables/useAccountOperationScope'
import { useResourceChanges } from '../composables/useResourceChanges'
import { useDefaultPageSize } from '../composables/useDefaultPageSize'
import { knownCount } from '../utils/countPresentation'
import AppPagination from './AppPagination.vue'

const props = defineProps({
  showRefresh: { type: Boolean, default: true },
  showTitle: { type: Boolean, default: true },
  paginated: { type: Boolean, default: false }
})
const user = useUserStore(), supervisor = computed(() => ['SUPERVISOR', 'ADMIN'].includes(user.role)), loading = ref(false)
const { defaultPageSize } = useDefaultPageSize()
const request = captureAccountRequest()
const emptyGroup = () => ({ items: [], total: null, error: '', page: 1, size: defaultPageSize.value })
const tasks = ref(emptyGroup())
const reports = ref(emptyGroup())
const profiles = ref(emptyGroup())
const scope = useAccountOperationScope(() => {
  tasks.value = emptyGroup()
  reports.value = emptyGroup()
  profiles.value = emptyGroup()
})
const read = scope.channel()
const reportQuery = computed(() => ({ status: 'SUBMITTED', ...(supervisor.value ? { awaitingMyApproval: '1' } : {}) }))
const profileQuery = computed(() => ({ scope: supervisor.value ? 'team' : 'mine', status: 'PENDING' }))

function readPreview(response, field) {
  const data = response.data?.code === 200 ? response.data.data : response.data
  const total = knownCount(data?.total)
  if (!Array.isArray(data?.[field]) || total === null || total < data[field].length) {
    throw new Error('待办未完整读取')
  }
  return { items: data[field], total }
}

function fetchReports(token) {
  const reportFilter = reportQuery.value
  const page = props.paginated ? reports.value.page : 1
  const size = props.paginated ? reports.value.size : 5
  return request.get('/api/detection/reports', {
    params: { page, size, ...reportFilter }, signal: token.signal
  }).then(response => {
    const { items, total } = readPreview(response, 'records')
    if (read.current(token)) reports.value = {
      ...reports.value,
      total, error: '', page, size,
      items: items.map(row => ({
        id: row.reportId, title: row.title || row.reportId,
        description: '待审批 · ' + (row.ownerUsername || '编写账号未记录'),
        to: { path: '/quality/reports', query: { ...reportFilter, reportId: row.reportId } }
      }))
    }
  }).catch(() => { if (read.current(token)) reports.value = { ...reports.value, error: '报告待办暂不可读取，请到报告页核对。' } })
}

function fetchProfiles(token) {
  const isSup = supervisor.value
  const profileFilter = profileQuery.value
  const page = props.paginated ? profiles.value.page : 1
  const size = props.paginated ? profiles.value.size : 5
  return request.get('/api/profile-change-requests', {
    params: { ...profileFilter, page, size }, signal: token.signal
  }).then(response => {
    const { items, total } = readPreview(response, 'records')
    if (read.current(token)) profiles.value = {
      ...profiles.value,
      total, error: '', page, size,
      items: items.map(row => ({
        id: row.id,
        title: (row.applicantName || row.employeeNumber || '员工资料申请') + (row.employeeNumber && row.applicantName ? `（${row.employeeNumber}）` : ''),
        description: row.reason ? `修改说明：${row.reason}` : '个人资料修改待审核',
        to: isSup ? '/profile-approvals' : '/personal-profile'
      }))
    }
  }).catch(() => { if (read.current(token)) profiles.value = { ...profiles.value, error: '个人资料待办暂不可读取，请到审批页核对。' } })
}

function fetchTasks(token) {
  const page = props.paginated ? tasks.value.page : 1
  const size = props.paginated ? tasks.value.size : 5
  return request.get('/api/detection/board/uploads', { params: { scope: 'team', approvalStatus: 'PENDING', page, size }, signal: token.signal })
    .then(uploadRes => {
      const uploadData = uploadRes.data?.code === 200 ? uploadRes.data.data : null
      const uploadTotal = knownCount(uploadData?.total)
      if (!Array.isArray(uploadData?.items) || uploadTotal === null) throw new Error('待审上传批次未完整读取')
      if (read.current(token)) tasks.value = {
        ...tasks.value,
        total: uploadTotal, error: '', page, size,
        items: uploadData.items.map(row => ({
          id: 'upload-' + row.taskId,
          title: `${row.creatorName || row.creator}（${row.creator}）`,
          description: `待审批 · ${row.totalImages} 张图片 · ${row.folder || '原图上传'}`,
          to: { path: '/inspection/uploads/dispatch', query: { review: '1', keyword: row.uploadNumber || row.taskNumber || row.taskId } }
        }))
      }
    }).catch(() => { if (read.current(token)) tasks.value = { ...tasks.value, error: '待审批上传暂不可读取，请到检测派单页核对。' } })
}

async function refresh() {
  const token = read.begin()
  loading.value = true
  const requests = [fetchReports(token), fetchProfiles(token)]
  if (supervisor.value) requests.push(fetchTasks(token))
  await Promise.allSettled(requests)
  if (read.current(token)) loading.value = false
}

function groupRef(key) {
  if (key === 'task') return tasks
  if (key === 'report') return reports
  return profiles
}

async function changeGroupPage(key, nextPage) {
  const target = groupRef(key)
  target.value = { ...target.value, page: nextPage }
  await refresh()
}

async function changeGroupSize(key, nextSize) {
  const target = groupRef(key)
  target.value = { ...target.value, size: nextSize, page: 1 }
  await refresh()
}

watch(defaultPageSize, nextSize => {
  if (!props.paginated) return
  tasks.value = { ...tasks.value, size: nextSize, page: 1 }
  reports.value = { ...reports.value, size: nextSize, page: 1 }
  profiles.value = { ...profiles.value, size: nextSize, page: 1 }
  refresh()
})

useResourceChanges({
  domains: ['QUALITY_REPORT', 'DETECTION_TASK', 'EMPLOYEE_PROFILE'],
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
      key: 'profile', icon: 'User', label: '个人资料修改申请', ...profiles.value,
      to: '/personal-profile', link: '查看个人信息', allLabel: '查看全部修改记录'
    }]
  }
  return [{
    key: 'task', icon: 'FolderOpened', label: '待审上传批次', ...tasks.value,
    to: { path: '/inspection/uploads/dispatch', query: { review: '1' } }, link: '前往待审批上传', allLabel: '查看全部待审批上传'
  }, {
    key: 'report', icon: 'DocumentChecked', label: '待审报告', ...reports.value,
    to: { path: '/quality/reports', query: reportQuery.value }, link: '查看待审批报告', allLabel: '查看全部待审批报告'
  }, {
    key: 'profile', icon: 'User', label: '待审个人资料', ...profiles.value,
    to: '/profile-approvals', link: '前往个人资料审批', allLabel: '查看全部个人资料审批'
  }]
})
</script>
<style scoped>
.employee-submissions { margin-top: 7px }
.employee-submissions details + details { border-top: 1px solid var(--app-border) }
.employee-submissions summary { display: flex; align-items: center; gap: 9px; min-height: 44px; cursor: pointer; font-size: 14.5px }
.employee-submissions summary::-webkit-details-marker { display: none }
.employee-submissions summary .el-icon:first-child { color: var(--app-primary) }
.employee-submissions summary span { margin-left: auto; font-variant-numeric: tabular-nums; color: var(--app-text-secondary) }
.employee-submissions details[open] summary .el-icon:last-child { transform: rotate(180deg) }
.employee-submissions ul { display: grid; gap: 6px; margin: 0; padding: 0; list-style: none }
.employee-submissions li a { display: block; color: var(--app-text); font-size: 13.5px; text-decoration: none }
.employee-submissions li small { display: block; color: var(--app-text-secondary) }
.employee-submissions .submission-all { display: inline-flex; align-items: center; gap: 4px; margin: 9px 0; color: var(--app-primary-active); font-size: 13.5px }
.employee-submissions summary:focus-visible { outline: 2px solid var(--app-primary) }
.collaboration-todos { padding: 18px 20px; margin: 14px 0 }
.collaboration-todos > header { display: flex; justify-content: space-between; align-items: center; gap: 14px; padding-bottom: 12px; border-bottom: 1px solid var(--app-border) }
.todos-summary-label { font-size: 13px; color: var(--app-text-secondary) }
.collaboration-todos h2 { font-size: 16px; font-weight: 650; margin: 0; color: var(--app-text) }
.collaboration-todos p { font-size: 13.5px; color: var(--app-text-secondary); line-height: 1.6 }
.collaboration-todo-columns { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14px; margin-top: 14px }
.collaboration-todo-columns > section { display: flex; flex-direction: column; min-width: 0; padding: 15px 16px; background: #f8fafd; border: 1px solid var(--surface-line, #e4e9f0); border-radius: 12px; transition: border-color 160ms ease, box-shadow 160ms ease }
.collaboration-todo-columns > section:hover { border-color: #cbd9f0; box-shadow: 0 4px 14px -6px #0f172a1a }
.collaboration-todo-columns h3 > .el-icon { display: grid; place-items: center; width: 28px; height: 28px; border-radius: 8px; background: linear-gradient(145deg, #edf3ff, #dce7ff); color: var(--app-primary); flex-shrink: 0 }
.collaboration-todo-columns h3 + p { margin-top: 8px }
.collaboration-todo-columns h3 { display: flex; align-items: center; gap: 8px; font-size: 15px; font-weight: 650; margin: 0 0 10px; color: var(--app-text) }
.collaboration-todo-columns h3 span { font-size: 12px; padding: 2px 8px; border-radius: 999px; background: #ffffff; border: 1px solid var(--surface-line, #e4e9f0); color: var(--app-text-secondary); font-weight: 600; margin-left: auto; font-variant-numeric: tabular-nums }
.collaboration-todo-columns ul { list-style: none; padding: 0 4px 0 0; margin: 0; max-height: 280px; overflow-y: auto }
.collaboration-todo-columns.is-paginated ul { max-height: none; overflow-y: visible }
.collaboration-todo-columns li { border-top: 1px solid #e9eef5 }
.collaboration-todo-columns li a { display: grid; grid-template-columns: 1fr auto; gap: 3px 10px; padding: 9px 6px; border-radius: 8px; color: var(--app-text); text-decoration: none; transition: background-color 140ms ease }
.collaboration-todo-columns li a:hover { background: #ffffff }
.collaboration-todo-columns li strong { font-size: 14px; font-weight: 600; line-height: 1.45 }
.collaboration-todo-columns li small { grid-row: 2; font-size: 12.5px; color: var(--app-text-secondary); line-height: 1.45 }
.collaboration-todo-columns li .el-icon { grid-column: 2; grid-row: 1 / 3; align-self: center; color: var(--app-primary) }
.collaboration-todo-all { display: inline-flex; align-items: center; gap: 4px; margin-top: auto; padding-top: 10px; color: var(--app-primary); font-size: 13px; font-weight: 600; text-decoration: none }
.collaboration-todo-all:hover { text-decoration: underline }
.collaboration-todos a:focus-visible { outline: 2px solid var(--app-primary); outline-offset: 3px }
@media (max-width: 720px) {
  .collaboration-todo-columns { grid-template-columns: 1fr; gap: 12px }
  .collaboration-todos { padding: 14px }
}
</style>
