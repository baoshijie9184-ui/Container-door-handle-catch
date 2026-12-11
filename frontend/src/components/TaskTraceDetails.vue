<template>
  <div class="task-trace-details">
    <section v-if="visible.stageReferences.length || detail.stageHistory?.length" class="detail-card" aria-label="业务环节编号">
      <h4><AppIcon name="Tickets" :size="16" />业务关联</h4>
      <div v-if="visible.stageReferences.length" class="stage-chain-grid">
        <router-link
          v-for="item in visible.stageReferences"
          :key="item.label"
          class="stage-ref-chip"
          :to="item.upload ? uploadBatchLocation(item.number) : detectionHistoryLocation(item.number)"
        >
          <span class="stage-ref-label">{{ item.label }}</span>
          <strong class="stage-ref-code">{{ item.number }}</strong>
        </router-link>
      </div>
      <details v-if="detail.stageHistory?.length" class="stage-history">
        <summary>查看历史环节记录（{{ detail.stageHistory.length }} 条）</summary>
        <div class="stage-history-table">
          <el-table :data="pagedStageHistory" row-key="number" size="small" aria-label="业务环节记录">
            <el-table-column label="编号" width="130">
              <template #default="{ row }">
                <strong>{{ displayNumber(row.number) }}</strong>
                <small v-if="row.historical" class="stage-historical-tag">历史</small>
              </template>
            </el-table-column>
            <el-table-column label="环节" width="88">
              <template #default="{ row }">{{ { SC: '上传', JC: '初次检测', FJ: '复检', JY: '复检' }[row.stage] }}</template>
            </el-table-column>
            <el-table-column label="结果">
              <template #default="{ row }">
                <div class="stage-result-cell">
                  <StatusBadge :domain="(row.stage === 'FJ' || row.stage === 'JY') ? 'review' : 'detection'" :code="row.status" :historical-self-review="row.result.historicalSelfReview" />
                  <span v-if="row.stage === 'JC'" class="stage-image-count">{{ row.result.processedImages ?? '—' }} / {{ row.result.totalImages ?? '—' }} 张</span>
                  <StatusBadge v-if="row.stage === 'FJ' || row.stage === 'JY'" domain="reviewConclusion" :code="row.result.reviewConclusion" />
                </div>
              </template>
            </el-table-column>
          </el-table>
          <AppPagination
            v-if="stageHistoryTotal > 0"
            :current-page="stageHistoryPage"
            :page-size="stageHistoryPageSize"
            :total="stageHistoryTotal"
            :scroll-to-top="false"
            compact
            @current-change="setStageHistoryPage"
            @size-change="setStageHistoryPageSize"
          />
        </div>
      </details>
    </section>

    <section class="detail-card" aria-label="任务与采集资料">
      <h4><AppIcon name="FolderOpened" :size="16" />任务与采集信息</h4>
      <dl class="detail-grid">
        <div><dt>任务编号</dt><dd><TaskNumber :task-id="detail.taskId" :number="detail.taskNumber" /></dd></div>
        <div><dt>当前状态</dt><dd class="trace-statuses"><StatusBadge domain="flow" :code="detail.flowStatus" /><StatusBadge domain="detection" :code="detail.status" /></dd></div>
        <div><dt>图片文件夹</dt><dd>{{ detail.imageFolderName || '未记录' }}</dd></div>
        <div><dt>采集日期</dt><dd>{{ detail.captureDate || '未记录' }}</dd></div>
        <div><dt>采集城市</dt><dd>{{ detail.region || '待核对' }}</dd></div>
        <div><dt>采集人</dt><dd>{{ detail.collector || '未记录' }}</dd></div>
        <div><dt>采集设备</dt><dd>{{ detail.deviceName || '未记录' }}</dd></div>
      </dl>
    </section>

    <section v-if="visible.showReview" class="detail-card" aria-label="复检记录">
      <h4><AppIcon name="Search" :size="16" />复检记录</h4>
      <p v-if="detail.historicalSelfReview" class="detail-notice">历史签署记录显示，本轮检测和复检由同一人完成。</p>
      <dl class="detail-grid">
        <div><dt>复检状态</dt><dd><StatusBadge domain="review" :code="detail.reviewStatus" :historical-self-review="detail.historicalSelfReview" /></dd></div>
        <template v-if="visible.showReviewResult">
          <div><dt>复检结论</dt><dd><StatusBadge domain="reviewConclusion" :code="detail.reviewConclusion" /></dd></div>
          <div>
            <dt>确认缺陷 / 误报数</dt>
            <dd v-if="detail.reviewStatus === 'REVIEWED'" class="numeric-dd">{{ qualityReviewCountText(detail.reviewStatus, detail.confirmedDefectCount) }} / {{ qualityReviewCountText(detail.reviewStatus, detail.falsePositiveCount) }}</dd>
            <dd v-else>{{ qualityReviewCountText(detail.reviewStatus) }}</dd>
          </div>
          <div><dt>复检员工</dt><dd>{{ detail.reviewer || '未记录' }}</dd></div>
          <div><dt>复检时间</dt><dd class="numeric-dd">{{ time(detail.reviewedAt) }}</dd></div>
        </template>
        <div v-if="detail.reviewRemark" class="trace-detail-wide"><dt>复检备注</dt><dd class="detail-remark-box">{{ detail.reviewRemark }}</dd></div>
      </dl>
    </section>

    <section v-if="visible.showDisposition" class="detail-card" aria-label="处置与返工记录">
      <h4><AppIcon name="DocumentChecked" :size="16" />{{ visible.showRework ? '处置与返工记录' : '处置记录' }}</h4>
      <dl class="detail-grid">
        <div><dt>处置状态</dt><dd><StatusBadge domain="qualityDisposition" :code="detail.dispositionStatus" /></dd></div>
        <div><dt>处置方式</dt><dd><StatusBadge domain="dispositionAction" :code="detail.dispositionAction" /></dd></div>
        <div><dt>处置操作人</dt><dd>{{ detail.dispositionOperator || '未记录' }}</dd></div>
        <div><dt>处置时间</dt><dd class="numeric-dd">{{ time(detail.disposedAt) }}</dd></div>
        <div><dt>重新检测要求</dt><dd>{{ detail.recheckRequired === true ? '需要重新检测' : detail.recheckRequired === false ? '无需重新检测' : '未记录' }}</dd></div>
        <template v-if="visible.showRework">
          <div><dt>返工完成时间</dt><dd class="numeric-dd">{{ time(detail.reworkCompletedAt) }}</dd></div>
          <div><dt>返工操作人</dt><dd>{{ detail.reworkOperator || '未记录' }}</dd></div>
          <div><dt>返工结果</dt><dd>{{ reworkLabel(detail.reworkResult) }}</dd></div>
        </template>
        <div v-if="detail.dispositionRemark" class="trace-detail-wide"><dt>处置备注</dt><dd class="detail-remark-box">{{ detail.dispositionRemark }}</dd></div>
        <div v-if="visible.showRework && detail.reworkRemark" class="trace-detail-wide"><dt>返工备注</dt><dd class="detail-remark-box">{{ detail.reworkRemark }}</dd></div>
      </dl>
    </section>
  </div>
</template>
<script setup>
import { detectionHistoryLocation, uploadBatchLocation } from '@/utils/workspaceActions.js'
import { computed } from 'vue'
import AppIcon from './AppIcon.vue'
import AppPagination from './AppPagination.vue'
import StatusBadge from './StatusBadge.vue'
import { useClientPagination } from '@/composables/useClientPagination'
import { beijingDateTime } from '@/utils/beijingTime'
import { qualityReviewCountText } from '@/utils/qualityRecords'
import { formatStageNumber, traceVisibleSections } from '@/utils/taskDetailStages'
const props = defineProps({ detail: { type: Object, required: true } })
const displayNumber = formatStageNumber
const visible = computed(() => traceVisibleSections(props.detail))
const {
  page: stageHistoryPage,
  pageSize: stageHistoryPageSize,
  total: stageHistoryTotal,
  items: pagedStageHistory,
  setPage: setStageHistoryPage,
  setPageSize: setStageHistoryPageSize
} = useClientPagination(() => props.detail?.stageHistory || [])
const time = value => value ? beijingDateTime(value) || '时间格式未知' : '未记录'
const REWORK_RESULT_LABELS = { FIXED: '已修复', SCRAPPED: '已隔离处理', RECHECK_NEEDED: '需重新检测' }
const reworkLabel = value => REWORK_RESULT_LABELS[String(value || '').trim().toUpperCase()] || value || '未记录'
</script>
<style scoped>
.task-trace-details {
  display: grid;
  gap: 14px;
  margin-top: 20px;
}
.detail-card {
  padding: 16px 20px;
  border: 1px solid var(--surface-line, #e4e9f0);
  border-radius: 12px;
  background: #f8fafd;
}
.detail-card h4 {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 0 14px;
  color: var(--app-text, #0f172a);
  font-size: 14.5px;
  font-weight: 650;
}
.detail-card h4 .el-icon {
  color: var(--app-primary, #2563eb);
}
.stage-chain-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}
.stage-ref-chip {
  display: inline-flex;
  flex-direction: column;
  gap: 2px;
  min-width: 118px;
  padding: 9px 14px;
  border: 1px solid #dbeafe;
  border-radius: 10px;
  background: #ffffff;
  text-decoration: none;
  transition: border-color 150ms ease, box-shadow 150ms ease, transform 150ms ease;
}
.stage-ref-chip:hover {
  border-color: var(--app-primary, #2563eb);
  box-shadow: 0 2px 8px rgba(37, 99, 235, 0.1);
  text-decoration: none;
}
.stage-ref-label {
  font-size: 11.5px;
  color: var(--app-text-muted, #64748b);
  line-height: 1.4;
}
.stage-ref-code {
  font-size: 13.5px;
  font-weight: 650;
  color: var(--app-primary, #2563eb);
  font-variant-numeric: tabular-nums;
  line-height: 1.4;
}
.stage-history {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--surface-line, #e4e9f0);
}
.stage-history summary {
  cursor: pointer;
  width: fit-content;
  color: var(--app-text-secondary, #475569);
  font-size: 12.5px;
  font-weight: 550;
  margin-bottom: 10px;
}
.stage-history summary:hover {
  color: var(--app-primary, #2563eb);
}
.stage-history-table {
  border: 1px solid var(--surface-line, #e4e9f0);
  border-radius: 8px;
  overflow: hidden;
  background: #ffffff;
}
.stage-historical-tag {
  margin-left: 6px;
  padding: 1px 6px;
  border-radius: 4px;
  background: #f1f5f9;
  color: #64748b;
  font-size: 11px;
}
.stage-result-cell {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.stage-image-count {
  font-size: 12px;
  color: var(--app-text-secondary, #475569);
  font-variant-numeric: tabular-nums;
}
.detail-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px 24px;
  margin: 0;
}
.detail-grid > div {
  min-width: 0;
}
.detail-grid dt {
  color: var(--app-text-muted, #64748b);
  font-size: 12px;
  line-height: 1.6;
}
.detail-grid dd {
  margin: 4px 0 0;
  color: var(--app-text, #0f172a);
  font-size: 13.5px;
  font-weight: 500;
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.numeric-dd {
  font-variant-numeric: tabular-nums;
}
.trace-statuses {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.trace-detail-wide {
  grid-column: 1 / -1;
}
.detail-remark-box {
  padding: 10px 12px;
  border: 1px solid var(--surface-line, #e4e9f0);
  border-radius: 8px;
  background: #ffffff;
  font-weight: 400 !important;
  color: var(--app-text-secondary, #334155) !important;
}
.detail-notice {
  margin: 0 0 14px;
  padding: 10px 12px;
  border: 1px solid #dbeafe;
  border-radius: 8px;
  background: #eff6ff;
  color: var(--app-text-secondary, #334155);
  font-size: 12.5px;
  line-height: 1.7;
}
.task-trace-details a:focus-visible,
.task-trace-details summary:focus-visible {
  outline: 2px solid var(--app-primary, #2563eb);
  outline-offset: 3px;
}
@media (max-width: 780px) {
  .detail-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 12px 18px;
  }
}
@media (max-width: 540px) {
  .detail-card {
    padding: 14px;
  }
  .detail-grid {
    grid-template-columns: minmax(0, 1fr);
    gap: 10px;
  }
}
@media (prefers-reduced-motion: reduce) {
  .stage-ref-chip {
    transition: none;
  }
}
</style>
