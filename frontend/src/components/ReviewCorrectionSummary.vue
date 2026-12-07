<template>
  <section v-if="visible" class="review-correction-card" :class="{ 'is-compact': compact }" aria-label="复检人工修正统计">
    <header class="correction-header">
      <div class="correction-title">
        <span class="correction-icon"><AppIcon name="Edit" :size="15" /></span>
        <strong>复检修正统计</strong>
      </div>
      <span v-if="hasEdits" class="correction-overview-meta">
        已人工修正 {{ summary.editedImageCount }} 张图 · 共 {{ summary.totalCorrectionCount }} 处修正
      </span>
      <span v-else class="correction-overview-meta is-muted">复检期间未修改模型标注框</span>
    </header>

    <template v-if="hasEdits">
      <dl class="correction-kpis">
        <div>
          <dt>类别修正</dt>
          <dd :class="{ 'is-accent': summary.labelChangedCount > 0 }">{{ summary.labelChangedCount || 0 }}</dd>
        </div>
        <div v-if="(summary.removedCount || 0) > 0">
          <dt>移除误报框</dt>
          <dd class="is-removed">{{ summary.removedCount }}</dd>
        </div>
        <div v-if="(summary.addedCount || 0) > 0">
          <dt>新增补标</dt>
          <dd class="is-added">{{ summary.addedCount }}</dd>
        </div>
        <div v-if="(summary.boxAdjustedCount || 0) > 0">
          <dt>仅调框位置</dt>
          <dd>{{ summary.boxAdjustedCount }}</dd>
        </div>
      </dl>

      <ul v-if="items.length" class="correction-chips" aria-label="复检类别修正明细">
        <li v-for="item in items" :key="item.key" class="correction-chip" :class="'kind-' + item.kind">
          <template v-if="item.kind === 'transition'">
            <span class="chip-from">{{ item.fromName }}</span>
            <span class="chip-arrow" aria-hidden="true">→</span>
            <span class="chip-to">{{ item.toName }}</span>
          </template>
          <span v-else class="chip-label">{{ item.text }}</span>
          <strong class="chip-count">× {{ item.count }}</strong>
        </li>
      </ul>
      <p v-else class="correction-subtle-note">本次人工标注仅调整了框位置或未改变识别类别。</p>
    </template>
  </section>
</template>

<script setup>
import { computed } from 'vue'
import AppIcon from './AppIcon.vue'
import { formatReviewCorrectionItems, hasReviewCorrections } from '../utils/reviewCorrections'

const props = defineProps({
  summary: { type: Object, default: null },
  compact: { type: Boolean, default: false },
  showEmpty: { type: Boolean, default: false }
})

const hasEdits = computed(() => hasReviewCorrections(props.summary))
const visible = computed(() => hasEdits.value || props.showEmpty)
const items = computed(() => formatReviewCorrectionItems(props.summary))
</script>

<style scoped>
.review-correction-card {
  display: grid;
  gap: 10px;
  margin: 14px 0 18px;
  padding: 13px 15px;
  border: 1px solid #d7e3f4;
  border-radius: 12px;
  background: linear-gradient(180deg, #f9fbff 0%, #f4f8fe 100%);
}
.review-correction-card.is-compact {
  margin: 10px 0 12px;
  padding: 10px 12px;
  gap: 8px;
}
.correction-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 12px;
}
.correction-title {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  color: var(--app-primary-deep, #143967);
  font-size: 13px;
}
.correction-icon {
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  border-radius: 7px;
  background: #e5effe;
  color: var(--app-primary, #1f6feb);
}
.correction-overview-meta {
  font-size: 12px;
  color: var(--app-text-secondary, #475569);
  font-variant-numeric: tabular-nums;
}
.correction-overview-meta.is-muted {
  color: var(--app-text-muted, #64748b);
}
.correction-kpis {
  display: flex;
  flex-wrap: wrap;
  gap: 10px 22px;
  margin: 0;
  padding: 8px 0;
  border-top: 1px solid #e1eaf6;
  border-bottom: 1px solid #e1eaf6;
  font-variant-numeric: tabular-nums;
}
.correction-kpis > div {
  display: flex;
  align-items: baseline;
  gap: 6px;
}
.correction-kpis dt {
  font-size: 12px;
  color: var(--app-text-secondary, #475569);
}
.correction-kpis dd {
  margin: 0;
  font-size: 15px;
  font-weight: 650;
  color: var(--app-text, #0f172a);
}
.correction-kpis dd.is-accent {
  color: var(--app-primary, #1f6feb);
}
.correction-kpis dd.is-removed {
  color: #b42318;
}
.correction-kpis dd.is-added {
  color: #13795b;
}
.correction-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  list-style: none;
  margin: 0;
  padding: 0;
  font-variant-numeric: tabular-nums;
}
.correction-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 10px;
  border-radius: 999px;
  border: 1px solid #cddcf2;
  background: #ffffff;
  font-size: 12px;
  color: var(--app-text, #0f172a);
  box-shadow: 0 1px 2px #0f172a0a;
}
.correction-chip.kind-transition .chip-from {
  color: #64748b;
}
.correction-chip.kind-transition .chip-arrow {
  color: var(--app-primary, #1f6feb);
  font-weight: 600;
}
.correction-chip.kind-transition .chip-to {
  color: var(--app-primary-deep, #143967);
  font-weight: 600;
}
.correction-chip.kind-removed {
  border-color: #f3c8c8;
  background: #fff6f6;
  color: #9f2424;
}
.correction-chip.kind-added {
  border-color: #bfe4d5;
  background: #f2fbf7;
  color: #136b50;
}
.chip-count {
  margin-left: 2px;
  font-weight: 650;
  color: inherit;
}
.correction-subtle-note {
  margin: 0;
  font-size: 12px;
  color: var(--app-text-secondary, #475569);
}
</style>
