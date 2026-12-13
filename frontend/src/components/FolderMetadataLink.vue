<template>
  <button type="button" class="metadata-link" aria-haspopup="dialog" @click="openDetails">详细数据</button>
  <el-dialog v-if="opened" :model-value="true" title="详细数据" width="min(640px, 94vw)" class="folder-metadata-dialog"
    append-to-body destroy-on-close @update:model-value="value => { if (!value) close() }">
    <div v-if="loading" role="status">正在读取详细数据…</div>
    <div v-else-if="error" role="alert">{{ error }} <el-button link type="primary" @click="load">重新读取</el-button></div>
    <template v-else-if="metadata">
      <h3 class="metadata-name"><AppIcon name="FolderOpened" :size="20" />{{ recordFolderLabel(metadata, number?.slice(0, 2)) }}</h3>
      <dl class="metadata-fields">
        <div v-if="visibleStageNumbers.length" class="full"><dt>业务链路</dt><dd>{{ visibleStageNumbers.join(' → ') }}</dd></div>
        <div><dt>图片数量</dt><dd>{{ metadata.totalImages == null ? '未登记' : metadata.totalImages+' 张' }}</dd></div>
        <div><dt>登记时间</dt><dd>{{ metadata.registeredAt || '未登记' }}</dd></div>
        <div><dt>上传人</dt><dd>{{ uploaderLabel }}</dd></div>
        <template v-if="Number(metadata.canReadTask)">
          <div><dt>采集地</dt><dd>{{ [capture.region || '城市待核对', capture.captureLocation].filter(Boolean).join(' · ') }}</dd></div>
          <div><dt>采集时间</dt><dd>{{ capture.captureTime?.replace('T', ' ') || capture.captureDate || '未登记' }}</dd></div>
          <div><dt>采集人</dt><dd>{{ [capture.collectorName, capture.collector].filter(Boolean).join(' · ') || '未登记' }}</dd></div>
          <div><dt>采集设备</dt><dd>{{ metadata.device || '未登记' }}</dd></div>
          <div><dt>存储设备</dt><dd>{{ capture.storageDevice || '未登记' }}</dd></div>
          <div><dt>图片文件夹</dt><dd>{{ capture.storageFolder || '未登记' }}</dd></div>
        </template>
      </dl>
      <UploadMetadataContent :notes="metadata.metadataJson?.notes" :images="metadata.metadataJson?.images" />
      <section v-if="visibleStageReports.length" class="metadata-reports" aria-label="阶段质检报告">
        <h4 class="metadata-section-title">阶段质检报告</h4>
        <article v-for="entry in visibleStageReports" :key="entry.key" class="metadata-report-card">
          <div class="metadata-report-head">
            <strong>{{ entry.label }}</strong>
            <span class="metadata-report-status">{{ reportStatusLabel(entry.report.status) }}</span>
          </div>
          <p class="metadata-report-title">{{ entry.report.title }}</p>
          <p class="metadata-report-meta">
            <span>编写人：{{ entry.report.ownerUsername || '未登记' }}</span>
            <span v-if="entry.report.updatedAt">更新时间：{{ entry.report.updatedAt }}</span>
            <span v-if="entry.report.deciderUsername">审批人：{{ entry.report.deciderUsername }}</span>
            <span v-if="entry.report.decidedAt">审批时间：{{ entry.report.decidedAt }}</span>
          </p>
          <p v-if="entry.report.decisionReason" class="metadata-report-decision">审批意见：{{ entry.report.decisionReason }}</p>
          <pre v-if="entry.report.narrative" class="metadata-report-body">{{ entry.report.narrative }}</pre>
        </article>
      </section>
      <details class="metadata-source">
        <summary>{{ Number(metadata.canReadTask) ? '存储信息' : '任务编号' }}</summary>
        <dl class="metadata-fields">
          <div><dt>任务编号</dt><dd><code><TaskNumber :task-id="metadata.taskId" :number="number || metadata.taskNumber" /></code></dd></div>
          <div v-for="archive in visibleStageFolders" :key="archive.number" class="full"><dt>{{ archive.number }} 存储目录</dt><dd><code>{{ archive.prefix }}</code></dd></div>
          <div v-if="Number(metadata.canReadTask) && !visibleStageFolders.length"><dt>{{ metadata.prefix?.startsWith('detection/') || metadata.prefix?.startsWith('CDHC/') ? 'OSS 原图目录' : '原图存储路径' }}</dt><dd><code>{{ metadata.prefix || '未登记' }}</code></dd></div>
          <div v-if="metadata.metadataOssKey"><dt>上传元数据</dt><dd><code>{{ metadata.metadataOssKey }}</code></dd></div>
          <div v-if="showDetectionArchive && metadata.detectionMetadataKey"><dt>初次检测元数据</dt><dd><code>{{ metadata.detectionMetadataKey }}</code></dd></div>
          <div v-if="showReviewArchive && metadata.reviewArchive?.prefix && !hasReviewStageFolder"><dt>复检存储目录</dt><dd><code>{{ metadata.reviewArchive.prefix }}</code></dd></div>
          <div v-if="showReviewArchive && metadata.reviewArchive?.metadataKey"><dt>复检元数据</dt><dd><code>{{ metadata.reviewArchive.metadataKey }}</code></dd></div>
        </dl>
      </details>
    </template>
    <template v-if="metadata && Number(metadata.canReadTask)" #footer>
      <el-button @click="exportMetadata">下载 JSON</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { captureAccountRequest } from '@/api/request'
import { useUserStore } from '@/stores/user'
import { recordFolderLabel } from '@/utils/imageFolderLabel'
import { filterStageFoldersUpTo, filterStagesUpTo, stageRank } from '@/utils/taskDetailStages'
import { downloadMetadata } from '@/utils/uploadMetadata'
import UploadMetadataContent from './UploadMetadataContent.vue'

const props = defineProps({ taskId: { type: String, required: true }, number: String })
const user = useUserStore()
const opened = ref(false), loading = ref(false), error = ref(''), metadata = ref(null)
const currentStageNumber = computed(() => props.number || metadata.value?.taskNumber || '')
const currentStageRank = computed(() => stageRank(currentStageNumber.value))
const visibleStageNumbers = computed(() => filterStagesUpTo(metadata.value?.stageNumbers, currentStageNumber.value))
const visibleStageFolders = computed(() => filterStageFoldersUpTo(metadata.value?.stageFolders, currentStageNumber.value))
const showDetectionArchive = computed(() => currentStageRank.value == null || currentStageRank.value >= 2)
const showReviewArchive = computed(() => currentStageRank.value == null || currentStageRank.value >= 3)
const visibleStageReports = computed(() => {
  const reports = metadata.value?.stageReports
  if (!reports || !Number(metadata.value?.canReadTask)) return []
  const list = []
  if (showDetectionArchive.value && reports.initial) list.push({ key: 'initial', label: '初检报告', report: reports.initial })
  if (showReviewArchive.value && reports.review) list.push({ key: 'review', label: '复检报告', report: reports.review })
  return list
})
const reportStatusLabel = status => ({ DRAFT: '已保存（待提交）', SUBMITTED: '待审批', APPROVED: '已通过', REJECTED: '已驳回', WITHDRAWN: '已撤回' }[status] || status || '未登记')
const hasReviewStageFolder = computed(() => visibleStageFolders.value.some(item => item.prefix === metadata.value?.reviewArchive?.prefix))
const capture = computed(() => {
  const row = metadata.value || {}
  const fallback = { captureDate:row.captureDate, region:row.city, collector:row.collector,
    deviceName:row.device, imageFolderName:row.uploadFolder || row.folder, imageCount:row.totalImages }
  return { ...Object.fromEntries(Object.entries(fallback).filter(([, value]) => value != null && value !== '')),
    ...row.metadataJson?.captureInfo, region: row.city }
})
const uploaderLabel = computed(() => {
  const { creatorName, creator } = metadata.value || {}
  return creatorName && creator && creatorName !== creator ? `${creatorName}（${creator}）` : creatorName || creator || '未登记'
})
let controller
function close() {
  controller?.abort()
  controller = null
  opened.value = false
  metadata.value = null
  error.value = ''
}
function openDetails() {
  opened.value = true
  load()
}
function exportMetadata() {
  const value=metadata.value
  if (!value || !Number(value.canReadTask)) return
  const exportedReports = {}
  if (showDetectionArchive.value && value.stageReports?.initial) exportedReports.initial = value.stageReports.initial
  if (showReviewArchive.value && value.stageReports?.review) exportedReports.review = value.stageReports.review
  const payload = {...value.metadataJson, schemaVersion:1, captureInfo:capture.value, taskId:value.taskId,
    archives:{upload:value.metadataOssKey, detection:value.detectionMetadataKey, review:value.reviewArchive}}
  if (Object.keys(exportedReports).length) payload.reports = exportedReports
  downloadMetadata(payload)
}
async function load() {
  controller?.abort()
  const pending = new AbortController()
  controller = pending
  loading.value = true
  error.value = ''
  try {
    const { data } = await captureAccountRequest().get('/api/detection/board/'+encodeURIComponent(props.taskId)+'/folder-metadata', { signal: pending.signal })
    if (data?.code !== 200 || data.data?.taskId !== props.taskId) throw Error(data?.message || '详细数据读取失败')
    if (!pending.signal.aborted) metadata.value = data.data
  } catch (e) {
    if (!pending.signal.aborted) error.value = e.response?.data?.message || e.message || '详细数据读取失败'
  } finally {
    if (!pending.signal.aborted) loading.value = false
  }
}
watch(() => [props.taskId, user.accountContext, user.username, user.role], close, { flush:'sync' })
onBeforeUnmount(close)
</script>

<style scoped>
.metadata-link { min-height:32px;padding:2px 0;background:none;border:0;color:var(--app-primary);font:inherit;font-size:12px;cursor:pointer }
.metadata-link:hover { text-decoration:underline }.metadata-link:focus-visible { outline:2px solid currentColor;outline-offset:3px }
.metadata-name { display:flex;align-items:center;gap:8px;margin:0 0 14px;font-size:17px;color:var(--app-text);overflow-wrap:anywhere }
.metadata-fields { display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:14px 20px;margin:0 }
.metadata-fields dt { color:var(--app-text-secondary);font-size:12px }.metadata-fields dd { margin:4px 0 0;overflow-wrap:anywhere;color:var(--app-text) }
.metadata-fields .full { grid-column:1/-1;border-top:1px solid var(--app-border);padding-top:10px }.metadata-fields code { font-size:12px;white-space:pre-wrap }
.metadata-source { margin-top:14px; border-top:1px solid var(--app-border); padding-top:10px; }
.metadata-reports { margin-top:14px; border-top:1px solid var(--app-border); padding-top:12px; display:grid; gap:10px; }
.metadata-section-title { margin:0; font-size:13px; font-weight:600; color:var(--app-text); }
.metadata-report-card { padding:10px 12px; border:1px solid var(--app-border); border-radius:8px; background:#f8fafc; }
.metadata-report-head { display:flex; align-items:center; justify-content:space-between; gap:8px; font-size:13px; color:var(--app-text); }
.metadata-report-status { font-size:12px; padding:2px 8px; border-radius:999px; background:#e0ecff; color:#1d4ed8; }
.metadata-report-title { margin:6px 0 4px; font-size:13px; font-weight:550; color:var(--app-text); }
.metadata-report-meta { margin:0; display:flex; flex-wrap:wrap; gap:6px 14px; font-size:12px; color:var(--app-text-secondary); }
.metadata-report-decision { margin:6px 0 0; font-size:12px; color:#15803d; }
.metadata-report-body { margin:8px 0 0; padding:8px 10px; border-radius:6px; background:#ffffff; border:1px solid var(--app-border); font-family:inherit; font-size:12px; line-height:1.65; white-space:pre-wrap; overflow-wrap:anywhere; max-height:180px; overflow:auto; color:var(--app-text); }
.metadata-source summary { cursor:pointer; font-weight:550; color:var(--app-text); }
.metadata-source .metadata-fields { grid-template-columns:minmax(0,1fr); gap:8px; margin-top:8px; }
:global(.folder-metadata-dialog) { display:flex;flex-direction:column;max-height:88vh;max-height:88dvh }
:global(.folder-metadata-dialog .el-dialog__body) { min-height:0;overflow:auto;overscroll-behavior:contain }
</style>
