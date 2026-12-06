<template>
  <section class="action-page cc-surface">
    <header class="cc-page-header">
      <div class="cc-page-title-wrap">
        <span class="cc-page-icon" aria-hidden="true"><AppIcon name="Finished" :size="18" /></span>
        <div>
          <h2>助手操作确认</h2>
          <p>集中审阅智能体发起的业务写操作草稿、检测核对单与高影响确认记录</p>
        </div>
      </div>
    </header>
    <div v-if="reviewSessionId" id="creation-review" ref="reviewPanel" tabindex="-1" class="creation-review-panel" aria-label="原会话检测核对">
      <DetectionCreationReview :session-id="reviewSessionId" @changed="refreshKey++" />
    </div>
    <AgentActionList standalone :refresh-key="refreshKey" />
  </section>
</template>
<script setup>
import { computed, ref, nextTick, watch } from 'vue'
import { useRoute } from 'vue-router'
import AppIcon from '@/components/AppIcon.vue'
import AgentActionList from '@/components/chat/AgentActionList.vue'
import DetectionCreationReview from '@/components/chat/DetectionCreationReview.vue'
import { validReviewSession } from '@/utils/agentActions'
import '@/assets/cc-switch-hub.css'

const route = useRoute()
const reviewSessionId = computed(() => validReviewSession(route.query.sessionId) ? route.query.sessionId : '')
const reviewPanel = ref(null)
const refreshKey = ref(0)
watch([reviewSessionId,()=>route.hash], async () => {
  if(!reviewSessionId.value || route.hash!=='#creation-review')return
  await nextTick()
  reviewPanel.value?.focus({preventScroll:true})
  reviewPanel.value?.scrollIntoView({block:'nearest'})
}, {immediate:true,flush:'post'})
</script>
<style scoped>.action-page{max-width:var(--app-content-width);width:100%;margin:0 auto}.action-page>header{margin-bottom:20px}.action-page>header p{color:#68758b;font-size:15px}.creation-review-panel:focus{outline:none}.creation-review-panel:focus-visible{outline:2px solid var(--app-primary);outline-offset:3px}</style>
