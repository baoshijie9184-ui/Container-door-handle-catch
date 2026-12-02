<template>
  <div class="llm-quota-bar">
    <div class="quota-bar-header"><strong>{{ label }}</strong><span>{{ progressLabel }}</span></div>
    <div v-if="percent !== null" class="quota-track" role="meter" :aria-label="label" aria-valuemin="0" aria-valuemax="100"
      :aria-valuenow="Math.min(100,percent)" :aria-valuetext="progressLabel">
      <i class="spent" :style="{width: spentWidth + '%'}"></i><i class="reserved" :style="{width: Math.min(100-spentWidth, reservedNum * 100 / limitNum) + '%'}"></i>
    </div>
    <div class="quota-legend"><span><i class="spent"></i>已用 {{ fmt(spentNum) }}</span><span><i class="reserved"></i>预留 {{ fmt(reservedNum) }}</span><span v-if="limitNum !== null">可用 {{ fmt(toNum(available)) }}</span></div>
  </div>
</template>
<script setup>
import { computed } from 'vue'
const props = defineProps({
  label: { type:String, default:'额度使用进度' }, limit:[Number,String], spent:[Number,String], reserved:[Number,String],
  available:[Number,String], openingUsed:{type:[Number,String],default:0}, unit:{type:String,default:'token'}, warningPercent:{type:Number,default:80}
})
const toNum = value => (typeof value === 'number' || typeof value === 'string' && value.trim()) && Number.isFinite(Number(value)) ? Number(value) : null
const limitNum = computed(() => toNum(props.limit))
const spentNum = computed(() => toNum(props.spent) === null || toNum(props.openingUsed) === null ? null : Number(props.spent) + Number(props.openingUsed))
const reservedNum = computed(() => toNum(props.reserved))
const percent = computed(() => limitNum.value > 0 && spentNum.value !== null && reservedNum.value !== null ? (spentNum.value + reservedNum.value) * 100 / limitNum.value : null)
const spentWidth = computed(() => Math.min(100, spentNum.value * 100 / limitNum.value))
const fmt = n => n === null ? '—' : n.toLocaleString('zh-CN', {maximumFractionDigits: ['USD','CNY'].includes(props.unit) ? 4 : 0})
const progressLabel = computed(() => {
  if (props.limit === null) return '未设上限'
  if (limitNum.value === null) return '上限未读取'
  if (limitNum.value === 0) return '登记上限为 0'
  return percent.value === null ? '占用量未完整读取' : '已占 ' + percent.value.toFixed(1) + '%'
})
const statusColor = computed(() => percent.value >= 100 ? 'var(--app-danger)' : percent.value >= props.warningPercent ? 'var(--app-warning)' : 'var(--app-primary)')
</script>
<style scoped>
.llm-quota-bar { display:grid; gap:7px; margin:9px 0; padding:11px 13px; color:var(--app-text-secondary); border:1px solid var(--app-border); border-radius:var(--app-radius-sm); background:var(--app-primary-light); font-size:13px; font-variant-numeric:tabular-nums; }
.quota-bar-header,.quota-legend { display:flex; align-items:baseline; flex-wrap:wrap; gap:5px 14px; }
.quota-bar-header { justify-content:space-between; } .quota-bar-header strong { color:var(--app-text); }
.quota-track { display:flex; height:7px; border-radius:4px; overflow:hidden; background:var(--app-border); }
.spent { background:v-bind(statusColor); } .reserved { background:var(--app-cyan); }
.quota-legend span { display:inline-flex; align-items:center; gap:5px; }
.quota-legend i { width:7px; height:7px; border-radius:2px; }
</style>
