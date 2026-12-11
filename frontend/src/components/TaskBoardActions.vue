<template>
  <div class="row-actions">
    <template v-if="uploadsOnly">
      <el-button size="small" :disabled="!previewTaskId" @click="router.push(actionLink(previewTaskId, 'images'))">详情</el-button>
      <el-button v-if="approvalActions.includes('submit')" size="small" type="primary" :disabled="busy" @click="emit('approval', { row, action: 'submit' })">
        {{ row.uploadApprovalStatus === 'REJECTED' ? '重新提交申请' : '提交申请' }}
      </el-button>
      <el-button v-if="supervisor && !awaitingDispatch && row.reportApprovalStatus === 'SUBMITTED' && row.latestReportId" size="small" type="warning" plain :disabled="busy"
        @click="router.push({ path: '/quality/reports', query: { relatedTaskId: reviewTargetTaskId || row.taskId, reportId: row.latestReportId } })">主管审核</el-button>
      <template v-if="supervisor">
        <el-button v-if="approvalActions.includes('approve')" size="small" type="primary" :disabled="busy" @click="emit('approval', { row, action: 'approve' })">批准使用</el-button>
        <el-button v-if="approvalActions.includes('reject')" size="small" :disabled="busy" @click="emit('approval', { row, action: 'reject' })">退回</el-button>
        <el-button v-if="canDispatchUpload" size="small" type="primary" plain :disabled="busy" @click="emit('dispatch', { upload: row })">
          分配初次检测任务
        </el-button>
        <el-button v-else-if="canDispatchReview && reviewTargetTaskId" size="small" type="primary" plain :disabled="busy"
          @click="emit('reassign-review', { taskId: reviewTargetTaskId })">
          分配复检任务
        </el-button>
        <el-button v-else-if="!awaitingDispatch && !approvalActions.includes('approve') && isAwaitingInitialDetection(row)" size="small" type="primary" plain :disabled="busy"
          @click="router.push({ path: '/inspection/uploads/dispatch' })">分配初次检测任务</el-button>
        <template v-if="!awaitingDispatch && isDetectingRow">
          <el-button v-if="canSupervisorSelfStart" size="small" type="primary" plain :disabled="busy"
            @click="router.push({ path: '/inspection/tasks', query: { assignedTaskId: row.myDetectionTaskId } })">开始检测</el-button>
          <el-button v-if="canReassignDetector" size="small" :disabled="busy"
            @click="emit('assign', detectorReassignTarget)">改派人员</el-button>
          <el-tooltip v-else-if="dispatchedTaskId" content="模型推理已启动，当前不可改派">
            <el-button size="small" disabled>改派人员</el-button>
          </el-tooltip>
        </template>
        <el-button v-else-if="!awaitingDispatch && isVerifyingRow && reviewTargetTaskId" size="small" :disabled="busy"
          @click="emit('reassign-review', { taskId: reviewTargetTaskId })">改派人员</el-button>
        <el-button v-else-if="!awaitingDispatch && row.formalVerificationTaskId" size="small" @click="router.push(assignedTrace(row.formalVerificationTaskId))">查看已派任务</el-button>
        <el-button v-else-if="!awaitingDispatch && row.taskType !== 'SINGLE' && (['WAITING_CHECK','FOLLOW_UP'].includes(row.listPhase) || ['COMPLETED','PARTIAL_FAILED'].includes(row.modelStatus) || Number(row.processedImages) > 0)"
          size="small" @click="router.push({ path: '/inspection/tasks/verification', query: verificationSearchQuery(row) })">查看复检任务</el-button>
        <small v-if="dispatchReason" class="action-note">{{ dispatchReason }}</small>
      </template>
      <template v-else>
        <router-link v-if="row.myDetectionTaskId && ['READY','FAILED'].includes(row.myDetectionStatus)" class="next-action"
          :to="{ path: '/inspection/tasks', query: { assignedTaskId: row.myDetectionTaskId } }">前往开始检测</router-link>
        <router-link v-else-if="row.myDetectionTaskId && row.myDetectionStatus !== 'CANCELLED'" :to="assignedTrace(row.myDetectionTaskId)">
          {{ ['COMPLETED','PARTIAL_FAILED'].includes(row.myDetectionStatus) ? '查看检测结果' : '查看检测进度' }}
        </router-link>
        <small v-else-if="row.myDetectionTaskId" class="action-note">初次检测任务已取消</small>
      </template>
    </template>
    <template v-else>
      <router-link class="detail-link" :to="actionLink(row.taskId, 'trace')">详情</router-link>
      <el-button v-if="supervisor && canDispatchUpload" size="small" type="primary" plain :disabled="busy" @click="emit('dispatch', { upload: row })">
        初次检测派单
      </el-button>
      <el-button v-if="Number(row.mine) && row.flow !== 'RECHECK_REQUIRED' && ['READY','FAILED'].includes(row.modelStatus)" size="small" type="primary" :disabled="busy" @click="emit('start', row)">
        {{ row.modelStatus === 'FAILED' ? '重试检测' : '开始检测' }}
      </el-button>
      <el-button v-if="Number(row.mine) && ['COMPLETED','PARTIAL_FAILED'].includes(row.modelStatus) && row.initialReportStatus === 'NONE'" size="small" type="primary" plain :disabled="busy"
        @click="router.push(actionLink(row.taskId, 'trace'))">填写初检报告</el-button>
      <el-button v-if="supervisor && row.reportApprovalStatus === 'SUBMITTED' && row.latestReportId" size="small" type="warning" plain :disabled="busy"
        @click="router.push({ path: '/quality/reports', query: { relatedTaskId: row.taskId, reportId: row.latestReportId } })">主管审核</el-button>
      <el-button v-if="supervisor && row.taskType === 'OSS_FOLDER' && row.modelStatus === 'READY'" size="small" @click="emit('assign', row)">改派检测</el-button>
      <template v-if="canReview(row)">
        <el-button v-if="row.qualityAssignee && ownsQualityWork(row, username)" size="small" type="primary" :disabled="busy"
          @click="router.push({ path: '/inspection/review', query: { taskId: row.taskId } })">开始复检</el-button>
        <el-button v-if="supervisor && !row.qualityAssignee" size="small" type="primary" plain :disabled="busy"
          @click="router.push(actionLink(row.taskId, 'assign'))">分派复检任务</el-button>
        <el-button v-else-if="supervisor && row.qualityAssignee" size="small" :disabled="busy"
          @click="router.push(actionLink(row.taskId, 'assign'))">改派复检</el-button>
      </template>
      <template v-if="row.listPhase === 'FOLLOW_UP'">
        <template v-if="canOperateQuality">
          <router-link v-if="row.flow === 'REWORK_REQUIRED'" class="next-action" :to="actionLink(row.taskId, 'rework')">登记返工结果</router-link>
          <template v-else-if="row.flow === 'RECHECK_REQUIRED'">
            <el-button type="primary" size="small" :disabled="busy || !!row.recheckBlockedReason" @click="emit('recheck', row)">重新检测</el-button>
            <small v-if="row.recheckBlockedReason" class="action-note">{{ row.recheckBlockedReason }}</small>
          </template>
          <router-link v-else-if="row.flow === 'HOLD' || row.flow === 'CONFIRMED'" class="next-action"
            :to="actionLink(row.taskId, 'disposition')">安排重新检测</router-link>
        </template>
        <router-link v-if="supervisor && !row.qualityAssignee" :to="actionLink(row.taskId, 'assign')">分派复检任务</router-link>
      </template>
    </template>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { assignedTrace } from '@/utils/taskBoardNavigation'
import { canReview, ownsQualityWork } from '@/utils/taskBoardStages'
import { isAwaitingInitialDetection } from '@/utils/uploadAvailability'

const props = defineProps({
  row: { type: Object, required: true },
  actionLink: { type: Function, required: true },
  username: String,
  previewTaskId: String,
  dispatchReason: String,
  approvalActions: { type: Array, default: () => [] },
  canDispatchUpload: Boolean,
  canDispatchReview: Boolean,
  supervisor: Boolean,
  uploadsOnly: Boolean,
  awaitingDispatch: Boolean,
  busy: Boolean
})
const router = useRouter()
const emit = defineEmits(['start', 'assign', 'dispatch', 'recheck', 'approval', 'reassign-review'])
const canOperateQuality = computed(() => props.supervisor || ownsQualityWork(props.row, props.username))
const effectivePhase = computed(() => props.row.phase || '')
const effectiveListPhase = computed(() => props.row.effectiveListPhase || props.row.listPhase || '')
const isDetectingRow = computed(() => effectivePhase.value === 'DETECTING' || effectiveListPhase.value === 'DETECTING')
const isVerifyingRow = computed(() => effectivePhase.value === 'VERIFYING' || effectiveListPhase.value === 'VERIFYING')
const dispatchedTaskId = computed(() => props.row.dispatchedTaskId || props.row.formalVerificationTaskId || '')
const canReassignDetector = computed(() => Boolean(dispatchedTaskId.value)
  && props.row.childWorkUnitStatus === 'ASSIGNED'
  && Number.isInteger(Number(props.row.childAssignmentVersion)))
const detectorReassignTarget = computed(() => ({
  taskId: dispatchedTaskId.value,
  assignmentVersion: Number(props.row.childAssignmentVersion),
  uploadNumber: props.row.uploadNumber,
  detectionNumber: props.row.detectionNumber,
  taskNumber: props.row.taskNumber,
  folder: props.row.folder,
  detectorName: props.row.detectorName,
  detectorEmployeeNumber: props.row.detectorEmployeeNumber
}))
const reviewTargetTaskId = computed(() => dispatchedTaskId.value || props.row.taskId || '')
const canSupervisorSelfStart = computed(() => Boolean(props.row.myDetectionTaskId)
  && ['READY', 'FAILED'].includes(props.row.myDetectionStatus))
const verificationSearchQuery = row => {
  const number = row?.verificationNumber || row?.detectionNumber || row?.uploadNumber
  return number ? { keyword: number } : {}
}
</script>

<style scoped>
.row-actions { display:flex; align-items:center; flex-wrap:wrap; gap:4px 12px; }
.row-actions :is(a,button) { white-space:nowrap; }
.row-actions a,.row-actions > button:not(.el-button) {
  display:inline-flex; align-items:center; min-height:36px; padding:0; color:var(--app-primary);
  background:none; border:0; font:inherit; font-size:16.5px; text-decoration:none; cursor:pointer;
}
.row-actions a.detail-link { min-width:2.5em; }
.row-actions a:hover,.row-actions > button:not(.el-button):hover { text-decoration:underline; }
.row-actions a.next-action {
  padding:0 10px; border:1px solid transparent; border-radius:7px;
  background:var(--app-primary-soft); font-weight:650;
}
.row-actions a.next-action:hover { border-color:var(--app-primary); text-decoration:none; }
.row-actions :is(a,button):focus-visible { outline:2px solid var(--app-primary); outline-offset:2px; }
.row-actions :deep(.el-button) { min-height:36px; margin:0; white-space:nowrap; }
.action-note { flex-basis:100%; color:var(--app-text-secondary); font-size:15.5px; }
@media (pointer:coarse), (max-width:600px) {
  .row-actions a,.row-actions > button:not(.el-button),.row-actions :deep(.el-button) { min-height:44px; }
}
</style>
