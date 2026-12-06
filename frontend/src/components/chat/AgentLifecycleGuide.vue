<template>
  <details class="lifecycle-help">
    <summary>{{ label }}</summary>
    <ol class="agent-lifecycle-guide" :aria-label="label">
      <li v-for="(step, index) in steps" :key="step.title"><span class="agent-step-order">{{ index + 1 }}</span><div><strong>{{ step.title }}</strong><p>{{ step.description }}</p></div></li>
    </ol>
  </details>
</template>
<script setup>
defineProps({ label: { type: String, default: '操作流程说明' }, steps: { type: Array, default: () => [] } })
</script>
<style scoped>
.lifecycle-help { margin: 0 0 14px; }
.lifecycle-help summary { display: inline-flex; align-items: center; gap: 6px; width: fit-content; padding: 5px 10px; border: 1px solid #e5e7eb; border-radius: 8px; background: #ffffff; cursor: pointer; color: #52525b; font-size: 13px; font-weight: 500; }
.lifecycle-help summary:hover { background: #f8f9fb; color: #18181b; }
.lifecycle-help summary:focus-visible { outline: 2px solid #f97316; outline-offset: 2px; }
.agent-lifecycle-guide { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); list-style: none; margin: 8px 0 0; padding: 0; background: #ffffff; border: 1px solid #e5e7eb; border-radius: 12px; overflow: hidden; }
.agent-lifecycle-guide li { display: flex; gap: 10px; padding: 14px 15px; min-width: 0; }
.agent-lifecycle-guide li + li { border-left: 1px solid #f0f2f5; }
.agent-step-order { display: grid; place-items: center; flex: 0 0 24px; height: 24px; border-radius: 7px; font-size: 12px; font-weight: 700; color: #c2410c; background: #fff7ed; border: 1px solid #fed7aa; }
.agent-lifecycle-guide strong { display: block; font-size: 13.5px; line-height: 1.5; color: #18181b; font-weight: 600; }
.agent-lifecycle-guide p { margin: 4px 0 0; font-size: 12px; line-height: 1.6; color: #71717a; overflow-wrap: anywhere; }
@media(max-width: 1100px) { .agent-lifecycle-guide { grid-template-columns: repeat(2, minmax(0, 1fr)); }.agent-lifecycle-guide li:nth-child(3) { border-left: 0; }.agent-lifecycle-guide li:nth-child(n+3) { border-top: 1px solid #f0f2f5; } }
@media(max-width: 640px) { .agent-lifecycle-guide { grid-template-columns: minmax(0, 1fr); }.agent-lifecycle-guide li + li { border-left: 0; border-top: 1px solid #f0f2f5; } }
</style>
