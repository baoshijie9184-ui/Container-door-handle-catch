<template>
  <section class="totals" aria-label="模型用量汇总" :aria-busy="loading">
    <div class="period">
      <div role="group" aria-label="统计周期">
        <button v-for="n in [7,30]" :key="n" type="button" :aria-pressed="days === n" @click="days = n">近 {{ n }} 天</button>
      </div>
      <span v-if="report">{{ report.startDate }} 至 {{ report.endDate }}（北京时间）</span>
    </div>
    <p v-if="loading" role="status">正在读取用量…</p>
    <p v-else-if="failed" role="alert">暂时无法读取用量，请刷新重试。</p>
    <dl v-else-if="report">
      <div><dt>Token 总量</dt><dd>{{ report.tokens.toLocaleString('zh-CN') }}</dd></div>
      <div><dt>已结算调用次数</dt><dd>{{ report.calls.toLocaleString('zh-CN') }}</dd></div>
    </dl>
  </section>
</template>

<script setup>
import { ref, watch } from 'vue'
import { captureAccountRequest } from '../api/request'
import { useAccountOperationScope } from '../composables/useAccountOperationScope'
import { useUserStore } from '../stores/user'
import { readModelInsights } from '../utils/modelQuotaInsights'

const props = defineProps({ scope: { type: String, required: true } })
const emit = defineEmits(['loading'])
const user = useUserStore()
const days = ref(7), report = ref(null), failed = ref(false), loading = ref(false)
function reset() {
  report.value = null
  failed.value = false
  loading.value = false
  emit('loading', false)
}
const reads = useAccountOperationScope(reset).channel()
async function load() {
  const token = reads.begin()
  reset()
  if (!user.isAuthenticated) return
  const params = { scope: props.scope, days: days.value }
  loading.value = true
  emit('loading', true)
  try {
    const response = await captureAccountRequest().get('/api/agent/model-quotas/analytics', { params, signal: token.signal })
    if (response.data?.code !== 200) throw new Error('用量读取失败')
    if (reads.current(token)) report.value = readModelInsights(response.data.data, params.scope, params.days)
  } catch {
    if (reads.current(token)) failed.value = true
  } finally {
    if (reads.current(token)) {
      loading.value = false
      emit('loading', false)
    }
  }
}
watch(() => [props.scope, days.value, user.accountContext, user.accountEpoch, user.username, user.role, user.identity?.userId, user.isAuthenticated], load, { immediate: true })
defineExpose({ load })
</script>

<style scoped>
.totals { padding:clamp(14px,3vw,26px); background:var(--app-surface,#fff); border:1px solid var(--app-border,#e5e7eb); border-radius:12px; }
.period,.period div { display:flex; align-items:center; flex-wrap:wrap; gap:10px; }
.period { justify-content:space-between; font-size:13px; color:var(--app-text-secondary,#52525b); }
button { font:inherit; color:inherit; background:transparent; border:1px solid var(--app-border,#ddd); padding:9px 14px; border-radius:8px; cursor:pointer; }
button[aria-pressed=true] { background:#fff7ed; color:#9a3412; border-color:#fdba74; font-weight:600; }
dl { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(100%,270px),1fr)); gap:24px; margin:24px 0 0; padding-top:24px; border-top:1px solid var(--app-border,#eee); }
dt { font-size:14px; color:var(--app-text-secondary,#52525b); }
dd { margin:6px 0 0; font-size:clamp(24px,3vw,34px); font-weight:600; font-variant-numeric:tabular-nums; overflow-wrap:anywhere; }
</style>
