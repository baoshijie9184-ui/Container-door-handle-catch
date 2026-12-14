<template>
  <div class="operation-page llm-management cc-usage-page cc-surface">
    <header class="cc-usage-header">
      <div class="cc-usage-title-wrap">
        <span class="cc-usage-icon" aria-hidden="true"><AppIcon name="DataAnalysis" :size="18" /></span>
        <div>
          <h1>{{ supervisor ? '团队用量' : '我的用量' }}</h1>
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

    <ModelQuotaInsights :scope="listScope" @loading="refreshing = $event" ref="insights" />
  </div>
</template>

<script setup>
import { computed, ref } from 'vue'
import { useUserStore } from '../stores/user'
import AppIcon from '../components/AppIcon.vue'
import ModelQuotaInsights from '../components/ModelQuotaInsights.vue'
import '../assets/quality-operations.css'
import '../assets/cc-switch-hub.css'

const user = useUserStore()
const supervisor = computed(() => ['SUPERVISOR', 'ADMIN'].includes(user.role))
const listScope = computed(() => (supervisor.value ? 'team' : 'mine'))

const insights = ref(null)
const refreshing = ref(false)
function refresh() { insights.value?.load() }
</script>

<style scoped>
.cc-usage-page { display:flex; flex-direction:column; gap:16px; }
.cc-usage-header { display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:12px 16px; padding:16px 20px; background:#ffffff; border:1px solid #e5e7eb; border-radius:12px; }
.cc-usage-title-wrap { display:flex; align-items:center; gap:12px; min-width:0; }
.cc-usage-icon { display:inline-grid; place-items:center; width:36px; height:36px; border-radius:10px; background:#fff7ed; border:1px solid #fed7aa; color:#ea580c; flex-shrink:0; }
.cc-usage-title-wrap h1 { margin:0; font-size:18px; font-weight:700; color:#18181b; letter-spacing:-0.015em; }
.cc-usage-title-wrap p { margin:2px 0 0; font-size:12.5px; color:#71717a; }
.cc-usage-actions { display:flex; align-items:center; flex-wrap:wrap; gap:8px; }
</style>
