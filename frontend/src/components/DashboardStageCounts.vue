<template>
  <ul class="stage-counts" :aria-label="type === 'work' ? '当前工作单元各阶段数量' : '未完成复查工单各阶段数量'">
    <li v-for="row in rows" :key="row.key">
      <span>{{ row.label }}</span><span class="stage-track" aria-hidden="true"><i v-if="row.count !== null" :style="{width: (largest ? row.count * 100 / largest : 0) + '%'}"></i></span>
      <strong>{{ row.count?.toLocaleString('zh-CN') ?? '—' }}</strong>
    </li>
  </ul>
</template>
<script setup>
import { computed } from 'vue'
import { knownCount } from '../utils/countPresentation'
const props = defineProps({ type: { type: String, required: true }, summary: { type: Object, required: true } })
const stages = {
  work: [['WAITING','待分配'],['ASSIGNED','已分配'],['PROCESSING','处理中'],['SUBMITTED','已提交待审核']],
  duplicate: [['OPEN','待分配'],['ASSIGNED','待对比'],['COMPARING','对比中'],['PENDING_APPROVAL','待审批']]
}
const rows = computed(() => stages[props.type].slice(props.summary.scope === 'DEPARTMENT' ? 0 : 1)
  .map(([key,label]) => ({ key, label, count: knownCount(props.summary.counts?.[key]) })))
const largest = computed(() => Math.max(0, ...rows.value.map(row => row.count ?? 0)))
</script>
<style scoped>
.stage-counts { display:grid; gap:7px; margin:12px 0 0; padding:0; list-style:none; }
.stage-counts li { display:grid; grid-template-columns:6em minmax(20px,1fr) auto; align-items:center; gap:10px; color:var(--app-text-secondary); font-size:13px; }
.stage-counts strong { min-width:3ch; text-align:right; color:var(--app-text); font-variant-numeric:tabular-nums; }
.stage-track { height:6px; border-radius:4px; overflow:hidden; background:var(--app-info-soft); }
.stage-track i { display:block; height:100%; background:var(--app-primary); border-radius:inherit; }
</style>
