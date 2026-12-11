<template>
  <div class="page-shell quality-review-workspace">
    <PageHero title="人工复检" icon="DocumentChecked">
      <template #actions>
        <el-button :loading="tasksLoading" @click="loadReviewTasks">
          <AppIcon name="Refresh" :size="15" />刷新待复检任务
        </el-button>
        <el-button @click="router.push('/inspection/tasks')">
          <AppIcon name="Tickets" :size="15" />个人检测任务
        </el-button>
      </template>
    </PageHero>

    <section class="surface-card review-task-selector">
      <div class="selector-row">
        <label class="selector-label" for="review-task-select">当前复检任务</label>
        <el-select
          id="review-task-select"
          v-model="selectedTaskId"
          filterable
          clearable
          :loading="tasksLoading"
          placeholder="请选择待复检任务（支持按编号或文件夹搜索）"
          class="selector-input"
          @change="onTaskSelect"
        >
          <el-option
            v-for="item in selectableTasks"
            :key="item.taskId"
            :value="item.taskId"
            :label="taskOptionLabel(item)"
          >
            <div class="task-option-item">
              <strong>{{ item.verificationNumber || item.detectionNumber || item.taskNumber || item.taskId }}</strong>
              <span class="option-folder">{{ item.folder || item.uploadNumber || '' }}</span>
              <span class="option-meta">{{ item.totalImages ?? '—' }} 张 · 模型缺陷 {{ item.defectCount ?? 0 }}</span>
            </div>
          </el-option>
        </el-select>
        <router-link
          v-if="selectedTaskId"
          class="detail-jump-link"
          :to="{ path: '/inspection/tasks', query: { openTaskId: selectedTaskId, openAction: 'trace' } }"
        >
          查看完整详情<AppIcon name="ArrowRight" :size="14" />
        </router-link>
      </div>
      <el-alert v-if="tasksError" :title="tasksError" type="warning" :closable="false" show-icon class="selector-alert" />
    </section>

    <section v-if="!selectedTaskId" class="surface-card review-empty-card">
      <el-empty
        :description="tasksLoading ? '正在读取待复检任务…' : reviewTasks.length ? '请从上方选择一个待复检任务开始人工核对。' : '当前没有分派给您的待复检任务。'"
      >
        <el-button v-if="!reviewTasks.length && !tasksLoading" type="primary" plain @click="router.push('/inspection/tasks')">
          前往个人检测任务
        </el-button>
      </el-empty>
    </section>

    <template v-else>
      <section v-loading="detailLoading" class="surface-card review-summary-card">
        <el-alert v-if="detailError" :title="detailError" type="error" :closable="false" show-icon class="detail-alert" />
        <template v-if="detail">
          <div class="summary-header">
            <div class="summary-title-group">
              <TaskNumber :task-id="detail.taskId" :number="detail.verificationNumber || detail.detectionNumber || detail.taskNumber" />
              <span class="summary-chain">{{ stageChain(detail) }}</span>
              <StatusBadge v-if="detail.flowStatus" domain="flow" :code="detail.flowStatus" />
            </div>
            <div class="summary-kpis">
              <div class="kpi-chip"><span>图片总数</span><strong>{{ detail.totalImages ?? '—' }} 张</strong></div>
              <div class="kpi-chip"><span>模型检出缺陷</span><strong>{{ modelDefectCount(detail) }} 处</strong></div>
              <div class="kpi-chip"><span>人工确认缺陷</span><strong>{{ reviewForm.confirmedDefectCount }} 处</strong></div>
              <div class="kpi-chip"><span>误报数</span><strong>{{ reviewForm.falsePositiveCount }} 处</strong></div>
              <div v-if="detail.dueAt" class="kpi-chip"><span>复检截止</span><strong>{{ formatTime(detail.dueAt) }}</strong></div>
            </div>
          </div>
          <p v-if="detail.assignmentRemark" class="assignment-remark">
            <strong>分派备注：</strong>{{ detail.assignmentRemark }}
          </p>
        </template>
      </section>

      <section v-if="detail" class="surface-card review-editor-card">
        <EvidenceComparison
          edit-annotations
          :task-id="detail.taskId"
          :maintenance="detail.modelMaintenance"
          :defects="detail.defectEvidence"
          :originals="detail.originalImages || []"
          :annotations="detail.previewImages || []"
          @corrections-updated="onCorrectionsUpdated"
        />
      </section>

      <section v-if="detail" class="surface-card review-conclusion-card">
        <header class="conclusion-head">
          <h3><AppIcon name="DocumentChecked" :size="18" />提交复检结论</h3>
          <el-tag v-if="alreadyReviewed" type="success" effect="light">已完成复检</el-tag>
          <el-tag v-else-if="submittedSuccess" type="success" effect="light">本次复检已提交</el-tag>
        </header>

        <el-alert
          v-if="submittedSuccess"
          title="复检结论已提交成功，您现在可以前往任务详情上传复检报告（将连同初次检测报告一并提交主管审批）。"
          type="success"
          :closable="false"
          show-icon
          class="conclusion-alert"
        >
          <template #default>
            <div class="success-next-actions">
              <el-button size="small" type="primary" plain @click="router.push({ path: '/inspection/tasks', query: { openTaskId: detail.taskId, openAction: 'trace' } })">
                前往任务详情上传报告
              </el-button>
              <el-button v-if="nextPendingTaskId" size="small" @click="selectTask(nextPendingTaskId)">
                复检下一项任务
              </el-button>
            </div>
          </template>
        </el-alert>

        <el-alert v-if="submitError" :title="submitError" type="error" :closable="false" show-icon class="conclusion-alert" />

        <el-form :model="reviewForm" label-position="top" :disabled="submitting || alreadyReviewed || submittedSuccess">
          <div class="conclusion-grid">
            <el-form-item label="复检结论" required>
              <el-select v-model="reviewForm.reviewConclusion" placeholder="请选择复检结论" style="width: 100%">
                <el-option label="确认缺陷" value="CONFIRMED_DEFECT" />
                <el-option label="正常放行" value="NORMAL_RELEASE" />
                <el-option label="误报" value="FALSE_POSITIVE" />
                <el-option label="需二次复查" value="NEEDS_RECHECK" />
              </el-select>
            </el-form-item>
            <el-form-item label="人工确认缺陷数">
              <el-input-number v-model="reviewForm.confirmedDefectCount" :min="0" :precision="0" style="width: 100%" />
            </el-form-item>
            <el-form-item label="误报数量">
              <el-input-number v-model="reviewForm.falsePositiveCount" :min="0" :precision="0" style="width: 100%" />
            </el-form-item>
          </div>
          <el-form-item label="复检核对说明">
            <el-input
              v-model="reviewForm.reviewRemark"
              type="textarea"
              :rows="3"
              maxlength="1000"
              show-word-limit
              placeholder="补充人工核对要点、误报原因或漏检修正说明（选填）"
            />
          </el-form-item>
          <div class="conclusion-actions">
            <el-button :disabled="submitting" @click="loadDetail(detail.taskId)">
              <AppIcon name="Refresh" :size="15" />刷新最新状态
            </el-button>
            <el-button
              type="primary"
              :loading="submitting"
              :disabled="!reviewForm.reviewConclusion || alreadyReviewed || submittedSuccess"
              @click="submitReview"
            >
              <AppIcon name="DocumentChecked" :size="15" />提交复检结论
            </el-button>
          </div>
        </el-form>
      </section>
    </template>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '@/components/AppIcon.vue'
import PageHero from '@/components/PageHero.vue'
import TaskNumber from '@/components/TaskNumber.vue'
import StatusBadge from '@/components/StatusBadge.vue'
import EvidenceComparison from '@/components/EvidenceComparison.vue'
import { captureAccountRequest } from '@/api/request'
import { fetchDetectionTaskTrace, reviewDetectionTask } from '@/api/detection'
import { useUserStore } from '@/stores/user'
import { beijingDateTime } from '@/utils/beijingTime'
import { canReview, ownsQualityWork } from '@/utils/taskBoardStages'
import { formatReviewCorrectionItems } from '@/utils/reviewCorrections'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const request = captureAccountRequest()

const tasksLoading = ref(false)
const tasksError = ref('')
const reviewTasks = ref([])
const selectedTaskId = ref('')

const detailLoading = ref(false)
const detailError = ref('')
const detail = ref(null)

const submitting = ref(false)
const submitError = ref('')
const submittedSuccess = ref(false)
const lastAutoRemark = ref('')

const reviewForm = reactive({
  reviewConclusion: '',
  confirmedDefectCount: 0,
  falsePositiveCount: 0,
  reviewRemark: ''
})

const formatTime = value => (value ? beijingDateTime(value) || value : '未记录')

const alreadyReviewed = computed(() =>
  detail.value?.reviewStatus === 'REVIEWED' && detail.value?.reviewConclusion !== 'NEEDS_RECHECK'
)

const nextPendingTaskId = computed(() =>
  reviewTasks.value.find(item => item.taskId !== selectedTaskId.value)?.taskId || ''
)

const selectableTasks = computed(() => {
  const list = [...reviewTasks.value]
  if (detail.value?.taskId && !list.some(item => item.taskId === detail.value.taskId)) {
    list.unshift({
      taskId: detail.value.taskId,
      verificationNumber: detail.value.verificationNumber,
      detectionNumber: detail.value.detectionNumber,
      taskNumber: detail.value.taskNumber,
      uploadNumber: detail.value.uploadNumber,
      folder: detail.value.imageFolderName || detail.value.uploadNumber,
      totalImages: detail.value.totalImages,
      defectCount: detail.value.defectCount
    })
  }
  return list
})

function stageChain(item) {
  return [item.collectionNumber, item.uploadNumber, item.detectionNumber, item.verificationNumber]
    .filter(Boolean)
    .join(' → ')
}

function taskOptionLabel(item) {
  const num = item.verificationNumber || item.detectionNumber || item.taskNumber || item.taskId
  const folder = item.folder || item.uploadNumber || ''
  return folder && folder !== num ? `${num} · ${folder}` : num
}

function modelDefectCount(d) {
  if (Number.isFinite(Number(d?.defectCount)) && Number(d.defectCount) > 0) return Number(d.defectCount)
  const counts = d?.statistics?.classCounts
  if (counts && typeof counts === 'object') {
    return Object.entries(counts).reduce((sum, [k, v]) => sum + (k !== 'Normal' ? Number(v || 0) : 0), 0)
  }
  return Number(d?.defectCount ?? 0)
}

function applyCorrectionsToReviewForm(summary) {
  if (!summary || typeof summary !== 'object') return
  const isDefect = label => Boolean(label) && label !== 'Normal'
  const removedDefects = (summary.removed || []).reduce((acc, r) => acc + (isDefect(r?.label) ? Number(r.count || 0) : 0), 0)
  const addedDefects = (summary.added || []).reduce((acc, r) => acc + (isDefect(r?.label) ? Number(r.count || 0) : 0), 0)
  const defectToNormal = (summary.transitions || []).reduce(
    (acc, t) => acc + (isDefect(t?.fromLabel) && !isDefect(t?.toLabel) ? Number(t.count || 0) : 0),
    0
  )
  const normalToDefect = (summary.transitions || []).reduce(
    (acc, t) => acc + (!isDefect(t?.fromLabel) && isDefect(t?.toLabel) ? Number(t.count || 0) : 0),
    0
  )
  const baseDefects = modelDefectCount(detail.value)
  const falsePositives = removedDefects + defectToNormal
  const confirmedDefects = Math.max(0, baseDefects + addedDefects + normalToDefect - falsePositives)

  reviewForm.falsePositiveCount = falsePositives
  reviewForm.confirmedDefectCount = confirmedDefects
  reviewForm.reviewConclusion = confirmedDefects > 0
    ? 'CONFIRMED_DEFECT'
    : (falsePositives > 0 ? 'FALSE_POSITIVE' : 'NORMAL_RELEASE')

  const items = formatReviewCorrectionItems(summary)
  const parts = items.map(i => `${i.text}×${i.count}`)
  if (Number(summary.boxAdjustedCount || 0) > 0) {
    parts.push(`调整框位置×${summary.boxAdjustedCount}`)
  }
  const editedCount = Number(summary.editedImageCount || 0)
  if (editedCount > 0 || parts.length > 0) {
    const autoText = parts.length
      ? `已人工复检核对 ${editedCount} 张图片（${parts.join('、')}），确认缺陷 ${confirmedDefects} 处，误报 ${falsePositives} 处。`
      : `已人工复检核对 ${editedCount} 张图片，确认缺陷 ${confirmedDefects} 处，误报 ${falsePositives} 处。`
    if (!reviewForm.reviewRemark || reviewForm.reviewRemark === lastAutoRemark.value) {
      reviewForm.reviewRemark = autoText
      lastAutoRemark.value = autoText
    }
  }
}

async function loadReviewTasks() {
  tasksLoading.value = true
  tasksError.value = ''
  try {
    const res = await request.get('/api/detection/board', {
      params: { mineOnly: true, page: 1, size: 100 }
    })
    if (res.data?.code !== 200) throw new Error(res.data?.message || '待复检任务读取失败')
    const rows = Array.isArray(res.data?.data?.items) ? res.data.data.items : []
    reviewTasks.value = rows.filter(row =>
      canReview(row) && row.qualityAssignee && ownsQualityWork(row, userStore.username)
    )
  } catch (err) {
    tasksError.value = err?.response?.data?.message || err?.message || '待复检任务暂时无法读取'
  } finally {
    tasksLoading.value = false
  }
}

async function loadDetail(taskId) {
  if (!taskId) {
    detail.value = null
    return
  }
  detailLoading.value = true
  detailError.value = ''
  submitError.value = ''
  submittedSuccess.value = false
  lastAutoRemark.value = ''
  try {
    const res = await fetchDetectionTaskTrace(taskId)
    if (res.data?.code !== 200 || !res.data?.data) {
      throw new Error(res.data?.message || '任务详情读取失败')
    }
    const data = res.data.data
    detail.value = data
    const baseDefects = modelDefectCount(data)
    reviewForm.reviewConclusion = data.reviewConclusion && data.reviewConclusion !== 'NEEDS_RECHECK'
      ? data.reviewConclusion
      : (baseDefects > 0 ? 'CONFIRMED_DEFECT' : 'NORMAL_RELEASE')
    reviewForm.confirmedDefectCount = Number.isFinite(Number(data.confirmedDefectCount)) && data.confirmedDefectCount !== null
      ? Number(data.confirmedDefectCount)
      : baseDefects
    reviewForm.falsePositiveCount = Number.isFinite(Number(data.falsePositiveCount))
      ? Number(data.falsePositiveCount)
      : 0
    reviewForm.reviewRemark = data.reviewRemark || ''
    if (!alreadyReviewed.value && data.reviewCorrections && Number(data.reviewCorrections.editedImageCount || 0) > 0) {
      applyCorrectionsToReviewForm(data.reviewCorrections)
    }
  } catch (err) {
    detail.value = null
    detailError.value = err?.response?.data?.message || err?.message || '无法加载任务详情，请刷新重试'
  } finally {
    detailLoading.value = false
  }
}

function selectTask(taskId) {
  selectedTaskId.value = taskId || ''
  if (taskId) {
    if (route.query.taskId !== taskId) {
      router.replace({ path: '/inspection/review', query: { taskId } })
    }
    void loadDetail(taskId)
  } else {
    if (route.query.taskId) {
      router.replace({ path: '/inspection/review' })
    }
    detail.value = null
  }
}

function onTaskSelect(taskId) {
  selectTask(taskId)
}

function onCorrectionsUpdated(summary) {
  applyCorrectionsToReviewForm(summary)
}

async function submitReview() {
  if (!detail.value?.taskId || submitting.value) return
  if (!reviewForm.reviewConclusion) {
    ElMessage.warning('请选择复检结论')
    return
  }
  submitting.value = true
  submitError.value = ''
  try {
    const res = await reviewDetectionTask(detail.value.taskId, {
      reviewConclusion: reviewForm.reviewConclusion,
      confirmedDefectCount: reviewForm.confirmedDefectCount,
      falsePositiveCount: reviewForm.falsePositiveCount,
      reviewRemark: reviewForm.reviewRemark,
      expectedVersion: detail.value.version
    })
    if (res.data?.code !== 200) {
      throw new Error(res.data?.message || '复检提交失败')
    }
    submittedSuccess.value = true
    ElMessage.success('复检结论已提交')
    await Promise.all([loadDetail(detail.value.taskId), loadReviewTasks()])
  } catch (err) {
    submitError.value = err?.response?.data?.message || err?.message || '复检提交失败，请核对任务状态后重试'
  } finally {
    submitting.value = false
  }
}

watch(
  () => route.query.taskId,
  (taskId) => {
    const id = typeof taskId === 'string' ? taskId.trim() : ''
    if (id && id !== selectedTaskId.value) {
      selectedTaskId.value = id
      void loadDetail(id)
    }
  },
  { immediate: true }
)

onMounted(() => {
  void loadReviewTasks()
})
</script>

<style scoped>
.quality-review-workspace {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.surface-card {
  background: var(--app-surface, #fff);
  border: 1px solid var(--surface-line, #e4e9f0);
  border-radius: 14px;
  padding: 18px 20px;
}
.selector-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
}
.selector-label {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--app-text, #0f172a);
  white-space: nowrap;
}
.selector-input {
  flex: 1;
  min-width: 280px;
  max-width: 560px;
}
.task-option-item {
  display: flex;
  align-items: center;
  gap: 10px;
}
.option-folder {
  color: var(--app-text-secondary, #475569);
  font-size: 12.5px;
}
.option-meta {
  margin-left: auto;
  color: var(--app-text-muted, #64748b);
  font-size: 12px;
}
.detail-jump-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 13px;
  color: var(--app-primary, #2563eb);
  text-decoration: none;
  margin-left: auto;
}
.detail-jump-link:hover {
  text-decoration: underline;
}
.selector-alert,
.detail-alert,
.conclusion-alert {
  margin-top: 12px;
}
.summary-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.summary-title-group {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}
.summary-chain {
  font-size: 12.5px;
  color: var(--app-text-secondary, #475569);
}
.summary-kpis {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}
.kpi-chip {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 6px 12px;
  border-radius: 10px;
  background: #f8fafc;
  border: 1px solid var(--surface-line, #e4e9f0);
}
.kpi-chip span {
  font-size: 11.5px;
  color: var(--app-text-muted, #64748b);
}
.kpi-chip strong {
  font-size: 14px;
  color: var(--app-text, #0f172a);
}
.assignment-remark {
  margin: 12px 0 0;
  padding: 8px 12px;
  border-radius: 8px;
  background: #f8fafc;
  font-size: 13px;
  color: var(--app-text-secondary, #475569);
}
.conclusion-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 14px;
}
.conclusion-head h3 {
  margin: 0;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 16px;
  font-weight: 650;
}
.conclusion-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
}
.conclusion-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 6px;
}
.success-next-actions {
  display: flex;
  gap: 8px;
  margin-top: 8px;
}
@media (max-width: 768px) {
  .conclusion-grid {
    grid-template-columns: 1fr;
  }
}
</style>
