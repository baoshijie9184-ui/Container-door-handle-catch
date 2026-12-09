<template>
  <div ref="root" class="task-trace-panel" :aria-busy="loading">
    <CollectionEmptyState v-if="!detail" :loading="loading" :error="error" empty-title="尚未读取任务详情" empty-description="读取完成后可核对图片、复检和处置记录。" @retry="$emit('refresh')" />
    <template v-else>
      <header class="task-trace-heading">
        <span class="task-trace-symbol"><AppIcon name="Tickets" :size="22" /></span>
        <div class="task-trace-heading-main">
          <div class="task-trace-title-row">
            <h3><TaskNumber :task-id="detail.taskId" :number="detail.taskNumber" /></h3>
            <div class="task-trace-status-pills">
              <StatusBadge v-if="detail.flowStatus" domain="flow" :code="detail.flowStatus" />
              <StatusBadge v-if="detail.status" domain="detection" :code="detail.status" />
            </div>
          </div>
          <p v-if="headingMeta" class="task-trace-subtitle">{{ headingMeta }}</p>
        </div>
      </header>

      <p v-if="loading" class="task-trace-read-note" role="status"><AppIcon name="Refresh" :size="14" />正在刷新任务资料，当前展示上次读取记录。</p>
      <el-alert v-if="error" :title="error" description="当前保留上次读取的资料，可重新读取核对。" type="warning" :closable="false" show-icon class="task-trace-alert" />

      <nav ref="navigation" class="task-trace-navigation" aria-label="任务详情分区">
        <button
          v-for="section in sections"
          :key="section.key"
          type="button"
          :class="{ active: activeSection === section.key }"
          :aria-current="activeSection === section.key ? 'true' : undefined"
          @click="go(section.key)"
        >
          <AppIcon :name="section.icon" :size="15" />{{ section.label }}
        </button>
      </nav>

      <section :ref="node => targets.overview = node" tabindex="-1" class="trace-overview-section" aria-label="任务概览">
        <dl v-if="detail.dueAt || detail.assignedAt" class="task-trace-responsibility">
          <div v-if="detail.assignedAt"><dt>分派时间</dt><dd>{{ time(detail.assignedAt) }}</dd></div>
          <div v-if="detail.dueAt"><dt>复检截止</dt><dd>{{ time(detail.dueAt) }}</dd></div>
        </dl>
        <p v-if="detail.assignmentRemark" class="task-trace-assignment-note">
          <strong>分派说明</strong>
          <span>{{ detail.assignmentRemark }}</span>
        </p>

        <dl class="task-trace-image-counts">
          <div class="metric-card">
            <dt>图片总数</dt>
            <dd>{{ count(detail.totalImages) }}<small>张</small></dd>
          </div>
          <div class="metric-card">
            <dt>已检测图片</dt>
            <dd>{{ count(detail.processedImages ?? detail.successfulImages) }}<small>张</small></dd>
          </div>
          <div class="metric-card" :data-alert="knownCount(detail.statistics?.noDetectionImages) > 0">
            <dt>漏检图片</dt>
            <dd :data-error="knownCount(detail.statistics?.noDetectionImages) > 0">{{ count(detail.statistics?.noDetectionImages) }}<small>张</small></dd>
          </div>
        </dl>

        <NoDetectionSummary :result="detail" />
        <ModelMaintenanceSummary v-if="['COMPLETED', 'PARTIAL_FAILED'].includes(detail.status) || detail.statistics?.classCounts" :summary="detail.modelMaintenance" />
        <ReviewCorrectionSummary v-if="detail.reviewCorrections?.editedImageCount || detail.reviewStatus === 'REVIEWED'" :summary="detail.reviewCorrections" :show-empty="detail.reviewStatus === 'REVIEWED'" />
      </section>

      <section :ref="node => targets.images = node" tabindex="-1" aria-label="图片对照">
        <EvidenceComparison :task-id="detail.taskId" :maintenance="detail.modelMaintenance" :defects="detail.defectEvidence" :originals="detail.originalImages || []" :annotations="detail.previewImages || []">
          <template v-if="detail.uploadNumber" #empty-action><router-link :to="uploadBatchLocation(detail.uploadNumber)">查看上传记录 {{ detail.uploadNumber }}</router-link></template>
        </EvidenceComparison>
      </section>

      <section :ref="node => targets.records = node" tabindex="-1" aria-label="任务及人工处理资料">
        <TaskTraceDetails :detail="detail" />
      </section>

      <section :ref="node => targets.reports = node" tabindex="-1" aria-label="初检与复检报告">
        <TaskStageReports :detail="detail" />
      </section>

      <ResourceChangeHistory resource-type="DETECTION_TASK" :resource-id="detail.taskId" domain="DETECTION" compact />

      <section :ref="node => targets.timeline = node" tabindex="-1" aria-label="已记录流程节点">
        <TaskTraceTimeline :key="detail.taskId" :events="detail.timeline" />
      </section>

      <div class="task-trace-references">
        <details class="task-trace-disclosure" open>
          <summary>
            <AppIcon name="Document" :size="15" />
            <span>存储路径与原始结果</span>
            <AppIcon name="ArrowDown" :size="14" class="task-trace-chevron" />
          </summary>
          <dl class="task-trace-storage">
            <div><dt>工作流编号</dt><dd><code>{{ detail.workflowUuid || '未记录' }}</code></dd></div>
            <div><dt>原图存储前缀</dt><dd><code>{{ detail.sourceOssPrefix || '未记录' }}</code></dd></div>
            <div><dt>初次检测存储前缀</dt><dd><code>{{ detail.resultOssPrefix || '未记录' }}</code></dd></div>
            <div>
              <dt>初次检测结果 JSON</dt>
              <dd>
                <a v-if="resultLink" :href="resultLink" target="_blank" rel="noopener noreferrer" referrerpolicy="no-referrer">{{ detail.resultJsonKey || '打开初次检测结果记录' }}<AppIcon name="TopRight" :size="13" /></a>
                <code v-else>{{ detail.resultJsonKey || '未记录' }}</code>
              </dd>
            </div>
            <div><dt>复检存储前缀</dt><dd><code>{{ detail.reviewOssPrefix || '未记录' }}</code></dd></div>
            <div>
              <dt>复检结果 JSON</dt>
              <dd>
                <a v-if="reviewResultLink" :href="reviewResultLink" target="_blank" rel="noopener noreferrer" referrerpolicy="no-referrer">{{ detail.reviewJsonKey || '打开复检结果记录' }}<AppIcon name="TopRight" :size="13" /></a>
                <code v-else>{{ detail.reviewJsonKey || '未记录' }}</code>
              </dd>
            </div>
          </dl>
          <div v-if="cached" class="task-trace-cache-row">
            <el-button type="danger" plain size="small" :disabled="cacheBusy" @click="$emit('remove-cache', detail.taskId)"><AppIcon name="Delete" :size="14" />清除本机任务缓存</el-button>
          </div>
        </details>

        <details class="task-trace-disclosure" open>
          <summary>
            <AppIcon name="Files" :size="15" />
            <span>原图与标注文件清单</span>
            <span class="disclosure-count">{{ fileRows.length.toLocaleString('zh-CN') }} 条</span>
            <AppIcon name="ArrowDown" :size="14" class="task-trace-chevron" />
          </summary>
          <div class="task-trace-files">
            <el-table :scrollbar-tabindex="0" role="region" aria-label="本次返回的原图与标注文件记录" :data="pagedFileRows" size="small" empty-text="本次没有返回可展示文件记录">
              <el-table-column prop="type" label="类型" width="125" />
              <el-table-column label="文件名" min-width="280"><template #default="{ row }">{{ row.imageName || '名称未记录' }}</template></el-table-column>
              <el-table-column label="存储对象标识" min-width="260"><template #default="{ row }"><code>{{ row.objectKey || '未记录' }}</code></template></el-table-column>
              <el-table-column label="原预览" width="100">
                <template #default="{ row }">
                  <a v-if="previewUrl(row)" :href="previewUrl(row)" :aria-label="'打开原预览：' + (row.imageName || '名称未记录')" target="_blank" rel="noopener noreferrer" referrerpolicy="no-referrer">打开<AppIcon name="TopRight" :size="13" /></a>
                  <span v-else class="unavailable-text">不可用</span>
                </template>
              </el-table-column>
            </el-table>
            <AppPagination
              v-if="fileRowsTotal > 0"
              :current-page="fileRowsPage"
              :page-size="fileRowsPageSize"
              :total="fileRowsTotal"
              :scroll-to-top="false"
              compact
              @current-change="setFileRowsPage"
              @size-change="setFileRowsPageSize"
            />
          </div>
        </details>
      </div>
    </template>
  </div>
</template>
<script setup>
import ResourceChangeHistory from './ResourceChangeHistory.vue'
import NoDetectionSummary from './NoDetectionSummary.vue'
import { computed, ref, watch } from 'vue'
import AppIcon from './AppIcon.vue'
import AppPagination from './AppPagination.vue'
import StatusBadge from './StatusBadge.vue'
import { useClientPagination } from '@/composables/useClientPagination'
import CollectionEmptyState from './CollectionEmptyState.vue'
import ModelMaintenanceSummary from './ModelMaintenanceSummary.vue'
import ReviewCorrectionSummary from './ReviewCorrectionSummary.vue'
import EvidenceComparison from './EvidenceComparison.vue'
import TaskTraceDetails from './TaskTraceDetails.vue'
import TaskStageReports from './TaskStageReports.vue'
import TaskTraceTimeline from './TaskTraceTimeline.vue'
import { uploadBatchLocation } from '@/utils/workspaceActions'
import { knownCount } from '@/utils/countPresentation'
import { beijingDateTime } from '@/utils/beijingTime'
import { buildTraceEvidenceRows } from '@/utils/qualityRecords'
import { evidencePreviewUrl } from '@/utils/evidencePresentation'

const props = defineProps({ detail: Object, loading: Boolean, error: String, cached: Boolean, cacheBusy: Boolean })
defineEmits(['refresh', 'remove-cache'])

const root = ref(null), navigation = ref(null), targets = {}, activeSection = ref('overview')
const sections = [
  { key: 'overview', label: '任务概览', icon: 'Tickets' },
  { key: 'images', label: '图片对照', icon: 'Picture' },
  { key: 'records', label: '任务记录', icon: 'DocumentChecked' },
  { key: 'reports', label: '检测报告', icon: 'Document' },
  { key: 'timeline', label: '流程节点', icon: 'Clock' }
]
const count = value => knownCount(value)?.toLocaleString('zh-CN') ?? '—'
const time = value => value ? beijingDateTime(value) || '时间格式未知' : '未记录'
const fileRows = computed(() => buildTraceEvidenceRows(props.detail))
const {
  page: fileRowsPage,
  pageSize: fileRowsPageSize,
  total: fileRowsTotal,
  items: pagedFileRows,
  setPage: setFileRowsPage,
  setPageSize: setFileRowsPageSize
} = useClientPagination(fileRows)
const previewUrl = evidencePreviewUrl
const resultLink = computed(() => evidencePreviewUrl({ previewUrl: props.detail?.resultJsonUrl }))
const reviewResultLink = computed(() => evidencePreviewUrl({ previewUrl: props.detail?.reviewJsonUrl }))
const headingMeta = computed(() => {
  const d = props.detail
  if (!d) return ''
  return [d.imageFolderName, d.captureDate, d.region, d.collector ? `采集人 ${d.collector}` : '']
    .filter(Boolean)
    .join(' · ')
})

watch(() => props.detail?.taskId, () => { activeSection.value = 'overview' })

function go(key, smooth = true) {
  activeSection.value = key
  const target = targets[key], body = root.value?.closest('.el-dialog__body')
  if (!target || !body) return
  const top = Math.max(0, body.scrollTop + target.getBoundingClientRect().top - body.getBoundingClientRect().top - (navigation.value?.offsetHeight || 0) - 18)
  target.focus({ preventScroll: true })
  body.scrollTo({ top, behavior: smooth && !window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'smooth' : 'auto' })
}

defineExpose({
  showOverview: () => go('overview', false),
  resetScroll: () => {
    activeSection.value = 'overview'
    root.value?.closest('.el-dialog__body')?.scrollTo({ top: 0, behavior: 'auto' })
  }
})
</script>
<style scoped>
.task-trace-panel {
  min-height: 180px;
  min-width: 0;
  padding-top: 18px;
  color: var(--app-text, #0f172a);
}
.task-trace-heading {
  display: flex;
  align-items: flex-start;
  gap: 14px;
  margin-bottom: 16px;
}
.task-trace-heading-main {
  flex: 1;
  min-width: 0;
}
.task-trace-symbol {
  display: grid;
  place-items: center;
  flex: 0 0 44px;
  width: 44px;
  height: 44px;
  border-radius: 12px;
  border: 1px solid #dbeafe;
  background: #eff6ff;
  color: var(--app-primary, #2563eb);
}
.task-trace-title-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
}
.task-trace-heading h3 {
  margin: 0;
  font-size: 18px;
  font-weight: 680;
  line-height: 1.4;
  letter-spacing: -0.01em;
  overflow-wrap: anywhere;
}
.task-trace-status-pills {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.task-trace-subtitle {
  margin: 5px 0 0;
  font-size: 12.5px;
  line-height: 1.65;
  color: var(--app-text-secondary, #475569);
  overflow-wrap: anywhere;
}
.task-trace-read-note {
  display: flex;
  align-items: center;
  gap: 7px;
  margin: 12px 0;
  padding: 9px 14px;
  border: 1px solid #bfdbfe;
  border-radius: 10px;
  background: #eff6ff;
  font-size: 12.5px;
  line-height: 1.65;
  color: var(--app-primary-deep, #1e40af);
}
.task-trace-alert {
  margin-bottom: 12px;
}
.task-trace-navigation {
  position: sticky;
  top: 0;
  z-index: 5;
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin-block: 14px 18px;
  padding: 5px;
  border: 1px solid var(--surface-line, #e4e9f0);
  border-radius: 12px;
  background: #f4f7fb;
  box-shadow: 0 4px 12px -8px rgba(15, 23, 42, 0.14);
}
.task-trace-navigation button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-height: 34px;
  padding: 6px 13px;
  border: 0;
  border-radius: 8px;
  color: var(--app-text-secondary, #475569);
  background: transparent;
  font: inherit;
  font-size: 13px;
  font-weight: 550;
  cursor: pointer;
  transition: color 150ms ease, background-color 150ms ease, box-shadow 150ms ease;
}
.task-trace-navigation button:hover {
  color: var(--app-primary, #2563eb);
  background: rgba(255, 255, 255, 0.72);
}
.task-trace-navigation button.active {
  color: var(--app-primary, #2563eb);
  background: #ffffff;
  font-weight: 620;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.08);
}
.trace-overview-section {
  margin-bottom: 20px;
}
.task-trace-responsibility {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px 20px;
  margin: 0 0 14px;
  padding: 12px 16px;
  border: 1px solid var(--surface-line, #e4e9f0);
  border-radius: 11px;
  background: #f8fafd;
}
.task-trace-responsibility > div {
  min-width: 0;
}
.task-trace-responsibility dt {
  font-size: 12px;
  line-height: 1.5;
  color: var(--app-text-muted, #64748b);
}
.task-trace-responsibility dd {
  margin: 3px 0 0;
  font-size: 13.5px;
  font-weight: 550;
  line-height: 1.5;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.task-trace-assignment-note {
  display: grid;
  gap: 4px;
  margin: 0 0 14px;
  padding: 12px 14px;
  border: 1px solid var(--surface-line, #e4e9f0);
  border-radius: 11px;
  background: #f8fafd;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  font-size: 12.5px;
  line-height: 1.75;
  color: var(--app-text-secondary, #475569);
}
.task-trace-assignment-note strong {
  font-size: 12px;
  font-weight: 600;
  color: var(--app-text, #0f172a);
}
.task-trace-image-counts {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin: 0 0 14px;
}
.task-trace-image-counts .metric-card {
  min-width: 0;
  padding: 14px 18px;
  border: 1px solid var(--surface-line, #e4e9f0);
  border-radius: 12px;
  background: #f8fafd;
}
.task-trace-image-counts .metric-card[data-alert="true"] {
  border-color: #fecaca;
  background: #fef2f2;
}
.task-trace-image-counts dt {
  font-size: 12px;
  font-weight: 550;
  line-height: 1.5;
  color: var(--app-text-secondary, #475569);
}
.task-trace-image-counts dd {
  display: flex;
  align-items: baseline;
  gap: 4px;
  margin: 6px 0 0;
  font-size: 26px;
  font-weight: 680;
  line-height: 1.25;
  letter-spacing: -0.02em;
  font-variant-numeric: tabular-nums;
  color: var(--app-text, #0f172a);
  overflow-wrap: anywhere;
}
.task-trace-image-counts dd > small {
  font-size: 12.5px;
  font-weight: 500;
  color: var(--app-text-muted, #64748b);
}
.task-trace-image-counts [data-error="true"] {
  color: var(--app-danger, #b91c1c);
}
.task-trace-references {
  display: grid;
  gap: 10px;
  margin-top: 20px;
}
.task-trace-disclosure {
  border: 1px solid var(--surface-line, #e4e9f0);
  border-radius: 12px;
  background: #f8fafd;
  padding: 12px 16px;
  transition: background-color 150ms ease, border-color 150ms ease;
}
.task-trace-disclosure[open] {
  background: #ffffff;
  border-color: #cbd5e1;
}
.task-trace-disclosure > summary {
  display: flex;
  align-items: center;
  gap: 8px;
  list-style: none;
  color: var(--app-text, #0f172a);
  font-size: 13px;
  font-weight: 600;
  line-height: 1.6;
  cursor: pointer;
}
.task-trace-disclosure > summary .el-icon:first-child {
  color: var(--app-primary, #2563eb);
}
.task-trace-disclosure > summary::-webkit-details-marker {
  display: none;
}
.disclosure-count {
  margin-left: auto;
  padding: 1px 8px;
  border-radius: 999px;
  background: #e2e8f0;
  color: #334155;
  font-size: 11.5px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.task-trace-disclosure > summary > .task-trace-chevron {
  margin-left: auto;
  transition: transform 180ms ease;
  color: var(--app-text-muted, #64748b);
}
.disclosure-count + .task-trace-chevron {
  margin-left: 4px;
}
.task-trace-disclosure[open] > summary > .task-trace-chevron {
  transform: rotate(180deg);
  color: var(--app-primary, #2563eb);
}
.task-trace-storage {
  display: grid;
  gap: 12px;
  margin: 14px 0 0;
  padding-top: 12px;
  border-top: 1px solid var(--surface-line, #e4e9f0);
}
.task-trace-storage > div {
  display: grid;
  grid-template-columns: 108px minmax(0, 1fr);
  gap: 12px;
  align-items: baseline;
}
.task-trace-storage dt {
  font-size: 12px;
  line-height: 1.6;
  color: var(--app-text-muted, #64748b);
}
.task-trace-storage dd {
  margin: 0;
  min-width: 0;
  font-size: 12.5px;
  line-height: 1.7;
}
.task-trace-cache-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px dashed var(--app-border, #e2e8f0);
  font-size: 12px;
  color: var(--app-text-secondary, #475569);
}
.task-trace-panel code {
  padding: 1px 6px;
  border-radius: 5px;
  background: #f1f5f9;
  font-size: 12px;
  line-height: 1.7;
  color: #1e293b;
  white-space: normal;
  overflow-wrap: anywhere;
}
.task-trace-panel a {
  display: inline-flex;
  align-items: baseline;
  gap: 5px;
  color: var(--app-primary, #2563eb);
  text-underline-offset: 3px;
  overflow-wrap: anywhere;
}
.task-trace-panel a:hover {
  text-decoration: underline;
}
.task-trace-files-note {
  margin: 12px 0;
  font-size: 12px;
  line-height: 1.7;
  color: var(--app-text-secondary, #475569);
}
.task-trace-files {
  min-width: 0;
  overflow: auto;
  border: 1px solid var(--surface-line, #e4e9f0);
  border-radius: 8px;
}
.task-trace-files :deep(.cell) {
  line-height: 1.7;
  overflow-wrap: anywhere;
}
.unavailable-text {
  color: var(--app-text-muted, #94a3b8);
  font-size: 12px;
}
.task-trace-panel :is(button, summary, a, section[tabindex]):focus-visible {
  outline: 2px solid var(--app-primary, #2563eb);
  outline-offset: 3px;
}
@media (max-width: 640px) {
  .task-trace-heading h3 {
    font-size: 16px;
  }
  .task-trace-navigation {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .task-trace-responsibility {
    grid-template-columns: minmax(0, 1fr);
  }
  .task-trace-storage > div {
    grid-template-columns: minmax(0, 1fr);
    gap: 3px;
  }
  .task-trace-image-counts {
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 8px;
  }
  .task-trace-image-counts .metric-card {
    padding: 10px 12px;
  }
  .task-trace-image-counts dd {
    font-size: 21px;
  }
}
@media (prefers-reduced-motion: reduce) {
  .task-trace-navigation button,
  .task-trace-chevron,
  .task-trace-disclosure {
    transition: none;
  }
}
</style>
