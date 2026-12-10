<template>
  <div class="task-stage" :class="{ 'is-compact': compact }">
    <StatusBadge :domain="badgeDomain"
      :code="badgeCode" :historical-self-review="verification && row.historicalSelfReview" :label="stageLabel">
      {{ status }}<span v-if="employee" class="stage-person">（{{ name }}{{ name && number ? ' · ' : '' }}<span v-if="number" class="stage-employee-number">{{ number }}）</span><template v-else>）</template></span>
    </StatusBadge>
    <template v-if="!verification && !compact && showImageProgress(row)">
      <small v-if="isAwaitingUpload">共 {{ row.totalImages }} 张</small>
      <small v-else>
        已处理 {{ row.processedImages ?? '—' }} / {{ row.totalImages }} 张<span v-if="missedImages !== null"> · 漏检 {{ missedImages }} 张</span>
      </small>
    </template>
    <template v-else-if="verification && !compact && showVerificationProgress(row)">
      <small>
        已处理 {{ row.totalImages }} / {{ row.totalImages }} 张 · 漏检 {{ verificationMissedImages }} 张
      </small>
    </template>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import StatusBadge from '@/components/StatusBadge.vue'
import { humanStep, missedImageCount, modelStep, showImageProgress, showVerificationProgress, verificationMissedImageCount } from '@/utils/taskBoardStages'

const props = defineProps({
  row: { type: Object, required: true },
  compact: Boolean,
  verification: Boolean
})
const modelCode = computed(() => {
  if (Number(props.row.totalImages) > 0 && Number(props.row.failedImages) === Number(props.row.totalImages)) return 'FAILED'
  if (props.row.taskType === 'OSS_FOLDER' && props.row.modelStatus === 'READY') return 'DETECTING'
  return props.row.modelStatus
})
const completedReview = computed(() => ['REVIEWED', 'SKIPPED'].includes(props.row.reviewStatus))
const badgeDomain = computed(() => !props.verification ? 'detection' : completedReview.value ? 'review' : 'boardVerification')
const badgeCode = computed(() => !props.verification ? modelCode.value : completedReview.value ? props.row.reviewStatus : props.row.listPhase)
const status = computed(() => props.verification ? humanStep(props.row) : modelStep(props.row))
const name = computed(() => (props.verification ? props.row.verifierName : props.row.detectorName)?.trim())
const number = computed(() => (props.verification ? props.row.verifierEmployeeNumber : props.row.detectorEmployeeNumber)?.trim())
const employee = computed(() => [name.value, number.value].filter(Boolean).join(' · '))
const stageLabel = computed(() => employee.value ? `${status.value}（${employee.value}）` : status.value)
const isAwaitingUpload = computed(() => ['BATCH', 'BATCH_DIRECT'].includes(props.row.taskType) && ['UPLOADED', 'UPLOADING', 'READY', 'PENDING'].includes(props.row.modelStatus))
const missedImages = computed(() => missedImageCount(props.row))
const verificationMissedImages = computed(() => verificationMissedImageCount(props.row))
</script>

<style scoped>
.task-stage { display:grid; justify-items:start; align-content:start; min-width:0; gap:4px; }
.task-stage :deep(.business-status) { white-space:normal; }
.task-stage :deep(.business-status span) { overflow-wrap:anywhere; }
.task-stage.is-compact { display:flex; align-items:center; min-width:0; max-width:100%; }
.task-stage.is-compact :deep(.business-status) { white-space:nowrap; max-width:100%; overflow:hidden; text-overflow:ellipsis; }
.task-stage.is-compact :deep(.business-status > span) { overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
.task-stage.is-compact .stage-person { display:inline; }
.stage-person { display:inline-block; max-width:100%; }
.stage-employee-number { white-space:nowrap; }
.task-stage small { color:var(--app-text-secondary); font-size:15.5px; line-height:1.5; }
</style>
