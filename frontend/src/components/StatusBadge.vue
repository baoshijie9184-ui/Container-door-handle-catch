<template>
  <span class="business-status" :data-tone="presentation.tone" :title="presentation.label + (presentation.code ? ' · ' + presentation.code : '')">
    <AppIcon :name="presentation.icon" :size="13" /><span><slot>{{ presentation.label }}</slot></span>
  </span>
</template>
<script setup>
import { computed } from 'vue'
import AppIcon from './AppIcon.vue'
import { statusPresentation, reviewDisplayCode } from '../utils/statusPresentation'
const props = defineProps({ domain: { type: String, required: true }, code: [String, Number], label: String, historicalSelfReview: Boolean })
const presentation = computed(() => statusPresentation(props.domain, props.domain === 'review' ? reviewDisplayCode(props.code, props.historicalSelfReview) : props.code, props.label))
</script>
