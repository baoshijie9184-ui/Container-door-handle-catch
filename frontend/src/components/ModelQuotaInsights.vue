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
      <div class="insights-grid">
        <div class="trend-section">
          <h2>{{ team ? '团队' : '我的' }}已结算用量</h2>
          <div class="main-value"><strong data-stat="tokens">{{ numberText(report.tokens) }}</strong><span>token</span></div>
          <p class="period-stats">{{ dayLabel(report.daily[0].day) }} 至 {{ dayLabel(report.daily.at(-1).day) }}<span>·</span>{{ numberText(report.calls) }} 次已结算调用</p>
          <template v-if="report.calls">
            <div class="trend-legend"><span><i class="input-key"></i>输入</span><span><i class="output-key"></i>输出</span></div>
            <div class="trend-plot" aria-label="每日输入和输出 token">
              <div class="axis" aria-hidden="true"><span>{{ axisLabel(ceiling) }}</span><span>{{ axisLabel(ceiling / 2) }}</span><span>0</span></div>
              <div class="columns" :class="{ dense: days === 30 }" :style="{ '--days': days }" @mouseleave="hoverDay = null">
                <button v-for="(day, index) in report.daily" :key="day.day" type="button" class="column"
                  :aria-label="dayDescription(day)" :class="{ selected: currentDay?.day === day.day }"
                  @mouseenter="hoverDay = day" @focus="hoverDay = day" @blur="hoverDay = null" @click="selectedDay = day"
                  @keydown.left.prevent="$event.currentTarget.previousElementSibling?.focus()" @keydown.right.prevent="$event.currentTarget.nextElementSibling?.focus()">
                  <span class="bar-stack" :style="{height: pct(day.tokens, ceiling)}"><i class="output-key" :style="{height: pct(day.outputTokens, day.tokens)}"></i><i class="input-key" :style="{height: pct(day.inputTokens, day.tokens)}"></i></span>
                  <small v-if="tick(index)" aria-hidden="true">{{ shortDate(day.day) }}</small>
                </button>
              </div>
            </div>
            <p class="day-readout">{{ dayDescription(currentDay || report.daily.at(-1)) }}</p>
          </template>
          <p v-else class="empty-copy">这段时间还没有已结算的模型调用。</p>
        </div>
        <div class="rank-section">
          <header class="metric-title"><h2>各模型用量</h2><small>token</small></header>
          <ol v-if="report.ranking.length" class="ranking">
            <li v-for="row in report.ranking" :key="row.modelId">
              <div class="rank-label"><span :title="row.modelId">{{ displayName(row.modelId) }}</span><strong>{{ numberText(row.tokens) }}</strong></div>
              <div class="track" aria-hidden="true"><i :style="{width: pct(row.tokens, report.tokens)}"></i></div>
            </li>
          </ol>
          <p v-else class="empty-copy">暂无可比较的模型用量。</p>
        </div>
      </div>
      <ChartDataDetails v-if="report.calls" title="查看每日明细" :count-label="days + ' 天'" :scope="(team ? '团队' : '本人') + ' · 按北京时间结算日统计'" :rows="report.daily" :columns="columns" loaded />
    </template>
    <template v-else>
      <div class="insights-grid allocation-grid">
        <div class="trend-section">
          <header class="metric-title"><h2>{{ team ? '团队成员限额' : '我的模型限额' }}</h2><small>token</small></header>
          <ul v-if="report.allocations.length" class="allocation-list">
            <li v-for="a in report.allocations" :key="JSON.stringify([a.account,a.modelId])">
              <div class="rank-label"><span>{{ team ? a.account + ' · ' : '' }}{{ displayName(a.modelId) }}</span><strong>{{ a.limit === null ? '未设上限' : numberText(a.limit) }}</strong></div>
              <div v-if="a.limit > 0" class="track" aria-hidden="true"><i :style="{width: pct(a.spent, a.limit)}"></i><i class="reserve-key" :style="{width: pct(a.reserved, a.limit)}"></i></div>
              <small>已用 {{ numberText(a.spent) }} · 预留 {{ numberText(a.reserved) }}<template v-if="a.limit !== null"> · 账面可用 {{ numberText(a.limit - a.spent - a.reserved) }}</template></small>
            </li>
          </ul>
          <p v-else class="allocation-empty"><AppIcon name="Tickets" :size="22" /><span><strong>尚未登记个人限额</strong><small>模型调用仍按现有权限和企业额度执行。</small></span></p>
          <div v-if="pending.count" class="pending-total">
            <div><span>待审批追加量</span><strong>{{ numberText(pending.tokens) }} <small>token</small></strong></div>
            <button type="button" @click="$emit('pending')">查看 {{ numberText(pending.count) }} 笔待审批申请 <AppIcon name="ArrowRight" :size="14" /></button>
          </div>
        </div>
        <div class="rank-section">
          <header class="metric-title"><h2>{{ team ? '团队额度追加申请' : '我的额度追加申请' }}</h2><small>累计 token</small></header>
          <div v-if="report.requests.length" class="request-models" :style="requestScale">
            <div v-for="row in report.requests" :key="row.modelId">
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
import { chartCeiling, modelName, numberText, readModelInsights } from '../utils/modelQuotaInsights'
import ChartDataDetails from './ChartDataDetails.vue'
import AppIcon from './AppIcon.vue'

defineEmits(['pending'])
const props = defineProps({ scope: { type: String, required: true } })
const team = computed(() => props.scope === 'team')
const views = computed(() => [{ id:'usage', label:'调用用量' }, { id:'allocation', label:team.value ? '额度分配' : '我的额度' }])
const view = ref('usage'), days = ref(7), report = ref(null), error = ref('')
const selectedDay = ref(null), hoverDay = ref(null)
const currentDay = computed(() => hoverDay.value || selectedDay.value)
const request = captureAccountRequest()
function clear() { report.value = null; error.value = ''; selectedDay.value = null; hoverDay.value = null }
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
const pct = (value, max) => (max > 0 ? Math.min(100, 100 * value / max) : 0) + '%'
const ceiling = computed(() => chartCeiling(Math.max(0, ...report.value.daily.map(d => d.tokens))))
const requestMax = computed(() => report.value.requests.reduce((max, r) => Math.max(max, r.pendingTokens, r.approvedTokens), 0))
const pending = computed(() => report.value.requests.reduce((sum, r) => ({
  count: sum.count + r.pendingCount, tokens: sum.tokens + r.pendingTokens
}), { count: 0, tokens: 0 }))
const requestScale = computed(() => {
  const maxCount = report.value.requests.reduce((max, r) => Math.max(max, r.pendingCount, r.approvedCount), 0)
  return { '--amount-width': numberText(requestMax.value).length + 'ch', '--count-width': 'calc(' + String(maxCount).length + 'ch + 1.5em)' }
})
const shortDate = date => date.slice(5).replace('-', '/')
const dayLabel = date => Number(date.slice(5, 7)) + '月' + Number(date.slice(8)) + '日'
const tick = index => days.value === 7 || [0, 7, 14, 21, 29].includes(index)
const axisLabel = n => n >= 10000 ? Number((n / 10000).toFixed(2)) + '万' : numberText(n)
const dayDescription = d => dayLabel(d.day) + ' · 输入 ' + numberText(d.inputTokens) + ' · 输出 ' + numberText(d.outputTokens) + ' · ' + d.calls + ' 次调用'
const requestKinds = [{ key: 'approved', label: '已批准' }, { key: 'pending', label: '待审批' }]
const columns = [{ key: 'day', label: '结算日' }, { key: 'calls', label: '调用次数', numeric: true }, { key: 'inputTokens', label: '输入 token', numeric: true }, { key: 'outputTokens', label: '输出 token', numeric: true }, { key: 'tokens', label: '合计 token', numeric: true }]
const modelNames = computed(() => {
  const ids = new Set([...report.value.ranking, ...report.value.requests, ...report.value.allocations].map(r => r.modelId))
  const names = new Map()
  for (const id of ids) names.set(modelName(id), (names.get(modelName(id)) || 0) + 1)
  return names
})
const displayName = id => modelNames.value.get(modelName(id)) > 1 ? id : modelName(id)
</script>
<style scoped>
.insights { min-width:0; padding:0 clamp(16px,2vw,30px) 15px; border:1px solid var(--app-border); border-radius:var(--app-radius-md); background:var(--app-surface); color:var(--app-text); }
.insights-head { display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:8px 16px; min-height:62px; border-bottom:1px solid var(--app-border); }
.view-switch,.range-switch { display:flex; align-items:stretch; }
.insights button { font:inherit; cursor:pointer; }
.view-switch { gap:20px; align-self:stretch; }
.view-switch button { border:0; border-bottom:3px solid transparent; background:transparent; color:var(--app-text-secondary); padding:12px 1px 9px; font-size:15px; font-weight:600; }
.view-switch button[aria-pressed=true] { border-bottom-color:var(--app-primary); color:var(--app-primary-active); }
.range-switch { padding:3px; border:1px solid var(--app-border); border-radius:var(--app-radius-sm); background:var(--app-bg); }
.range-switch button { border:0; background:transparent; padding:5px 11px; border-radius:var(--app-radius-xs); color:var(--app-text-secondary); font-size:13px; }
.range-switch button[aria-pressed=true] { color:var(--app-primary-active); background:var(--app-surface); box-shadow:0 0 0 1px var(--app-border); font-weight:600; }
.insights button:focus-visible { outline:2px solid var(--app-primary); outline-offset:2px; z-index:1; }
.insights-grid { display:grid; grid-template-columns:minmax(0,1.35fr) minmax(0,1fr); gap:clamp(18px,3vw,46px); padding:23px 0 8px; }
.insights-grid > div { min-width:0; }
.insights h2 { color:var(--app-text); margin:0; font-size:17px; font-weight:650; }
.metric-title { display:flex; align-items:baseline; gap:7px; flex-wrap:wrap; }
.metric-title small { color:var(--app-text-secondary); font-size:13px; font-weight:400; }
.period-stats { color:var(--app-text-secondary); line-height:1.5; font-size:13px; margin:5px 0 0; }
.main-value { display:flex; gap:8px; align-items:baseline; flex-wrap:wrap; margin-top:3px; }
.main-value strong { font-size:clamp(27px,2.5vw,39px); line-height:1.35; font-weight:650; letter-spacing:-.04em; font-variant-numeric:tabular-nums; }
.main-value span { font-size:14px; color:var(--app-text-secondary); }
.period-stats span { margin:0 7px; }
.trend-legend { display:flex; justify-content:flex-end; gap:13px; font-size:12px; color:var(--app-text-secondary); }
.trend-legend span { display:flex; align-items:center; gap:5px; }
.trend-legend i { width:9px; height:9px; border-radius:2px; }
.input-key,.track i { background:var(--app-primary); }
.output-key { background:var(--app-primary-deep); }
.trend-plot { display:grid; grid-template-columns:auto minmax(0,1fr); gap:8px; padding:10px 0 24px; }
.axis,.columns { height:110px; }
.axis { display:flex; flex-direction:column; justify-content:space-between; text-align:right; min-width:27px; font-size:11px; color:var(--app-text-muted); font-variant-numeric:tabular-nums; }
.columns { display:grid; grid-template-columns:repeat(var(--days), minmax(0,1fr)); border-bottom:1px solid var(--app-border-strong); background:linear-gradient(to bottom,var(--app-border) 1px,transparent 1px) 0 0 / 100% 50%; }
.column { display:flex; align-items:center; justify-content:flex-end; flex-direction:column; height:100%; min-width:0; position:relative; padding:0; border:0; background:transparent; }
.column:hover,.column.selected { background:var(--app-primary-glow); }
.column small { position:absolute; top:calc(100% + 5px); font:11px/1.4 var(--app-font); color:var(--app-text-secondary); white-space:nowrap; }
.columns.dense .column:first-child small { left:0; }
.columns.dense .column:last-child small { right:0; }
.bar-stack { display:flex; flex-direction:column; width:65%; max-width:32px; border-radius:3px 3px 0 0; overflow:hidden; }
.bar-stack i,.track i { display:block; }
.day-readout { margin:3px 0 0; font-size:12px; line-height:1.65; color:var(--app-text-secondary); font-variant-numeric:tabular-nums; }
.rank-section { padding-left:clamp(16px,2.6vw,38px); border-left:1px solid var(--app-border); }
.ranking,.allocation-list { padding:0; list-style:none; margin:19px 0 0; display:grid; gap:15px; max-height:290px; overflow:auto; }
.rank-label { display:flex; align-items:baseline; justify-content:space-between; flex-wrap:wrap; gap:3px 12px; font-size:14px; }
.rank-label span,.request-models h3 { min-width:0; overflow-wrap:anywhere; }
.rank-label strong,.request-row strong { font-variant-numeric:tabular-nums; font-weight:600; }
.track { display:flex; height:7px; border-radius:6px; overflow:hidden; margin-top:6px; background:var(--app-info-soft); }
.track i { flex-shrink:0; }
.allocation-list small { display:block; margin:5px 0 0; font-size:12px; color:var(--app-text-secondary); }
.allocation-empty { display:flex; align-items:center; gap:13px; background:var(--app-primary-light); border-left:3px solid var(--app-border-focus); padding:15px; margin:18px 0 0; color:var(--app-primary-deep); }
.allocation-empty strong,.allocation-empty small { display:block; }
.allocation-empty strong { font-size:15px; font-weight:600; }
.allocation-empty small { margin-top:4px; font-size:13px; color:var(--app-text-secondary); }
.pending-total { display:flex; justify-content:space-between; align-items:center; gap:8px 20px; flex-wrap:wrap; margin-top:18px; border-top:1px solid var(--app-border); padding-top:14px; }
.pending-total span,.pending-total small { color:var(--app-text-secondary); font-size:13px; font-weight:400; }
.pending-total strong { display:block; font-size:22px; font-variant-numeric:tabular-nums; }
.pending-total button { display:inline-flex; align-items:center; gap:4px; padding:6px 0; color:var(--app-primary-active); background:transparent; border:0; font-size:14px; }
.pending-total button:hover { text-decoration:underline; }
.request-models { display:grid; gap:16px; margin:16px 0 0; max-height:310px; overflow:auto; }
.request-models h3 { font-size:14px; line-height:1.5; font-weight:600; margin:0 0 4px; }
.request-row { display:grid; grid-template-columns:3.4em minmax(24px,1fr) var(--amount-width) var(--count-width); align-items:center; gap:8px; font-size:13px; line-height:1.8; }
.request-row strong,.request-row small { text-align:right; }
.request-row .track { margin:0; }
.request-row > span,.request-row small { color:var(--app-text-secondary); }
.track .pending,.track .reserve-key { background:var(--app-warning); }
.empty-copy,.insights-message { color:var(--app-text-muted); padding:16px 0; font-size:14px; }
@media(max-width:1050px) { .insights-grid { grid-template-columns:minmax(0,1.2fr) minmax(0,1fr); gap:20px; } .rank-section { padding-left:20px; } }
@media(max-width:800px) { .insights-grid { grid-template-columns:1fr; } .rank-section { border:0; border-top:1px solid var(--app-border); padding:18px 0 0; } }
</style>
