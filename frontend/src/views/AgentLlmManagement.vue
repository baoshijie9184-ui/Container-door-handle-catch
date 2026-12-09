<template>
  <div class="operation-page llm-management cc-usage-page cc-surface">
    <header class="cc-usage-header">
      <div class="cc-usage-title-wrap">
        <span class="cc-usage-icon" aria-hidden="true"><AppIcon name="DataAnalysis" :size="18" /></span>
        <div>
          <h1>{{ supervisor ? '用量统计' : '我的用量' }}</h1>
        </div>
      </div>
      <div class="cc-usage-actions">
        <router-link v-if="supervisor && user.capabilities?.agentModelConfig === true" to="/agent/model-config" class="cc-btn">
          <AppIcon name="Key" :size="14" />
          <span>供应商</span>
        </router-link>
        <button type="button" class="cc-btn" :disabled="refreshing" @click="refresh">
          <AppIcon name="Refresh" :size="14" />
          <span>{{ refreshing ? '同步中…' : '刷新统计' }}</span>
        </button>
      </div>
    </header>

    <div class="cc-usage-filterbar" role="region" aria-label="按供应商筛选用量">
      <div class="cc-provider-pills" role="group" aria-label="按供应商筛选模型">
        <button type="button" class="cc-pill-btn" :class="{ active: providerFilter === 'all' }" :aria-pressed="providerFilter === 'all'" @click="providerFilter = 'all'">全部</button>
        <button
          v-for="p in ccProviders"
          :key="p.key"
          type="button"
          class="cc-pill-btn"
          :class="{ active: providerFilter === p.key }"
          :aria-pressed="providerFilter === p.key"
          @click="providerFilter = p.key"
        >
          <span class="cc-provider-badge" :style="{ color: p.color, background: p.bg, borderColor: p.border }">{{ p.code }}</span>
          <span>{{ p.shortLabel }}</span>
        </button>
      </div>
    </div>

    <ModelQuotaInsights
      ref="insights"
      :scope="listScope"
      :provider="providerFilter"
      @reset-provider="providerFilter = 'all'"
    />
  </div>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { captureAccountRequest } from '../api/request'
import { useUserStore } from '../stores/user'
import { useAccountOperationScope } from '../composables/useAccountOperationScope'
import AppIcon from '../components/AppIcon.vue'
import ModelQuotaInsights from '../components/ModelQuotaInsights.vue'
import { CC_PROVIDER_ORDER, CC_PROVIDERS, providerKeyFromModelId, providerMeta } from '../utils/ccSwitchProviders'
import '../assets/quality-operations.css'
import '../assets/cc-switch-hub.css'

const request = captureAccountRequest()
const user = useUserStore()
const supervisor = computed(() => ['SUPERVISOR', 'ADMIN'].includes(user.role))
const listScope = computed(() => (supervisor.value ? 'team' : 'mine'))

const insights = ref(null)
const providerFilter = ref('all')
const catalogModels = ref([])
const refreshing = ref(false)

const scope = useAccountOperationScope(() => {
  catalogModels.value = []
  providerFilter.value = 'all'
  refreshing.value = false
})
const catalogRead = scope.channel()

const ccProviders = computed(() => {
  const seen = new Set(CC_PROVIDER_ORDER)
  const list = CC_PROVIDER_ORDER.map(key => CC_PROVIDERS[key])
  for (const row of catalogModels.value) {
    const key = providerKeyFromModelId(row.id || row.modelId)
    if (key && key !== 'other' && !seen.has(key)) {
      seen.add(key)
      list.push(providerMeta(key))
    }
  }
  return list
})

async function loadCatalogProviders() {
  const token = catalogRead.begin()
  try {
    const res = await request.get('/agui/models', { signal: token.signal })
    if (catalogRead.current(token) && Array.isArray(res.data?.models)) {
      catalogModels.value = res.data.models
    }
  } catch {
    // Provider filter pills fall back cleanly to built-in providers.
  }
}

async function refresh() {
  if (refreshing.value) return
  refreshing.value = true
  try {
    await Promise.allSettled([loadCatalogProviders(), insights.value?.load()])
  } finally {
    refreshing.value = false
  }
}

onMounted(refresh)
watch(
  () => JSON.stringify([user.username, user.role, user.identity?.userId, user.isAuthenticated]),
  () => {
    if (user.isAuthenticated) refresh()
  }
)
</script>

<style scoped>
.cc-usage-page { display:flex; flex-direction:column; gap:16px; }
.cc-usage-header { display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:12px 16px; padding:16px 20px; background:#ffffff; border:1px solid #e5e7eb; border-radius:12px; }
.cc-usage-title-wrap { display:flex; align-items:center; gap:12px; min-width:0; }
.cc-usage-icon { display:inline-grid; place-items:center; width:36px; height:36px; border-radius:10px; background:#fff7ed; border:1px solid #fed7aa; color:#ea580c; flex-shrink:0; }
.cc-usage-title-wrap h1 { margin:0; font-size:18px; font-weight:700; color:#18181b; letter-spacing:-0.015em; }
.cc-usage-title-wrap p { margin:2px 0 0; font-size:12.5px; color:#71717a; }
.cc-usage-actions { display:flex; align-items:center; flex-wrap:wrap; gap:8px; }
.cc-usage-filterbar { display:flex; align-items:center; justify-content:space-between; flex-wrap:nowrap; gap:10px 14px; min-width:0; }
.cc-provider-pills { display:flex; align-items:center; flex-wrap:nowrap; gap:4px; padding:3px; border:1px solid #e5e7eb; border-radius:10px; background:#ffffff; max-width:100%; overflow-x:auto; scrollbar-width:none; }
.cc-provider-pills::-webkit-scrollbar { display:none; }
.cc-pill-btn { display:inline-flex; align-items:center; gap:5px; padding:4px 10px; border:0; border-radius:7px; background:transparent; color:#52525b; font:inherit; font-size:12.5px; font-weight:500; white-space:nowrap; cursor:pointer; transition:background-color 140ms ease, color 140ms ease; }
.cc-pill-btn:hover { background:#f4f4f5; color:#18181b; }
.cc-pill-btn.active { background:#e8eaef; color:#18181b; font-weight:600; }
</style>
