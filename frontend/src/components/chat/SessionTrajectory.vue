<template>
  <section class="session-trajectory" aria-label="会话轨迹">
    <div class="trajectory-toolbar">
      <label v-for="option in options" :key="option.key" class="trajectory-toggle">
        <input v-model="view[option.key]" type="checkbox" /><AppIcon :name="option.icon" :size="14" />{{ option.label }}
      </label>
      <span class="trajectory-count">{{ visibleRows.length }} / {{ rows.length }} 步</span>
      <label class="trajectory-search"><AppIcon name="Search" :size="14" /><input v-model="keyword" type="search" placeholder="搜索" aria-label="搜索轨迹" /></label>
    </div>

    <div v-if="rows.length" class="trajectory-map" role="group" aria-label="轨迹概览，点击色块定位">
      <div v-for="lane in lanes" :key="lane.key" class="trajectory-lane">
        <span class="trajectory-lane-name">{{ lane.label }}</span>
        <div class="trajectory-lane-track">
          <button v-for="block in blocks[lane.key]" :key="block.key" type="button" class="trajectory-block"
            :data-type="block.type" :data-status="block.status" :class="{ 'is-current': block.key === focused }"
            :style="{ left: block.left + '%', width: block.width + '%' }" :title="block.title" :aria-label="block.title" @click="locate(block.key)"></button>
        </div>
      </div>
    </div>

    <div ref="listRef" class="trajectory-list" tabindex="0" role="list" aria-label="轨迹步骤">
      <p v-if="loading && !rows.length" class="trajectory-empty">正在读取轨迹…</p>
      <p v-else-if="!rows.length" class="trajectory-empty">本会话暂无轨迹</p>
      <template v-for="(row, index) in visibleRows" :key="row.key">
        <div v-if="view.turns && (index === 0 || visibleRows[index - 1].turn !== row.turn)" class="trajectory-turn" role="presentation">第 {{ row.turn || 1 }} 轮</div>
        <div :id="'trajectory-' + row.key" class="trajectory-row" role="listitem" :data-type="row.type" :data-status="row.status"
          :class="{ 'is-open': expanded.has(row.key), 'is-current': row.key === focused, 'is-sub': row.sub }">
          <button type="button" class="trajectory-row-main" :aria-expanded="expanded.has(row.key)" @click="toggle(row.key)">
            <span class="trajectory-badge">{{ typeLabel[row.type] }}</span>
            <span v-if="row.type === 'tool'" class="trajectory-text is-mono">
              <strong class="trajectory-tool-name">{{ row.toolName }}</strong><span class="trajectory-tool-args">{{ ' ' + (expanded.has(row.key) ? row.callArgs : row.callArgsShort) }}</span><span class="trajectory-tool-arrow" aria-hidden="true"> → </span><span class="trajectory-tool-outcome" :class="{ 'is-error': row.outcomeError }">{{ row.outcomeText }}</span>
            </span>
            <span v-else class="trajectory-text" :class="{ 'is-mono': row.mono, 'is-muted': row.muted }">{{ row.text }}</span>
            <span v-if="row.status === 'failed' && row.type !== 'tool'" class="trajectory-flag">失败</span>
            <span v-if="view.duration && duration(row)" class="trajectory-time">{{ duration(row) }}</span>
          </button>
          <pre v-if="expanded.has(row.key) && row.thinkingSummary" class="dsh-think-body" style="white-space:pre-wrap;margin:4px 12px 8px 54px">{{ row.thinkingSummary }}</pre>
        </div>
      </template>
      <p v-if="failedRuns" class="trajectory-empty">{{ failedRuns }} 轮执行记录未读取<button type="button" @click="loadRuns(true)">重新读取</button></p>
    </div>
  </section>
</template>
<script setup>
import { computed, nextTick, reactive, ref, watch } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import { ToolExecutionReader } from '@/utils/toolExecution'
import { buildTrajectory, filterTrajectory, trajectoryRunIds, trajectoryTypeLabel as typeLabel, trajectoryDuration as duration } from '@/utils/sessionTrajectory'
import '@/assets/session-trajectory.css'

const props = defineProps({ sessionId: String, messages: { type: Array, default: () => [] } })
const options = [
  { key: 'duration', label: '时长', icon: 'Clock' },
  { key: 'turns', label: '轮次', icon: 'List' },
  { key: 'calls', label: '调用', icon: 'Operation' },
  { key: 'subCalls', label: '子调用', icon: 'Connection' }
]
const lanes = [{ key: 'input', label: '输入' }, { key: 'model', label: '模型' }, { key: 'tool', label: '工具' }]
const view = reactive({ duration: true, turns: false, calls: true, subCalls: true })
const keyword = ref(''), runs = ref({}), loading = ref(false), failedRuns = ref(0), focused = ref(''), listRef = ref(null)
const expanded = reactive(new Set())
let version = 0

async function loadRuns(force = false) {
  const current = ++version, ids = trajectoryRunIds(props.messages).filter(id => force || !runs.value[id]?.known || !runs.value[id]?.complete || runs.value[id]?.phase === 'RUNNING')
  if (!ids.length) { loading.value = false; return }
  loading.value = true
  const queue = [...ids]
  const worker = async () => {
    while (queue.length && current === version) {
      const id = queue.shift(), reader = new ToolExecutionReader({ onChange: state => { if (current === version) runs.value = { ...runs.value, [id]: state } } })
      reader.open(props.sessionId, id, false)
      try { await reader.read() } finally { reader.close() }
    }
  }
  await Promise.all([worker(), worker(), worker(), worker()])
  if (current !== version) return
  loading.value = false
  failedRuns.value = ids.filter(id => runs.value[id]?.error && !runs.value[id]?.denied).length
}
watch(() => props.sessionId, () => { version++; runs.value = {}; expanded.clear(); focused.value = ''; loadRuns() }, { immediate: true })
watch(() => trajectoryRunIds(props.messages).join(',') + ':' + props.messages.some(m => m?.streaming), () => loadRuns())

const rows = computed(() => buildTrajectory(props.messages, runs.value))
const visibleRows = computed(() => filterTrajectory(rows.value, { calls: view.calls, subCalls: view.subCalls, keyword: keyword.value }))
const blocks = computed(() => {
  const list = visibleRows.value, total = Math.max(list.length, 1), width = Math.max(100 / total * .82, .35)
  const result = { input: [], model: [], tool: [] }
  list.forEach((row, index) => {
    const lane = row.lane === 'context' ? 'model' : row.lane
    result[lane]?.push({ key: row.key, type: row.type, status: row.status, left: index / total * 100, width, title: typeLabel[row.type] + ' · ' + row.text.slice(0, 80) })
  })
  return result
})
function toggle(key) { expanded.has(key) ? expanded.delete(key) : expanded.add(key); focused.value = key }
async function locate(key) {
  focused.value = key
  await nextTick()
  const target = listRef.value?.querySelector('#' + CSS.escape('trajectory-' + key))
  target?.scrollIntoView({ block: 'center', behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth' })
}
</script>
