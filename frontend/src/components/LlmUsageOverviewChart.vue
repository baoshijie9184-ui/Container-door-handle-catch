<template>
  <section v-if="items.length" class="llm-visual-overview" aria-label="LLM 额度可视化总览">
    <div class="visual-kpi-strip">
      <div class="visual-kpi-card">
        <span>已登记模型 / 池</span>
        <strong>{{ items.length }}</strong>
      </div>
      <div class="visual-kpi-card">
        <span>累计已消耗 ({{ unitText }})</span>
        <strong class="tone-blue">{{ fmt(totals.spent) }}</strong>
      </div>
      <div class="visual-kpi-card">
        <span>进行中预留 ({{ unitText }})</span>
        <strong class="tone-amber">{{ fmt(totals.reserved) }}</strong>
      </div>
      <div class="visual-kpi-card">
        <span>账面剩余可用 ({{ unitText }})</span>
        <strong class="tone-green">{{ totals.hasLimit ? fmt(totals.remaining) : '不限额' }}</strong>
      </div>
    </div>
    <div class="visual-charts-grid">
      <div class="visual-chart-card">
        <h3>各模型消耗与额度对比</h3>
        <div ref="barRef" class="visual-chart-canvas"></div>
      </div>
      <div class="visual-chart-card">
        <h3>{{ totals.hasLimit ? '整体额度占比结构' : '各模型消耗分布' }}</h3>
        <div ref="donutRef" class="visual-chart-canvas"></div>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import * as echarts from 'echarts'

const props = defineProps({
  // [{ name, limit, spent, reserved, available }]
  items: { type: Array, default: () => [] },
  unit: { type: String, default: 'Tokens' }
})

const barRef = ref(null)
const donutRef = ref(null)
let barChart = null
let donutChart = null
let resizeObs = null

const unitText = computed(() => props.unit === 'TOKEN' ? 'Tokens' : props.unit)

const totals = computed(() => {
  let limit = 0, spent = 0, reserved = 0, remaining = 0, hasLimit = false
  for (const item of props.items) {
    const s = Math.max(0, Number(item.spent) || 0)
    const r = Math.max(0, Number(item.reserved) || 0)
    spent += s
    reserved += r
    const l = item.limit != null && Number(item.limit) > 0 ? Number(item.limit) : null
    if (l !== null) {
      hasLimit = true
      limit += l
      const av = item.available != null ? Number(item.available) : Math.max(0, l - s - r)
      remaining += Math.max(0, av)
    }
  }
  return { limit, spent, reserved, remaining, hasLimit }
})

function fmt(n) {
  if (!Number.isFinite(Number(n))) return '—'
  if (['USD', 'CNY'].includes(props.unit)) {
    return Number(n).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 4 })
  }
  return Math.round(Number(n)).toLocaleString('zh-CN')
}

function renderCharts() {
  if (!props.items.length) return
  if (barRef.value && !barChart) barChart = echarts.init(barRef.value)
  if (donutRef.value && !donutChart) donutChart = echarts.init(donutRef.value)

  const labels = props.items.map(i => {
    const n = String(i.name || '')
    return n.length > 26 ? n.slice(0, 24) + '…' : n
  })
  const spentData = props.items.map(i => Math.max(0, Number(i.spent) || 0))
  const reservedData = props.items.map(i => Math.max(0, Number(i.reserved) || 0))
  const remainData = props.items.map(i => {
    if (i.limit == null || Number(i.limit) <= 0) return 0
    return Math.max(0, i.available != null ? Number(i.available) : Number(i.limit) - (Number(i.spent) || 0) - (Number(i.reserved) || 0))
  })

  if (barChart) {
    barChart.setOption({
      tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
      legend: { bottom: 0, textStyle: { fontSize: 11, color: '#64748b' } },
      grid: { top: 14, right: 18, bottom: 34, left: 10, containLabel: true },
      xAxis: { type: 'value', axisLabel: { color: '#64748b', fontSize: 11 }, splitLine: { lineStyle: { color: '#eef2f7' } } },
      yAxis: { type: 'category', data: labels, axisLabel: { color: '#334155', fontSize: 11 }, axisLine: { lineStyle: { color: '#e2e8f0' } } },
      series: [
        { name: '已消耗', type: 'bar', stack: 'quota', barMaxWidth: 22, itemStyle: { color: '#2563eb', borderRadius: [0, 0, 0, 0] }, data: spentData },
        { name: '预留中', type: 'bar', stack: 'quota', barMaxWidth: 22, itemStyle: { color: '#f59e0b' }, data: reservedData },
        ...(totals.value.hasLimit ? [{ name: '剩余可用', type: 'bar', stack: 'quota', barMaxWidth: 22, itemStyle: { color: '#cbd5e1', borderRadius: [0, 4, 4, 0] }, data: remainData }] : [])
      ]
    }, true)
  }

  if (donutChart) {
    const pieData = totals.value.hasLimit
      ? [
          { value: totals.value.spent, name: '已消耗', itemStyle: { color: '#2563eb' } },
          { value: totals.value.reserved, name: '预留中', itemStyle: { color: '#f59e0b' } },
          { value: totals.value.remaining, name: '剩余可用', itemStyle: { color: '#cbd5e1' } }
        ]
      : props.items.map((i, idx) => ({
          value: Math.max(0, (Number(i.spent) || 0) + (Number(i.reserved) || 0)),
          name: labels[idx]
        }))
    donutChart.setOption({
      tooltip: { trigger: 'item', formatter: '{b}: {c} ({d}%)' },
      legend: { bottom: 0, textStyle: { fontSize: 11, color: '#64748b' } },
      series: [{
        type: 'pie',
        radius: ['52%', '74%'],
        center: ['50%', '44%'],
        avoidLabelOverlap: true,
        itemStyle: { borderRadius: 6, borderColor: '#fff', borderWidth: 2 },
        label: { show: false },
        data: pieData.some(d => d.value > 0) ? pieData : [{ value: 1, name: '暂无消耗', itemStyle: { color: '#e2e8f0' } }]
      }]
    }, true)
  }
}

onMounted(async () => {
  await nextTick()
  renderCharts()
  if (typeof ResizeObserver === 'function') {
    resizeObs = new ResizeObserver(() => {
      barChart?.resize()
      donutChart?.resize()
    })
    if (barRef.value) resizeObs.observe(barRef.value)
    if (donutRef.value) resizeObs.observe(donutRef.value)
  }
})

watch(() => props.items, async () => {
  await nextTick()
  renderCharts()
}, { deep: true })

onBeforeUnmount(() => {
  resizeObs?.disconnect()
  barChart?.dispose()
  donutChart?.dispose()
  barChart = null
  donutChart = null
})
</script>

<style scoped>
.llm-visual-overview { display: flex; flex-direction: column; gap: 16px; margin-bottom: 18px; }
.visual-kpi-strip { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; }
.visual-kpi-card { background: #fff; border: 1px solid #e2e9f4; border-radius: 12px; padding: 14px 16px; display: flex; flex-direction: column; gap: 6px; }
.visual-kpi-card span { font-size: 12px; color: #64748b; }
.visual-kpi-card strong { font-size: 20px; font-weight: 700; color: #0f172a; font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.visual-kpi-card strong.tone-blue { color: #1d4ed8; }
.visual-kpi-card strong.tone-amber { color: #d97706; }
.visual-kpi-card strong.tone-green { color: #059669; }
.visual-charts-grid { display: grid; grid-template-columns: minmax(0, 1.45fr) minmax(0, 1fr); gap: 16px; }
.visual-chart-card { background: #fff; border: 1px solid #e2e9f4; border-radius: 14px; padding: 16px 18px; }
.visual-chart-card h3 { margin: 0 0 10px; font-size: 14px; font-weight: 600; color: #1e293b; }
.visual-chart-canvas { width: 100%; height: 220px; }
@media (max-width: 900px) {
  .visual-kpi-strip { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .visual-charts-grid { grid-template-columns: 1fr; }
}
</style>
