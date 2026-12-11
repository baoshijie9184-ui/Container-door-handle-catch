<template>
  <section class="task-stage-reports" aria-label="检测报告与主管审核">
    <header class="stage-reports-head">
      <div>
        <h4><AppIcon name="Document" :size="17" />检测报告与主管审核</h4>
      </div>
      <div class="stage-reports-head-actions">
        <el-button size="small" :loading="loading" @click="loadReports"><AppIcon name="Refresh" :size="14" />刷新状态</el-button>
        <router-link class="stage-reports-manage-link" :to="{ path: '/quality/reports', query: { relatedTaskId: detail.taskId } }">
          打开报告审核中心<AppIcon name="ArrowRight" :size="13" />
        </router-link>
      </div>
    </header>

    <el-alert v-if="error" :title="error" type="warning" :closable="false" show-icon class="stage-reports-alert" />

    <div class="stage-report-grid">
      <article v-for="slot in slots" :key="slot.stage" class="stage-report-slot" :data-ready="slot.stageDone" :data-filled="slot.reports.length > 0">
        <header class="slot-header">
          <div class="slot-title-wrap">
            <i class="slot-step-badge" :data-done="slot.stageDone" aria-hidden="true">{{ slot.stepNo }}</i>
            <strong>{{ slot.title }}</strong>
            <el-tag :type="slot.statusTag.type" size="small" effect="light">{{ slot.statusTag.label }}</el-tag>
          </div>
          <el-button
            v-if="slot.canEdit && editingStage !== slot.stage"
            size="small"
            :type="slot.reports.length ? 'default' : 'primary'"
            :plain="slot.reports.length > 0"
            @click="openReportForm(slot.stage, slot.editableDraft)"
          >
            <AppIcon name="Edit" :size="14" />{{ slot.editableDraft ? '编辑报告' : slot.fillLabel }}
          </el-button>
        </header>

        <p v-if="!slot.stageDone" class="slot-empty-note">{{ slot.waitHint }}</p>
        <p v-else-if="loading && !slot.reports.length" class="slot-empty-note" role="status">正在读取已填写报告…</p>
        <p v-else-if="!slot.reports.length && editingStage !== slot.stage" class="slot-empty-note slot-pending-fill">
          {{ slot.missingHint }}
        </p>

        <form v-if="editingStage === slot.stage" class="stage-fill-form" @submit.prevent="saveReport(slot.stage === 'REVIEW')">
          <label class="fill-field">
            <span>报告标题 <em class="required-mark">*</em></span>
            <el-input v-model="draft.title" maxlength="120" show-word-limit :disabled="submitting" placeholder="请填写报告标题（必填）" />
          </label>
          <label class="fill-field">
            <span>报告正文与结论 <em class="required-mark">*</em></span>
            <el-input v-model="draft.narrative" type="textarea" :rows="6" maxlength="10000" show-word-limit :disabled="submitting" placeholder="请填写检测结论、关键问题与处理建议（必填）" />
          </label>
          <el-alert v-if="submitError" :title="submitError" type="error" :closable="false" show-icon />
          <div class="fill-form-actions">
            <el-button size="small" :disabled="submitting" @click="closeReportForm">取消</el-button>
            <el-button size="small" :loading="submitting && submitMode === 'draft'" :disabled="submitting" @click="saveReport(false)">保存</el-button>
            <el-button
              v-if="slot.stage === 'INITIAL'"
              size="small"
              type="primary"
              :loading="submitting && submitMode === 'confirm'"
              :disabled="submitting"
              @click="saveReport(false, true)"
            >提交初检报告</el-button>
            <el-button
              v-else
              size="small"
              type="primary"
              :loading="submitting && submitMode === 'submit'"
              :disabled="submitting"
              native-type="submit"
            >提交并送主管审核</el-button>
          </div>
        </form>

        <ul v-if="slot.reports.length" class="slot-report-list">
          <li v-for="(report, idx) in slot.reports" :key="report.reportId" class="slot-report-item">
            <div class="report-item-top">
              <strong class="report-item-title">{{ report.title }}</strong>
              <el-tag :type="itemStatusTag(slot.stage, report).type" size="small">{{ itemStatusTag(slot.stage, report).label }}</el-tag>
            </div>
            <div class="report-item-meta">
              <span>编号：<code>{{ report.reportId }}</code></span>
              <span>编写人：{{ report.ownerUsername || '未记录' }}</span>
              <span>{{ report.submittedAt ? '提交于 ' + time(report.submittedAt) : '更新于 ' + time(report.updatedAt || report.createdAt) }}</span>
            </div>
            <p v-if="report.decisionReason" class="report-decision-note">
              审核意见（{{ report.deciderUsername || '主管' }}）：{{ report.decisionReason }}
            </p>
            <details class="report-content-viewer" :open="idx === 0">
              <summary>查看报告正文</summary>
              <pre class="report-narrative-pre">{{ report.narrative }}</pre>
            </details>
            <div class="report-item-actions">
              <router-link :to="{ path: '/quality/reports', query: { relatedTaskId: detail.taskId, reportId: report.reportId } }">
                {{ slot.stage === 'INITIAL' ? '查看报告详情' : '前往审核与详情' }}<AppIcon name="ArrowRight" :size="13" />
              </router-link>
              <el-button
                v-if="slot.stage === 'REVIEW' && report.status === 'DRAFT' && report.ownerUsername === userStore.username"
                link
                type="primary"
                size="small"
                :loading="submittingId === report.reportId"
                @click="submitExistingDraft(report)"
              >提交主管审核</el-button>
              <el-button
                v-if="report.status === 'APPROVED'"
                link
                type="primary"
                size="small"
                :loading="exportingId === report.reportId"
                @click="exportMarkdown(report)"
              >导出 Markdown</el-button>
            </div>
          </li>
        </ul>
      </article>

      <article class="stage-report-slot stage-approval-slot" :data-ready="Boolean(latestReviewReport)" :data-approved="approvalState.code === 'APPROVED'">
        <header class="slot-header">
          <div class="slot-title-wrap">
            <i class="slot-step-badge" :data-done="approvalState.code === 'APPROVED'" aria-hidden="true">3</i>
            <strong>主管审核</strong>
            <el-tag :type="approvalState.type" size="small" effect="light">{{ approvalState.label }}</el-tag>
          </div>
          <router-link
            v-if="latestReviewReport"
            class="stage-reports-manage-link"
            :to="{ path: '/quality/reports', query: { relatedTaskId: detail.taskId, reportId: latestReviewReport.reportId } }"
          >
            审核详情<AppIcon name="ArrowRight" :size="13" />
          </router-link>
        </header>

        <p v-if="approvalState.code === 'WAITING'" class="slot-empty-note">
          复检报告（连同初次检测报告）提交后，主管将收到审核通知；主管审核通过后本任务整体链路即完成。
        </p>

        <div v-else-if="approvalState.code === 'APPROVED'" class="approval-result-box is-approved">
          <div class="approval-result-line">
            <strong>审核已通过，本任务整体检测链路已完成。</strong>
            <span>报告审批人员：{{ latestReviewReport.deciderUsername || '主管' }} · {{ time(latestReviewReport.decidedAt) }}</span>
          </div>
          <p v-if="latestReviewReport.decisionReason" class="approval-reason-text">审核意见：{{ latestReviewReport.decisionReason }}</p>
        </div>

        <div v-else-if="approvalState.code === 'REJECTED'" class="approval-result-box is-rejected">
          <div class="approval-result-line">
            <strong>主管已退回本次报告，请修改复检报告后重新提交审核。</strong>
            <span>报告审批人员：{{ latestReviewReport.deciderUsername || '主管' }} · {{ time(latestReviewReport.decidedAt) }}</span>
          </div>
          <p v-if="latestReviewReport.decisionReason" class="approval-reason-text">退回意见：{{ latestReviewReport.decisionReason }}</p>
        </div>

        <div v-else-if="approvalState.code === 'SUBMITTED'" class="approval-pending-box">
          <p class="slot-empty-note">
            已由 <strong>{{ latestReviewReport.ownerUsername || '复检员工' }}</strong> 于 {{ time(latestReviewReport.submittedAt) }} 提交主管审核。
          </p>
          <div v-if="canApproveInline" class="inline-approval-form">
            <label class="fill-field">
              <span>主管审核意见 <em class="required-mark">*</em></span>
              <el-input
                v-model="approvalReason"
                type="textarea"
                :rows="2"
                maxlength="500"
                show-word-limit
                :disabled="deciding"
                placeholder="请填写本次审核依据与意见（必填）"
              />
            </label>
            <el-alert v-if="decisionError" :title="decisionError" type="error" :closable="false" show-icon />
            <div class="fill-form-actions">
              <el-button size="small" type="danger" plain :loading="deciding && decidingAction === 'REJECT'" :disabled="deciding" @click="submitInlineDecision('REJECT')">
                退回报告
              </el-button>
              <el-button size="small" type="primary" :loading="deciding && decidingAction === 'APPROVE'" :disabled="deciding" @click="submitInlineDecision('APPROVE')">
                审核通过（完成链路）
              </el-button>
            </div>
          </div>
          <p v-else-if="isSupervisor" class="slot-empty-note">
            当前报告由您本人提交，已推送其他主管进行独立审核。
          </p>
        </div>
      </article>
    </div>
  </section>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import AppIcon from './AppIcon.vue'
import { captureAccountRequest } from '@/api/request'
import { useUserStore } from '@/stores/user'
import { beijingDateTime } from '@/utils/beijingTime'
import { buildStageReportTemplate, classifyReportStage, isInitialDetectionDone, isReviewDone } from '@/utils/detectionRecordStages'

const props = defineProps({ detail: { type: Object, required: true } })
const userStore = useUserStore()
const request = captureAccountRequest()

const loading = ref(false)
const error = ref('')
const reports = ref([])
const editingStage = ref('')
const editingReportId = ref('')
const editingReportVersion = ref(null)
const submitting = ref(false)
const submitMode = ref('')
const submitError = ref('')
const submittingId = ref('')
const exportingId = ref('')
const approvalReason = ref('')
const deciding = ref(false)
const decidingAction = ref('')
const decisionError = ref('')
const draft = reactive({ title: '', narrative: '' })

let loadGen = 0

const isSupervisor = computed(() => userStore.role === 'SUPERVISOR')
const reportStatusLabel = { DRAFT: '已保存（待提交）', SUBMITTED: '待主管审核', APPROVED: '审核通过', REJECTED: '已退回', WITHDRAWN: '已撤回' }
const reportStatusType = { DRAFT: 'info', SUBMITTED: 'warning', APPROVED: 'success', REJECTED: 'danger', WITHDRAWN: 'info' }
const time = value => value ? beijingDateTime(value) || '时间格式未知' : '未记录'

function unwrap(response) {
  if (response.data?.code !== 200) throw new Error(response.data?.message || '报告接口调用失败')
  return response.data.data
}

function makeRequestId(prefix) {
  const random = typeof crypto !== 'undefined' && crypto.randomUUID ? crypto.randomUUID().replace(/-/g, '').slice(0, 24) : String(Date.now()) + Math.random().toString(36).slice(2, 10)
  return `${prefix}_${random}`.slice(0, 64)
}

async function loadReports() {
  const taskId = props.detail?.taskId
  if (!taskId) { reports.value = []; return }
  const gen = ++loadGen
  loading.value = true
  error.value = ''
  try {
    const data = unwrap(await request.get('/api/detection/reports', { params: { relatedTaskId: taskId, page: 1, size: 50 } }))
    if (gen !== loadGen) return
    reports.value = Array.isArray(data?.records) ? data.records : []
  } catch (err) {
    if (gen !== loadGen) return
    error.value = err?.response?.data?.message || err?.message || '关联报告暂时无法读取，请点击刷新重试。'
  } finally {
    if (gen === loadGen) loading.value = false
  }
}

watch(() => props.detail?.taskId, () => {
  editingStage.value = ''
  editingReportId.value = ''
  editingReportVersion.value = null
  submitError.value = ''
  approvalReason.value = ''
  decisionError.value = ''
  void loadReports()
}, { immediate: true })

const initialReports = computed(() => reports.value.filter(r => classifyReportStage(r) === 'INITIAL'))
const reviewReports = computed(() => reports.value.filter(r => classifyReportStage(r) === 'REVIEW'))
const latestReviewReport = computed(() =>
  reviewReports.value.find(r => r.status === 'APPROVED')
  || reviewReports.value.find(r => r.status === 'SUBMITTED')
  || reviewReports.value.find(r => r.status === 'REJECTED')
  || reviewReports.value[0]
  || null
)

const approvalState = computed(() => {
  const r = latestReviewReport.value
  if (!r || r.status === 'DRAFT' || r.status === 'WITHDRAWN') {
    return { code: 'WAITING', type: 'info', label: '等待复检提交' }
  }
  if (r.status === 'APPROVED') return { code: 'APPROVED', type: 'success', label: '审核通过 · 链路完成' }
  if (r.status === 'REJECTED') return { code: 'REJECTED', type: 'danger', label: '审核退回' }
  return { code: 'SUBMITTED', type: 'warning', label: '待主管审核' }
})

const canApproveInline = computed(() => {
  const r = latestReviewReport.value
  if (!isSupervisor.value || !r || r.status !== 'SUBMITTED') return false
  return String(r.ownerUserId) !== String(userStore.identity?.userId)
})

function stageStatusTag(stage, stageDone, list, relatedReviewList = []) {
  if (stage === 'INITIAL') {
    if (relatedReviewList.some(r => r.status === 'APPROVED')) return { type: 'success', label: '已随复检审核通过' }
    if (relatedReviewList.some(r => r.status === 'SUBMITTED')) return { type: 'warning', label: '已随复检送审' }
    if (list.length > 0) return { type: 'success', label: '已填写保存' }
    if (stageDone) return { type: 'warning', label: '待填写（必填）' }
    return { type: 'info', label: '等待初检完成' }
  }
  if (list.some(r => r.status === 'APPROVED')) return { type: 'success', label: '审核通过' }
  if (list.some(r => r.status === 'SUBMITTED')) return { type: 'warning', label: '已提交 · 待主管审核' }
  if (list.some(r => r.status === 'DRAFT')) return { type: 'info', label: '已保存（待提交）' }
  if (list.some(r => r.status === 'REJECTED')) return { type: 'danger', label: '已退回 · 需修改重提' }
  if (stageDone) return { type: 'warning', label: '待填写（必填）' }
  return { type: 'info', label: '等待复检完成' }
}

function itemStatusTag(stage, report) {
  if (stage === 'INITIAL' && report.status === 'DRAFT') {
    if (reviewReports.value.some(r => r.status === 'APPROVED')) return { type: 'success', label: '已随复检审核通过' }
    if (reviewReports.value.some(r => r.status === 'SUBMITTED')) return { type: 'warning', label: '已随复检送审' }
    return { type: 'success', label: '已填写' }
  }
  return { type: reportStatusType[report.status] || 'info', label: reportStatusLabel[report.status] || report.status }
}

const slots = computed(() => {
  const initialDone = isInitialDetectionDone(props.detail)
  const reviewDone = isReviewDone(props.detail)
  const mutable = !props.detail?.claimReadOnly
  const initialDraft = initialReports.value.find(r => r.status === 'DRAFT' && r.ownerUsername === userStore.username) || null
  const reviewDraft = reviewReports.value.find(r => r.status === 'DRAFT' && r.ownerUsername === userStore.username) || null
  const reviewLocked = reviewReports.value.some(r => ['SUBMITTED', 'APPROVED'].includes(r.status))
  return [
    {
      stage: 'INITIAL',
      stepNo: '1',
      title: '初次检测报告',
      stageDone: initialDone,
      canEdit: initialDone && mutable && !reviewLocked,
      editableDraft: initialDraft,
      fillLabel: '填写初检报告',
      waitHint: '初次模型检测完成后可在线填写初次检测报告（必填）。',
      missingHint: '初次检测已完成，请在线填写初次检测报告（必填，支持保存与提交；复检提交时将一并送主管审核）。',
      reports: initialReports.value,
      statusTag: stageStatusTag('INITIAL', initialDone, initialReports.value, reviewReports.value)
    },
    {
      stage: 'REVIEW',
      stepNo: '2',
      title: '复检报告',
      stageDone: reviewDone,
      canEdit: reviewDone && mutable && !reviewLocked,
      editableDraft: reviewDraft,
      fillLabel: '填写复检报告',
      waitHint: '人工复检完成后可在线填写复检报告（必填），提交后将推送主管审核。',
      missingHint: '人工复检已完成，请在线填写复检报告（必填）并提交主管审核。',
      reports: reviewReports.value,
      statusTag: stageStatusTag('REVIEW', reviewDone, reviewReports.value)
    }
  ]
})

function openReportForm(stage, existingDraft = null) {
  if (existingDraft) {
    editingReportId.value = existingDraft.reportId
    editingReportVersion.value = existingDraft.version
    draft.title = existingDraft.title || ''
    draft.narrative = existingDraft.narrative || ''
  } else {
    editingReportId.value = ''
    editingReportVersion.value = null
    const template = buildStageReportTemplate(props.detail, stage, stage === 'REVIEW' ? initialReports.value[0] : null)
    draft.title = template.title
    draft.narrative = template.narrative
  }
  submitError.value = ''
  editingStage.value = stage
}

function closeReportForm() {
  editingStage.value = ''
  editingReportId.value = ''
  editingReportVersion.value = null
  submitError.value = ''
}

async function saveReport(alsoSubmit, confirmInitial = false) {
  const title = draft.title.trim()
  const narrative = draft.narrative.trim()
  if (!title) { submitError.value = '请填写报告标题（必填）'; return }
  if (!narrative) { submitError.value = '请填写报告正文与结论（必填）'; return }
  submitting.value = true
  submitMode.value = alsoSubmit ? 'submit' : (confirmInitial ? 'confirm' : 'draft')
  submitError.value = ''
  const headers = { 'X-Report-Action': 'update' }
  try {
    let saved
    if (editingReportId.value) {
      saved = unwrap(await request.put(`/api/detection/reports/${encodeURIComponent(editingReportId.value)}`, {
        expectedVersion: editingReportVersion.value,
        title,
        narrative,
        requestId: makeRequestId('rpt_edit')
      }, { headers }))
    } else {
      saved = unwrap(await request.post('/api/detection/reports', {
        taskId: props.detail.taskId,
        title,
        narrative,
        requestId: makeRequestId('rpt_create')
      }, { headers }))
    }
    const shouldSubmit = alsoSubmit && editingStage.value !== 'INITIAL'
    if (shouldSubmit && saved?.reportId) {
      unwrap(await request.post(`/api/detection/reports/${encodeURIComponent(saved.reportId)}/submit`, {
        expectedVersion: saved.version,
        requestId: makeRequestId('rpt_submit')
      }, { headers }))
      ElMessage.success('复检报告（含初次检测报告）已提交，已推送主管审核')
    } else if (editingStage.value === 'INITIAL') {
      ElMessage.success(confirmInitial ? '初次检测报告已提交，待复检完成后将一并送主管审核' : '初次检测报告已保存')
    } else {
      ElMessage.success('复检报告已保存（待提交），可随时编辑或提交主管审核')
    }
    closeReportForm()
    await loadReports()
  } catch (err) {
    submitError.value = err?.response?.data?.message || err?.message || '报告保存失败，请重试'
  } finally {
    submitting.value = false
    submitMode.value = ''
  }
}

async function submitExistingDraft(report) {
  submittingId.value = report.reportId
  try {
    unwrap(await request.post(`/api/detection/reports/${encodeURIComponent(report.reportId)}/submit`, {
      expectedVersion: report.version,
      requestId: makeRequestId('rpt_submit')
    }, { headers: { 'X-Report-Action': 'update' } }))
    ElMessage.success('复检报告已提交，已推送主管审核')
    await loadReports()
  } catch (err) {
    ElMessage.error(err?.response?.data?.message || err?.message || '提交失败，请重试')
  } finally {
    submittingId.value = ''
  }
}

async function submitInlineDecision(decision) {
  const report = latestReviewReport.value
  if (!report || deciding.value) return
  const reason = approvalReason.value.trim()
  if (!reason) {
    decisionError.value = '请填写主管审核意见（必填）'
    return
  }
  deciding.value = true
  decidingAction.value = decision
  decisionError.value = ''
  const headers = { 'X-Report-Action': 'update' }
  try {
    const preview = unwrap(await request.post(`/api/detection/reports/${encodeURIComponent(report.reportId)}/decision-preview`, {
      expectedVersion: report.version,
      decision,
      reason
    }, { headers }))
    unwrap(await request.post(`/api/detection/reports/${encodeURIComponent(report.reportId)}/decision`, {
      expectedVersion: preview.report.version,
      decision: preview.decision,
      reason: preview.reason,
      confirmationToken: preview.confirmationToken,
      requestId: makeRequestId('rpt_decide')
    }, { headers }))
    approvalReason.value = ''
    ElMessage.success(decision === 'APPROVE' ? '主管审核已通过，本任务整体链路已完成' : '报告已退回修改')
    await loadReports()
  } catch (err) {
    decisionError.value = err?.response?.data?.message || err?.message || '审核提交失败，请重试'
  } finally {
    deciding.value = false
    decidingAction.value = ''
  }
}

async function exportMarkdown(report) {
  exportingId.value = report.reportId
  try {
    const response = await request.post(`/api/detection/reports/${encodeURIComponent(report.reportId)}/export`, null, {
      headers: { 'X-Report-Action': 'update' },
      params: { format: 'md' },
      responseType: 'blob'
    })
    const url = URL.createObjectURL(new Blob([response.data], { type: 'text/markdown;charset=utf-8' }))
    const a = document.createElement('a')
    a.href = url
    a.download = `${report.reportId}.md`
    a.click()
    URL.revokeObjectURL(url)
  } catch (err) {
    ElMessage.error(err?.response?.data?.message || '导出报告失败')
  } finally {
    exportingId.value = ''
  }
}
</script>

<style scoped>
.task-stage-reports { margin-top: 20px; padding: 18px 0; border-top: 1px solid var(--app-border, #e2e8f0); }
.stage-reports-head { display: flex; flex-wrap: wrap; align-items: flex-start; justify-content: space-between; gap: 10px; margin-bottom: 14px; }
.stage-reports-head h4 { display: flex; align-items: center; gap: 8px; margin: 0; font-size: 15px; font-weight: 650; color: var(--app-text, #0f172a); }
.stage-reports-head h4 .el-icon { color: var(--app-primary, #2563eb); }
.stage-reports-head-actions { display: flex; align-items: center; gap: 10px; }
.stage-reports-manage-link { display: inline-flex; align-items: center; gap: 4px; font-size: 12.5px; color: var(--app-primary, #2563eb); text-decoration: none; font-weight: 550; }
.stage-reports-manage-link:hover { text-decoration: underline; }
.stage-reports-alert { margin-bottom: 12px; }

.stage-report-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14px; }
.stage-report-slot { min-width: 0; padding: 16px 18px; border: 1px solid var(--surface-line, #e4e9f0); border-radius: 12px; background: #f8fafd; transition: border-color 160ms ease, box-shadow 160ms ease; }
.stage-report-slot[data-filled=true] { background: #ffffff; box-shadow: 0 1px 3px #0f172a0a; }
.stage-approval-slot { grid-column: 1 / -1; }
.stage-approval-slot[data-approved=true] { background: #f0fdf4; border-color: #bbf7d0; }
.slot-header { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; margin-bottom: 10px; }
.slot-title-wrap { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.slot-step-badge { display: inline-grid; place-items: center; width: 20px; height: 20px; border-radius: 999px; background: #e2e8f0; color: #475569; font-style: normal; font-size: 11px; font-weight: 700; }
.slot-step-badge[data-done=true] { background: #dbeafe; color: #1d4ed8; }
.stage-approval-slot[data-approved=true] .slot-step-badge { background: #dcfce7; color: #15803d; }
.slot-title-wrap strong { font-size: 14.5px; font-weight: 660; color: var(--app-text, #0f172a); }
.slot-empty-note { margin: 0; font-size: 12.5px; line-height: 1.65; color: var(--app-text-secondary, #475569); }
.slot-pending-fill { padding: 10px 12px; border-radius: 8px; background: #fffbeb; border: 1px solid #fde68a; color: #92400e; }

.stage-fill-form, .inline-approval-form { display: grid; gap: 10px; margin-top: 10px; padding: 12px; border: 1px solid var(--app-border, #cbd5e1); border-radius: 8px; background: #ffffff; }
.fill-field { display: grid; gap: 4px; }
.fill-field > span { font-size: 12px; font-weight: 550; color: var(--app-text-secondary, #475569); }
.required-mark { color: #dc2626; font-style: normal; margin-left: 2px; }
.fill-form-actions { display: flex; justify-content: flex-end; flex-wrap: wrap; gap: 8px; }

.approval-result-box { display: grid; gap: 6px; padding: 10px 12px; border-radius: 8px; font-size: 12.5px; }
.approval-result-box.is-approved { background: #ffffff; border: 1px solid #bbf7d0; color: #166534; }
.approval-result-box.is-rejected { background: #fef2f2; border: 1px solid #fecaca; color: #991b1b; }
.approval-result-line { display: flex; flex-wrap: wrap; align-items: baseline; justify-content: space-between; gap: 6px 12px; }
.approval-reason-text { margin: 0; color: var(--app-text-secondary, #475569); }
.approval-pending-box { display: grid; gap: 8px; }

.slot-report-list { list-style: none; padding: 0; margin: 10px 0 0; display: grid; gap: 10px; }
.slot-report-item { padding: 12px; border: 1px solid var(--app-border, #e2e8f0); border-radius: 8px; background: #ffffff; }
.report-item-top { display: flex; align-items: flex-start; justify-content: space-between; gap: 8px; }
.report-item-title { font-size: 13.5px; font-weight: 600; color: var(--app-text, #0f172a); overflow-wrap: anywhere; }
.report-item-meta { display: flex; flex-wrap: wrap; gap: 4px 12px; margin-top: 6px; font-size: 11.5px; color: var(--app-text-secondary, #475569); }
.report-decision-note { margin: 8px 0 0; padding: 6px 10px; border-radius: 6px; background: var(--app-surface-muted, #f8fafc); font-size: 12px; color: var(--app-text-secondary, #475569); }
.report-content-viewer { margin-top: 8px; }
.report-content-viewer summary { cursor: pointer; font-size: 12px; font-weight: 550; color: var(--app-primary, #2563eb); }
.report-narrative-pre { margin: 8px 0 0; padding: 10px 12px; border-radius: 6px; background: var(--app-surface-muted, #f8fafc); border: 1px solid var(--app-border, #e2e8f0); font-family: inherit; font-size: 12.5px; line-height: 1.65; white-space: pre-wrap; overflow-wrap: anywhere; max-height: 240px; overflow-y: auto; color: var(--app-text, #0f172a); }
.report-item-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; margin-top: 8px; padding-top: 8px; border-top: 1px solid var(--app-border, #f1f5f9); font-size: 12px; }
.report-item-actions a { display: inline-flex; align-items: center; gap: 4px; color: var(--app-primary, #2563eb); text-decoration: none; }
.report-item-actions a:hover { text-decoration: underline; }
@media (max-width: 760px) { .stage-report-grid { grid-template-columns: minmax(0, 1fr); } }
</style>
