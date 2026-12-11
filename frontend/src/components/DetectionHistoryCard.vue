<template>
  <article class="detection-history-card" :aria-label="`检测任务 ${task.taskId}`">
    <header class="history-card-heading">
      <span class="history-card-symbol"><AppIcon name="Picture" :size="19" /></span>
      <div class="history-title-group">
        <h3>{{ recordTitle }}</h3>
        <div class="history-number-chain">
          <span v-for="(item, idx) in numberChain" :key="item.key" class="stage-number-chip">
            <span v-if="idx > 0" class="stage-chain-arrow" aria-hidden="true">→</span>
            <button type="button" class="history-task-link" @click="$emit('trace', task.taskId)">
              <small>{{ item.stage }}</small> {{ item.number }}
            </button>
          </span>
        </div>
      </div>
      <div class="history-head-badges">
        <el-tag :type="stageSummary.tone" size="small" effect="light">{{ stageSummary.label }}</el-tag>
        <StatusBadge v-if="stageSummary.reviewDone && task.reviewConclusion" domain="reviewConclusion" :code="task.reviewConclusion" />
      </div>
    </header>

    <div class="history-stages-summary">
      <div class="stage-summary-row" :data-done="stageSummary.initialDone" aria-label="初次检测（模型）">
        <span class="stage-row-label"><i class="stage-step-badge" aria-hidden="true">1</i>初次检测（模型）</span>
        <span class="stage-row-value">
          共 <strong>{{ count(task.totalImages ?? task.imageCount) }}</strong> 张<template v-if="missedImages !== null">（漏检 <strong :class="{ 'is-danger': missedImages > 0 }">{{ count(missedImages) }}</strong> 张）</template>
          <template v-if="totalModelDefects !== null"> · 模型检出 <strong>{{ totalModelDefects.toLocaleString('zh-CN') }}</strong> 个</template>
        </span>
      </div>
      <div class="stage-summary-row" :data-done="stageSummary.reviewDone" aria-label="人工复检校核">
        <span class="stage-row-label"><i class="stage-step-badge" aria-hidden="true">2</i>人工复检校核</span>
        <span v-if="stageSummary.reviewDone" class="stage-row-value">
          确认缺陷 <strong>{{ qualityReviewCountText(task.reviewStatus, task.confirmedDefectCount) }}</strong> · 误报 <strong>{{ qualityReviewCountText(task.reviewStatus, task.falsePositiveCount) }}</strong>
          <template v-if="task.reviewer"> · {{ task.reviewer }}</template>
        </span>
        <span v-else class="stage-row-value is-muted">
          {{ stageSummary.key === 'VERIFYING' ? '复检中' : stageSummary.initialDone ? '待人工复检' : stageSummary.key === 'DETECTING' ? '初次检测中' : '等待初次检测' }}
        </span>
      </div>
      <div class="stage-summary-row" :data-done="task.reportApprovalStatus === 'APPROVED'" aria-label="主管审核">
        <span class="stage-row-label"><i class="stage-step-badge" aria-hidden="true">3</i>主管审核</span>
        <span v-if="task.reportApprovalStatus === 'APPROVED'" class="stage-row-value">
          <strong>审核通过（链路已完成）</strong><template v-if="task.latestReportDecider"> · {{ task.latestReportDecider }}</template>
        </span>
        <span v-else-if="task.reportApprovalStatus === 'SUBMITTED'" class="stage-row-value">
          <strong>待主管审核</strong>
        </span>
        <span v-else-if="task.reportApprovalStatus === 'REJECTED'" class="stage-row-value is-danger">
          审核退回 · 需修改重提
        </span>
        <span v-else class="stage-row-value is-muted">
          {{ stageSummary.reviewDone ? '待提交复检报告' : '等待复检完成' }}
        </span>
      </div>
    </div>

    <p v-if="briefMeta" class="history-brief-meta">{{ briefMeta }}</p>

    <p v-if="task.errorMessage" class="history-task-error" :data-failed="statusCode === 'FAILED'">
      <AppIcon name="Warning" :size="14" /><span>{{ task.errorMessage }}</span>
    </p>
    <p v-else-if="task.resultReadError" class="history-task-error" role="status">
      <AppIcon name="Warning" :size="14" /><span>结果读取未完成，请点详情核对</span>
    </p>

    <div class="history-card-spacer" aria-hidden="true"></div>
    <footer class="history-card-actions">
      <el-button type="primary" size="small" @click="$emit('trace', task.taskId)">
        <AppIcon name="Document" :size="14" />详情与报告
      </el-button>
      <el-button size="small" plain @click="$emit('browse-images', task.taskId)">
        <AppIcon name="Picture" :size="14" />浏览图片
      </el-button>
      <router-link
        v-if="!task.claimReadOnly && QUALITY_READY_STATUSES.includes(statusCode)"
        class="history-report-link"
        :to="{ path: '/quality/reports', query: { relatedTaskId: task.taskId } }"
      >报告管理</router-link>
    </footer>
  </article>
</template>

<script setup>
import { computed } from 'vue'
import { recordFolderLabel } from '@/utils/imageFolderLabel'
import { knownCount } from '@/utils/countPresentation'
import { beijingDateTime } from '@/utils/beijingTime'
import { QUALITY_READY_STATUSES } from '@/utils/qualityWorkflow'
import { qualityReviewCountText } from '@/utils/qualityRecords'
import { stageNumberChain, summarizeRecordStage } from '@/utils/detectionRecordStages'

const props = defineProps({
  compact: Boolean,
  task: { type: Object, required: true },
  cached: Boolean,
  refreshing: Boolean,
  cacheBusy: Boolean,
  showHistory: Boolean,
  latestChange: Object
})
defineEmits(['trace', 'browse-images', 'refresh', 'remove-cache'])

const recordTitle = computed(() => recordFolderLabel(props.task))
const statusCode = computed(() => props.task.status ? String(props.task.status).toUpperCase() : ({ uploading: 'UPLOADING', uploaded: 'UPLOADED', queued: 'QUEUED', detecting: 'DETECTING', failed: 'FAILED', completed: 'COMPLETED' }[props.task.stage] || 'UNKNOWN'))
const stageSummary = computed(() => summarizeRecordStage({ ...props.task, status: statusCode.value }))
const numberChain = computed(() => stageNumberChain(props.task))
const count = value => knownCount(value)?.toLocaleString('zh-CN') ?? '—'
const missedImages = computed(() => knownCount(props.task.result?.statistics?.noDetectionImages ?? props.task.statistics?.noDetectionImages ?? props.task.noDetectionImages))

const totalModelDefects = computed(() => {
  const direct = knownCount(props.task.defectCount)
  if (direct !== null) return direct
  const counts = props.task.result?.statistics?.classCounts
  if (!counts || typeof counts !== 'object' || Array.isArray(counts)) return null
  return Object.values(counts).reduce((sum, v) => sum + (knownCount(v) || 0), 0)
})

function cleanMeta(value) {
  const text = String(value ?? '').trim()
  return !text || /^unknown(?:[-_](?:collector|date|device|region))?$/i.test(text) ? '' : text
}

const briefMeta = computed(() => {
  const parts = [
    cleanMeta(props.task.captureInfo?.region),
    cleanMeta(props.task.captureInfo?.collector),
    props.task.finishedAt ? beijingDateTime(props.task.finishedAt) : (props.task.createdAt ? beijingDateTime(props.task.createdAt) : '')
  ].filter(Boolean)
  return parts.join(' · ')
})
</script>

<style scoped>
.detection-history-card { display:flex; flex-direction:column; gap:12px; min-width:0; height:100%; box-sizing:border-box; padding:18px 20px; border:1px solid var(--app-border); border-radius:12px; background:#ffffff; color:var(--app-text); transition:border-color 160ms ease, box-shadow 160ms ease; }
.detection-history-card:hover { border-color:#cbd5e1; box-shadow:0 4px 14px rgba(15, 23, 42, 0.05); }
.history-card-spacer { flex:1 0 0; }

.history-card-heading { display:flex; align-items:flex-start; gap:11px; }
.history-card-symbol { display:grid; place-items:center; width:38px; height:38px; flex:0 0 38px; border-radius:10px; background:linear-gradient(145deg, #edf3ff, #dce7ff); box-shadow:inset 0 0 0 1px #cadbfb; color:var(--app-primary); }
.history-title-group { flex:1; min-width:0; }
.history-title-group h3 { margin:0 0 4px; font-size:15.5px; font-weight:660; letter-spacing:-.01em; line-height:1.45; overflow-wrap:anywhere; color:var(--app-text); }
.history-number-chain { display:flex; flex-wrap:wrap; align-items:center; gap:4px 6px; }
.stage-number-chip { display:inline-flex; align-items:center; gap:5px; }
.stage-chain-arrow { color:var(--app-text-muted); font-size:11px; }
.history-task-link { padding:1px 6px; border:0; border-radius:5px; background:var(--app-primary-light, #f5f8ff); color:var(--app-primary); font:inherit; font-size:12px; font-weight:550; line-height:1.5; cursor:pointer; transition:background-color 140ms ease; }
.history-task-link:hover { background:var(--app-primary-soft, #e8f0ff); }
.history-task-link small { color:var(--app-text-secondary); font-weight:500; }
.history-head-badges { display:flex; align-items:center; flex-wrap:wrap; justify-content:flex-end; gap:6px; flex-shrink:0; }

.history-stages-summary { display:grid; gap:0; padding:4px 14px; border-radius:10px; background:#f8fafd; border:1px solid var(--surface-line, #e4e9f0); }
.stage-summary-row { display:grid; grid-template-columns:138px minmax(0, 1fr); align-items:center; gap:4px 10px; padding:9px 0; font-size:13px; line-height:1.55; }
.stage-summary-row + .stage-summary-row { border-top:1px solid #e9eef5; }
.stage-row-label { display:inline-flex; align-items:center; gap:7px; font-size:12.5px; font-weight:600; color:var(--app-text-secondary); white-space:nowrap; }
.stage-step-badge { display:inline-grid; place-items:center; width:19px; height:19px; border-radius:999px; background:#e2e8f0; color:#475569; font-style:normal; font-size:11px; font-weight:700; font-variant-numeric:tabular-nums; flex-shrink:0; }
.stage-summary-row[data-done=true] .stage-step-badge { background:#dcfce7; color:#15803d; }
.stage-summary-row[data-done=true] .stage-row-label { color:#166534; }
.stage-row-value { color:var(--app-text); font-variant-numeric:tabular-nums; overflow-wrap:anywhere; }
.stage-row-value strong { font-weight:650; }
.stage-row-value.is-muted { color:var(--app-text-muted, #64748b); }
.stage-row-value .is-danger { font-style:normal; color:var(--app-danger, #b91c1c); font-weight:600; }

.history-brief-meta { margin:0; font-size:12px; color:var(--app-text-muted, #64748b); font-variant-numeric:tabular-nums; overflow-wrap:anywhere; }
.history-task-error { display:flex; align-items:center; gap:6px; margin:0; padding:8px 10px; border-radius:7px; background:var(--app-warning-soft); color:var(--app-warning); font-size:12px; line-height:1.5; overflow-wrap:anywhere; }
.history-task-error[data-failed=true] { color:var(--app-danger); background:var(--app-danger-soft); }

.history-card-actions { display:flex; flex-wrap:wrap; align-items:center; gap:8px 12px; padding-top:10px; border-top:1px solid var(--app-border); }
.history-card-actions .el-button + .el-button { margin-left:0; }
.history-report-link { margin-left:auto; font-size:12.5px; font-weight:550; color:var(--app-primary); text-decoration:none; }
.history-report-link:hover { text-decoration:underline; }
.detection-history-card :is(button,a):focus-visible { outline:2px solid var(--app-primary); outline-offset:3px; border-radius:4px; }
@media(max-width:640px) {
  .detection-history-card { padding:16px; }
  .history-card-heading { flex-wrap:wrap; }
  .history-head-badges { width:100%; justify-content:flex-start; }
  .stage-summary-row { grid-template-columns:minmax(0, 1fr); gap:2px; }
}
</style>
