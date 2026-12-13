<template>
  <section v-if="current" class="inline-question-anchor" aria-label="智能助手补充提问">
    <div class="inline-question-card" :class="{ 'is-collapsed': collapsed }" :aria-busy="busy">
      <header class="iq-header">
        <span class="iq-badge" aria-hidden="true">?</span>
        <div class="iq-title" :title="questionText">{{ questionText }}</div>
        <div class="iq-controls">
          <div v-if="questions.length > 1" class="iq-pager" aria-label="切换问题">
            <button type="button" class="iq-icon-btn" :disabled="index <= 0" aria-label="上一个问题" @click="index--">←</button>
            <span class="iq-pager-count">{{ index + 1 }}/{{ questions.length }}</span>
            <button type="button" class="iq-icon-btn" :disabled="index >= questions.length - 1" aria-label="下一个问题" @click="index++">→</button>
          </div>
          <button type="button" class="iq-icon-btn" :aria-expanded="!collapsed" :aria-label="collapsed ? '展开问题' : '折叠问题'" @click="collapsed = !collapsed">
            <AppIcon :name="collapsed ? 'ArrowUp' : 'ArrowDown'" :size="14" />
          </button>
          <button type="button" class="iq-icon-btn" :disabled="busy" aria-label="跳过此问题" title="跳过此问题" @click="skip">
            <AppIcon name="Close" :size="14" />
          </button>
        </div>
      </header>

      <form v-if="!collapsed" class="iq-body" @submit.prevent="submit">
        <div v-if="type === 'SINGLE' || type === 'MULTIPLE'" class="iq-options" :role="type === 'SINGLE' ? 'radiogroup' : 'group'" :aria-label="type === 'SINGLE' ? '选择一项' : '选择一项或多项'">
          <button
            v-for="(opt, optIdx) in parsedOptions"
            :key="opt.raw"
            type="button"
            class="iq-option"
            :class="{ 'is-selected': isSelected(opt.raw), 'is-recommended': opt.recommended }"
            :disabled="busy"
            :aria-pressed="isSelected(opt.raw)"
            @click="choose(opt.raw)"
            @dblclick="chooseAndSubmit(opt.raw)"
          >
            <span class="iq-option-num">{{ optIdx + 1 }}</span>
            <span v-if="opt.recommended" class="iq-rec-tag">推荐</span>
            <span class="iq-option-label">{{ opt.label }}</span>
            <AppIcon v-if="isSelected(opt.raw)" name="Check" :size="14" class="iq-option-check" />
          </button>

          <button
            type="button"
            class="iq-option iq-option-other"
            :class="{ 'is-selected': isCustomActive }"
            :disabled="busy"
            :aria-pressed="isCustomActive"
            @click="toggleCustom"
          >
            <span class="iq-option-num">{{ parsedOptions.length + 1 }}</span>
            <span class="iq-option-label">其他（请写出你的答案）</span>
            <AppIcon v-if="isCustomActive" name="Check" :size="14" class="iq-option-check" />
          </button>

          <div v-if="isCustomActive" class="iq-custom-wrap">
            <input
              ref="customInputRef"
              v-model="customText"
              type="text"
              class="iq-custom-input"
              :disabled="busy"
              :maxlength="WORKBENCH_RESPONSE_LIMIT"
              aria-label="自定义回答"
              placeholder="请写出你的答案…"
              @keydown.enter.prevent="submit"
            />
          </div>
        </div>

        <div v-else-if="type === 'TEXT'" class="iq-text-wrap">
          <textarea
            v-model="draftText"
            class="iq-textarea"
            :disabled="busy"
            :maxlength="WORKBENCH_RESPONSE_LIMIT"
            rows="2"
            aria-label="补充回答"
            placeholder="请直接输入补充信息（支持 Ctrl+Enter 提交）"
            @keydown.ctrl.enter.prevent="submit"
            @keydown.meta.enter.prevent="submit"
          />
          <span class="iq-char-count">{{ draftText.length }} / {{ WORKBENCH_RESPONSE_LIMIT }}</span>
        </div>

        <p v-else class="iq-error">问题格式异常，请跳过后直接在下方对话补充。</p>

        <footer class="iq-footer">
          <span v-if="error" class="iq-error" role="alert">{{ error }}</span>
          <span v-else-if="type === 'MULTIPLE'" class="iq-hint">可多选，已选 {{ selectedCount }} 项</span>
          <span v-else class="iq-hint">选择或填写后点击「继续」</span>
          <div class="iq-actions">
            <button type="button" class="iq-btn-skip" :disabled="busy" @click="skip">跳过</button>
            <button type="submit" class="iq-btn-continue" :disabled="busy || !ready">
              {{ busy ? '提交中…' : '继续' }}
            </button>
          </div>
        </footer>
      </form>
    </div>
  </section>
</template>

<script setup>
import { computed, nextTick, reactive, ref, watch } from 'vue'
import {
  WORKBENCH_RESPONSE_LIMIT,
  workbenchQuestionType,
  workbenchQuestionOptions,
  workbenchAnswerReady
} from '@/utils/workbenchPresentation'

const RECOMMENDED_PREFIX_RE = /^(?:（推荐）|\(推荐\)|\(Recommended\)|【推荐】|推荐[:：])\s*/i

const props = defineProps({
  questions: { type: Array, default: () => [] },
  busy: { type: Boolean, default: false },
  error: { type: String, default: '' }
})
const emit = defineEmits(['command'])

const index = ref(0)
const collapsed = ref(false)
const drafts = reactive({})
const selections = reactive({})
const customMode = reactive({})
const customDrafts = reactive({})
const customInputRef = ref(null)

watch(() => props.questions.length, len => {
  if (index.value >= len) index.value = Math.max(0, len - 1)
  if (len > 0) collapsed.value = false
})

const current = computed(() => props.questions[index.value] || null)
const questionText = computed(() => String(current.value?.data?.text || '请补充继续执行所需的信息').trim())
const type = computed(() => workbenchQuestionType(current.value?.data))
const options = computed(() => type.value === 'UNKNOWN' ? [] : workbenchQuestionOptions(current.value?.data))
const parsedOptions = computed(() => options.value.map(raw => {
  const recommended = RECOMMENDED_PREFIX_RE.test(raw)
  const label = recommended ? raw.replace(RECOMMENDED_PREFIX_RE, '').trim() || raw : raw
  return { raw, label, recommended }
}))

const draftText = computed({
  get: () => current.value ? (drafts[current.value.id] || '') : '',
  set: value => { if (current.value) drafts[current.value.id] = value }
})

const isCustomActive = computed(() => Boolean(current.value && customMode[current.value.id]))
const customText = computed({
  get: () => current.value ? (customDrafts[current.value.id] || '') : '',
  set: value => { if (current.value) customDrafts[current.value.id] = value }
})

const selectedList = computed(() => {
  if (!current.value) return []
  const val = selections[current.value.id]
  return Array.isArray(val) ? val : []
})

const selectedCount = computed(() => selectedList.value.length + (isCustomActive.value && customText.value.trim() ? 1 : 0))

const ready = computed(() => {
  if (!current.value) return false
  if (type.value === 'TEXT') return workbenchAnswerReady(current.value.data, draftText.value)
  if (type.value === 'SINGLE') {
    if (isCustomActive.value) {
      const trimmed = customText.value.trim()
      return Boolean(trimmed && trimmed.length <= WORKBENCH_RESPONSE_LIMIT)
    }
    return workbenchAnswerReady(current.value.data, drafts[current.value.id] || '')
  }
  if (type.value === 'MULTIPLE') {
    if (isCustomActive.value) {
      const trimmed = customText.value.trim()
      return Boolean((trimmed && trimmed.length <= WORKBENCH_RESPONSE_LIMIT) || selectedList.value.length > 0)
    }
    return workbenchAnswerReady(current.value.data, selectedList.value)
  }
  return false
})

function isSelected(option) {
  if (!current.value) return false
  if (type.value === 'SINGLE') return !isCustomActive.value && drafts[current.value.id] === option
  return selectedList.value.includes(option)
}

function choose(option) {
  if (!current.value || props.busy) return
  if (type.value === 'SINGLE') {
    customMode[current.value.id] = false
    drafts[current.value.id] = option
  } else {
    const prev = selectedList.value
    selections[current.value.id] = prev.includes(option)
      ? prev.filter(item => item !== option)
      : [...prev, option]
  }
}

function chooseAndSubmit(option) {
  if (!current.value || props.busy || type.value !== 'SINGLE') return
  choose(option)
  submit()
}

function toggleCustom() {
  if (!current.value || props.busy) return
  const id = current.value.id
  if (type.value === 'SINGLE') {
    customMode[id] = true
    nextTick(() => customInputRef.value?.focus())
  } else {
    customMode[id] = !customMode[id]
    if (customMode[id]) nextTick(() => customInputRef.value?.focus())
  }
}

function submit() {
  if (!current.value || props.busy || !ready.value) return
  if (type.value === 'SINGLE' && isCustomActive.value) {
    emit('command', { item: current.value, action: 'answer', input: { answer: customText.value.trim(), custom: true } })
    return
  }
  if (type.value === 'MULTIPLE') {
    const trimmed = isCustomActive.value ? customText.value.trim() : ''
    const merged = trimmed && !selectedList.value.includes(trimmed)
      ? [...selectedList.value, trimmed]
      : [...selectedList.value]
    emit('command', {
      item: current.value,
      action: 'answer',
      input: trimmed ? { answer: merged, custom: true } : { answer: merged }
    })
    return
  }
  emit('command', { item: current.value, action: 'answer', input: { answer: drafts[current.value.id] || '' } })
}

function skip() {
  if (!current.value || props.busy) return
  emit('command', { item: current.value, action: 'cancel', input: {} })
}
</script>

<style scoped>
.inline-question-anchor {
  width: 100%;
  max-width: 820px;
  margin: 0 auto 10px;
  padding: 0 16px;
  box-sizing: border-box;
}
.inline-question-card {
  background: var(--app-surface, #ffffff);
  border: 1px solid #d5e2f4;
  border-radius: 14px;
  box-shadow: 0 6px 20px rgba(23, 100, 204, 0.08);
  padding: 12px 14px;
  transition: border-color 0.16s ease, box-shadow 0.16s ease;
}
.inline-question-card:focus-within {
  border-color: var(--app-primary, #1764cc);
  box-shadow: 0 6px 22px rgba(23, 100, 204, 0.13);
}
.iq-header {
  display: flex;
  align-items: flex-start;
  gap: 10px;
}
.iq-badge {
  flex: 0 0 22px;
  width: 22px;
  height: 22px;
  margin-top: 1px;
  border-radius: 50%;
  border: 1.5px solid var(--app-primary, #1764cc);
  color: var(--app-primary, #1764cc);
  font-size: 12px;
  font-weight: 700;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}
.iq-title {
  flex: 1;
  min-width: 0;
  font-size: 14px;
  font-weight: 600;
  line-height: 1.55;
  color: var(--app-text, #1a2433);
  white-space: pre-wrap;
  word-break: break-word;
}
.iq-controls {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}
.iq-pager {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  margin-right: 4px;
  font-size: 12px;
  color: var(--app-text-secondary, #5a6a82);
}
.iq-pager-count {
  min-width: 28px;
  text-align: center;
  font-variant-numeric: tabular-nums;
}
.iq-icon-btn {
  width: 26px;
  height: 26px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--app-text-secondary, #5a6a82);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  font-size: 13px;
}
.iq-icon-btn:hover:not(:disabled) {
  background: var(--app-primary-soft, #eef4fd);
  color: var(--app-primary, #1764cc);
}
.iq-icon-btn:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}
.iq-body {
  margin-top: 10px;
}
.iq-options {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.iq-option {
  display: flex;
  align-items: center;
  gap: 9px;
  width: 100%;
  padding: 8px 10px;
  border: 1px solid #e4ecf7;
  border-radius: 10px;
  background: #f8fbff;
  color: var(--app-text, #1a2433);
  font-size: 13.5px;
  line-height: 1.45;
  text-align: left;
  cursor: pointer;
  transition: background-color 0.14s ease, border-color 0.14s ease;
}
.iq-option:hover:not(:disabled) {
  background: #eef5ff;
  border-color: #b7d2f8;
}
.iq-option.is-selected {
  background: #e8f1fe;
  border-color: var(--app-primary, #1764cc);
  color: #0e3d82;
  font-weight: 500;
}
.iq-option-other {
  background: #fafcff;
  color: var(--app-text-secondary, #53647d);
}
.iq-option-num {
  flex: 0 0 22px;
  width: 22px;
  height: 22px;
  border-radius: 6px;
  background: #e5edf8;
  color: #465a78;
  font-size: 12px;
  font-weight: 600;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}
.iq-option.is-selected .iq-option-num {
  background: var(--app-primary, #1764cc);
  color: #ffffff;
}
.iq-rec-tag {
  flex-shrink: 0;
  padding: 1px 6px;
  border-radius: 999px;
  background: #e1effe;
  color: var(--app-primary, #1764cc);
  font-size: 11px;
  font-weight: 600;
  line-height: 1.5;
}
.iq-option-label {
  flex: 1;
  min-width: 0;
  word-break: break-word;
}
.iq-option-check {
  color: var(--app-primary, #1764cc);
  flex-shrink: 0;
}
.iq-custom-wrap {
  padding: 2px 0 0 31px;
}
.iq-custom-input {
  width: 100%;
  box-sizing: border-box;
  height: 36px;
  padding: 0 11px;
  border: 1px solid var(--app-primary, #1764cc);
  border-radius: 8px;
  background: #ffffff;
  color: var(--app-text, #1a2433);
  font-size: 13.5px;
  font-family: inherit;
}
.iq-custom-input:focus {
  outline: none;
  box-shadow: 0 0 0 2px rgba(23, 100, 204, 0.14);
}
.iq-text-wrap {
  position: relative;
}
.iq-textarea {
  width: 100%;
  box-sizing: border-box;
  padding: 9px 12px;
  border: 1px solid #d4e0f0;
  border-radius: 10px;
  background: #f9fbff;
  color: var(--app-text, #1a2433);
  font-size: 13.5px;
  line-height: 1.5;
  font-family: inherit;
  resize: vertical;
  min-height: 58px;
}
.iq-textarea:focus {
  outline: none;
  border-color: var(--app-primary, #1764cc);
  background: #ffffff;
}
.iq-char-count {
  display: block;
  margin-top: 4px;
  text-align: right;
  font-size: 11px;
  color: var(--app-text-muted, #8796ab);
}
.iq-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 10px;
}
.iq-hint {
  font-size: 12px;
  color: var(--app-text-secondary, #64748b);
}
.iq-error {
  font-size: 12px;
  color: #b42318;
}
.iq-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.iq-btn-skip {
  height: 32px;
  padding: 0 12px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--app-text-secondary, #5a6a82);
  font-size: 13px;
  cursor: pointer;
}
.iq-btn-skip:hover:not(:disabled) {
  background: #f1f5f9;
  color: var(--app-text, #1a2433);
}
.iq-btn-continue {
  height: 32px;
  padding: 0 16px;
  border: 0;
  border-radius: 8px;
  background: var(--app-primary, #1764cc);
  color: #ffffff;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition: background-color 0.14s ease, opacity 0.14s ease;
}
.iq-btn-continue:hover:not(:disabled) {
  background: #1253ad;
}
.iq-btn-continue:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
</style>
