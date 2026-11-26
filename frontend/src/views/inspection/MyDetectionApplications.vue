<template>
  <section class="page-shell my-applications-page">
    <PageHero title="图片上传与检测申请" icon="DocumentAdd" description="填写拟上传图片的批次数量、检测策略与说明，提交给企业主管审批派单；审批通过后可直接上传原图并跟进任务。">
      <template #actions>
        <router-link to="/upload" class="hero-upload-link">
          <el-button><AppIcon name="Upload" :size="16" />去上传图片</el-button>
        </router-link>
        <el-button :loading="loading" @click="loadApplications"><AppIcon name="Refresh" :size="16" />刷新</el-button>
      </template>
    </PageHero>

    <div class="application-workspace">
      <!-- 申请表单 -->
      <section class="form-panel application-form-card" aria-labelledby="apply-form-title">
        <div class="collection-heading">
          <h2 id="apply-form-title"><AppIcon name="EditPen" :size="18" />发起上传与检测申请</h2>
          <span>提交后将推送至主管审批中心</span>
        </div>

        <el-form
          ref="formRef"
          :model="form"
          :rules="rules"
          label-position="top"
          class="apply-form-body"
          @submit.prevent="submitApplication"
        >
          <div class="apply-form-grid">
            <el-form-item label="拟上传图片数量（张）" prop="imageCount">
              <el-input-number
                v-model="form.imageCount"
                :min="1"
                :max="5000"
                :step="10"
                controls-position="right"
                style="width: 100%"
              />
              <p class="managed-field-help">单个申请工作单元支持 1–5000 张原图，请按本次拟上传文件夹实际规模填写。</p>
            </el-form-item>

            <el-form-item label="期望检测模型（选填）" prop="modelVersion">
              <el-select
                v-model="form.modelVersion"
                clearable
                filterable
                placeholder="默认由主管派单时指定"
                style="width: 100%"
                :loading="modelsLoading"
              >
                <el-option
                  v-for="m in modelOptions"
                  :key="m.value"
                  :label="m.label"
                  :value="m.value"
                />
              </el-select>
              <p class="managed-field-help">可优先指定目标检测模型版本，留空则由主管按产线策略分配。</p>
            </el-form-item>
          </div>

          <el-form-item label="检测策略" prop="strategy">
            <el-radio-group v-model="form.strategy">
              <el-radio-button label="UNDETECTED_ONLY">仅检测未检原图（推荐）</el-radio-button>
              <el-radio-button label="ALL">全量重新检测</el-radio-button>
            </el-radio-group>
          </el-form-item>

          <el-form-item label="申请说明与批次备注" prop="remark">
            <el-input
              v-model="form.remark"
              type="textarea"
              :rows="3"
              maxlength="1000"
              show-word-limit
              placeholder="请填写本次拟上传图片的港口/工单号/批次说明、采集设备及检测用途，方便主管快速审批…"
            />
          </el-form-item>

          <el-alert v-if="submitError" :title="submitError" type="error" show-icon :closable="false" class="apply-alert" />
          <el-alert v-if="submitSuccess" :title="submitSuccess" type="success" show-icon :closable="true" class="apply-alert" @close="submitSuccess = ''" />

          <div class="apply-form-actions">
            <span class="apply-form-hint">当前申请工号：<strong>{{ user.username || '—' }}</strong></span>
            <div class="apply-form-btns">
              <el-button :disabled="submitting" @click="resetForm">重置表单</el-button>
              <el-button type="primary" native-type="submit" :loading="submitting">
                <AppIcon v-if="!submitting" name="Promotion" :size="16" />提交上传与检测申请
              </el-button>
            </div>
          </div>
        </el-form>
      </section>

      <!-- 完成检测后提交检测元数据审批 -->
      <section class="form-panel application-form-card" aria-labelledby="meta-submit-title">
        <div class="collection-heading">
          <h2 id="meta-submit-title"><AppIcon name="DocumentChecked" :size="18" />提交检测结果与检测元数据审批</h2>
          <span>检测员工完成任务后，提交模型元数据与结果摘要供主管审批</span>
        </div>

        <el-form
          ref="metaFormRef"
          :model="metaForm"
          :rules="metaRules"
          label-position="top"
          class="apply-form-body"
          @submit.prevent="submitDetectionMetadata"
        >
          <div class="apply-form-grid">
            <el-form-item label="已完成检测任务" prop="taskId">
              <el-select
                v-model="metaForm.taskId"
                filterable
                clearable
                placeholder="选择本人或可见的已完成检测任务"
                style="width: 100%"
                :loading="completedTasksLoading"
                @change="onSelectCompletedTask"
              >
                <el-option
                  v-for="t in completedTaskOptions"
                  :key="t.taskId"
                  :label="t.label"
                  :value="t.taskId"
                />
              </el-select>
            </el-form-item>

            <el-form-item label="检测元数据摘要（模型 / 图片数）" prop="title">
              <el-input
                v-model="metaForm.title"
                maxlength="120"
                placeholder="自动生成审批标题，也可按批次微调"
              />
            </el-form-item>
          </div>

          <el-form-item label="检测元数据与结果核对说明" prop="narrative">
            <el-input
              v-model="metaForm.narrative"
              type="textarea"
              :rows="3"
              maxlength="1500"
              show-word-limit
              placeholder="包含检测模型版本、阈值、图片总数/成功数、主要缺陷分布及自检结论，提交后由主管审批通过进入校验归档…"
            />
          </el-form-item>

          <el-alert v-if="metaError" :title="metaError" type="error" show-icon :closable="false" class="apply-alert" />
          <el-alert v-if="metaSuccess" :title="metaSuccess" type="success" show-icon :closable="true" class="apply-alert" @close="metaSuccess = ''" />

          <div class="apply-form-actions">
            <span class="apply-form-hint">提交后自动进入主管 <strong>审批中心 → 质检报告与结果审批</strong></span>
            <div class="apply-form-btns">
              <el-button type="primary" native-type="submit" :loading="metaSubmitting" :disabled="!completedTaskOptions.length && !metaForm.taskId">
                <AppIcon v-if="!metaSubmitting" name="DocumentChecked" :size="16" />提交检测元数据审批
              </el-button>
            </div>
          </div>
        </el-form>
      </section>

      <!-- 我的申请记录 -->
      <section class="table-panel application-table-card" aria-labelledby="my-apply-list-title">
        <div class="collection-heading">
          <h2 id="my-apply-list-title"><AppIcon name="List" :size="18" />我的申请记录</h2>
          <span>{{ loading ? '正在读取…' : error ? '读取失败' : `共 ${applications.length} 条` }}</span>
        </div>

        <el-alert v-if="error && applications.length" :title="error" type="error" :closable="false" />
        <el-table :data="applications" row-key="workUnitId" v-loading="loading" aria-label="我的检测申请列表">
          <template #empty>
            <CollectionEmptyState
              :loading="loading"
              :error="error"
              empty-title="暂无申请记录"
              empty-description="在上方填写表单提交后，即可在此实时跟踪主管审批与派单进度。"
              @retry="loadApplications"
            />
          </template>

          <el-table-column label="申请号与时间" min-width="230">
            <template #default="{ row }">
              <div class="management-row-identity">
                <strong>{{ row.workUnitId }}</strong>
                <small>提交时间：{{ formatTime(row.createdAt) }}</small>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="申请规模与策略" min-width="180">
            <template #default="{ row }">
              <div class="management-row-identity">
                <strong>{{ knownCount(row.imageCount) ?? '—' }} 张原图</strong>
                <small>{{ row.strategy === 'ALL' ? '全量重新检测' : '仅检测未检原图' }}</small>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="期望模型与说明" min-width="260">
            <template #default="{ row }">
              <div class="management-row-identity">
                <span v-if="row.modelVersion">模型：{{ row.modelVersion }}</span>
                <span v-else>模型：由主管指定</span>
                <small>{{ row.remark || '未填写说明' }}</small>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="审批状态" min-width="200">
            <template #default="{ row }">
              <div class="management-row-status">
                <StatusBadge domain="report" :code="statusPresentation(row).badge" :label="statusPresentation(row).label" />
                <small v-if="row.decisionReason">原因：{{ row.decisionReason }}</small>
                <small v-else-if="row.batchId">已关联任务：{{ row.batchId }}</small>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="操作" width="180" fixed="right">
            <template #default="{ row }">
              <div class="management-row-actions">
                <el-button
                  v-if="canWithdraw(row)"
                  size="small"
                  type="danger"
                  plain
                  @click="openWithdraw(row)"
                >撤回申请</el-button>
                <router-link
                  v-else-if="row.batchId"
                  :to="{ path: '/inspection/tasks', query: { keyword: row.batchId } }"
                  class="action-link"
                >查看派单任务</router-link>
                <router-link
                  v-else-if="row.status === 'REJECTED' || row.status === 'WITHDRAWN'"
                  to="/upload"
                  class="action-link"
                >前往上传页</router-link>
                <span v-else class="action-muted">—</span>
              </div>
            </template>
          </el-table-column>
        </el-table>
      </section>
    </div>

    <!-- 撤回申请弹窗 -->
    <el-dialog
      v-model="withdrawDialog.visible"
      title="撤回上传与检测申请"
      width="min(480px, 94vw)"
      destroy-on-close
      :close-on-click-modal="false"
    >
      <p class="withdraw-summary">
        确认撤回申请 <code>{{ withdrawDialog.row?.workUnitId }}</code>（{{ withdrawDialog.row?.imageCount }} 张图片）？撤回后主管端将不再显示该待办。
      </p>
      <el-form label-position="top" @submit.prevent="confirmWithdraw">
        <el-form-item label="撤回原因（选填）">
          <el-input
            v-model="withdrawDialog.reason"
            type="textarea"
            :rows="2"
            maxlength="500"
            show-word-limit
            placeholder="例如：批次数量调整，需重新提交"
          />
        </el-form-item>
      </el-form>
      <el-alert v-if="withdrawDialog.error" :title="withdrawDialog.error" type="error" :closable="false" />
      <template #footer>
        <el-button :disabled="withdrawDialog.busy" @click="withdrawDialog.visible = false">取消</el-button>
        <el-button type="danger" :loading="withdrawDialog.busy" @click="confirmWithdraw">确认撤回</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import AppIcon from '@/components/AppIcon.vue'
import CollectionEmptyState from '@/components/CollectionEmptyState.vue'
import PageHero from '@/components/PageHero.vue'
import StatusBadge from '@/components/StatusBadge.vue'
import { captureAccountRequest } from '@/api/request'
import { useUserStore } from '@/stores/user'
import { beijingDateTime } from '@/utils/beijingTime'
import { knownCount } from '@/utils/countPresentation'

const user = useUserStore()
const api = captureAccountRequest()

const formRef = ref(null)
const form = reactive({
  imageCount: 50,
  strategy: 'UNDETECTED_ONLY',
  modelVersion: '',
  remark: ''
})
const rules = {
  imageCount: [
    { required: true, message: '请输入拟上传图片数量', trigger: 'change' },
    { type: 'number', min: 1, max: 5000, message: '图片数量须在 1 至 5000 之间', trigger: 'change' }
  ],
  remark: [
    { required: true, message: '请简要填写本次上传批次说明或检测用途', trigger: 'blur' },
    { min: 4, max: 1000, message: '说明内容需在 4–1000 字之间', trigger: 'blur' }
  ]
}

const submitting = ref(false)
const submitError = ref('')
const submitSuccess = ref('')
const currentRequestId = ref(crypto.randomUUID())

const modelsLoading = ref(false)
const modelOptions = ref([])

const loading = ref(false)
const error = ref('')
const applications = ref([])

const withdrawDialog = reactive({
  visible: false,
  row: null,
  reason: '',
  busy: false,
  error: '',
  requestId: ''
})

const metaFormRef = ref(null)
const metaForm = reactive({ taskId: '', title: '', narrative: '' })
const metaRules = {
  taskId: [{ required: true, message: '请选择需要提交审批的已完成检测任务', trigger: 'change' }],
  title: [{ required: true, message: '请填写检测元数据审批标题', trigger: 'blur' }],
  narrative: [
    { required: true, message: '请填写检测元数据与自检说明', trigger: 'blur' },
    { min: 8, max: 1500, message: '说明需在 8–1500 字之间', trigger: 'blur' }
  ]
}
const completedTasksLoading = ref(false)
const completedTaskOptions = ref([])
const metaSubmitting = ref(false)
const metaError = ref('')
const metaSuccess = ref('')

async function loadCompletedTasks() {
  completedTasksLoading.value = true
  try {
    const res = await api.get('/api/detection/board', { params: { page: 1, size: 30 } })
    const items = res.data?.data?.items || []
    completedTaskOptions.value = items
      .filter(r => r && r.taskId && r.modelStatus === 'COMPLETED')
      .map(r => ({
        taskId: r.taskId,
        model: r.model || '默认模型',
        totalImages: r.totalImages ?? 0,
        processedImages: r.processedImages ?? 0,
        folder: r.folder || r.taskId,
        label: `${r.folder || r.taskId} · ${r.taskId}（${r.processedImages ?? 0}/${r.totalImages ?? 0} 张 · ${r.model || '已检'}）`
      }))
  } catch {
    // 非阻塞
  } finally {
    completedTasksLoading.value = false
  }
}

function onSelectCompletedTask(taskId) {
  const picked = completedTaskOptions.value.find(t => t.taskId === taskId)
  if (!picked) return
  metaForm.title = `${picked.folder} 检测结果与元数据审批`
  metaForm.narrative = `任务编号：${picked.taskId}；检测模型版本：${picked.model}；已完成处理图片 ${picked.processedImages}/${picked.totalImages} 张；OSS 原图与检测结果元数据已核对完整，现提交主管审批通过并进入人工校验归档。`
}

async function submitDetectionMetadata() {
  metaError.value = ''
  metaSuccess.value = ''
  try {
    await metaFormRef.value?.validate()
  } catch {
    return
  }
  metaSubmitting.value = true
  try {
    const createReqId = crypto.randomUUID()
    const createdRes = await api.post('/api/detection/reports', {
      taskId: metaForm.taskId,
      title: metaForm.title.trim(),
      narrative: metaForm.narrative.trim(),
      requestId: createReqId
    })
    const created = createdRes.data?.data || createdRes.data
    if (!created?.reportId) throw new Error(createdRes.data?.message || '检测元数据审批单创建失败')
    const submitReqId = crypto.randomUUID()
    await api.post(`/api/detection/reports/${encodeURIComponent(created.reportId)}/submit`, {
      expectedVersion: created.version ?? 1,
      requestId: submitReqId
    })
    metaSuccess.value = `检测元数据审批单 ${created.reportId} 已提交，已推送至主管审批中心等待审批通过。`
    ElMessage.success('检测结果与元数据已提交主管审批')
    metaForm.taskId = ''
    metaForm.title = ''
    metaForm.narrative = ''
    metaFormRef.value?.clearValidate()
  } catch (e) {
    metaError.value = e?.response?.data?.message || e?.message || '提交检测元数据审批失败，请稍后重试。'
  } finally {
    metaSubmitting.value = false
  }
}

function formatTime(value) {
  return value ? beijingDateTime(value).slice(0, 16) : '—'
}

function canWithdraw(row) {
  return row && row.status === 'WAITING' && !row.assigneeUserId && !row.sourceBatchId && !row.batchId
}

function statusPresentation(row) {
  const status = String(row?.status || '').toUpperCase()
  if (status === 'WAITING') {
    return row?.batchId ? { badge: 'SUBMITTED', label: '已派单待检' } : { badge: 'SUBMITTED', label: '待主管审批' }
  }
  if (status === 'DISPATCHED' || status === 'ASSIGNED' || status === 'RUNNING' || status === 'IN_PROGRESS') {
    return { badge: 'APPROVED', label: '已审批派单' }
  }
  if (status === 'COMPLETED' || status === 'DONE') {
    return { badge: 'APPROVED', label: '已完成' }
  }
  if (status === 'REJECTED') {
    return { badge: 'REJECTED', label: '已驳回' }
  }
  if (status === 'WITHDRAWN') {
    return { badge: 'DRAFT', label: '已撤回' }
  }
  return { badge: 'DRAFT', label: status || '处理中' }
}

async function loadModels() {
  modelsLoading.value = true
  try {
    const res = await api.get('/api/models', { params: { page: 1, size: 50 } })
    const list = res.data?.data?.records || res.data?.data || []
    if (Array.isArray(list)) {
      modelOptions.value = list
        .filter(m => m && (m.version || m.modelName))
        .map(m => {
          const version = m.version || m.modelVersion || m.modelName
          const label = m.modelName && m.modelName !== version ? `${m.modelName} (${version})` : version
          return { value: String(version), label }
        })
    }
  } catch {
    // 选填项失败不阻塞申请
  } finally {
    modelsLoading.value = false
  }
}

async function loadApplications() {
  loading.value = true
  error.value = ''
  try {
    const res = await api.get('/api/detection/tasks/work-units/mine')
    const rows = res.data?.code === 200 && Array.isArray(res.data?.data) ? res.data.data : []
    applications.value = rows
      .filter(row => row && row.strategy !== 'OSS_FOLDER')
      .sort((a, b) => String(b.createdAt || '').localeCompare(String(a.createdAt || '')))
  } catch (e) {
    error.value = e?.response?.data?.message || '我的申请记录读取失败，请点击刷新重试。'
  } finally {
    loading.value = false
  }
}

function resetForm() {
  form.imageCount = 50
  form.strategy = 'UNDETECTED_ONLY'
  form.modelVersion = ''
  form.remark = ''
  submitError.value = ''
  currentRequestId.value = crypto.randomUUID()
  formRef.value?.clearValidate()
}

async function submitApplication() {
  submitError.value = ''
  submitSuccess.value = ''
  try {
    await formRef.value?.validate()
  } catch {
    return
  }
  submitting.value = true
  try {
    const payload = {
      requestId: currentRequestId.value,
      imageCount: Number(form.imageCount),
      strategy: form.strategy,
      modelVersion: form.modelVersion?.trim() || null,
      remark: form.remark.trim()
    }
    const res = await api.post('/api/detection/tasks/work-units/apply', payload)
    if (res.data?.code !== 200) {
      throw new Error(res.data?.message || '申请提交失败')
    }
    const created = res.data.data
    submitSuccess.value = `申请已提交（编号 ${created?.workUnitId || '已生成'}），已推送至主管审批中心。`
    ElMessage.success('上传与检测申请已提交')
    resetForm()
    await loadApplications()
  } catch (e) {
    submitError.value = e?.response?.data?.message || e?.message || '提交申请失败，请稍后重试。'
  } finally {
    submitting.value = false
  }
}

function openWithdraw(row) {
  withdrawDialog.row = row
  withdrawDialog.reason = ''
  withdrawDialog.error = ''
  withdrawDialog.requestId = crypto.randomUUID()
  withdrawDialog.visible = true
}

async function confirmWithdraw() {
  if (!withdrawDialog.row) return
  withdrawDialog.busy = true
  withdrawDialog.error = ''
  try {
    const res = await api.post(`/api/detection/tasks/work-units/${encodeURIComponent(withdrawDialog.row.workUnitId)}/withdraw`, {
      expectedVersion: withdrawDialog.row.version ?? 0,
      requestId: withdrawDialog.requestId,
      reason: withdrawDialog.reason.trim() || null
    })
    if (res.data?.code !== 200) {
      throw new Error(res.data?.message || '撤回失败')
    }
    ElMessage.success('已撤回该检测申请')
    withdrawDialog.visible = false
    await loadApplications()
  } catch (e) {
    withdrawDialog.error = e?.response?.data?.message || e?.message || '撤回失败，请刷新后重试。'
  } finally {
    withdrawDialog.busy = false
  }
}

onMounted(() => {
  loadModels()
  loadApplications()
  loadCompletedTasks()
})
</script>

<style scoped>
.hero-upload-link { text-decoration: none; }
.application-workspace { display: grid; gap: 18px; }
.apply-form-body { padding: 20px 22px 22px; }
.apply-form-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 22px; }
.apply-alert { margin-bottom: 14px; }
.apply-form-actions { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px; padding-top: 14px; border-top: 1px solid var(--app-border); }
.apply-form-hint { font-size: 13px; color: var(--app-text-secondary); }
.apply-form-btns { display: flex; flex-wrap: wrap; gap: 8px; }
.action-link { color: var(--app-primary); font-size: 13px; font-weight: 550; text-decoration: none; }
.action-link:hover { text-decoration: underline; }
.action-muted { color: var(--app-text-muted); font-size: 13px; }
.withdraw-summary { margin: 0 0 14px; font-size: 14px; line-height: 1.6; color: var(--app-text-secondary); }
.withdraw-summary code { padding: 2px 6px; border-radius: 5px; background: var(--app-surface-muted); color: var(--app-text); font-size: 13px; }
@media (max-width: 720px) {
  .apply-form-grid { grid-template-columns: 1fr; }
  .apply-form-body { padding: 16px; }
}
</style>
