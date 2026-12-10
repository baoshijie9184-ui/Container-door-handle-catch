<template>
  <section class="task-stage-reports" aria-label="初检与复检报告">
    <header class="stage-reports-head">
      <div>
        <h4><AppIcon name="Document" :size="17" />检测与复检报告</h4>
      </div>
      <div class="stage-reports-head-actions">
        <el-button size="small" :loading="loading" @click="loadReports"><AppIcon name="Refresh" :size="14" />刷新报告</el-button>
        <router-link class="stage-reports-manage-link" :to="{ path: '/quality/reports', query: { relatedTaskId: detail.taskId } }">
          打开报告中心<AppIcon name="ArrowRight" :size="13" />
        </router-link>
      </div>
    </header>

    <el-alert v-if="error" :title="error" type="warning" :closable="false" show-icon class="stage-reports-alert" />

    <div class="stage-report-grid">
      <article v-for="slot in slots" :key="slot.stage" class="stage-report-slot" :data-ready="slot.stageDone" :data-uploaded="slot.reports.length > 0">
        <header class="slot-header">
          <div class="slot-title-wrap">
            <i class="slot-step-badge" :data-done="slot.stageDone" aria-hidden="true">{{ slot.stepNo }}</i>
            <strong>{{ slot.title }}</strong>
            <el-tag :type="slot.statusTag.type" size="small" effect="light">{{ slot.statusTag.label }}</el-tag>
          </div>
          <el-button
            v-if="slot.canUpload && editingStage !== slot.stage"
            size="small"
            :type="slot.reports.length ? 'default' : 'primary'"
            :plain="slot.reports.length > 0"
            @click="openUploadForm(slot.stage)"
          >
            <AppIcon name="Upload" :size="14" />{{ slot.reports.length ? '补充上传' : slot.uploadLabel }}
          </el-button>
        </header>

        <p v-if="!slot.stageDone" class="slot-empty-note">{{ slot.waitHint }}</p>
        <p v-else-if="loading && !slot.reports.length" class="slot-empty-note" role="status">正在读取已上传报告…</p>
        <p v-else-if="!slot.reports.length && editingStage !== slot.stage" class="slot-empty-note slot-pending-upload">
          {{ slot.missingHint }}
        </p>

        <form v-if="editingStage === slot.stage" class="stage-upload-form" @submit.prevent="saveReport(slot.stage === 'REVIEW')">
          <div class="upload-file-row">
            <label class="file-import-btn">
              <AppIcon name="Upload" :size="14" />导入本地报告文件（.md / .txt）
              <input type="file" accept=".md,.txt,.markdown,text/plain,text/markdown" :disabled="submitting" @change="handleFileImport" />
            </label>
            <span v-if="importedFileName" class="imported-file-name">已导入：{{ importedFileName }}</span>
          </div>
          <label class="upload-field">
            <span>报告标题</span>
            <el-input v-model="draft.title" maxlength="120" show-word-limit :disabled="submitting" placeholder="填写报告标题" />
          </label>
          <label class="upload-field">
            <span>报告正文与结论</span>
            <el-input v-model="draft.narrative" type="textarea" :rows="6" maxlength="10000" show-word-limit :disabled="submitting" placeholder="可直接编辑或导入本地 Markdown/TXT 报告内容" />
          </label>
          <el-alert v-if="submitError" :title="submitError" type="error" :closable="false" show-icon />
          <div class="upload-form-actions">
            <el-button size="small" :disabled="submitting" @click="closeUploadForm">取消</el-button>
            <template v-if="slot.stage === 'INITIAL'">
              <el-button size="small" type="primary" :loading="submitting && submitMode === 'draft'" :disabled="submitting" native-type="submit">保存初检报告</el-button>
            </template>
            <template v-else>
              <el-button size="small" :loading="submitting && submitMode === 'draft'" :disabled="submitting" @click="saveReport(false)">保存草稿</el-button>
              <el-button size="small" type="primary" :loading="submitting && submitMode === 'submit'" :disabled="submitting" native-type="submit">上传并一并提交审批</el-button>
            </template>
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
              <span>上传人：{{ report.ownerUsername || '未记录' }}</span>
              <span>{{ report.submittedAt ? '提交于 ' + time(report.submittedAt) : '更新于 ' + time(report.updatedAt || report.createdAt) }}</span>
            </div>
            <p v-if="report.decisionReason" class="report-decision-note">
              审批意见（{{ report.deciderUsername || '主管' }}）：{{ report.decisionReason }}
            </p>
            <details class="report-content-viewer" :open="idx === 0">
              <summary>查看报告正文</summary>
              <pre class="report-narrative-pre">{{ report.narrative }}</pre>
            </details>
            <div class="report-item-actions">
              <router-link :to="{ path: '/quality/reports', query: { relatedTaskId: detail.taskId, reportId: report.reportId } }">
                {{ slot.stage === 'INITIAL' ? '查看报告详情' : '前往审批与详情' }}<AppIcon name="ArrowRight" :size="13" />
              </router-link>
              <el-button
                v-if="slot.stage === 'REVIEW' && report.status === 'DRAFT' && report.ownerUsername === userStore.username"
                link
                type="primary"
                size="small"
                :loading="submittingId === report.reportId"
                @click="submitExistingDraft(report)"
              >提交审批</el-button>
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
const importedFileName = ref('')
const submitting = ref(false)
const submitMode = ref('')
const submitError = ref('')
const submittingId = ref('')
const exportingId = ref('')
const draft = reactive({ title: '', narrative: '' })

let loadGen = 0

const reportStatusLabel = { DRAFT: '草稿', SUBMITTED: '待审批', APPROVED: '已审批', REJECTED: '已退回', WITHDRAWN: '已撤回' }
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
  submitError.value = ''
  importedFileName.value = ''
  void loadReports()
}, { immediate: true })

function stageStatusTag(stage, stageDone, list, relatedReviewList = []) {
  if (stage === 'INITIAL') {
    if (relatedReviewList.some(r => r.status === 'APPROVED')) return { type: 'success', label: '已随复检审批' }
    if (relatedReviewList.some(r => r.status === 'SUBMITTED')) return { type: 'warning', label: '已随复检提交审批' }
    if (list.length > 0) return { type: 'success', label: '已留档 · 免单独审批' }
    if (stageDone) return { type: 'info', label: '待上传留档' }
    return { type: 'info', label: '等待阶段完成' }
  }
  if (list.some(r => r.status === 'APPROVED')) return { type: 'success', label: '已审批' }
  if (list.some(r => r.status === 'SUBMITTED')) return { type: 'warning', label: '已上传 · 待审批' }
  if (list.some(r => r.status === 'DRAFT')) return { type: 'info', label: '已有草稿' }
  if (list.some(r => r.status === 'REJECTED')) return { type: 'danger', label: '已退回 · 需重传' }
  if (stageDone) return { type: 'warning', label: '待上传报告' }
  return { type: 'info', label: '等待阶段完成' }
}

function itemStatusTag(stage, report) {
  if (stage === 'INITIAL' && report.status === 'DRAFT') {
    if (reviewReports.value.some(r => r.status === 'APPROVED')) return { type: 'success', label: '已随复检审批' }
    if (reviewReports.value.some(r => r.status === 'SUBMITTED')) return { type: 'warning', label: '已随复检提交' }
    return { type: 'success', label: '已留档 · 免单独审批' }
  }
  return { type: reportStatusType[report.status] || 'info', label: reportStatusLabel[report.status] || report.status }
}

const initialReports = computed(() => reports.value.filter(r => classifyReportStage(r) === 'INITIAL'))
const reviewReports = computed(() => reports.value.filter(r => classifyReportStage(r) === 'REVIEW'))

const slots = computed(() => {
  const initialDone = isInitialDetectionDone(props.detail)
  const reviewDone = isReviewDone(props.detail)
  const mutable = !props.detail?.claimReadOnly
  return [
    {
      stage: 'INITIAL',
      stepNo: '1',
      title: '初次检测报告',
      stageDone: initialDone,
      canUpload: initialDone && mutable,
      uploadLabel: '上传初检报告',
      waitHint: '初次模型检测完成后可上传初次检测报告。',
      missingHint: '初次检测已完成，可上传初次检测报告留档（无需单独审批，复检完成后连同复检报告一并提交审批）。',
      reports: initialReports.value,
      statusTag: stageStatusTag('INITIAL', initialDone, initialReports.value, reviewReports.value)
    },
    {
      stage: 'REVIEW',
      stepNo: '2',
      title: '复检报告',
      stageDone: reviewDone,
      canUpload: reviewDone && mutable,
      uploadLabel: '上传复检报告',
      waitHint: '人工复检完成后可上传复检报告。',
      missingHint: '人工复检已完成，请上传复检报告并连同初次检测报告一并提交主管审批。',
      reports: reviewReports.value,
      statusTag: stageStatusTag('REVIEW', reviewDone, reviewReports.value)
    }
  ]
})

function openUploadForm(stage) {
  const template = buildStageReportTemplate(props.detail, stage, stage === 'REVIEW' ? initialReports.value[0] : null)
  draft.title = template.title
  draft.narrative = template.narrative
  importedFileName.value = ''
  submitError.value = ''
  editingStage.value = stage
}

function closeUploadForm() {
  editingStage.value = ''
  importedFileName.value = ''
  submitError.value = ''
}

async function handleFileImport(event) {
  const file = event?.target?.files?.[0]
  if (!file) return
  if (file.size > 512 * 1024) {
    submitError.value = '报告文件过大（请控制在 512 KB 以内的 .md 或 .txt 文本报告）'
    event.target.value = ''
    return
  }
  try {
    const text = (await file.text()).trim()
    if (!text) {
      submitError.value = '所选文件内容为空'
    } else {
      draft.narrative = text.slice(0, 10000)
      importedFileName.value = file.name
      submitError.value = ''
    }
  } catch {
    submitError.value = '无法读取所选报告文件，请检查文件编码'
  } finally {
    event.target.value = ''
  }
}

async function saveReport(alsoSubmit) {
  const title = draft.title.trim()
  const narrative = draft.narrative.trim()
  if (!title) { submitError.value = '请填写报告标题'; return }
  if (!narrative) { submitError.value = '请填写报告正文内容或导入本地报告文件'; return }
  submitting.value = true
  submitMode.value = alsoSubmit ? 'submit' : 'draft'
  submitError.value = ''
  const headers = { 'X-Report-Action': 'update' }
  try {
    const created = unwrap(await request.post('/api/detection/reports', {
      taskId: props.detail.taskId,
      title,
      narrative,
      requestId: makeRequestId('rpt_create')
    }, { headers }))
    const shouldSubmit = alsoSubmit && editingStage.value !== 'INITIAL'
    if (shouldSubmit && created?.reportId) {
      unwrap(await request.post(`/api/detection/reports/${encodeURIComponent(created.reportId)}/submit`, {
        expectedVersion: created.version,
        requestId: makeRequestId('rpt_submit')
      }, { headers }))
      ElMessage.success('复检报告（含初次检测报告）已上传并提交审批')
    } else if (editingStage.value === 'INITIAL') {
      ElMessage.success('初次检测报告已保存留档，复检完成后将连同复检报告一并提交审批')
    } else {
      ElMessage.success('报告草稿已保存，可在详情中随时查看或提交审批')
    }
    editingStage.value = ''
    importedFileName.value = ''
    await loadReports()
  } catch (err) {
    submitError.value = err?.response?.data?.message || err?.message || '报告上传失败，请重试'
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
    ElMessage.success('报告已提交审批')
    await loadReports()
  } catch (err) {
    ElMessage.error(err?.response?.data?.message || err?.message || '提交失败，请重试')
  } finally {
    submittingId.value = ''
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
.stage-reports-hint { margin: 4px 0 0; font-size: 12px; color: var(--app-text-secondary, #475569); }
.stage-reports-head-actions { display: flex; align-items: center; gap: 10px; }
.stage-reports-manage-link { display: inline-flex; align-items: center; gap: 4px; font-size: 12.5px; color: var(--app-primary, #2563eb); text-decoration: none; font-weight: 550; }
.stage-reports-manage-link:hover { text-decoration: underline; }
.stage-reports-alert { margin-bottom: 12px; }

.stage-report-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14px; }
.stage-report-slot { min-width: 0; padding: 16px 18px; border: 1px solid var(--surface-line, #e4e9f0); border-radius: 12px; background: #f8fafd; transition: border-color 160ms ease, box-shadow 160ms ease; }
.stage-report-slot[data-uploaded=true] { background: #ffffff; box-shadow: 0 1px 3px #0f172a0a; }
.slot-header { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; margin-bottom: 10px; }
.slot-title-wrap { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.slot-step-badge { display: inline-grid; place-items: center; width: 20px; height: 20px; border-radius: 999px; background: #e2e8f0; color: #475569; font-style: normal; font-size: 11px; font-weight: 700; }
.slot-step-badge[data-done=true] { background: #dbeafe; color: #1d4ed8; }
.slot-title-wrap strong { font-size: 14.5px; font-weight: 660; color: var(--app-text, #0f172a); }
.slot-empty-note { margin: 0; font-size: 12.5px; line-height: 1.65; color: var(--app-text-secondary, #475569); }
.slot-pending-upload { padding: 10px 12px; border-radius: 8px; background: #fffbeb; border: 1px solid #fde68a; color: #92400e; }

.stage-upload-form { display: grid; gap: 10px; margin-top: 10px; padding: 12px; border: 1px solid var(--app-border, #cbd5e1); border-radius: 8px; background: #ffffff; }
.upload-file-row { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.file-import-btn { display: inline-flex; align-items: center; gap: 5px; padding: 5px 10px; border: 1px dashed var(--app-primary, #2563eb); border-radius: 6px; color: var(--app-primary, #2563eb); font-size: 12px; font-weight: 550; cursor: pointer; background: var(--app-primary-soft, #eff6ff); }
.file-import-btn input { display: none; }
.imported-file-name { font-size: 12px; color: var(--app-text-secondary, #475569); }
.upload-field { display: grid; gap: 4px; }
.upload-field > span { font-size: 12px; font-weight: 550; color: var(--app-text-secondary, #475569); }
.upload-form-actions { display: flex; justify-content: flex-end; flex-wrap: wrap; gap: 8px; }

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
