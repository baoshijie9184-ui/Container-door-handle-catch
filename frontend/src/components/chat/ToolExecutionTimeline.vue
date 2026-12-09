<template>
  <section v-if="hasProcessContent" ref="root" class="reply-process" :class="{ 'is-open': open, 'is-active': active }">
    <div class="reply-process-header-wrap">
      <button type="button" class="reply-process-heading" :aria-expanded="open" :aria-controls="bodyId" @click="toggle">
        <AppIcon v-if="active" name="Refresh" :size="13" class="reply-process-spin" />
        <span class="reply-process-title">{{ heading }}</span>
        <span v-if="!open && turnMeta.summaryText" class="reply-process-meta">{{ turnMeta.summaryText }}</span>
        <AppIcon name="ArrowDown" :size="13" class="reply-process-chevron" />
        <small v-if="executionClockStatus === 'UNRESOLVED'" :title="executionClockHint(executionClockStatus, executionSourceWallTimes)">历史关联时区未确认</small>
        <a v-else-if="traceHref && !active" class="reply-process-trace-link" :href="traceHref" @click.stop>查看轨迹</a>
      </button>
    </div>

    <div v-show="open" :id="bodyId" class="reply-process-body">
      <ol v-if="treeNodes.length" class="reply-process-steps">
        <li v-for="node in treeNodes" :key="node.key">
          <HarnessProcessNode :node="node" :trace-href="traceHref" />
        </li>
      </ol>

      <div v-if="!active && hasUsagePills" class="dsh-stats-strip" aria-label="本轮调用统计">
        <span v-if="usageStats.modelId" class="dsh-stat-pill">{{ usageStats.modelId }}</span>
        <span v-if="usageStats.totalTokens !== null" class="dsh-stat-pill">
          用量 {{ usageStats.totalTokens.toLocaleString('zh-CN') }} tok（输入 {{ usageStats.inputTokens }} / 输出 {{ usageStats.outputTokens }}）
        </span>
        <span v-if="typeof usageStats.firstContentMs === 'number'" class="dsh-stat-pill">首字 {{ usageStats.firstContentMs }} ms</span>
      </div>

      <p v-if="!treeNodes.length && !saved.error" class="tool-execution-notice">{{ !saved.known || active ? '正在分析请求…' : '本轮未记录模型或工具调用' }}</p>
      <button v-if="saved.known && !saved.complete && !saved.error" type="button" class="tool-execution-reload" @click="reader?.read()">继续读取记录</button>
      <p v-if="saved.truncated" class="tool-execution-notice">当前仅展示近期记录</p>
      <p v-if="saved.error" class="tool-execution-notice" role="status">{{ saved.error }}<button v-if="!saved.denied" type="button" class="tool-execution-reload" @click="reader?.read()">重新读取</button></p>
    </div>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import HarnessProcessNode from './HarnessProcessNode.vue'
import {
  ToolExecutionReader,
  toolRows,
  mergeModelEvents,
  modelRouteRows,
  executionClockHint,
  processHeading,
  processDuration,
  buildHarnessProcessTree,
  buildHarnessTurnMeta,
  deriveTurnUsageStats
} from '@/utils/toolExecution'
import '@/assets/tool-execution.css'

const props = defineProps({
  sessionId: String,
  runId: String,
  events: { type: Array, default: () => [] },
  modelEvents: { type: Array, default: () => [] },
  active: Boolean,
  executionClockStatus: String,
  executionSourceWallTimes: Object
})

const saved = ref({ events: [], models: [], modelCompletions: [], known: false, complete: true })
const open = ref(props.active)
const now = ref(Date.now())
const bodyId = 'reply-process-' + Math.random().toString(36).slice(2, 10)
const mountedAt = Date.now()
let reader, ticker, observer
const root = ref(null)

onMounted(() => {
  if (props.active || !props.runId || typeof IntersectionObserver === 'undefined' || !root.value) return
  observer = new IntersectionObserver(entries => {
    if (entries.some(entry => entry.isIntersecting)) {
      observer?.disconnect()
      observer = null
      if (!saved.value.known && !saved.value.denied) reader?.read()
    }
  }, { rootMargin: '200px' })
  observer.observe(root.value)
})

watch(
  () => [props.sessionId, props.runId],
  () => {
    reader?.close()
    reader = new ToolExecutionReader({ onChange: value => { saved.value = value } })
    saved.value = reader.open(props.sessionId, props.runId, props.active)
  },
  { immediate: true }
)

watch(
  () => props.active,
  value => {
    reader?.setActive(value)
    open.value = value
    tick(value)
  },
  { immediate: true }
)

function tick(value) {
  clearInterval(ticker)
  ticker = value ? setInterval(() => { now.value = Date.now() }, 1000) : null
  now.value = Date.now()
}

onBeforeUnmount(() => {
  reader?.close()
  clearInterval(ticker)
  observer?.disconnect()
})

const rows = computed(() => saved.value.denied ? [] : toolRows([...(saved.value.events || []), ...props.events]))
const displayRows = computed(() => rows.value.map(tool => !props.active && ['calling', 'awaiting-result'].includes(tool.status) ? { ...tool, status: 'unconfirmed' } : tool))
const phase = computed(() => props.active ? 'RUNNING' : saved.value.phase || 'finished')
const mergedModels = computed(() => saved.value.denied ? [] : mergeModelEvents(saved.value.models, props.modelEvents))
const routes = computed(() => saved.value.denied ? [] : modelRouteRows(mergedModels.value, phase.value))
const treeNodes = computed(() => buildHarnessProcessTree(routes.value, displayRows.value, { active: props.active }))
const turnMeta = computed(() => buildHarnessTurnMeta(treeNodes.value, displayRows.value, routes.value))
const hasProcessContent = computed(() => Boolean(rows.value.length || routes.value.length || props.runId || props.active))

const elapsed = computed(() => {
  const recorded = processDuration(saved.value.startedAt, props.active ? '' : saved.value.endedAt, now.value)
  return recorded ?? (props.active ? now.value - mountedAt : null)
})

const heading = computed(() => processHeading(phase.value, props.active, elapsed.value))
const usageStats = computed(() => deriveTurnUsageStats(saved.value, routes.value, displayRows.value, elapsed.value))
const hasUsagePills = computed(() => Boolean(usageStats.value.modelId || usageStats.value.totalTokens !== null || typeof usageStats.value.firstContentMs === 'number'))
const traceHref = computed(() => props.runId ? `#/agent/trace?runId=${encodeURIComponent(props.runId)}` : '')

function toggle() {
  open.value = !open.value
  if (open.value && props.runId && !saved.value.denied && (!saved.value.known || !saved.value.complete || saved.value.phase === 'RUNNING')) {
    reader?.read()
  }
}
</script>
