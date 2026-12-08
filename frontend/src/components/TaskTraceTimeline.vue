<template>
  <section class="task-trace-timeline" :aria-labelledby="headingId">
    <h4 :id="headingId">
      <AppIcon name="Clock" :size="16" />流程节点
      <span class="timeline-count-pill">{{ groups ? '共 ' + count.toLocaleString('zh-CN') + ' 个' : '数量未返回' }}</span>
    </h4>
    <p class="trace-timeline-note">展示本任务已发生的关键业务节点与操作记录；任务流转与报告审批分别留档。</p>
    <section v-for="group in groups || []" :key="group.key" class="trace-timeline-group" :aria-label="group.label" :data-unknown="group.key === 'undated'">
      <h5>{{ group.label }}<span>{{ group.rows.length }} 项</span></h5>
      <p v-if="group.key === 'undated'" class="trace-timeline-note">以下节点时间未完整记录，按原始顺序展示。</p>
      <ol>
        <li v-for="row in group.rows" :key="row.key">
          <span class="trace-timeline-icon"><AppIcon :name="row.icon" :size="15" /></span>
          <div class="timeline-event-card">
            <header>
              <strong>{{ row.name }}</strong>
              <span class="trace-timeline-category">{{ row.category }}</span>
              <time>{{ row.timeLabel }}</time>
            </header>
            <p v-if="!row.complete" class="trace-timeline-incomplete">此条记录未完整返回，未推断操作或结果。</p>
            <p class="trace-timeline-operator">操作人：{{ row.operator }}</p>
            <details v-if="row.longDescription" class="trace-timeline-description-details">
              <summary>展开完整说明</summary>
              <pre tabindex="0" :aria-label="row.name + '的完整节点说明'">{{ row.description }}</pre>
            </details>
            <p v-else-if="row.description" class="trace-timeline-description">{{ row.description }}</p>
          </div>
        </li>
      </ol>
    </section>
    <p v-if="!count" class="trace-timeline-empty"><AppIcon name="Document" :size="18" />{{ groups ? '当前暂无流程节点记录。' : '流程节点未完整返回，请刷新后重试。' }}</p>
  </section>
</template>
<script setup>
import { computed, getCurrentInstance } from 'vue'
import AppIcon from './AppIcon.vue'
import { taskTimelineGroups } from '@/utils/taskTimelinePresentation'
const props = defineProps({ events: Array })
const headingId = 'task-trace-timeline-' + getCurrentInstance().uid
const groups = computed(() => taskTimelineGroups(props.events))
const count = computed(() => groups.value?.reduce((sum, group) => sum + group.rows.length, 0) || 0)
</script>
<style scoped>
.task-trace-timeline {
  margin-top: 20px;
  padding: 18px 20px;
  border: 1px solid var(--surface-line, #e4e9f0);
  border-radius: 12px;
  background: #f8fafd;
  min-width: 0;
}
.task-trace-timeline h4 {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin: 0;
  color: var(--app-text, #0f172a);
  font-size: 14.5px;
  font-weight: 650;
}
.task-trace-timeline h4 > .el-icon {
  color: var(--app-primary, #2563eb);
  flex: none;
}
.timeline-count-pill {
  margin-left: auto;
  padding: 2px 9px;
  border-radius: 999px;
  background: #e2e8f0;
  color: #334155;
  font-size: 11.5px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.trace-timeline-note {
  margin: 6px 0 16px;
  color: var(--app-text-secondary, #475569);
  font-size: 12px;
  line-height: 1.7;
}
.trace-timeline-group h5 {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--app-text-muted, #64748b);
  font-weight: 600;
  margin: 14px 0 12px;
}
.trace-timeline-group h5 > span {
  font-weight: 400;
}
.trace-timeline-group[data-unknown=true] {
  padding-top: 8px;
  border-top: 1px solid var(--surface-line, #e4e9f0);
}
.trace-timeline-group[data-unknown=true] h5 {
  color: var(--app-warning);
}
.task-trace-timeline ol {
  list-style: none;
  margin: 0;
  padding: 0;
}
.task-trace-timeline li {
  display: grid;
  grid-template-columns: 32px minmax(0, 1fr);
  gap: 12px;
  position: relative;
  padding-bottom: 12px;
}
.task-trace-timeline li:last-child {
  padding-bottom: 0;
}
.task-trace-timeline li:not(:last-child)::before {
  content: '';
  position: absolute;
  left: 15px;
  top: 34px;
  bottom: 0;
  width: 2px;
  background: #e2e8f0;
}
.trace-timeline-group[data-unknown=true] li::before {
  display: none;
}
.trace-timeline-icon {
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  border-radius: 9px;
  border: 1px solid #dbeafe;
  color: var(--app-primary, #2563eb);
  background: #eff6ff;
  margin-top: 2px;
}
.trace-timeline-group[data-unknown=true] .trace-timeline-icon {
  border-color: #fde68a;
  color: var(--app-warning);
  background: var(--app-warning-soft);
}
.timeline-event-card {
  min-width: 0;
  padding: 11px 14px;
  border: 1px solid var(--surface-line, #e4e9f0);
  border-radius: 10px;
  background: #ffffff;
}
.timeline-event-card header {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 6px 10px;
}
.task-trace-timeline strong {
  color: var(--app-text, #0f172a);
  font-size: 13.5px;
  font-weight: 600;
  overflow-wrap: anywhere;
}
.trace-timeline-category {
  padding: 1px 7px;
  border-radius: 5px;
  background: #f1f5f9;
  font-size: 11.5px;
  color: var(--app-text-secondary, #475569);
}
.task-trace-timeline time {
  margin-left: auto;
  color: var(--app-text-muted, #64748b);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}
.trace-timeline-operator,
.trace-timeline-incomplete {
  margin: 6px 0 0;
  color: var(--app-text-secondary, #475569);
  font-size: 12.5px;
  line-height: 1.65;
  overflow-wrap: anywhere;
}
.trace-timeline-incomplete {
  color: var(--app-warning);
}
.trace-timeline-description {
  margin: 4px 0 0;
  color: var(--app-text-secondary, #475569);
  font-size: 12.5px;
  line-height: 1.7;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.trace-timeline-description-details {
  margin-top: 8px;
  font-size: 12px;
  line-height: 1.7;
  color: var(--app-text-secondary, #475569);
}
.task-trace-timeline summary {
  cursor: pointer;
  width: fit-content;
  max-width: 100%;
  border-radius: 3px;
  color: var(--app-primary, #2563eb);
  font-weight: 550;
}
.task-trace-timeline summary:hover {
  text-decoration: underline;
}
.trace-timeline-description-details pre {
  max-height: 240px;
  overflow: auto;
  overscroll-behavior: contain;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  font: inherit;
  color: var(--app-text, #0f172a);
  padding: 10px 12px;
  border: 1px solid var(--surface-line, #e4e9f0);
  border-radius: 8px;
  background: #f8fafd;
  margin: 8px 0 0;
}
.trace-timeline-empty {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  padding: 14px 16px;
  border: 1px solid var(--surface-line, #e4e9f0);
  border-radius: 10px;
  color: var(--app-text-secondary, #475569);
  background: #ffffff;
  font-size: 12.5px;
  line-height: 1.7;
}
.task-trace-timeline :is(summary, pre):focus-visible {
  outline: 2px solid var(--app-primary, #2563eb);
  outline-offset: 3px;
}
@media (max-width: 580px) {
  .task-trace-timeline {
    padding: 14px;
  }
  .task-trace-timeline time {
    flex-basis: 100%;
    margin-left: 0;
  }
}
</style>
