<template>
  <section class="no-detection-summary" aria-label="整图未检出统计">
    <div class="no-detection-heading">
      <span><AppIcon name="Picture" :size="16" />整图未检出率</span>
      <strong>{{ summary.value }}</strong>
    </div>
    <p v-if="summary.value === '待核对'" role="status">{{ summary.description }}</p>
  </section>
</template>
<script setup>
import { computed } from 'vue'
import AppIcon from './AppIcon.vue'
import { noDetectionSummary } from '@/utils/noDetectionPresentation'
const props = defineProps({ result: { type: Object, required: true } })
const summary = computed(() => noDetectionSummary(props.result))
</script>
<style scoped>
.no-detection-summary {
  margin: 14px 0 16px;
  padding: 12px 16px;
  border: 1px solid #dbeafe;
  border-radius: 11px;
  background: #f8fbff;
  color: var(--app-text, #0f172a);
}
.no-detection-heading {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 14px;
}
.no-detection-heading > span {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 13px;
  font-weight: 550;
  line-height: 1.6;
  color: var(--app-text-secondary, #475569);
}
.no-detection-heading .el-icon {
  color: var(--app-primary, #2563eb);
}
.no-detection-heading strong {
  font-size: 20px;
  line-height: 1.35;
  font-weight: 650;
  font-variant-numeric: tabular-nums;
  color: var(--app-text, #0f172a);
}
.no-detection-summary p {
  margin: 6px 0 0;
  font-size: 12px;
  line-height: 1.75;
  color: var(--app-text-secondary, #475569);
  overflow-wrap: anywhere;
}
.no-detection-summary details {
  margin-top: 7px;
  font-size: 12px;
  line-height: 1.8;
  color: var(--app-text-secondary, #475569);
}
.no-detection-summary summary {
  width: fit-content;
  cursor: pointer;
}
.no-detection-summary summary:focus-visible {
  outline: 2px solid var(--app-primary, #2563eb);
  outline-offset: 3px;
  border-radius: 3px;
}
</style>
