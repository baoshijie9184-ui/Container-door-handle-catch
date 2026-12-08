<template>
  <div ref="root" class="task-trace-panel" :aria-busy="loading">
    <CollectionEmptyState v-if="!detail" :loading="loading" :error="error" empty-title="尚未读取任务详情" empty-description="读取完成后可核对图片、复检和处置记录。" @retry="$emit('refresh')" />
    <template v-else>
      <header class="task-trace-heading"><span class="task-trace-symbol"><AppIcon name="Tickets" :size="22" /></span><div><h3><TaskNumber :task-id="detail.taskId" :number="detail.taskNumber" /></h3></div></header>
      <p v-if="loading" class="task-trace-read-note" role="status">正在刷新，显示上次资料。</p>
      <el-alert v-if="error" :title="error" description="当前显示上次读取的资料。" type="warning" :closable="false" show-icon />
      <nav ref="navigation" class="task-trace-navigation" aria-label="任务详情分区"><button v-for="section in sections" :key="section.key" type="button" @click="go(section.key)"><AppIcon :name="section.icon" :size="15" />{{ section.label }}</button></nav>
      <section :ref="node => targets.overview = node" tabindex="-1" aria-label="任务概览">
        <dl v-if="detail.dueAt || detail.assignedAt" class="task-trace-responsibility"><div v-if="detail.dueAt"><dt>复检截止</dt><dd>{{ time(detail.dueAt) }}</dd></div><div v-if="detail.assignedAt"><dt>分派时间</dt><dd>{{ time(detail.assignedAt) }}</dd></div></dl>
        <p v-if="detail.assignmentRemark" class="task-trace-assignment-note"><strong>分派说明</strong>{{ detail.assignmentRemark }}</p>
        <dl class="task-trace-image-counts"><div><dt>记录图片总数</dt><dd>{{ count(detail.totalImages) }}</dd></div><div><dt>已检测图片</dt><dd>{{ count(detail.processedImages ?? detail.successfulImages) }}</dd></div><div><dt>漏检图片</dt><dd :data-error="knownCount(detail.statistics?.noDetectionImages) > 0">{{ count(detail.statistics?.noDetectionImages) }}</dd></div></dl>
        <ModelMaintenanceSummary v-if="['COMPLETED','PARTIAL_FAILED'].includes(detail.status) || detail.statistics?.classCounts" :summary="detail.modelMaintenance" />
        <ReviewCorrectionSummary v-if="detail.reviewCorrections?.editedImageCount || detail.reviewStatus === 'REVIEWED'" :summary="detail.reviewCorrections" :show-empty="detail.reviewStatus === 'REVIEWED'" />
        <NoDetectionSummary :result="detail" />
      </section>
      <section :ref="node => targets.images = node" tabindex="-1" aria-label="图片对照"><EvidenceComparison :task-id="detail.taskId" :maintenance="detail.modelMaintenance" :defects="detail.defectEvidence" :originals="detail.originalImages || []" :annotations="detail.previewImages || []">
        <template v-if="detail.uploadNumber" #empty-action><router-link :to="uploadBatchLocation(detail.uploadNumber)">查看上传记录 {{ detail.uploadNumber }}</router-link></template>
      </EvidenceComparison></section>
      <section :ref="node => targets.records = node" tabindex="-1" aria-label="任务及人工处理资料"><TaskTraceDetails :detail="detail" /></section>
      <section :ref="node => targets.reports = node" tabindex="-1" aria-label="初检与复检报告"><TaskStageReports :detail="detail" /></section>
      <ResourceChangeHistory resource-type="DETECTION_TASK" :resource-id="detail.taskId" domain="DETECTION" compact />
      <section :ref="node => targets.timeline = node" tabindex="-1" aria-label="已记录流程节点"><TaskTraceTimeline :key="detail.taskId" :events="detail.timeline" /></section>
      <details class="task-trace-disclosure"><summary><AppIcon name="Document" :size="16" /><span>存储与结果记录</span><AppIcon name="ArrowDown" :size="14" class="task-trace-chevron" /></summary><dl class="task-trace-storage"><div><dt>工作流编号</dt><dd><code>{{ detail.workflowUuid || '未记录' }}</code></dd></div><div><dt>原图存储前缀</dt><dd><code>{{ detail.sourceOssPrefix || '未记录' }}</code></dd></div><div><dt>结果存储前缀</dt><dd><code>{{ detail.resultOssPrefix || '未记录' }}</code></dd></div><div><dt>结果 JSON</dt><dd><a v-if="resultLink" :href="resultLink" target="_blank" rel="noopener noreferrer" referrerpolicy="no-referrer">{{ detail.resultJsonKey || '打开原结果记录' }}<AppIcon name="TopRight" :size="13" /></a><code v-else>{{ detail.resultJsonKey || '未记录' }}</code></dd></div></dl><div v-if="cached" class="task-trace-cache-row"><span>这里只清除本机任务缓存，后端记录继续保留。</span><el-button type="danger" plain size="small" :disabled="cacheBusy" @click="$emit('remove-cache', detail.taskId)"><AppIcon name="Delete" :size="14" />清除本机任务缓存</el-button></div></details>
      <details class="task-trace-disclosure"><summary><AppIcon name="Files" :size="16" /><span>原图与标注资料清单</span><small>{{ fileRows.length.toLocaleString('zh-CN') }} 条</small><AppIcon name="ArrowDown" :size="14" class="task-trace-chevron" /></summary><p class="task-trace-files-note">原图与标注的对应关系见「图片对照」。</p><div class="task-trace-files"><el-table :scrollbar-tabindex="0" role="region" aria-label="本次返回的原图与标注文件记录" :data="fileRows" size="small" max-height="320" empty-text="本次没有返回可展示文件记录"><el-table-column prop="type" label="类型" width="90"/><el-table-column label="文件名" min-width="180"><template #default="{ row }">{{ row.imageName || '名称未记录' }}</template></el-table-column><el-table-column label="存储对象标识" min-width="260"><template #default="{ row }"><code>{{ row.objectKey || '未记录' }}</code></template></el-table-column><el-table-column label="原预览" width="110"><template #default="{ row }"><a v-if="previewUrl(row)" :href="previewUrl(row)" :aria-label="'打开原预览：' + (row.imageName || '名称未记录')" target="_blank" rel="noopener noreferrer" referrerpolicy="no-referrer">打开<AppIcon name="TopRight" :size="13" /></a><span v-else>不可用</span></template></el-table-column></el-table></div></details>
    </template>
  </div>
</template>
<script setup>
import ResourceChangeHistory from './ResourceChangeHistory.vue'
import NoDetectionSummary from './NoDetectionSummary.vue'
import { computed, ref } from 'vue'
import AppIcon from './AppIcon.vue'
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
const root = ref(null), navigation = ref(null), targets = {}
const sections = [{ key: 'overview', label: '任务概览', icon: 'Tickets' }, { key: 'images', label: '图片对照', icon: 'Picture' }, { key: 'records', label: '任务记录', icon: 'DocumentChecked' }, { key: 'reports', label: '检测报告', icon: 'Document' }, { key: 'timeline', label: '流程节点', icon: 'Clock' }]
const count = value => knownCount(value)?.toLocaleString('zh-CN') ?? '—'
const time = value => value ? beijingDateTime(value) || '时间格式未知' : '未记录'
const fileRows = computed(() => buildTraceEvidenceRows(props.detail))
const previewUrl = evidencePreviewUrl
const resultLink = computed(() => evidencePreviewUrl({ previewUrl: props.detail?.resultJsonUrl }))
function go(key, smooth = true) {
  const target = targets[key], body = root.value?.closest('.el-dialog__body')
  if (!target || !body) return
  const top = Math.max(0, body.scrollTop + target.getBoundingClientRect().top - body.getBoundingClientRect().top - (navigation.value?.offsetHeight || 0) - 16)
  target.focus({ preventScroll: true })
  body.scrollTo({ top, behavior: smooth && !window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'smooth' : 'auto' })
}
defineExpose({ showOverview: () => go('overview', false), resetScroll: () => root.value?.closest('.el-dialog__body')?.scrollTo({ top: 0, behavior: 'auto' }) })
</script>
<style scoped>
.task-trace-panel { min-height: 180px; min-width: 0; padding-top: 16px; color: var(--app-text, #0f172a); }
.task-trace-heading { display: flex; align-items: flex-start; gap: 12px; margin-bottom: 16px; }
.task-trace-heading > div { min-width: 0; }
.task-trace-symbol { display: grid; place-items: center; flex: 0 0 42px; width: 42px; height: 42px; border-radius: 10px; background: var(--app-primary-soft, #eff6ff); color: var(--app-primary, #2563eb); }
.task-trace-heading h3 { margin: 0; font-size: 17px; font-weight: 650; line-height: 1.7; overflow-wrap: anywhere; }
.task-trace-heading p { margin: 5px 0 0; font-size: 12px; line-height: 1.85; color: var(--app-text-secondary, #475569); }
.task-trace-read-note { margin: 12px 0; padding: 10px 12px; border-left: 3px solid var(--app-primary, #2563eb); background: var(--app-primary-soft, #eff6ff); font-size: 12px; line-height: 1.8; color: var(--app-text-secondary, #475569); }
.task-trace-navigation { position: sticky; top: 0; z-index: 5; display: flex; flex-wrap: wrap; gap: 4px; margin-block: 14px; padding: 5px; border: 1px solid var(--surface-line, #e4e9f0); border-radius: 11px; background: #f4f7fb; box-shadow: 0 4px 12px -8px #0f172a26; }
.task-trace-navigation button { display: inline-flex; align-items: center; justify-content: center; gap: 6px; min-height: 34px; padding: 6px 12px; border: 0; border-radius: 8px; color: var(--app-text-secondary, #475569); background: transparent; font: inherit; font-size: 13px; font-weight: 550; cursor: pointer; transition: color 160ms ease, background-color 160ms ease, box-shadow 160ms ease; }
.task-trace-navigation button:hover { color: var(--app-primary, #2563eb); background: #ffffff; box-shadow: 0 1px 2px #0f172a12; }
@media (max-width:580px) { .task-trace-heading h3 { font-size:15px; } .task-trace-navigation { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); } }
.task-trace-responsibility { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14px; margin: 16px 0 0; }
.task-trace-responsibility > div { min-width: 0; }
.task-trace-responsibility dt { font-size: 12px; line-height: 1.8; color: var(--app-text-secondary, #475569); }
.task-trace-responsibility dd { margin: 5px 0 0; font-size: 13px; line-height: 1.8; overflow-wrap: anywhere; }
.task-trace-version { margin: 10px 0; font-size: 12px; line-height: 1.8; color: var(--app-text-secondary, #475569); }
.task-trace-assignment-note { display: grid; gap: 5px; margin-block: 14px; padding-left: 12px; border-left: 2px solid var(--app-border, #e2e8f0); white-space: pre-wrap; overflow-wrap: anywhere; font-size: 12px; line-height: 1.85; color: var(--app-text-secondary, #475569); }
.task-trace-assignment-note strong { font-weight: 550; color: var(--app-text, #0f172a); }
.task-trace-image-counts { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 14px; margin: 18px 0 20px; padding-block: 18px; border-block: 1px solid var(--app-border, #e2e8f0); }
.task-trace-image-counts dt { font-size: 12px; line-height: 1.8; color: var(--app-text-secondary, #475569); }
.task-trace-image-counts dd { margin: 7px 0 0; font-size: 24px; font-weight: 650; line-height: 1.4; font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.task-trace-image-counts [data-error="true"] { color: var(--app-danger, #b91c1c); }
.task-trace-disclosure { border-block-start: 1px solid var(--app-border, #e2e8f0); padding-block: 14px; }
.task-trace-disclosure > summary { display: flex; align-items: center; gap: 7px; list-style: none; color: var(--app-text-secondary, #475569); font-size: 12px; line-height: 1.8; cursor: pointer; }
.task-trace-disclosure > summary::-webkit-details-marker { display: none; }
.task-trace-disclosure > summary > small { font-size: 12px; margin-left: auto; }
.task-trace-disclosure > summary > .task-trace-chevron { margin-left: auto; transition: transform 180ms ease; color: var(--app-primary, #2563eb); }
.task-trace-disclosure[open] > summary > .task-trace-chevron { transform: rotate(180deg); }
.task-trace-storage { display: grid; gap: 14px; margin: 16px 0 0; }
.task-trace-storage > div { display: grid; grid-template-columns: 100px minmax(0, 1fr); gap: 12px; }
.task-trace-storage dt { font-size: 12px; line-height: 1.8; color: var(--app-text-secondary, #475569); }
.task-trace-storage dd { margin: 0; min-width: 0; font-size: 12px; line-height: 1.85; }
.task-trace-cache-row { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; margin-top: 14px; padding-top: 12px; border-top: 1px dashed var(--app-border, #e2e8f0); font-size: 12px; color: var(--app-text-secondary, #475569); }
.task-trace-panel code { font-size: 12px; line-height: 1.8; white-space: normal; overflow-wrap: anywhere; }
.task-trace-panel a { display: inline-flex; align-items: baseline; gap: 5px; color: var(--app-primary, #2563eb); text-underline-offset: 3px; overflow-wrap: anywhere; }
.task-trace-panel a:hover { text-decoration: underline; }
.task-trace-files-note { margin: 14px 0; font-size: 12px; line-height: 1.8; color: var(--app-text-secondary, #475569); }
.task-trace-files { min-width: 0; overflow: auto; border-block: 1px solid var(--app-border, #e2e8f0); }
.task-trace-files :deep(.cell) { line-height: 1.8; overflow-wrap: anywhere; }
.task-trace-panel :is(button, summary, a, section[tabindex]):focus-visible { outline: 2px solid var(--app-primary, #2563eb); outline-offset: 3px; }
@media (max-width: 580px) { .task-trace-responsibility { grid-template-columns: minmax(0, 1fr); } .task-trace-storage > div { grid-template-columns: minmax(0, 1fr); gap: 4px; } .task-trace-navigation button { flex: 1 1 auto; min-height: 36px; } .task-trace-image-counts dd { font-size: 21px; } }
@media (prefers-reduced-motion: reduce) { .task-trace-navigation button, .task-trace-chevron { transition: none; } }
</style>
