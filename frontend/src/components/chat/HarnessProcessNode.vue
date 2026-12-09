<template>
  <div
    class="dsh-node"
    :class="{ 'is-open': expanded, 'dsh-reasoning-node': node.nodeType === 'reasoning', 'dsh-tool-node': node.nodeType === 'tool' }"
    :data-kind="node.kind"
    :data-status="node.status"
  >
    <div class="dsh-row-header">
      <button
        type="button"
        class="dsh-row"
        :class="{ 'is-running': node.running }"
        :data-expandable="expandable ? 'true' : undefined"
        :data-status="node.status"
        :aria-expanded="expandable ? String(expanded) : undefined"
        @click="handleToggle"
      >
        <span class="dsh-leading" aria-hidden="true">
          <AppIcon v-if="node.running" name="Refresh" :size="14" class="reply-process-spin" />
          <template v-else>
            <span class="dsh-icon-idle"><AppIcon :name="node.icon" :size="14" /></span>
            <span v-if="expandable" class="dsh-chevron-hover"><AppIcon name="ArrowDown" :size="13" /></span>
          </template>
        </span>
        <span class="dsh-row-content">
          <span class="dsh-title">{{ node.title }}</span>
          <template v-if="collapsedText">
            <span class="dsh-sep" aria-hidden="true" />
            <span
              class="dsh-summary process-step-desc"
              :class="{
                'is-streaming': node.nodeType === 'reasoning' && node.running,
                'is-underline': node.nodeType === 'tool' && node.underlineTarget && !node.errorPreview,
                'is-error': Boolean(node.errorPreview || node.status === 'failed')
              }"
              :title="collapsedText"
            >{{ collapsedText }}</span>
          </template>
        </span>
      </button>
      <span class="dsh-accessory">
        <span v-if="node.recovered" class="dsh-badge is-recovered">备用已响应</span>
        <span v-if="node.status === 'failed'" class="dsh-badge is-error">失败</span>
        <span v-else-if="node.status === 'unconfirmed'" class="dsh-badge">未确认</span>
        <span v-if="node.children?.length" class="dsh-subcall-count">×{{ node.children.length }}</span>
        <span v-if="node.durationText" class="dsh-duration">{{ node.durationText }}</span>
      </span>
    </div>

    <!-- ReasoningRow expanded body -->
    <div v-if="expanded && node.nodeType === 'reasoning'" class="dsh-think-body">
      <AgentMarkdown v-if="node.hasThinking" class="dsh-think-prose" :text="node.thinking" />
      <div class="dsh-think-meta">
        <span v-if="node.agent">助手 {{ node.agent }}</span>
        <span v-if="node.modelText">模型 {{ node.modelText }}</span>
        <span v-if="typeof node.firstContentMs === 'number'">首字 {{ node.firstContentMs }} ms</span>
        <span v-if="node.durationText">耗时 {{ node.durationText }}</span>
      </div>
    </div>

    <!-- ToolRow expanded IN / OUT ioCard -->
    <div v-if="expanded && node.nodeType === 'tool'" class="dsh-io-card">
      <header class="dsh-io-head">
        <div class="dsh-io-meta">
          <span class="dsh-io-tool-id">{{ node.name }}</span>
          <span v-if="node.agent">· {{ node.agent }}</span>
          <span>· {{ toolStatus(node.status) }}</span>
          <span v-if="node.durationText">· {{ node.durationText }}</span>
        </div>
        <div class="dsh-io-actions">
          <a v-if="traceHref" class="dsh-io-btn" :href="traceHref">轨迹</a>
          <button type="button" class="dsh-io-btn" :aria-label="copied ? '已复制调用记录' : '复制工具调用记录'" @click="copyTool">
            <AppIcon :name="copied ? 'Check' : 'DocumentCopy'" :size="12" />
            <span>{{ copied ? '已复制' : '复制' }}</span>
          </button>
        </div>
      </header>
      <div class="dsh-io-grid">
        <span class="dsh-io-label">输入</span>
        <pre class="dsh-io-value">{{ node.inputText || '无参数' }}</pre>
        <div class="dsh-io-divider" />
        <span class="dsh-io-label">输出</span>
        <pre class="dsh-io-value" :data-error="node.status === 'failed' ? 'true' : undefined">{{ node.outputText || (node.running ? '等待返回…' : toolStatus(node.status)) }}</pre>
      </div>
    </div>

    <!-- Recursive nested subcalls (SubCallList with >24 progressive disclosure) -->
    <ol v-if="node.children?.length" class="dsh-subcall-list">
      <li v-for="child in visibleChildren" :key="child.key">
        <HarnessProcessNode :node="child" :trace-href="traceHref" />
      </li>
      <li v-if="hiddenChildCount > 0">
        <button type="button" class="dsh-subcall-more" @click="showAllChildren = true">
          展开其余 {{ hiddenChildCount }} 项子调用
        </button>
      </li>
    </ol>
  </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import AgentMarkdown from './AgentMarkdown.vue'
import { INITIAL_VISIBLE_SUBCALLS, toolStatus } from '@/utils/toolExecution'

defineOptions({ name: 'HarnessProcessNode' })

const props = defineProps({
  node: { type: Object, required: true },
  traceHref: { type: String, default: '' }
})

const expanded = ref(Boolean(props.node.nodeType === 'reasoning' && props.node.running && props.node.hasThinking))
const showAllChildren = ref(false)
const copied = ref(false)

watch(
  () => [props.node.running, props.node.hasThinking],
  ([isRunning, hasThinking], [wasRunning]) => {
    if (props.node.nodeType === 'reasoning') {
      if (isRunning && hasThinking && !expanded.value) expanded.value = true
      else if (wasRunning && !isRunning) expanded.value = false
    }
  }
)

const expandable = computed(() => {
  if (props.node.nodeType === 'reasoning') {
    return Boolean(props.node.hasThinking || props.node.modelText)
  }
  return true
})

const collapsedText = computed(() => {
  if (props.node.nodeType === 'reasoning') {
    if (expanded.value && props.node.hasThinking) return ''
    return props.node.preview || (props.node.running ? '正在分析请求…' : '')
  }
  return props.node.errorPreview || props.node.target || ''
})

const visibleChildren = computed(() => {
  const list = props.node.children || []
  if (showAllChildren.value || list.length <= INITIAL_VISIBLE_SUBCALLS) return list
  return list.slice(0, INITIAL_VISIBLE_SUBCALLS)
})

const hiddenChildCount = computed(() => {
  const list = props.node.children || []
  return showAllChildren.value ? 0 : Math.max(0, list.length - INITIAL_VISIBLE_SUBCALLS)
})

function handleToggle() {
  if (!expandable.value) return
  expanded.value = !expanded.value
}

async function copyTool() {
  const t = props.node
  const content = [
    `${t.title} (${t.name})`,
    `状态: ${toolStatus(t.status)}`,
    t.id ? `调用编号: ${t.id}` : '',
    t.agent ? `执行助手: ${t.agent}` : '',
    t.durationText ? `耗时: ${t.durationText}` : '',
    t.inputText ? `输入:\n${t.inputText}` : '',
    t.outputText ? `输出:\n${t.outputText}` : ''
  ].filter(Boolean).join('\n')
  try {
    await navigator.clipboard.writeText(content)
    copied.value = true
    setTimeout(() => { copied.value = false }, 1800)
  } catch {
    copied.value = false
  }
}
</script>
