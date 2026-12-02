<template>
  <div class="task-stage">
    <StatusBadge :domain="badgeDomain"
      :code="badgeCode" :historical-self-review="verification && row.historicalSelfReview" :label="stageLabel">
      {{ status }}<span v-if="employee" class="stage-person">（{{ name }}{{ name && number ? ' · ' : '' }}<span v-if="number" class="stage-employee-number">{{ number }}）</span><template v-else>）</template></span>
    </StatusBadge>
    <template v-if="!verification && !compact">
      <small v-if="row.totalImages != null">
        已处理 {{ row.processedImages ?? '—' }} / {{ row.totalImages }} 张<span v-if="row.failedImages"> · {{ row.failedImages }} 张失败</span>
      </small>
      <progress v-if="row.totalImages && ['QUEUED','DETECTING','RUNNING'].includes(row.modelStatus)"
        :value="row.processedImages" :max="row.totalImages" aria-label="模型图片处理进度" />
    </template>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import StatusBadge from '@/components/StatusBadge.vue'
import { humanStep, modelStep } from '@/utils/taskBoardStages'

const props = defineProps({
  row: { type: Object, required: true },
  compact: Boolean,
  verification: Boolean
})
const modelCode = computed(() => Number(props.row.totalImages) > 0 &&
  Number(props.row.failedImages) === Number(props.row.totalImages) ? 'FAILED' : props.row.modelStatus)
const completedReview = computed(() => ['REVIEWED', 'SKIPPED'].includes(props.row.reviewStatus))
const badgeDomain = computed(() => !props.verification ? 'detection' : completedReview.value ? 'review' : 'boardVerification')
const badgeCode = computed(() => !props.verification ? modelCode.value : completedReview.value ? props.row.reviewStatus : props.row.listPhase)
const status = computed(() => props.verification ? humanStep(props.row) : modelStep(props.row))
const name = computed(() => (props.verification ? props.row.verifierName : props.row.detectorName)?.trim())
const number = computed(() => (props.verification ? props.row.verifierEmployeeNumber : props.row.detectorEmployeeNumber)?.trim())
const employee = computed(() => [name.value, number.value].filter(Boolean).join(' · '))
const stageLabel = computed(() => employee.value ? `${status.value}（${employee.value}）` : status.value)
</script>

<style scoped>
.task-stage { display:grid; justify-items:start; align-content:start; min-width:0; gap:4px; }
.task-stage :deep(.business-status) { white-space:normal; }
.task-stage :deep(.business-status span) { overflow-wrap:anywhere; }
.stage-person { display:inline-block; max-width:100%; }
.stage-employee-number { white-space:nowrap; }
.task-stage small { color:var(--app-text-secondary); font-size:15.5px; line-height:1.5; }
.task-stage progress { width:min(100%, 126px); height:6px; margin-top:2px; accent-color:var(--app-primary); }
</style>
