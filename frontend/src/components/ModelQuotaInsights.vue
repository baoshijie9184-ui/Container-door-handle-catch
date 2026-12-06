<template>
  <section class="insights" aria-label="模型用量与额度分配">
    <div class="insights-head">
      <div class="view-switch" role="group" aria-label="统计视图">
        <button v-for="option in views" :key="option.id" type="button" :aria-pressed="view === option.id" @click="view = option.id">{{ option.label }}</button>
      </div>
      <div v-if="view === 'usage'" class="range-switch" role="group" aria-label="用量时间范围">
        <button v-for="range in [7, 30]" :key="range" type="button" :aria-pressed="days === range" @click="days = range">近 {{ range }} 天</button>
      </div>
    </div>
    <div v-if="!report" class="insights-message" role="status">
      {{ error || '正在读取模型统计…' }} <el-button v-if="error" link type="primary" @click="load">重新读取</el-button>
    </div>
    <template v-else-if="view === 'usage'">
      <div class="kpi-strip cc-kpi-strip" aria-label="用量核心指标">
        <button type="button" class="kpi-card cc-kpi-btn" :class="{ active: chartMetric === 'tokens' }" @click="chartMetric = 'tokens'">
          <span class="kpi-label">{{ team ? '团队' : '我的' }}已结算用量</span>
          <strong class="kpi-value" data-stat="tokens">{{ numberText(report.tokens) }} <small>Token（词元）</small></strong>
          <span class="kpi-sub">{{ dayLabel(report.daily[0].day) }} 至 {{ dayLabel(report.daily.at(-1).day) }}</span>
        </button>
        <button type="button" class="kpi-card cc-kpi-btn" :class="{ active: chartMetric === 'calls' }" @click="chartMetric = 'calls'">
          <span class="kpi-label">总请求数</span>
          <strong class="kpi-value">{{ numberText(report.calls) }} <small>次</small></strong>
          <span class="kpi-sub">{{ report.calls ? '均耗 ' + numberText(avgTokensPerCall) + ' Token（词元）/ 次' : '暂无已结算调用' }}</span>
        </button>
        <article class="kpi-card">
          <span class="kpi-label">输入 / 输出占比</span>
          <strong class="kpi-value">{{ report.tokens ? inputRatio + '%' : '—' }} <small>/ {{ report.tokens ? outputRatio + '%' : '—' }}</small></strong>
          <div v-if="report.tokens" class="split-bar" aria-hidden="true">
            <i class="input-key" :style="{ width: inputRatio + '%' }" />
            <i class="output-key" :style="{ width: outputRatio + '%' }" />
          </div>
          <span v-else class="kpi-sub">输入 {{ numberText(totalInput) }} · 输出 {{ numberText(totalOutput) }}</span>
        </article>
        <article class="kpi-card">
          <span class="kpi-label">活跃调用模型</span>
          <strong class="kpi-value">{{ numberText(filteredRanking.length) }} <small>个</small></strong>
          <span class="kpi-sub" :title="filteredRanking[0]?.modelId || ''">{{ filteredRanking.length ? '主力：' + displayName(filteredRanking[0].modelId) : '暂无活跃模型' }}</span>
        </article>
      </div>

      <div class="insights-grid">
        <div class="trend-section">
          <header class="chart-header">
            <div>
              <h2>{{ chartMetric === 'calls' ? '请求数 · 按日' : 'Tokens（词元用量）· 按日' }}</h2>
              <p class="period-stats">{{ chartMetric === 'calls' ? '每日已结算请求次数柱状趋势' : '输入 / 输出 Token（词元）堆叠柱与每日调用次数' }}</p>
            </div>
          </header>
          <EChartBox v-if="report.calls" :option="trendChartOption" height="248px" aria-label="每日输入输出 token 与调用次数趋势图" />
          <p v-else class="empty-copy">这段时间还没有已结算的模型调用。</p>
        </div>

        <div class="rank-section">
          <header class="chart-header">
            <div>
              <h2>各模型用量占比</h2>
              <p class="period-stats">按周期内已结算 token 合计排序</p>
            </div>
          </header>
          <template v-if="filteredRanking.length">
            <EChartBox :option="modelShareChartOption" height="200px" aria-label="各模型 token 占比环形图" />
            <ol class="ranking">
              <li v-for="(row, idx) in filteredRanking" :key="row.modelId">
                <div class="rank-label">
                  <span class="rank-name" :title="row.modelId"><i class="dot" :style="{ background: palette[idx % palette.length] }" />{{ displayName(row.modelId) }}</span>
                  <span class="rank-nums"><strong>{{ numberText(row.tokens) }}</strong><small>{{ sharePct(row.tokens) }}%</small></span>
                </div>
                <div class="track" aria-hidden="true"><i :style="{ width: pct(row.tokens, filteredRankingTokens), background: palette[idx % palette.length] }" /></div>
              </li>
            </ol>
          </template>
          <p v-else class="empty-copy">
            {{ provider !== 'all' ? '当前所选厂家在此周期内暂无已结算模型用量。' : '暂无可比较的模型用量。' }}
            <el-button v-if="provider !== 'all' && report.ranking.length" link type="primary" @click="$emit('reset-provider')">查看全部厂家</el-button>
          </p>
        </div>
      </div>
      <ChartDataDetails v-if="report.calls" title="查看每日明细" :count-label="days + ' 天'" :scope="(team ? '团队' : '本人') + ' · 按北京时间结算日统计'" :rows="report.daily" :columns="columns" loaded />
    </template>

    <template v-else>
      <div class="insights-grid allocation-grid">
        <div class="trend-section">
          <header class="metric-title"><h2>{{ team ? '团队成员限额' : '我的模型限额' }}</h2><small>token</small></header>
          <EChartBox v-if="limitedAllocations.length" :option="allocationChartOption" :height="Math.min(280, Math.max(150, limitedAllocations.length * 42 + 44)) + 'px'" aria-label="成员与模型限额占用分布图" />
          <ul v-if="filteredAllocations.length" class="allocation-list">
            <li v-for="a in filteredAllocations" :key="JSON.stringify([a.account,a.modelId])">
              <div class="rank-label"><span>{{ team ? a.account + ' · ' : '' }}{{ displayName(a.modelId) }}</span><strong>{{ a.limit === null ? '未设上限' : numberText(a.limit) }}</strong></div>
              <div v-if="a.limit > 0" class="track" aria-hidden="true"><i :style="{width: pct(a.spent, a.limit)}"></i><i class="reserve-key" :style="{width: pct(a.reserved, a.limit)}"></i></div>
              <small>已用 {{ numberText(a.spent) }} · 预留 {{ numberText(a.reserved) }}<template v-if="a.limit !== null"> · 账面可用 {{ numberText(a.limit - a.spent - a.reserved) }}</template></small>
            </li>
          </ul>
          <p v-else class="allocation-empty"><AppIcon name="Tickets" :size="22" /><span><strong>{{ provider !== 'all' ? '当前厂家尚未登记个人限额' : '尚未登记个人限额' }}</strong><small>模型调用仍按现有权限和企业额度执行。</small></span></p>
          <div v-if="pending.count" class="pending-total">
            <div><span>待审批追加量</span><strong>{{ numberText(pending.tokens) }} <small>token</small></strong></div>
            <button type="button" @click="$emit('pending')">查看 {{ numberText(pending.count) }} 笔待审批申请 <AppIcon name="ArrowRight" :size="14" /></button>
          </div>
        </div>
        <div class="rank-section">
          <header class="metric-title"><h2>{{ team ? '团队额度追加申请' : '我的额度追加申请' }}</h2><small>累计 token</small></header>
          <EChartBox v-if="filteredRequests.length" :option="requestsChartOption" :height="Math.min(280, Math.max(150, filteredRequests.length * 44 + 44)) + 'px'" aria-label="额度追加申请对比图" />
          <div v-if="filteredRequests.length" class="request-models" :style="requestScale">
            <div v-for="row in filteredRequests" :key="row.modelId">
              <h3 :title="row.modelId">{{ displayName(row.modelId) }}</h3>
              <div v-for="kind in requestKinds" :key="kind.key" class="request-row">
                <span>{{ kind.label }}</span><div class="track" aria-hidden="true"><i :class="kind.key" :style="{width: pct(row[kind.key+'Tokens'], requestMax)}"></i></div>
                <strong>{{ numberText(row[kind.key+'Tokens']) }}</strong><small>{{ row[kind.key+'Count'] }} 笔</small>
              </div>
            </div>
          </div>
          <p v-else class="empty-copy">暂无已批准或待审批的追加申请。</p>
        </div>
      </div>
    </template>
  </section>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { captureAccountRequest } from '../api/request'
import { useAccountOperationScope } from '../composables/useAccountOperationScope'
import { operationData, operationError } from '../utils/qualityOperations'
import { modelName, numberText, readModelInsights } from '../utils/modelQuotaInsights'
import { providerKeyFromModelId } from '../utils/ccSwitchProviders'
import ChartDataDetails from './ChartDataDetails.vue'
import EChartBox from './EChartBox.vue'
import AppIcon from './AppIcon.vue'

defineEmits(['pending', 'reset-provider'])
const props = defineProps({ scope: { type: String, required: true }, provider: { type: String, default: 'all' } })
const team = computed(() => props.scope === 'team')
const views = computed(() => [{ id: 'usage', label: '调用用量' }, { id: 'allocation', label: team.value ? '额度分配' : '我的额度' }])
const view = ref('usage'), days = ref(7), chartMetric = ref('tokens'), report = ref(null), error = ref('')
const request = captureAccountRequest()
const palette = ['#0891b2', '#f97316', '#0d9488', '#4f46e5', '#2563eb', '#d97706', '#64748b']

function clear() { report.value = null; error.value = '' }
const channel = useAccountOperationScope(() => { clear(); view.value = 'usage' }).channel()
async function load() {
  const token = channel.begin(), scope = props.scope, range = days.value
  clear()
  try {
    const data = operationData(await request.get('/api/agent/model-quotas/analytics', { params: { scope, days: range }, signal: token.signal }))
    if (channel.current(token)) report.value = readModelInsights(data, scope, range)
  } catch (err) { if (channel.current(token)) error.value = operationError(err, true) }
}
defineExpose({ load })
watch(days, load)

const matchesProvider = modelId => props.provider === 'all' || providerKeyFromModelId(modelId) === props.provider
const filteredRanking = computed(() => (report.value?.ranking || []).filter(r => matchesProvider(r.modelId)))
const filteredRankingTokens = computed(() => filteredRanking.value.reduce((s, r) => s + r.tokens, 0))
const filteredAllocations = computed(() => (report.value?.allocations || []).filter(a => matchesProvider(a.modelId)))
const filteredRequests = computed(() => (report.value?.requests || []).filter(r => matchesProvider(r.modelId)))

const pct = (value, max) => (max > 0 ? Math.min(100, 100 * value / max) : 0) + '%'
const totalInput = computed(() => report.value ? report.value.daily.reduce((s, d) => s + d.inputTokens, 0) : 0)
const totalOutput = computed(() => report.value ? report.value.daily.reduce((s, d) => s + d.outputTokens, 0) : 0)
const inputRatio = computed(() => report.value?.tokens ? Math.round((totalInput.value * 100) / report.value.tokens) : 0)
const outputRatio = computed(() => report.value?.tokens ? 100 - inputRatio.value : 0)
const avgTokensPerCall = computed(() => report.value?.calls ? Math.round(report.value.tokens / report.value.calls) : 0)
const sharePct = tokens => (filteredRankingTokens.value ? ((tokens * 100) / filteredRankingTokens.value).toFixed(1) : '0.0')

const requestMax = computed(() => filteredRequests.value.reduce((max, r) => Math.max(max, r.pendingTokens, r.approvedTokens), 0))
const pending = computed(() => filteredRequests.value.reduce((sum, r) => ({
  count: sum.count + r.pendingCount, tokens: sum.tokens + r.pendingTokens
}), { count: 0, tokens: 0 }))
const requestScale = computed(() => {
  const maxCount = filteredRequests.value.reduce((max, r) => Math.max(max, r.pendingCount, r.approvedCount), 0)
  return { '--amount-width': numberText(requestMax.value).length + 'ch', '--count-width': 'calc(' + String(maxCount).length + 'ch + 1.5em)' }
})
const shortDate = date => date.slice(5).replace('-', '/')
const dayLabel = date => Number(date.slice(5, 7)) + '月' + Number(date.slice(8)) + '日'
const axisCompact = n => n >= 10000 ? Number((n / 10000).toFixed(1)) + '万' : numberText(n)
const requestKinds = [{ key: 'approved', label: '已批准' }, { key: 'pending', label: '待审批' }]
const columns = [{ key: 'day', label: '结算日' }, { key: 'calls', label: '调用次数', numeric: true }, { key: 'inputTokens', label: '输入 token', numeric: true }, { key: 'outputTokens', label: '输出 token', numeric: true }, { key: 'tokens', label: '合计 token', numeric: true }]

const modelNames = computed(() => {
  const ids = new Set([...report.value.ranking, ...report.value.requests, ...report.value.allocations].map(r => r.modelId))
  const names = new Map()
  for (const id of ids) names.set(modelName(id), (names.get(modelName(id)) || 0) + 1)
  return names
})
const displayName = id => modelNames.value.get(modelName(id)) > 1 ? id : modelName(id)

const trendChartOption = computed(() => {
  if (!report.value) return {}
  const daily = report.value.daily
  if (chartMetric.value === 'calls') {
    return {
      tooltip: {
        trigger: 'axis',
        axisPointer: { type: 'shadow' },
        backgroundColor: '#ffffff',
        borderColor: '#e5e7eb',
        textStyle: { color: '#18181b', fontSize: 12 },
        formatter(params) {
          if (!params?.length) return ''
          const d = daily[params[0].dataIndex]
          return `<div style="font-weight:600;margin-bottom:4px">${dayLabel(d.day)}</div><div>总请求数：<b>${numberText(d.calls)} 次</b></div><div>合计 token：<b>${numberText(d.tokens)}</b></div>`
        }
      },
      grid: { top: 24, left: 42, right: 16, bottom: 26 },
      xAxis: {
        type: 'category',
        data: daily.map(d => shortDate(d.day)),
        axisLine: { lineStyle: { color: '#e5e7eb' } },
        axisTick: { show: false },
        axisLabel: { color: '#71717a', fontSize: 11, interval: days.value === 30 ? 4 : 0 }
      },
      yAxis: {
        type: 'value',
        minInterval: 1,
        splitLine: { lineStyle: { color: '#f3f4f6' } },
        axisLabel: { color: '#71717a', fontSize: 11 }
      },
      series: [
        {
          name: '调用次数',
          type: 'bar',
          barMaxWidth: days.value === 30 ? 14 : 32,
          itemStyle: { color: '#0891b2', borderRadius: [4, 4, 0, 0] },
          data: daily.map(d => d.calls)
        }
      ]
    }
  }
  return {
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      backgroundColor: '#ffffff',
      borderColor: '#e5e7eb',
      textStyle: { color: '#18181b', fontSize: 12 },
      formatter(params) {
        if (!params?.length) return ''
        const idx = params[0].dataIndex
        const d = daily[idx]
        return [
          `<div style="font-weight:600;margin-bottom:4px">${dayLabel(d.day)}</div>`,
          `<div>输入 token：<b>${numberText(d.inputTokens)}</b></div>`,
          `<div>输出 token：<b>${numberText(d.outputTokens)}</b></div>`,
          `<div>合计 token：<b>${numberText(d.tokens)}</b></div>`,
          `<div>调用次数：<b>${numberText(d.calls)} 次</b></div>`,
        ].join('')
      },
    },
    legend: {
      top: 0,
      left: 0,
      itemWidth: 10,
      itemHeight: 10,
      itemGap: 14,
      textStyle: { color: '#71717a', fontSize: 12 },
    },
    grid: { top: 48, left: 52, right: 44, bottom: 26 },
    xAxis: {
      type: 'category',
      data: daily.map(d => shortDate(d.day)),
      axisLine: { lineStyle: { color: '#e5e7eb' } },
      axisTick: { show: false },
      axisLabel: { color: '#71717a', fontSize: 11, interval: days.value === 30 ? 4 : 0 },
    },
    yAxis: [
      {
        type: 'value',
        name: 'token',
        nameGap: 10,
        nameTextStyle: { color: '#a1a1aa', fontSize: 11, align: 'right', padding: [0, 4, 0, 0] },
        splitLine: { lineStyle: { color: '#f3f4f6' } },
        axisLabel: { color: '#71717a', fontSize: 11, formatter: axisCompact },
      },
      {
        type: 'value',
        name: '次数',
        minInterval: 1,
        nameTextStyle: { color: '#a1a1aa', fontSize: 11, padding: [0, 0, 0, 12] },
        splitLine: { show: false },
        axisLabel: { color: '#71717a', fontSize: 11 },
      },
    ],
    series: [
      {
        name: '输入 token',
        type: 'bar',
        stack: 'tokens',
        barMaxWidth: days.value === 30 ? 12 : 28,
        itemStyle: { color: '#0891b2' },
        data: daily.map(d => d.inputTokens),
      },
      {
        name: '输出 token',
        type: 'bar',
        stack: 'tokens',
        barMaxWidth: days.value === 30 ? 12 : 28,
        itemStyle: { color: '#0e7490', borderRadius: [4, 4, 0, 0] },
        data: daily.map(d => d.outputTokens),
      },
      {
        name: '调用次数',
        type: 'line',
        yAxisIndex: 1,
        smooth: true,
        symbol: 'circle',
        symbolSize: 6,
        lineStyle: { width: 2, color: '#f97316' },
        itemStyle: { color: '#f97316' },
        data: daily.map(d => d.calls),
      },
    ],
  }
})

const modelShareChartOption = computed(() => {
  if (!filteredRanking.value.length) return {}
  return {
    color: palette,
    tooltip: {
      trigger: 'item',
      backgroundColor: '#ffffff',
      borderColor: '#e2e8f0',
      textStyle: { color: '#0f172a', fontSize: 12 },
      formatter: p => `<b>${p.name}</b><br/>用量：${numberText(p.value)} token (${p.percent}%)`,
    },
    title: {
      text: axisCompact(filteredRankingTokens.value),
      subtext: '总 token',
      left: 'center',
      top: '38%',
      textStyle: { fontSize: 16, fontWeight: 700, color: '#0f172a' },
      subtextStyle: { fontSize: 11, color: '#64748b' },
      itemGap: 2,
    },
    series: [
      {
        type: 'pie',
        radius: ['56%', '80%'],
        center: ['50%', '50%'],
        avoidLabelOverlap: true,
        itemStyle: { borderRadius: 4, borderColor: '#ffffff', borderWidth: 2 },
        label: { show: false },
        data: filteredRanking.value.map(r => ({ name: displayName(r.modelId), value: r.tokens })),
      },
    ],
  }
})

const limitedAllocations = computed(() => filteredAllocations.value.filter(a => a.limit !== null && a.limit > 0).slice(0, 8))

const allocationChartOption = computed(() => {
  const rows = limitedAllocations.value
  if (!rows.length) return {}
  const labels = rows.map(a => (team.value ? `${a.account} · ` : '') + displayName(a.modelId))
  return {
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      backgroundColor: '#ffffff',
      borderColor: '#e2e8f0',
      textStyle: { color: '#0f172a', fontSize: 12 },
    },
    legend: { top: 0, right: 0, itemWidth: 10, itemHeight: 10, textStyle: { color: '#64748b', fontSize: 12 } },
    grid: { top: 30, left: 10, right: 16, bottom: 8, containLabel: true },
    xAxis: { type: 'value', axisLabel: { color: '#64748b', fontSize: 11, formatter: axisCompact }, splitLine: { lineStyle: { color: '#f1f5f9', type: 'dashed' } } },
    yAxis: { type: 'category', inverse: true, data: labels, axisTick: { show: false }, axisLine: { lineStyle: { color: '#cbd5e1' } }, axisLabel: { color: '#334155', fontSize: 11, width: 130, overflow: 'truncate' } },
    series: [
      { name: '已用', type: 'bar', stack: 'q', barMaxWidth: 16, itemStyle: { color: '#2563eb' }, data: rows.map(a => a.spent) },
      { name: '预留', type: 'bar', stack: 'q', barMaxWidth: 16, itemStyle: { color: '#f59e0b' }, data: rows.map(a => a.reserved) },
      { name: '剩余可用', type: 'bar', stack: 'q', barMaxWidth: 16, itemStyle: { color: '#e2e8f0', borderRadius: [0, 3, 3, 0] }, data: rows.map(a => Math.max(0, a.limit - a.spent - a.reserved)) },
    ],
  }
})

const requestsChartOption = computed(() => {
  const rows = filteredRequests.value
  if (!rows.length) return {}
  return {
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      backgroundColor: '#ffffff',
      borderColor: '#e2e8f0',
      textStyle: { color: '#0f172a', fontSize: 12 },
    },
    legend: { top: 0, right: 0, itemWidth: 10, itemHeight: 10, textStyle: { color: '#64748b', fontSize: 12 } },
    grid: { top: 30, left: 10, right: 16, bottom: 8, containLabel: true },
    xAxis: { type: 'value', axisLabel: { color: '#64748b', fontSize: 11, formatter: axisCompact }, splitLine: { lineStyle: { color: '#f1f5f9', type: 'dashed' } } },
    yAxis: { type: 'category', inverse: true, data: rows.map(r => displayName(r.modelId)), axisTick: { show: false }, axisLine: { lineStyle: { color: '#cbd5e1' } }, axisLabel: { color: '#334155', fontSize: 11, width: 120, overflow: 'truncate' } },
    series: [
      { name: '已批准', type: 'bar', barMaxWidth: 14, itemStyle: { color: '#2563eb', borderRadius: [0, 3, 3, 0] }, data: rows.map(r => r.approvedTokens) },
      { name: '待审批', type: 'bar', barMaxWidth: 14, itemStyle: { color: '#f59e0b', borderRadius: [0, 3, 3, 0] }, data: rows.map(r => r.pendingTokens) },
    ],
  }
})
</script>

<style scoped>
.insights { min-width:0; padding:0 clamp(16px,2vw,26px) 18px; border:1px solid #e5e7eb; border-radius:12px; background:#ffffff; color:#18181b; }
.insights-head { display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:8px 16px; min-height:52px; border-bottom:1px solid #e5e7eb; }
.view-switch,.range-switch { display:flex; align-items:stretch; }
.insights button { font:inherit; cursor:pointer; }
.view-switch { gap:20px; align-self:stretch; }
.view-switch button { border:0; border-bottom:2px solid transparent; background:transparent; color:#71717a; padding:12px 2px 10px; font-size:14px; font-weight:600; }
.view-switch button[aria-pressed=true] { border-bottom-color:#18181b; color:#18181b; }
.range-switch { padding:3px; border:1px solid #e5e7eb; border-radius:8px; background:#f4f4f5; }
.range-switch button { border:0; background:transparent; padding:4px 11px; border-radius:6px; color:#52525b; font-size:12.5px; }
.range-switch button[aria-pressed=true] { color:#18181b; background:#ffffff; box-shadow:0 1px 2px rgba(15,23,42,.08); font-weight:600; }
.insights button:focus-visible { outline:2px solid #f97316; outline-offset:2px; z-index:1; }

.kpi-strip { display:grid; grid-template-columns:repeat(4, minmax(0, 1fr)); gap:0; border-bottom:1px solid #e5e7eb; margin:0 calc(-1 * clamp(16px,2vw,26px)); padding:0 clamp(16px,2vw,26px); }
.kpi-card { display:flex; flex-direction:column; align-items:flex-start; gap:5px; min-width:0; padding:16px 14px 14px; border:0; border-bottom:2px solid transparent; border-radius:0; background:transparent; text-align:left; }
.cc-kpi-btn { transition:background-color 140ms ease, border-color 140ms ease; }
.cc-kpi-btn:hover { background:#fafafa; }
.cc-kpi-btn.active { border-bottom-color:#18181b; }
.kpi-label { font-size:12.5px; color:#71717a; font-weight:500; }
.kpi-value { font-size:clamp(22px, 2vw, 28px); line-height:1.15; font-weight:700; color:#18181b; font-variant-numeric:tabular-nums; letter-spacing:-0.025em; }
.kpi-value small { font-size:12.5px; font-weight:500; color:#71717a; }
.kpi-sub { font-size:12px; color:#71717a; white-space:nowrap; overflow:hidden; text-overflow:ellipsis; max-width:100%; }
.split-bar { display:flex; height:5px; width:100%; border-radius:4px; overflow:hidden; background:#e5e7eb; margin-top:4px; }
.split-bar i { display:block; height:100%; }
.input-key,.track i { background:#0891b2; }
.output-key { background:#f97316; }

.insights-grid { display:grid; grid-template-columns:minmax(0,1.45fr) minmax(0,1fr); gap:clamp(18px,3vw,36px); padding:18px 0 8px; }
.insights-grid > div { min-width:0; }
.chart-header { margin-bottom:10px; }
.insights h2 { color:var(--app-text); margin:0; font-size:16px; font-weight:650; }
.metric-title { display:flex; align-items:baseline; gap:7px; flex-wrap:wrap; margin-bottom:10px; }
.metric-title small { color:var(--app-text-secondary); font-size:13px; font-weight:400; }
.period-stats { color:var(--app-text-secondary); line-height:1.5; font-size:12px; margin:3px 0 0; }
.rank-section { padding-left:clamp(16px,2.4vw,32px); border-left:1px solid #e5e7eb; }
.ranking,.allocation-list { padding:0; list-style:none; margin:12px 0 0; display:grid; gap:11px; max-height:220px; overflow:auto; }
.rank-label { display:flex; align-items:baseline; justify-content:space-between; flex-wrap:wrap; gap:3px 12px; font-size:13px; }
.rank-name { display:inline-flex; align-items:center; gap:7px; min-width:0; overflow-wrap:anywhere; color:var(--app-text); }
.rank-name .dot { width:8px; height:8px; border-radius:50%; flex:none; }
.rank-nums { display:inline-flex; align-items:baseline; gap:6px; font-variant-numeric:tabular-nums; }
.rank-nums small { color:var(--app-text-secondary); font-size:12px; }
.rank-label strong,.request-row strong { font-variant-numeric:tabular-nums; font-weight:600; }
.track { display:flex; height:6px; border-radius:6px; overflow:hidden; margin-top:5px; background:var(--app-info-soft); }
.track i { flex-shrink:0; }
.allocation-list small { display:block; margin:4px 0 0; font-size:12px; color:var(--app-text-secondary); }
.allocation-empty { display:flex; align-items:center; gap:13px; background:var(--app-primary-light); border-left:3px solid var(--app-border-focus); padding:15px; margin:18px 0 0; color:var(--app-primary-deep); }
.allocation-empty strong,.allocation-empty small { display:block; }
.allocation-empty strong { font-size:15px; font-weight:600; }
.allocation-empty small { margin-top:4px; font-size:13px; color:var(--app-text-secondary); }
.pending-total { display:flex; justify-content:space-between; align-items:center; gap:8px 20px; flex-wrap:wrap; margin-top:18px; border-top:1px solid var(--app-border); padding-top:14px; }
.pending-total span,.pending-total small { color:var(--app-text-secondary); font-size:13px; font-weight:400; }
.pending-total strong { display:block; font-size:22px; font-variant-numeric:tabular-nums; }
.pending-total button { display:inline-flex; align-items:center; gap:4px; padding:6px 0; color:var(--app-primary-active); background:transparent; border:0; font-size:14px; }
.pending-total button:hover { text-decoration:underline; }
.request-models { display:grid; gap:14px; margin:14px 0 0; max-height:240px; overflow:auto; }
.request-models h3 { font-size:13px; line-height:1.5; font-weight:600; margin:0 0 4px; overflow-wrap:anywhere; }
.request-row { display:grid; grid-template-columns:3.4em minmax(24px,1fr) var(--amount-width) var(--count-width); align-items:center; gap:8px; font-size:13px; line-height:1.8; }
.request-row strong,.request-row small { text-align:right; }
.request-row .track { margin:0; }
.request-row > span,.request-row small { color:var(--app-text-secondary); }
.track .pending,.track .reserve-key { background:var(--app-warning); }
.empty-copy,.insights-message { color:var(--app-text-muted); padding:16px 0; font-size:14px; }
@media(max-width:1050px) { .kpi-strip { grid-template-columns:repeat(2, minmax(0, 1fr)); } .insights-grid { grid-template-columns:minmax(0,1.2fr) minmax(0,1fr); gap:20px; } .rank-section { padding-left:20px; } }
@media(max-width:800px) { .insights-grid { grid-template-columns:1fr; } .rank-section { border:0; border-top:1px solid var(--app-border); padding:18px 0 0; } }
@media(max-width:520px) { .kpi-strip { grid-template-columns:1fr; } }
</style>
