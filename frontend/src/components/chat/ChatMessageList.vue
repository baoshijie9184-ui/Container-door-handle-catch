<template>
  <div class="msg-list" ref="listRef">
    <!-- DeepSeek Harness EmptyHero -->
    <div v-if="messages.length === 0" class="msg-empty">
      <div class="dsh-hero-stack">
        <div class="dsh-hero-headline">
          <span class="dsh-hero-mark" aria-hidden="true">
            <AppIcon name="MagicStick" :size="22" />
          </span>
          <h2 class="empty-title">今天想处理什么任务？</h2>
        </div>
      </div>
    </div>

    <!-- 消息流 -->
    <template v-for="(item, idx) in messages" :key="item.id || `${item.role}-${item.createdAt}-${idx}`">
      <div
        class="msg-row"
        :data-message-key="buildChatMessageKey(item, idx)"
        :class="item.role === 'user' ? 'is-user' : 'is-assistant'"
      >
        <div class="msg-body">
          <ToolExecutionTimeline
            v-if="item.role === 'assistant' && (messageRunId(item) || item.executionEvents?.length || item.modelEvents?.length || item.streaming)"
            :key="JSON.stringify([sessionId, messageRunId(item) || idx])"
            :session-id="sessionId"
            :run-id="messageRunId(item)"
            :events="item.executionEvents || []"
            :model-events="item.modelEvents || []"
            :active="Boolean(item.streaming)"
            :execution-clock-status="item.executionClockStatus"
            :execution-source-wall-times="item.executionSourceWallTimes"
          />

          <!-- PendingAction 卡片 -->
          <ChatPendingActionCard
            v-if="item.messageType === 'PENDING_ACTION'"
            :message="item"
            :busy="confirmingActionIds.has(item.actionId)"
            @confirm="handleConfirm"
          />

          <AgentResultCards v-else-if="item.messageType === 'AGENT_CARDS'" :message="item" />

          <ChatBusinessCard
            v-else-if="item.messageType === 'BUSINESS_CARD'"
            :message="item"
            @send="emit('send', $event)"
          />

          <!-- 消息正文 -->
          <div
            v-else-if="item.role === 'user' || hasVisibleAssistantContent(item)"
            class="msg-bubble"
            :class="item.role"
          >
            <AgentMarkdown
              v-if="splitFileReferences(messageBodyContent(item.content), item.role).text"
              class="msg-content"
              :text="splitFileReferences(messageBodyContent(item.content), item.role).text"
            />
            <ChatFileReferences
              v-if="splitFileReferences(item.content, item.role).ids.length"
              :session-id="sessionId"
              :ids="splitFileReferences(item.content, item.role).ids"
            />
            <div v-if="messageSourceText(item.content)" class="msg-source-strip">
              <span class="msg-source-label">来源</span>
              <span class="msg-source-chip">{{ messageSourceText(item.content) }}</span>
            </div>
          </div>

          <!-- 运行态尾栏 / 已完成轮次操作尾栏 (DeepSeek Harness RunningStatus / TurnTailNodeView) -->
          <div v-if="item.role === 'assistant' && item.streaming" class="dsh-running-tail" role="status" aria-live="polite">
            <span class="dsh-running-dot" aria-hidden="true" />
            <span>{{ item.content && !item.statusPlaceholder ? '正在输出回答…' : '深度处理中…' }}</span>
          </div>

          <div
            v-else-if="item.role === 'user'"
            class="dsh-turn-tail dsh-user-actions"
          >
            <span v-if="item.createdAt" class="dsh-turn-time">{{ formatTime(item.createdAt) }}</span>
            <button
              v-if="item.content"
              type="button"
              class="dsh-action-btn"
              :aria-label="copiedKey === buildChatMessageKey(item, idx) ? '已复制消息' : '复制消息'"
              :title="copiedKey === buildChatMessageKey(item, idx) ? '已复制' : '复制'"
              @click="copyMessage(item, idx)"
            >
              <AppIcon :name="copiedKey === buildChatMessageKey(item, idx) ? 'Check' : 'DocumentCopy'" :size="14" />
            </button>
          </div>

          <div
            v-else-if="!item.streaming && (plainCopyText(item) || messageRunId(item) || item.createdAt)"
            class="dsh-turn-tail"
          >
            <button
              v-if="plainCopyText(item)"
              type="button"
              class="dsh-action-btn"
              :aria-label="copiedKey === buildChatMessageKey(item, idx) ? '已复制正文' : '复制正文'"
              :title="copiedKey === buildChatMessageKey(item, idx) ? '已复制' : '复制'"
              @click="copyMessage(item, idx)"
            >
              <AppIcon :name="copiedKey === buildChatMessageKey(item, idx) ? 'Check' : 'DocumentCopy'" :size="14" />
            </button>
            <a
              v-if="messageRunId(item)"
              class="dsh-action-btn"
              :href="`#/agent/trace?runId=${encodeURIComponent(messageRunId(item))}`"
              title="查看本轮执行轨迹"
            >
              <AppIcon name="Connection" :size="13" />
              <span>轨迹</span>
            </a>
            <span v-if="item.createdAt" class="dsh-turn-time">{{ formatTime(item.createdAt) }}</span>
          </div>
        </div>
      </div>
    </template>

    <!-- 独立等待态（非流式兜底） -->
    <div v-if="loading && messages.length > 0 && !messages.some(m => m.streaming)" class="msg-row is-assistant">
      <div class="msg-body">
        <div class="dsh-running-tail" role="status" aria-live="polite">
          <span class="dsh-running-dot" aria-hidden="true" />
          <span>深度处理中…</span>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { onUnmounted, ref } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import ChatBusinessCard from './ChatBusinessCard.vue'
import AgentMarkdown from './AgentMarkdown.vue'
import ChatFileReferences from './ChatFileReferences.vue'
import { splitFileReferences } from '@/utils/chatFileReferences'
import { beijingClock } from '@/utils/beijingTime'
import AgentResultCards from './AgentResultCards.vue'
import ChatPendingActionCard from './ChatPendingActionCard.vue'
import { buildChatMessageKey } from '@/utils/chatMessageNavigation'
import { parseAgentCardEnvelope } from '@/utils/agentCards'
import { messageRunId } from '@/utils/toolExecution'
import ToolExecutionTimeline from './ToolExecutionTimeline.vue'

defineProps({
  sessionId: String,
  messages: { type: Array, default: () => [] },
  loading: { type: Boolean, default: false },
  confirmingActionIds: { type: Object, default: () => new Set() }
})

const emit = defineEmits(['confirm', 'send'])

const listRef = ref(null)
const copiedKey = ref('')
let highlightTimer = null
let copyTimer = null

const locateMessage = (key) => {
  const target = Array.from(listRef.value?.querySelectorAll('[data-message-key]') || [])
    .find(element => element.dataset.messageKey === key)
  if (!target) return false
  const reducedMotion = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches
  target.scrollIntoView({ behavior: reducedMotion ? 'auto' : 'smooth', block: 'center' })
  if (highlightTimer) window.clearTimeout(highlightTimer)
  listRef.value?.querySelector('.question-locate-highlight')?.classList.remove('question-locate-highlight')
  target.classList.add('question-locate-highlight')
  highlightTimer = window.setTimeout(() => {
    target.classList.remove('question-locate-highlight')
    highlightTimer = null
  }, 1500)
  return true
}

defineExpose({ locateMessage })
onUnmounted(() => {
  if (highlightTimer) window.clearTimeout(highlightTimer)
  if (copyTimer) window.clearTimeout(copyTimer)
})

const handleConfirm = (actionId, confirmed) => {
  emit('confirm', actionId, confirmed)
}

const SOURCE_PATTERN = /(?:^|\n)\s*来源[:：]\s*(.+?)\s*$/

const messageSourceText = (content) => {
  const match = String(content || '').match(SOURCE_PATTERN)
  return match ? match[1].trim() : ''
}

const messageBodyContent = (content) => {
  return String(content || '').replace(SOURCE_PATTERN, '').trimEnd()
}

function hasVisibleAssistantContent(item) {
  if (!item || item.statusPlaceholder) return false
  const split = splitFileReferences(messageBodyContent(item.content), item.role)
  return Boolean(split.text.trim() || split.ids.length || messageSourceText(item.content))
}

function plainCopyText(item) {
  if (!item || item.statusPlaceholder) return ''
  if (item.messageType === 'AGENT_CARDS') {
    return parseAgentCardEnvelope(item.content)?.text || ''
  }
  if (item.messageType === 'PENDING_ACTION' || item.messageType === 'BUSINESS_CARD') return ''
  return splitFileReferences(messageBodyContent(item.content), item.role).text.trim()
}

async function copyMessage(item, idx) {
  const text = item.role === 'user'
    ? splitFileReferences(String(item.content || ''), 'user').text.trim()
    : plainCopyText(item)
  if (!text) return
  try {
    await navigator.clipboard.writeText(text)
    copiedKey.value = buildChatMessageKey(item, idx)
    if (copyTimer) window.clearTimeout(copyTimer)
    copyTimer = window.setTimeout(() => { copiedKey.value = '' }, 1800)
  } catch {
    copiedKey.value = ''
  }
}

const formatTime = beijingClock
</script>

<style scoped>
.msg-list {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
  max-width: 100%;
}

/* ── DeepSeek Harness EmptyHero ── */
.msg-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-height: 300px;
  padding: 40px 16px 24px;
  text-align: center;
}

.dsh-hero-stack {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  max-width: 680px;
}

.dsh-hero-headline {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: center;
  gap: 10px;
}

.dsh-hero-mark {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  border-radius: 10px;
  background: #f3f5f8;
  color: #0f1115;
}

.empty-title {
  margin: 0;
  font-size: 24px;
  line-height: 32px;
  font-weight: 500;
  letter-spacing: -0.02em;
  color: #0f1115;
}

@media (max-width: 540px) {
  .msg-empty { min-height: 220px; padding-top: 16px; }
  .empty-title { font-size: 20px; line-height: 28px; }
}

/* ── 消息行 ── */
.msg-row {
  display: flex;
  padding: 0;
  min-width: 0;
  max-width: 100%;
  animation: msg-in 0.16s ease-out both;
}

.msg-row.question-locate-highlight {
  border-radius: 16px;
  outline: 2px solid rgba(65, 118, 230, 0.38);
  outline-offset: 4px;
  background: rgba(65, 118, 230, 0.06);
  transition: background-color 0.25s ease, outline-color 0.25s ease;
}

@keyframes msg-in {
  from {
    opacity: 0;
    transform: translateY(2px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

@media (prefers-reduced-motion: reduce) {
  .msg-row { animation: none; }
  .msg-row.question-locate-highlight { transition: none; }
}

.is-user { justify-content: flex-end; }
.is-assistant { justify-content: flex-start; }

.msg-body {
  flex: 1 1 0%;
  width: 0;
  max-width: 100%;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.is-user .msg-body { align-items: flex-end; }
.is-assistant .msg-body { align-items: flex-start; }

/* DeepSeek Harness UserMessageBubble vs unboxed AssistantMarkdown */
.msg-bubble {
  min-width: 0;
  max-width: 100%;
  box-sizing: border-box;
  font-size: 14.5px;
  line-height: 1.72;
  overflow-wrap: anywhere;
}

.msg-bubble.assistant {
  width: 100%;
  padding: 2px 0;
  background: transparent;
  color: #0f1115;
  border-radius: 0;
  box-shadow: none;
}

.msg-bubble.user {
  max-width: min(84%, 560px);
  padding: 10px 16px;
  border-radius: 20px;
  background: var(--dsw-specific-bubble, #f3f4f6);
  color: #0f1115;
  line-height: 22px;
  box-shadow: none;
}

.msg-content {
  word-break: break-word;
}

.msg-source-strip {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  margin-top: 9px;
  padding-top: 8px;
  border-top: 1px solid rgba(15, 23, 42, 0.07);
}

.msg-source-label {
  color: #7e848e;
  font-size: 11.5px;
  font-weight: 500;
}

.msg-source-chip {
  padding: 1px 8px;
  border: 1px solid rgba(15, 23, 42, 0.08);
  border-radius: 999px;
  background: #f8f9fb;
  color: #525862;
  font-size: 11.5px;
  font-weight: 500;
}
</style>
