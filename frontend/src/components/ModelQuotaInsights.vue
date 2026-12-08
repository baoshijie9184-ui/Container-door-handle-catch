<template>
  <section class="cc-insights-wrap" aria-label="模型用量与额度分配">
    <!-- Top card: KPI summary strip + collapsible daily bar chart -->
    <div class="cc-panel cc-stats-panel">
      <div class="cc-panel-topbar">
        <div class="view-switch" role="group" aria-label="统计视图">
          <button
            v-for="option in views"
            :key="option.id"
            type="button"
            :aria-pressed="view === option.id"
            @click="view = option.id"
          >
            {{ option.label }}
          </button>
        </div>

        <div v-if="view === 'usage'" class="cc-topbar-controls">
          <div class="cc-pill-switch" role="group" aria-label="计价币种">
            <button type="button" :aria-pressed="currency === 'USD'" @click="currency = 'USD'">$ USD</button>
            <button type="button" :aria-pressed="currency === 'CNY'" @click="currency = 'CNY'">¥ CNY</button>
          </div>
          <div class="cc-pill-switch" role="group" aria-label="用量时间范围">
            <button
              v-for="range in [7, 30]"
              :key="range"
              type="button"
              :aria-pressed="days === range"
              @click="days = range"
            >
              近 {{ range }} 天
            </button>
          </div>
        </div>
      </div>

      <div v-if="!report" class="insights-message" role="status">
        {{ error || '正在读取模型统计…' }}
        <el-button v-if="error" link type="primary" @click="load">重新读取</el-button>
      </div>

      <template v-else-if="view === 'usage'">
        <div class="cc-metric-tabs" role="tablist" aria-label="核心用量指标">
          <button
            type="button"
            role="tab"
            class="cc-metric-tab"
            :class="{ active: chartMetric === 'cost' }"
            :aria-selected="chartMetric === 'cost'"
            @click="selectMetric('cost')"
          >
            <span class="cc-metric-label">
              总成本
              <el-tooltip content="按内置参考单价估算（新增输入 + 缓存命中折扣 + 输出），未定价模型不计入；实际账单以供应商后台为准" placement="top">
                <span class="cc-help-dot" aria-label="成本估算说明" @click.stop>?</span>
              </el-tooltip>
            </span>
            <strong class="cc-metric-val">{{ formatCost(agg.costUsd, currency) }}</strong>
          </button>

          <button
            type="button"
            role="tab"
            class="cc-metric-tab"
            :class="{ active: chartMetric === 'calls' }"
            :aria-selected="chartMetric === 'calls'"
            @click="selectMetric('calls')"
          >
            <span class="cc-metric-label">总请求数</span>
            <strong class="cc-metric-val">{{ numberText(agg.calls) }}</strong>
          </button>

          <button
            type="button"
            role="tab"
            class="cc-metric-tab"
            :class="{ active: chartMetric === 'tokens' }"
            :aria-selected="chartMetric === 'tokens'"
            @click="selectMetric('tokens')"
          >
            <span class="cc-metric-label">
              真实消耗 Tokens
              <el-tooltip content="周期内已结算的总 Token 消耗（输入 + 输出，含缓存命中部分）" placement="top">
                <span class="cc-help-dot" aria-label="Tokens 统计说明" @click.stop>?</span>
              </el-tooltip>
            </span>
            <strong class="cc-metric-val" data-stat="tokens">{{ formatCompactTokens(agg.tokens) }}</strong>
          </button>

          <button
            type="button"
            role="tab"
            class="cc-metric-tab"
            :class="{ active: chartMetric === 'cacheRate' }"
            :aria-selected="chartMetric === 'cacheRate'"
            @click="selectMetric('cacheRate')"
          >
            <span class="cc-metric-label">
              缓存命中率
              <el-tooltip content="缓存命中 Token ÷ 总输入 Token（越高表示多轮上下文复用越充分，响应越快且成本更低）" placement="top">
                <span class="cc-help-dot" aria-label="缓存命中率说明" @click.stop>?</span>
              </el-tooltip>
            </span>
            <strong class="cc-metric-val">{{ agg.inputTokens ? agg.cacheHitRate + '%' : '—' }}</strong>
          </button>
        </div>

        <div class="cc-chart-toggle-row">
          <button
            type="button"
            class="cc-chart-toggle-btn"
            :aria-expanded="!chartCollapsed"
            :title="chartCollapsed ? '展开趋势图' : '收起趋势图'"
            @click="chartCollapsed = !chartCollapsed"
          >
            <span class="cc-chevron" :class="{ collapsed: chartCollapsed }" aria-hidden="true">⌄</span>
          </button>
        </div>

        <div v-show="!chartCollapsed" class="cc-chart-area">
          <div class="cc-chart-caption">
            <span class="cc-chart-title">{{ chartTitle }}</span>
            <div class="cc-chart-meta">
              <span v-if="activeModelFilter" class="cc-active-chip">
                模型：{{ displayName(activeModelFilter) }}
                <button type="button" class="cc-chip-close" aria-label="清除模型筛选" @click="clearModelFilter">×</button>
              </span>
              <span v-else-if="activeProviderFilter !== 'all'" class="cc-active-chip">
                供应商：{{ providerDisplayName(activeProviderFilter) }}
                <button type="button" class="cc-chip-close" aria-label="清除供应商筛选" @click="clearProviderFilter">×</button>
              </span>
              <span class="cc-period-hint">
                {{ dayLabel(report.daily[0].day) }} – {{ dayLabel(report.daily.at(-1).day) }}
                <template v-if="agg.avgFirstContentMs !== null"> · 均首字 {{ formatLatency(agg.avgFirstContentMs) }}</template>
                <template v-if="agg.avgTokPerSec !== null"> · 均速 {{ formatSpeed(agg.avgTokPerSec) }}</template>
              </span>
            </div>
          </div>
          <EChartBox
            v-if="agg.calls > 0"
            :option="dailyBarOption"
            height="210px"
            :aria-label="chartTitle + ' 柱状趋势图'"
          />
          <p v-else class="empty-copy">
            {{ activeModelFilter || activeProviderFilter !== 'all' ? '当前筛选范围内暂无已结算的模型调用。' : '这段时间还没有已结算的模型调用。' }}
            <el-button
              v-if="activeModelFilter || activeProviderFilter !== 'all'"
              link
              type="primary"
              @click="resetAllFilters"
            >
              查看全部
            </el-button>
          </p>
        </div>
      </template>

      <!-- Quota allocation view (preserved) -->
      <template v-else>
        <div class="allocation-wrap">
          <div class="insights-grid allocation-grid">
            <div class="trend-section">
              <header class="metric-title"><h2>{{ team ? '团队成员限额' : '我的模型限额' }}</h2><small>token</small></header>
              <EChartBox v-if="limitedAllocations.length" :option="allocationChartOption" :height="Math.min(280, Math.max(150, limitedAllocations.length * 42 + 44)) + 'px'" aria-label="成员与模型限额占用分布图" />
              <ul v-if="filteredAllocations.length" class="allocation-list">
                <li v-for="a in filteredAllocations" :key="JSON.stringify([a.account, a.modelId])">
                  <div class="rank-label"><span>{{ team ? a.account + ' · ' : '' }}{{ displayName(a.modelId) }}</span><strong>{{ a.limit === null ? '未设上限' : numberText(a.limit) }}</strong></div>
                  <div v-if="a.limit > 0" class="track" aria-hidden="true"><i :style="{ width: pct(a.spent, a.limit) }"></i><i class="reserve-key" :style="{ width: pct(a.reserved, a.limit) }"></i></div>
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
                    <span>{{ kind.label }}</span><div class="track" aria-hidden="true"><i :class="kind.key" :style="{ width: pct(row[kind.key + 'Tokens'], requestMax) }"></i></div>
                    <strong>{{ numberText(row[kind.key + 'Tokens']) }}</strong><small>{{ row[kind.key + 'Count'] }} 笔</small>
                  </div>
                </div>
              </div>
              <p v-else class="empty-copy">暂无已批准或待审批的追加申请。</p>
            </div>
          </div>
        </div>
      </template>
    </div>

    <!-- Bottom card: Request Logs / Providers / Models tabbed table -->
    <div v-if="view === 'usage' && report" class="cc-panel cc-logs-panel">
      <div class="cc-logs-toolbar">
        <div class="cc-subtabs" role="tablist" aria-label="明细数据标签页">
          <button
            type="button"
            role="tab"
            class="cc-subtab"
            :class="{ active: detailTab === 'logs' }"
            :aria-selected="detailTab === 'logs'"
            @click="detailTab = 'logs'"
          >
            <span>请求日志</span>
            <span class="cc-count-pill">{{ numberText(logsState.total) }}</span>
          </button>
          <button
            type="button"
            role="tab"
            class="cc-subtab"
            :class="{ active: detailTab === 'providers' }"
            :aria-selected="detailTab === 'providers'"
            @click="detailTab = 'providers'"
          >
            <span>供应商</span>
            <span class="cc-count-pill">{{ numberText(agg.providers.length) }}</span>
          </button>
          <button
            type="button"
            role="tab"
            class="cc-subtab"
            :class="{ active: detailTab === 'models' }"
            :aria-selected="detailTab === 'models'"
            @click="detailTab = 'models'"
          >
            <span>模型</span>
            <span class="cc-count-pill">{{ numberText(agg.models.length) }}</span>
          </button>
        </div>

        <div class="cc-logs-actions">
          <span v-if="activeModelFilter" class="cc-active-chip compact">
            {{ displayName(activeModelFilter) }}
            <button type="button" class="cc-chip-close" aria-label="清除模型筛选" @click="clearModelFilter">×</button>
          </span>

          <label v-if="detailTab === 'logs'" class="cc-status-filter">
            <span class="cc-filter-prefix">≡ 状态码</span>
            <select v-model="logStatus" aria-label="按状态筛选请求日志" @change="onLogFilterChange">
              <option value="ALL">全部</option>
              <option value="COMPLETED">成功 (200)</option>
              <option value="ERROR">异常 / 失败</option>
              <option value="CANCELLED">已取消</option>
            </select>
          </label>

          <el-popover v-if="detailTab === 'logs'" placement="bottom-end" :width="210" trigger="click">
            <template #reference>
              <button type="button" class="cc-icon-btn" title="自定义显示列" aria-label="自定义显示列">
                <svg viewBox="0 0 16 16" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.4" aria-hidden="true">
                  <rect x="2" y="2.5" width="12" height="11" rx="1.8" />
                  <line x1="6" y1="2.5" x2="6" y2="13.5" />
                  <line x1="10" y1="2.5" x2="10" y2="13.5" />
                </svg>
              </button>
            </template>
            <div class="cc-col-picker">
              <div class="cc-col-picker-title">显示列</div>
              <label v-for="col in toggleableLogColumns" :key="col.key" class="cc-col-option">
                <input v-model="visibleCols[col.key]" type="checkbox" />
                <span>{{ col.label }}</span>
              </label>
            </div>
          </el-popover>
        </div>
      </div>

      <!-- Tab 1: Request Logs -->
      <div v-if="detailTab === 'logs'" class="cc-table-wrap">
        <div v-if="logsState.error" class="cc-table-state error">
          {{ logsState.error }}
          <el-button link type="primary" @click="loadLogs">重试</el-button>
        </div>
        <div v-else-if="logsState.loading && !logsState.items.length" class="cc-table-state">
          正在加载请求日志…
        </div>
        <div v-else-if="!logsState.items.length" class="cc-table-state">
          当前筛选条件下暂无模型请求日志。
        </div>
        <table v-else class="cc-data-table" :class="{ loading: logsState.loading }">
          <thead>
            <tr>
              <th>时间</th>
              <th v-if="visibleCols.app">应用</th>
              <th v-if="visibleCols.account">账号</th>
              <th>供应商</th>
              <th>模型</th>
              <th v-if="visibleCols.cost" class="num">成本</th>
              <th v-if="visibleCols.freshInput" class="num">新增输入</th>
              <th v-if="visibleCols.output" class="num">输出</th>
              <th v-if="visibleCols.cached" class="num">缓存命中</th>
              <th v-if="visibleCols.speed" class="num">
                <span class="th-help">
                  速度
                  <el-tooltip content="生成阶段输出速率 ≈ 输出 Tokens ÷ (总耗时 - 首字耗时)；极短单包响应显示 —" placement="top">
                    <span class="cc-help-dot sm">?</span>
                  </el-tooltip>
                </span>
              </th>
              <th v-if="visibleCols.ttft" class="num">
                <span class="th-help">
                  首字
                  <el-tooltip content="TTFT（Time To First Token）：从发起请求到收到首段响应内容的耗时" placement="top">
                    <span class="cc-help-dot sm">?</span>
                  </el-tooltip>
                </span>
              </th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in logsState.items" :key="row.id" :class="{ 'is-error': row.status !== 'COMPLETED' }">
              <td class="mono muted" :title="formatLogFullTime(row.time)">
                {{ formatLogTime(row.time, logsSpanMultipleDays) }}
              </td>
              <td v-if="visibleCols.app">
                <span class="cc-app-cell">
                  <span class="cc-app-mark" :style="appBadgeStyle(row.app)" aria-hidden="true">{{ appInitial(row.app) }}</span>
                  <span>{{ row.app }}</span>
                </span>
              </td>
              <td v-if="visibleCols.account" class="muted">{{ row.account }}</td>
              <td>
                <span class="cc-provider-inline">
                  <span class="cc-provider-dot" :style="{ background: providerAccent(row.providerKey) }" aria-hidden="true" />
                  <span>{{ providerDisplayName(row.providerKey) }}</span>
                </span>
              </td>
              <td class="model-cell" :title="row.modelId">
                <span class="model-text">{{ modelName(row.modelId) }}</span>
                <span v-if="row.status !== 'COMPLETED'" class="cc-status-pill" :class="statusTone(row.status)">
                  {{ statusLabel(row.status) }}
                </span>
              </td>
              <td v-if="visibleCols.cost" class="num cost-cell">
                {{ formatCost(row.costUsd, currency, { precise: true }) }}
              </td>
              <td v-if="visibleCols.freshInput" class="num">
                {{ row.freshInputTokens === null ? '—' : numberText(row.freshInputTokens) }}
              </td>
              <td v-if="visibleCols.output" class="num">
                {{ row.outputTokens === null ? '—' : numberText(row.outputTokens) }}
              </td>
              <td v-if="visibleCols.cached" class="num">
                {{ row.cachedTokens === null ? '—' : (row.cachedTokens > 0 ? formatCompactTokens(row.cachedTokens) : '0') }}
              </td>
              <td v-if="visibleCols.speed" class="num muted" :title="row.durationMs !== null ? '总耗时 ' + formatLatency(row.durationMs) : ''">
                {{ formatSpeed(row.tokPerSec) }}
              </td>
              <td v-if="visibleCols.ttft" class="num muted" :title="row.durationMs !== null ? '总耗时 ' + formatLatency(row.durationMs) : ''">
                {{ formatLatency(row.firstContentMs) }}
              </td>
            </tr>
          </tbody>
        </table>

        <div v-if="logsState.total > 0" class="cc-pagination">
          <span class="cc-page-info">共 {{ numberText(logsState.total) }} 条 · 第 {{ logPage }} / {{ totalLogPages }} 页</span>
          <div class="cc-page-controls">
            <select v-model.number="logSize" class="cc-size-select" aria-label="每页条数" @change="onLogSizeChange">
              <option :value="20">20 条/页</option>
              <option :value="50">50 条/页</option>
            </select>
            <button type="button" class="cc-page-btn" :disabled="logPage <= 1 || logsState.loading" @click="goLogPage(logPage - 1)">上一页</button>
            <button type="button" class="cc-page-btn" :disabled="logPage >= totalLogPages || logsState.loading" @click="goLogPage(logPage + 1)">下一页</button>
          </div>
        </div>
      </div>

      <!-- Tab 2: Providers Aggregation -->
      <div v-else-if="detailTab === 'providers'" class="cc-table-wrap">
        <div v-if="!agg.providers.length" class="cc-table-state">暂无供应商调用汇总数据。</div>
        <table v-else class="cc-data-table clickable">
          <thead>
            <tr>
              <th>供应商</th>
              <th class="num">模型数</th>
              <th class="num">总请求数</th>
              <th class="num">成本</th>
              <th class="num">新增输入</th>
              <th class="num">输出</th>
              <th class="num">缓存命中</th>
              <th class="num">缓存命中率</th>
              <th class="num">平均速度</th>
              <th class="num">平均首字</th>
            </tr>
          </thead>
          <tbody>
            <tr
              v-for="p in agg.providers"
              :key="p.providerKey"
              title="点击查看该供应商的请求日志"
              @click="drillProvider(p.providerKey)"
            >
              <td>
                <span class="cc-provider-inline">
                  <span class="cc-provider-mini" :style="providerBadgeStyle(p.providerKey)">{{ providerCode(p.providerKey) }}</span>
                  <strong>{{ providerDisplayName(p.providerKey) }}</strong>
                </span>
              </td>
              <td class="num">{{ numberText(p.modelCount) }}</td>
              <td class="num">{{ numberText(p.calls) }}</td>
              <td class="num cost-cell">{{ formatCost(p.costUsd, currency) }}</td>
              <td class="num">{{ formatCompactTokens(p.freshInputTokens) }}</td>
              <td class="num">{{ formatCompactTokens(p.outputTokens) }}</td>
              <td class="num">{{ p.cachedTokens > 0 ? formatCompactTokens(p.cachedTokens) : '0' }}</td>
              <td class="num">{{ p.inputTokens > 0 ? p.cacheHitRate + '%' : '—' }}</td>
              <td class="num muted">{{ formatSpeed(p.avgTokPerSec) }}</td>
              <td class="num muted">{{ formatLatency(p.avgFirstContentMs) }}</td>
            </tr>
          </tbody>
        </table>
      </div>

      <!-- Tab 3: Models Aggregation -->
      <div v-else class="cc-table-wrap">
        <div v-if="!agg.models.length" class="cc-table-state">暂无模型调用汇总数据。</div>
        <table v-else class="cc-data-table clickable">
          <thead>
            <tr>
              <th>模型</th>
              <th>供应商</th>
              <th class="num">总请求数</th>
              <th class="num">成本</th>
              <th class="num">新增输入</th>
              <th class="num">输出</th>
              <th class="num">缓存命中</th>
              <th class="num">缓存命中率</th>
              <th class="num">平均速度</th>
              <th class="num">平均首字</th>
            </tr>
          </thead>
          <tbody>
            <tr
              v-for="m in agg.models"
              :key="m.modelId"
              title="点击查看该模型的请求日志"
              @click="drillModel(m.modelId)"
            >
              <td class="model-cell" :title="m.modelId"><strong>{{ modelName(m.modelId) }}</strong></td>
              <td>
                <span class="cc-provider-inline">
                  <span class="cc-provider-dot" :style="{ background: providerAccent(m.providerKey) }" aria-hidden="true" />
                  <span>{{ providerDisplayName(m.providerKey) }}</span>
                </span>
              </td>
              <td class="num">{{ numberText(m.calls) }}</td>
              <td class="num cost-cell">{{ formatCost(m.costUsd, currency) }}</td>
              <td class="num">{{ formatCompactTokens(m.freshInputTokens) }}</td>
              <td class="num">{{ formatCompactTokens(m.outputTokens) }}</td>
              <td class="num">{{ m.cachedTokens > 0 ? formatCompactTokens(m.cachedTokens) : '0' }}</td>
              <td class="num">{{ m.inputTokens > 0 ? m.cacheHitRate + '%' : '—' }}</td>
              <td class="num muted">{{ formatSpeed(m.avgTokPerSec) }}</td>
              <td class="num muted">{{ formatLatency(m.avgFirstContentMs) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { captureAccountRequest } from '../api/request'
import { useAccountOperationScope } from '../composables/useAccountOperationScope'
import { operationData, operationError } from '../utils/qualityOperations'
import {
  USD_TO_CNY_RATE,
  aggregateInsights,
  formatCompactTokens,
  formatCost,
  formatLatency,
  formatLogFullTime,
  formatLogTime,
  formatSpeed,
  modelName,
  numberText,
  readModelInsights,
  readUsageLogs
} from '../utils/modelQuotaInsights'
import { providerKeyFromModelId, providerMeta } from '../utils/ccSwitchProviders'
import EChartBox from './EChartBox.vue'
import AppIcon from './AppIcon.vue'

const emit = defineEmits(['pending', 'reset-provider'])
const props = defineProps({
  scope: { type: String, required: true },
  provider: { type: String, default: 'all' }
})

const team = computed(() => props.scope === 'team')
const views = computed(() => [
  { id: 'usage', label: '调用用量' },
  { id: 'allocation', label: team.value ? '额度分配' : '我的额度' }
])

const view = ref('usage')
const days = ref(30)
const currency = ref('USD')
const chartMetric = ref('tokens')
const chartCollapsed = ref(false)
const detailTab = ref('logs')
const selectedModelId = ref('')
const localProvider = ref('')

const report = ref(null)
const error = ref('')

const logStatus = ref('ALL')
const logPage = ref(1)
const logSize = ref(20)
const logsState = reactive({
  items: [],
  total: 0,
  loading: false,
  error: ''
})

const visibleCols = reactive({
  app: true,
  account: false,
  cost: true,
  freshInput: true,
  output: true,
  cached: true,
  speed: true,
  ttft: true
})

const toggleableLogColumns = computed(() => {
  const cols = [
    { key: 'app', label: '应用' },
    { key: 'cost', label: '成本' },
    { key: 'freshInput', label: '新增输入' },
    { key: 'output', label: '输出' },
    { key: 'cached', label: '缓存命中' },
    { key: 'speed', label: '速度' },
    { key: 'ttft', label: '首字' }
  ]
  if (team.value) cols.splice(1, 0, { key: 'account', label: '账号' })
  return cols
})

const request = captureAccountRequest()

function clear() {
  report.value = null
  error.value = ''
  logsState.items = []
  logsState.total = 0
  logsState.error = ''
}

const accountScope = useAccountOperationScope(() => {
  clear()
  view.value = 'usage'
  selectedModelId.value = ''
  localProvider.value = ''
  logPage.value = 1
})
const channel = accountScope.channel()
const logsChannel = accountScope.channel()

const activeProviderFilter = computed(() => localProvider.value || props.provider || 'all')
const activeModelFilter = computed(() => selectedModelId.value)

async function loadAnalytics() {
  const token = channel.begin()
  const scope = props.scope
  const range = days.value
  error.value = ''
  try {
    const data = operationData(
      await request.get('/api/agent/model-quotas/analytics', {
        params: { scope, days: range },
        signal: token.signal
      })
    )
    if (channel.current(token)) {
      report.value = readModelInsights(data, scope, range)
    }
  } catch (err) {
    if (channel.current(token)) error.value = operationError(err, true)
  }
}

async function loadLogs() {
  const token = logsChannel.begin()
  logsState.loading = true
  logsState.error = ''
  try {
    const params = {
      scope: props.scope,
      days: days.value,
      provider: activeModelFilter.value ? 'all' : activeProviderFilter.value,
      status: logStatus.value,
      page: logPage.value,
      size: logSize.value
    }
    if (activeModelFilter.value) params.modelId = activeModelFilter.value
    const data = operationData(
      await request.get('/api/agent/model-quotas/logs', {
        params,
        signal: token.signal
      })
    )
    if (logsChannel.current(token)) {
      const parsed = readUsageLogs(data)
      logsState.items = parsed.items
      logsState.total = parsed.total
    }
  } catch (err) {
    if (logsChannel.current(token)) logsState.error = operationError(err, true)
  } finally {
    if (logsChannel.current(token)) logsState.loading = false
  }
}

async function load() {
  await Promise.all([loadAnalytics(), loadLogs()])
}

defineExpose({ load })

watch(days, () => {
  logPage.value = 1
  load()
})

watch(
  () => props.provider,
  () => {
    localProvider.value = ''
    selectedModelId.value = ''
    logPage.value = 1
    if (report.value) loadLogs()
  }
)

function selectMetric(metric) {
  chartMetric.value = metric
  if (chartCollapsed.value) chartCollapsed.value = false
}

function onLogFilterChange() {
  logPage.value = 1
  loadLogs()
}

function onLogSizeChange() {
  logPage.value = 1
  loadLogs()
}

function goLogPage(next) {
  if (next < 1 || next > totalLogPages.value) return
  logPage.value = next
  loadLogs()
}

function drillProvider(key) {
  localProvider.value = key
  selectedModelId.value = ''
  detailTab.value = 'logs'
  logPage.value = 1
  loadLogs()
}

function drillModel(modelId) {
  selectedModelId.value = modelId
  detailTab.value = 'logs'
  logPage.value = 1
  loadLogs()
}

function clearModelFilter() {
  selectedModelId.value = ''
  logPage.value = 1
  loadLogs()
}

function clearProviderFilter() {
  if (localProvider.value) {
    localProvider.value = ''
    logPage.value = 1
    loadLogs()
  } else {
    emit('reset-provider')
  }
}

function resetAllFilters() {
  selectedModelId.value = ''
  localProvider.value = ''
  if (props.provider !== 'all') {
    emit('reset-provider')
  } else {
    logPage.value = 1
    loadLogs()
  }
}

const emptyAgg = {
  daily: [],
  models: [],
  providers: [],
  calls: 0,
  tokens: 0,
  inputTokens: 0,
  outputTokens: 0,
  cachedTokens: 0,
  freshInputTokens: 0,
  cacheHitRate: 0,
  costUsd: null,
  avgDurationMs: null,
  avgFirstContentMs: null,
  avgTokPerSec: null
}

const agg = computed(() =>
  aggregateInsights(report.value, {
    provider: activeProviderFilter.value,
    modelId: activeModelFilter.value
  }) || emptyAgg
)

const totalLogPages = computed(() => Math.max(1, Math.ceil((logsState.total || 0) / logSize.value)))

const logsSpanMultipleDays = computed(() => {
  if (logsState.items.length < 2) return false
  const firstDay = formatLogFullTime(logsState.items[0].time).slice(0, 10)
  return logsState.items.some(item => formatLogFullTime(item.time).slice(0, 10) !== firstDay)
})

const chartTitle = computed(() => {
  switch (chartMetric.value) {
    case 'cost': return '成本 · 按天'
    case 'calls': return '请求数 · 按天'
    case 'cacheRate': return '缓存命中率 · 按天'
    default: return 'Tokens · 按天'
  }
})

const shortDate = date => date.slice(5).replace('-', '/')
const slashDate = date => date.replaceAll('-', '/')
const dayLabel = date => Number(date.slice(5, 7)) + '月' + Number(date.slice(8)) + '日'
const axisCompact = n => (n >= 10000 ? Number((n / 10000).toFixed(1)) + '万' : numberText(n))

function providerDisplayName(key) {
  return providerMeta(key).shortLabel || providerMeta(key).label || key
}

function providerCode(key) {
  return providerMeta(key).code || key.slice(0, 2).toUpperCase()
}

function providerAccent(key) {
  return providerMeta(key).color || '#0d9488'
}

function providerBadgeStyle(key) {
  const m = providerMeta(key)
  return { color: m.color, background: m.bg, borderColor: m.border }
}

function appInitial(label) {
  if (!label) return 'A'
  if (label.includes('对话')) return '对'
  if (label.includes('侧边')) return '侧'
  if (label.includes('质检')) return '检'
  if (label.includes('检测')) return '任'
  if (label.includes('报告')) return '报'
  if (label.includes('部门')) return '析'
  if (label.includes('记忆')) return '记'
  if (label.includes('上下文')) return '理'
  return label.slice(0, 1)
}

function appBadgeStyle(label) {
  if (label?.includes('对话')) return { color: '#2563eb', background: '#eff6ff', borderColor: '#bfdbfe' }
  if (label?.includes('侧边')) return { color: '#0891b2', background: '#ecfeff', borderColor: '#a5f3fc' }
  if (label?.includes('质检') || label?.includes('检测')) return { color: '#0d9488', background: '#f0fdfa', borderColor: '#99f6e4' }
  if (label?.includes('报告')) return { color: '#d97706', background: '#fffbeb', borderColor: '#fde68a' }
  return { color: '#4f46e5', background: '#eef2ff', borderColor: '#c7d2fe' }
}

function statusLabel(status) {
  switch (status) {
    case 'COMPLETED': return '成功'
    case 'NEEDS_REVIEW': return '异常/超时'
    case 'FAILED': return '失败'
    case 'CANCELLED': return '已取消'
    default: return status
  }
}

function statusTone(status) {
  if (status === 'CANCELLED') return 'muted'
  return 'danger'
}

const dailyBarOption = computed(() => {
  const daily = agg.value.daily || []
  if (!daily.length) return {}
  const metric = chartMetric.value
  const isCny = currency.value === 'CNY'
  const seriesData = daily.map(d => {
    if (metric === 'cost') return Number((isCny ? d.costUsd * USD_TO_CNY_RATE : d.costUsd).toFixed(4))
    if (metric === 'calls') return d.calls
    if (metric === 'cacheRate') return d.cacheHitRate
    return d.tokens
  })

  const metricLabel = metric === 'cost' ? '成本' : metric === 'calls' ? '请求数' : metric === 'cacheRate' ? '缓存命中率' : 'Tokens'

  return {
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow', shadowStyle: { color: 'rgba(15, 23, 42, 0.04)' } },
      backgroundColor: '#ffffff',
      borderColor: '#e5e7eb',
      borderWidth: 1,
      padding: [10, 12],
      extraCssText: 'box-shadow: 0 8px 24px rgba(15, 23, 42, 0.09); border-radius: 8px;',
      textStyle: { color: '#18181b', fontSize: 12 },
      formatter(params) {
        if (!params?.length) return ''
        const d = daily[params[0].dataIndex]
        const primaryVal =
          metric === 'cost'
            ? formatCost(d.hasCost ? d.costUsd : null, currency.value)
            : metric === 'calls'
              ? numberText(d.calls)
              : metric === 'cacheRate'
                ? (d.inputTokens > 0 ? d.cacheHitRate + '%' : '0%')
                : numberText(d.tokens)
        const lines = [
          `<div style="font-weight:600;color:#18181b;margin-bottom:6px">${slashDate(d.day)}</div>`,
          `<div style="display:flex;align-items:center;justify-content:space-between;gap:18px;margin-bottom:4px">`,
          `<span style="display:inline-flex;align-items:center;gap:6px;color:#52525b"><i style="display:inline-block;width:8px;height:8px;border-radius:2px;background:#0d8fa8"></i>${metricLabel}</span>`,
          `<strong style="color:#18181b;font-variant-numeric:tabular-nums">${primaryVal}</strong></div>`
        ]
        if (d.calls > 0) {
          lines.push(
            `<div style="border-top:1px solid #f1f5f9;margin-top:5px;padding-top:5px;font-size:11.5px;color:#71717a;display:grid;gap:2px">`,
            `<div>请求 ${numberText(d.calls)} 次 · 缓存命中 ${d.inputTokens ? d.cacheHitRate + '%' : '0%'}</div>`,
            `<div>新增输入 ${formatCompactTokens(d.freshInputTokens)} · 输出 ${formatCompactTokens(d.outputTokens)} · 缓存 ${formatCompactTokens(d.cachedTokens)}</div>`,
            `</div>`
          )
        }
        return lines.join('')
      }
    },
    grid: { top: 14, left: 48, right: 14, bottom: 26 },
    xAxis: {
      type: 'category',
      data: daily.map(d => shortDate(d.day)),
      axisLine: { lineStyle: { color: '#e5e7eb' } },
      axisTick: { show: false },
      axisLabel: {
        color: '#71717a',
        fontSize: 11,
        interval: days.value === 30 ? 0 : 0,
        hideOverlap: true
      }
    },
    yAxis: {
      type: 'value',
      minInterval: metric === 'calls' ? 1 : 0,
      max: metric === 'cacheRate' ? 100 : undefined,
      splitNumber: 3,
      splitLine: { lineStyle: { color: '#f1f5f9' } },
      axisLabel: {
        color: '#94a3b8',
        fontSize: 11,
        formatter(val) {
          if (metric === 'cost') return (isCny ? '¥' : '$') + (val >= 100 ? Math.round(val) : Number(val.toFixed(2)))
          if (metric === 'cacheRate') return val + '%'
          if (metric === 'calls') return formatCompactTokens(val)
          return formatCompactTokens(val)
        }
      }
    },
    series: [
      {
        name: metricLabel,
        type: 'bar',
        barMaxWidth: days.value === 30 ? 22 : 38,
        barMinHeight: 0,
        itemStyle: {
          color: '#0d8fa8',
          borderRadius: [4, 4, 0, 0]
        },
        emphasis: {
          itemStyle: { color: '#097387' }
        },
        data: seriesData
      }
    ]
  }
})

// Allocation tab helpers (preserved from existing quota workflow)
const matchesProvider = modelId => props.provider === 'all' || providerKeyFromModelId(modelId) === props.provider
const filteredAllocations = computed(() => (report.value?.allocations || []).filter(a => matchesProvider(a.modelId)))
const filteredRequests = computed(() => (report.value?.requests || []).filter(r => matchesProvider(r.modelId)))
const pct = (value, max) => (max > 0 ? Math.min(100, (100 * value) / max) : 0) + '%'
const requestMax = computed(() => filteredRequests.value.reduce((max, r) => Math.max(max, r.pendingTokens, r.approvedTokens), 0))
const pending = computed(() =>
  filteredRequests.value.reduce(
    (sum, r) => ({ count: sum.count + r.pendingCount, tokens: sum.tokens + r.pendingTokens }),
    { count: 0, tokens: 0 }
  )
)
const requestScale = computed(() => {
  const maxCount = filteredRequests.value.reduce((max, r) => Math.max(max, r.pendingCount, r.approvedCount), 0)
  return { '--amount-width': numberText(requestMax.value).length + 'ch', '--count-width': 'calc(' + String(maxCount).length + 'ch + 1.5em)' }
})
const requestKinds = [
  { key: 'approved', label: '已批准' },
  { key: 'pending', label: '待审批' }
]
const modelNames = computed(() => {
  if (!report.value) return new Map()
  const ids = new Set([...report.value.ranking, ...report.value.requests, ...report.value.allocations].map(r => r.modelId))
  const names = new Map()
  for (const id of ids) names.set(modelName(id), (names.get(modelName(id)) || 0) + 1)
  return names
})
const displayName = id => (modelNames.value.get(modelName(id)) > 1 ? id : modelName(id))

const limitedAllocations = computed(() => filteredAllocations.value.filter(a => a.limit !== null && a.limit > 0).slice(0, 8))
const allocationChartOption = computed(() => {
  const rows = limitedAllocations.value
  if (!rows.length) return {}
  const labels = rows.map(a => (team.value ? `${a.account} · ` : '') + displayName(a.modelId))
  return {
    tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' }, backgroundColor: '#ffffff', borderColor: '#e2e8f0', textStyle: { color: '#0f172a', fontSize: 12 } },
    legend: { top: 0, right: 0, itemWidth: 10, itemHeight: 10, textStyle: { color: '#64748b', fontSize: 12 } },
    grid: { top: 30, left: 10, right: 16, bottom: 8, containLabel: true },
    xAxis: { type: 'value', axisLabel: { color: '#64748b', fontSize: 11, formatter: axisCompact }, splitLine: { lineStyle: { color: '#f1f5f9', type: 'dashed' } } },
    yAxis: { type: 'category', inverse: true, data: labels, axisTick: { show: false }, axisLine: { lineStyle: { color: '#cbd5e1' } }, axisLabel: { color: '#334155', fontSize: 11, width: 130, overflow: 'truncate' } },
    series: [
      { name: '已用', type: 'bar', stack: 'q', barMaxWidth: 16, itemStyle: { color: '#2563eb' }, data: rows.map(a => a.spent) },
      { name: '预留', type: 'bar', stack: 'q', barMaxWidth: 16, itemStyle: { color: '#f59e0b' }, data: rows.map(a => a.reserved) },
      { name: '剩余可用', type: 'bar', stack: 'q', barMaxWidth: 16, itemStyle: { color: '#e2e8f0', borderRadius: [0, 3, 3, 0] }, data: rows.map(a => Math.max(0, a.limit - a.spent - a.reserved)) }
    ]
  }
})

const requestsChartOption = computed(() => {
  const rows = filteredRequests.value
  if (!rows.length) return {}
  return {
    tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' }, backgroundColor: '#ffffff', borderColor: '#e2e8f0', textStyle: { color: '#0f172a', fontSize: 12 } },
    legend: { top: 0, right: 0, itemWidth: 10, itemHeight: 10, textStyle: { color: '#64748b', fontSize: 12 } },
    grid: { top: 30, left: 10, right: 16, bottom: 8, containLabel: true },
    xAxis: { type: 'value', axisLabel: { color: '#64748b', fontSize: 11, formatter: axisCompact }, splitLine: { lineStyle: { color: '#f1f5f9', type: 'dashed' } } },
    yAxis: { type: 'category', inverse: true, data: rows.map(r => displayName(r.modelId)), axisTick: { show: false }, axisLine: { lineStyle: { color: '#cbd5e1' } }, axisLabel: { color: '#334155', fontSize: 11, width: 120, overflow: 'truncate' } },
    series: [
      { name: '已批准', type: 'bar', barMaxWidth: 14, itemStyle: { color: '#2563eb', borderRadius: [0, 3, 3, 0] }, data: rows.map(r => r.approvedTokens) },
      { name: '待审批', type: 'bar', barMaxWidth: 14, itemStyle: { color: '#f59e0b', borderRadius: [0, 3, 3, 0] }, data: rows.map(r => r.pendingTokens) }
    ]
  }
})
</script>

<style scoped>
.cc-insights-wrap {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
  color: #18181b;
}

.cc-panel {
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  background: #ffffff;
  overflow: hidden;
}

.cc-panel-topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 16px;
  min-height: 46px;
  padding: 0 20px;
  border-bottom: 1px solid #f0f2f5;
  background: #fcfcfd;
}

.cc-insights-wrap button {
  font: inherit;
  cursor: pointer;
}

.cc-insights-wrap button:focus-visible {
  outline: 2px solid #f97316;
  outline-offset: 2px;
  z-index: 1;
}

.view-switch {
  display: flex;
  align-items: stretch;
  gap: 20px;
  align-self: stretch;
}

.view-switch button {
  border: 0;
  border-bottom: 2px solid transparent;
  background: transparent;
  color: #71717a;
  padding: 11px 2px 9px;
  font-size: 13.5px;
  font-weight: 600;
}

.view-switch button[aria-pressed='true'] {
  border-bottom-color: #18181b;
  color: #18181b;
}

.cc-topbar-controls {
  display: flex;
  align-items: center;
  gap: 8px;
}

.cc-pill-switch {
  display: inline-flex;
  align-items: center;
  padding: 2px;
  border: 1px solid #e5e7eb;
  border-radius: 8px;
  background: #f4f4f5;
}

.cc-pill-switch button {
  border: 0;
  background: transparent;
  padding: 3px 10px;
  border-radius: 6px;
  color: #52525b;
  font-size: 12px;
  line-height: 1.5;
}

.cc-pill-switch button[aria-pressed='true'] {
  color: #18181b;
  background: #ffffff;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08);
  font-weight: 600;
}

/* 4-column CC-Switch KPI Strip */
.cc-metric-tabs {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  padding: 0 20px;
  border-bottom: 1px solid #eff1f5;
}

.cc-metric-tab {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  min-width: 0;
  padding: 18px 14px 16px;
  border: 0;
  border-bottom: 2px solid transparent;
  margin-bottom: -1px;
  background: transparent;
  text-align: left;
  transition: background-color 140ms ease, border-color 140ms ease;
}

.cc-metric-tab:first-child {
  padding-left: 4px;
}

.cc-metric-tab:hover {
  background: #fafafa;
}

.cc-metric-tab.active {
  border-bottom-color: #18181b;
}

.cc-metric-label {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12.5px;
  font-weight: 500;
  color: #71717a;
}

.cc-metric-val {
  font-size: clamp(22px, 2.2vw, 28px);
  line-height: 1.15;
  font-weight: 700;
  color: #18181b;
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.025em;
}

.cc-help-dot {
  display: inline-grid;
  place-items: center;
  width: 15px;
  height: 15px;
  border-radius: 999px;
  border: 1px solid #d4d4d8;
  color: #71717a;
  font-size: 10px;
  font-weight: 600;
  line-height: 1;
  cursor: help;
}

.cc-help-dot.sm {
  width: 14px;
  height: 14px;
  font-size: 9.5px;
}

/* Collapse chevron seated between KPI strip and chart */
.cc-chart-toggle-row {
  display: flex;
  justify-content: center;
  height: 0;
  position: relative;
  z-index: 2;
}

.cc-chart-toggle-btn {
  transform: translateY(-50%);
  width: 24px;
  height: 18px;
  border: 1px solid #e5e7eb;
  border-radius: 999px;
  background: #ffffff;
  color: #71717a;
  display: inline-grid;
  place-items: center;
  padding: 0;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.05);
}

.cc-chart-toggle-btn:hover {
  color: #18181b;
  border-color: #cbd5e1;
}

.cc-chevron {
  display: inline-block;
  font-size: 13px;
  line-height: 1;
  margin-top: -4px;
  transition: transform 160ms ease;
}

.cc-chevron.collapsed {
  transform: rotate(180deg);
  margin-top: 2px;
}

/* Daily bar chart area */
.cc-chart-area {
  padding: 16px 20px 14px;
}

.cc-chart-caption {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 14px;
  margin-bottom: 6px;
}

.cc-chart-title {
  font-size: 12.5px;
  font-weight: 600;
  color: #52525b;
}

.cc-chart-meta {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.cc-period-hint {
  font-size: 12px;
  color: #71717a;
  font-variant-numeric: tabular-nums;
}

.cc-active-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 2px 8px;
  border-radius: 999px;
  border: 1px solid #fed7aa;
  background: #fff7ed;
  color: #c2410c;
  font-size: 12px;
  font-weight: 500;
}

.cc-active-chip.compact {
  padding: 3px 9px;
}

.cc-chip-close {
  border: 0;
  background: transparent;
  color: inherit;
  padding: 0 1px;
  font-size: 13px;
  line-height: 1;
}

/* Bottom Logs / Providers / Models Panel */
.cc-logs-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 16px;
  padding: 10px 18px;
  border-bottom: 1px solid #eff1f5;
  background: #ffffff;
}

.cc-subtabs {
  display: flex;
  align-items: center;
  gap: 6px;
}

.cc-subtab {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 5px 10px;
  border: 0;
  border-radius: 7px;
  background: transparent;
  color: #71717a;
  font-size: 13px;
  font-weight: 500;
  transition: background-color 140ms ease, color 140ms ease;
}

.cc-subtab:hover {
  background: #f4f4f5;
  color: #18181b;
}

.cc-subtab.active {
  background: #f4f4f5;
  color: #18181b;
  font-weight: 600;
}

.cc-count-pill {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 22px;
  height: 18px;
  padding: 0 6px;
  border-radius: 999px;
  background: #e4e4e7;
  color: #52525b;
  font-size: 11px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.cc-subtab.active .cc-count-pill {
  background: #ffffff;
  color: #18181b;
  box-shadow: 0 1px 1px rgba(15, 23, 42, 0.06);
}

.cc-logs-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.cc-status-filter {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 8px;
  border: 1px solid #e5e7eb;
  border-radius: 7px;
  background: #ffffff;
  font-size: 12px;
  color: #52525b;
}

.cc-filter-prefix {
  color: #71717a;
  white-space: nowrap;
}

.cc-status-filter select {
  border: 0;
  background: transparent;
  color: #18181b;
  font: inherit;
  font-weight: 500;
  outline: none;
  cursor: pointer;
}

.cc-icon-btn {
  display: inline-grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border: 1px solid #e5e7eb;
  border-radius: 7px;
  background: #ffffff;
  color: #52525b;
}

.cc-icon-btn:hover {
  background: #f4f4f5;
  color: #18181b;
}

.cc-col-picker {
  display: grid;
  gap: 6px;
}

.cc-col-picker-title {
  font-size: 12px;
  font-weight: 600;
  color: #52525b;
  padding-bottom: 4px;
  border-bottom: 1px solid #f0f2f5;
}

.cc-col-option {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
  color: #18181b;
  cursor: pointer;
}

/* Crisp CC-Switch Table */
.cc-table-wrap {
  width: 100%;
  overflow-x: auto;
}

.cc-data-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
  color: #18181b;
  font-variant-numeric: tabular-nums;
}

.cc-data-table.loading {
  opacity: 0.65;
}

.cc-data-table thead th {
  padding: 10px 14px;
  background: #f8f9fb;
  border-bottom: 1px solid #eff1f5;
  text-align: left;
  font-size: 12px;
  font-weight: 500;
  color: #71717a;
  white-space: nowrap;
}

.cc-data-table thead th.num,
.cc-data-table tbody td.num {
  text-align: right;
}

.th-help {
  display: inline-flex;
  align-items: center;
  justify-content: flex-end;
  gap: 4px;
}

.cc-data-table tbody td {
  padding: 11px 14px;
  border-bottom: 1px solid #f3f4f6;
  white-space: nowrap;
  vertical-align: middle;
}

.cc-data-table tbody tr:last-child td {
  border-bottom: 0;
}

.cc-data-table tbody tr:hover td {
  background: #fafafa;
}

.cc-data-table.clickable tbody tr {
  cursor: pointer;
}

.cc-data-table tbody tr.is-error td {
  background: #fffbeb44;
}

.cc-data-table .mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  font-size: 12.5px;
}

.cc-data-table .muted {
  color: #52525b;
}

.cc-data-table .cost-cell {
  font-weight: 600;
  color: #18181b;
}

.cc-app-cell {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.cc-app-mark {
  display: inline-grid;
  place-items: center;
  width: 18px;
  height: 18px;
  border-radius: 5px;
  border: 1px solid transparent;
  font-size: 10.5px;
  font-weight: 700;
  flex-shrink: 0;
}

.cc-provider-inline {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.cc-provider-dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
  flex-shrink: 0;
}

.cc-provider-mini {
  display: inline-grid;
  place-items: center;
  min-width: 22px;
  height: 20px;
  padding: 0 5px;
  border-radius: 6px;
  border: 1px solid transparent;
  font-size: 10.5px;
  font-weight: 700;
}

.model-cell {
  max-width: 240px;
  overflow: hidden;
  text-overflow: ellipsis;
}

.model-text {
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  font-size: 12.5px;
  color: #18181b;
}

.cc-status-pill {
  display: inline-flex;
  align-items: center;
  margin-left: 6px;
  padding: 1px 6px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 500;
}

.cc-status-pill.danger {
  background: #fef2f2;
  color: #b91c1c;
  border: 1px solid #fecaca;
}

.cc-status-pill.muted {
  background: #f4f4f5;
  color: #71717a;
  border: 1px solid #e4e4e7;
}

.cc-table-state {
  padding: 28px 20px;
  text-align: center;
  font-size: 13px;
  color: #71717a;
}

.cc-table-state.error {
  color: #b91c1c;
}

.cc-pagination {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  padding: 10px 18px;
  border-top: 1px solid #f0f2f5;
  background: #fcfcfd;
  font-size: 12.5px;
  color: #71717a;
}

.cc-page-controls {
  display: flex;
  align-items: center;
  gap: 6px;
}

.cc-size-select {
  padding: 4px 8px;
  border: 1px solid #e5e7eb;
  border-radius: 6px;
  background: #ffffff;
  color: #18181b;
  font: inherit;
  font-size: 12px;
}

.cc-page-btn {
  padding: 4px 10px;
  border: 1px solid #e5e7eb;
  border-radius: 6px;
  background: #ffffff;
  color: #18181b;
  font-size: 12px;
}

.cc-page-btn:hover:not(:disabled) {
  background: #f4f4f5;
}

.cc-page-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

/* Allocation view styles */
.allocation-wrap {
  padding: 18px 20px;
}

.insights-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(0, 1fr);
  gap: clamp(18px, 3vw, 36px);
}

.insights-grid > div {
  min-width: 0;
}

.metric-title {
  display: flex;
  align-items: baseline;
  gap: 7px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}

.metric-title h2 {
  margin: 0;
  font-size: 15.5px;
  font-weight: 650;
  color: #18181b;
}

.metric-title small {
  color: #71717a;
  font-size: 12.5px;
}

.rank-section {
  padding-left: clamp(16px, 2.4vw, 32px);
  border-left: 1px solid #e5e7eb;
}

.allocation-list {
  padding: 0;
  list-style: none;
  margin: 12px 0 0;
  display: grid;
  gap: 11px;
  max-height: 220px;
  overflow: auto;
}

.rank-label {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 3px 12px;
  font-size: 13px;
}

.rank-label strong,
.request-row strong {
  font-variant-numeric: tabular-nums;
  font-weight: 600;
}

.track {
  display: flex;
  height: 6px;
  border-radius: 6px;
  overflow: hidden;
  margin-top: 5px;
  background: #eff1f5;
}

.track i {
  flex-shrink: 0;
  background: #0d8fa8;
}

.track .pending,
.track .reserve-key {
  background: #f59e0b;
}

.allocation-list small {
  display: block;
  margin: 4px 0 0;
  font-size: 12px;
  color: #71717a;
}

.allocation-empty {
  display: flex;
  align-items: center;
  gap: 13px;
  background: #f8fafc;
  border-left: 3px solid #0d8fa8;
  padding: 15px;
  margin: 18px 0 0;
  color: #0f172a;
}

.allocation-empty strong,
.allocation-empty small {
  display: block;
}

.allocation-empty small {
  margin-top: 4px;
  font-size: 12.5px;
  color: #71717a;
}

.pending-total {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px 20px;
  flex-wrap: wrap;
  margin-top: 18px;
  border-top: 1px solid #e5e7eb;
  padding-top: 14px;
}

.pending-total span,
.pending-total small {
  color: #71717a;
  font-size: 13px;
}

.pending-total strong {
  display: block;
  font-size: 22px;
  font-variant-numeric: tabular-nums;
}

.pending-total button {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 6px 0;
  color: #2563eb;
  background: transparent;
  border: 0;
  font-size: 13.5px;
}

.request-models {
  display: grid;
  gap: 14px;
  margin: 14px 0 0;
  max-height: 240px;
  overflow: auto;
}

.request-models h3 {
  font-size: 13px;
  line-height: 1.5;
  font-weight: 600;
  margin: 0 0 4px;
}

.request-row {
  display: grid;
  grid-template-columns: 3.4em minmax(24px, 1fr) var(--amount-width) var(--count-width);
  align-items: center;
  gap: 8px;
  font-size: 13px;
  line-height: 1.8;
}

.request-row strong,
.request-row small {
  text-align: right;
}

.request-row .track {
  margin: 0;
}

.request-row > span,
.request-row small {
  color: #71717a;
}

.empty-copy,
.insights-message {
  color: #71717a;
  padding: 20px;
  font-size: 13.5px;
}

@media (max-width: 960px) {
  .cc-metric-tabs {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .insights-grid {
    grid-template-columns: 1fr;
  }
  .rank-section {
    border: 0;
    border-top: 1px solid #e5e7eb;
    padding: 18px 0 0;
  }
}

@media (max-width: 560px) {
  .cc-metric-tabs {
    grid-template-columns: 1fr;
  }
}
</style>
