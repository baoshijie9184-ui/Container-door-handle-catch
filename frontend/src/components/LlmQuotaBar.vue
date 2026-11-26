<template>
  <div class="llm-quota-bar" :class="{ 'is-warning': isWarning, 'is-danger': isDanger }">
    <div class="quota-bar-header">
      <span class="quota-bar-title">{{ label }}</span>
      <span class="quota-bar-pct">
        <template v-if="hasLimit">
          <strong>{{ usedPctText }}</strong>
          <small>已占 {{ formatVal(usedTotal) }} / {{ formatVal(limitNum) }} {{ unitLabel }}</small>
        </template>
        <template v-else>
          <small>未设上限 · 已用 {{ formatVal(spentNum) }}{{ reservedNum > 0 ? ` · 预留 ${formatVal(reservedNum)}` : '' }} {{ unitLabel }}</small>
        </template>
      </span>
    </div>
    <div class="quota-track" role="progressbar" :aria-label="label" :aria-valuenow="hasLimit ? Math.round(usedPct) : 0" aria-valuemin="0" aria-valuemax="100">
      <div class="quota-seg is-spent" :style="{ width: spentWidth + '%' }" :title="`已用：${formatVal(spentNum)} ${unitLabel}`"></div>
      <div v-if="reservedWidth > 0" class="quota-seg is-reserved" :style="{ width: reservedWidth + '%' }" :title="`进行中预留：${formatVal(reservedNum)} ${unitLabel}`"></div>
    </div>
    <div class="quota-legend">
      <span><i class="dot is-spent"></i>已用 {{ formatVal(spentNum) }}</span>
      <span><i class="dot is-reserved"></i>预留 {{ formatVal(reservedNum) }}</span>
      <span v-if="hasLimit"><i class="dot is-remain"></i>剩余 {{ formatVal(remainNum) }}</span>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  label: { type: String, default: '额度使用进度' },
  limit: { type: [Number, String], default: null },
  spent: { type: [Number, String], default: 0 },
  openingUsed: { type: [Number, String], default: 0 },
  reserved: { type: [Number, String], default: 0 },
  available: { type: [Number, String], default: null },
  unit: { type: String, default: 'Tokens' },
  warningPercent: { type: Number, default: 80 }
})

const toNum = (v) => {
  if (v === null || v === undefined || v === '') return null
  const n = Number(v)
  return Number.isFinite(n) ? n : null
}

const limitNum = computed(() => {
  const n = toNum(props.limit)
  return n !== null && n > 0 ? n : null
})
const spentNum = computed(() => Math.max(0, (toNum(props.spent) ?? 0) + (toNum(props.openingUsed) ?? 0)))
const reservedNum = computed(() => Math.max(0, toNum(props.reserved) ?? 0))
const usedTotal = computed(() => spentNum.value + reservedNum.value)
const hasLimit = computed(() => limitNum.value !== null)
const remainNum = computed(() => {
  const explicit = toNum(props.available)
  if (explicit !== null) return explicit
  return limitNum.value !== null ? limitNum.value - usedTotal.value : 0
})

const usedPct = computed(() => {
  if (!hasLimit.value) return 0
  return Math.min(100, Math.max(0, (usedTotal.value / limitNum.value) * 100))
})
const spentWidth = computed(() => {
  if (!hasLimit.value) return spentNum.value > 0 ? 18 : 0
  return Math.min(100, (spentNum.value / limitNum.value) * 100)
})
const reservedWidth = computed(() => {
  if (!hasLimit.value) return reservedNum.value > 0 ? 6 : 0
  const maxRem = Math.max(0, 100 - spentWidth.value)
  return Math.min(maxRem, (reservedNum.value / limitNum.value) * 100)
})
const isDanger = computed(() => hasLimit.value && (usedTotal.value >= limitNum.value || remainNum.value < 0))
const isWarning = computed(() => hasLimit.value && !isDanger.value && usedPct.value >= props.warningPercent)
const usedPctText = computed(() => `${usedPct.value.toFixed(1)}%`)
const unitLabel = computed(() => props.unit === 'TOKEN' ? 'Tokens' : props.unit)

function formatVal(val) {
  if (val === null || val === undefined || !Number.isFinite(Number(val))) return '—'
  const n = Number(val)
  if (['USD', 'CNY'].includes(props.unit)) {
    return n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 4 })
  }
  return Math.round(n).toLocaleString('zh-CN')
}
</script>

<style scoped>
.llm-quota-bar { display: flex; flex-direction: column; gap: 7px; padding: 12px 14px; border-radius: 10px; background: #f8fafc; border: 1px solid #e6edf7; margin: 10px 0; }
.quota-bar-header { display: flex; align-items: baseline; justify-content: space-between; gap: 10px; flex-wrap: wrap; }
.quota-bar-title { font-size: 12px; font-weight: 600; color: #334155; }
.quota-bar-pct { display: inline-flex; align-items: baseline; gap: 8px; font-size: 12px; color: #64748b; }
.quota-bar-pct strong { font-size: 15px; font-weight: 700; color: #1d4ed8; font-variant-numeric: tabular-nums; }
.llm-quota-bar.is-warning .quota-bar-pct strong { color: #d97706; }
.llm-quota-bar.is-danger .quota-bar-pct strong { color: #dc2626; }
.quota-track { display: flex; height: 9px; width: 100%; border-radius: 999px; background: #e2e8f0; overflow: hidden; }
.quota-seg { height: 100%; transition: width .35s ease; }
.quota-seg.is-spent { background: linear-gradient(90deg, #2563eb, #3b82f6); }
.llm-quota-bar.is-warning .quota-seg.is-spent { background: linear-gradient(90deg, #d97706, #f59e0b); }
.llm-quota-bar.is-danger .quota-seg.is-spent { background: linear-gradient(90deg, #dc2626, #ef4444); }
.quota-seg.is-reserved { background: #fbbf24; }
.quota-legend { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; font-size: 11px; color: #64748b; font-variant-numeric: tabular-nums; }
.quota-legend span { display: inline-flex; align-items: center; gap: 5px; }
.dot { width: 8px; height: 8px; border-radius: 50%; display: inline-block; }
.dot.is-spent { background: #2563eb; }
.llm-quota-bar.is-warning .dot.is-spent { background: #f59e0b; }
.llm-quota-bar.is-danger .dot.is-spent { background: #ef4444; }
.dot.is-reserved { background: #fbbf24; }
.dot.is-remain { background: #cbd5e1; }
</style>
