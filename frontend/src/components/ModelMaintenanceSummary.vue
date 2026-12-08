<template>
  <section v-if="summary?.groups?.length" class="maintenance-summary" aria-label="模型维修建议">
    <header>
      <h4><AppIcon name="Operation" :size="16" />维修建议分布</h4>
      <small>按检出目标计数</small>
    </header>
    <dl>
      <div v-for="group in summary.groups" :key="group.code" :data-action="group.code">
        <dt>{{ group.label }}</dt>
        <dd class="metric-count"><strong>{{ format(group.targetCount) }}</strong><span>个</span></dd>
        <dd class="categories">
          <span v-for="item in group.categories" :key="item.code" class="category-chip">{{ item.label }} {{ format(item.targetCount) }}</span>
        </dd>
      </div>
    </dl>
    <p v-if="summary.groups.some(group => group.targetCount == null)">— 表示分类计数未完整记录。</p>
    <p v-if="summary.unmappedCategories?.length">未配置维修方式的类别：{{ summary.unmappedCategories.join('、') }}</p>
  </section>
</template>
<script setup>
import AppIcon from './AppIcon.vue'
defineProps({ summary: Object })
const format = count => count == null ? '—' : Number(count).toLocaleString('zh-CN')
</script>
<style scoped>
.maintenance-summary {
  margin: 14px 0 18px;
  color: var(--app-text, #0f172a);
}
.maintenance-summary header {
  display: flex;
  gap: 10px;
  align-items: baseline;
  margin-bottom: 10px;
}
.maintenance-summary h4 {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  margin: 0;
  font-size: 14px;
  font-weight: 650;
  color: var(--app-text, #0f172a);
}
.maintenance-summary h4 .el-icon {
  color: var(--app-primary, #2563eb);
}
.maintenance-summary small,
.maintenance-summary p {
  color: var(--app-text-secondary, #475569);
  font-size: 12px;
}
.maintenance-summary p {
  margin: 8px 0 0;
  line-height: 1.7;
}
.maintenance-summary dl {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(170px, 100%), 1fr));
  gap: 10px;
  margin: 0;
}
.maintenance-summary dl > div {
  border: 1px solid var(--surface-line, #e4e9f0);
  background: #f8fafd;
  border-radius: 11px;
  padding: 12px 14px;
}
.maintenance-summary dt {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--app-text-secondary, #475569);
}
.maintenance-summary dd {
  margin: 4px 0 0;
  font-size: 12px;
}
.maintenance-summary .metric-count {
  display: flex;
  align-items: baseline;
  gap: 4px;
  margin-top: 6px;
}
.maintenance-summary strong {
  font-size: 21px;
  font-weight: 650;
  line-height: 1.3;
  font-variant-numeric: tabular-nums;
  color: var(--app-text, #0f172a);
}
.maintenance-summary .metric-count > span {
  font-size: 12px;
  color: var(--app-text-muted, #64748b);
}
.maintenance-summary [data-action=REPAIR] strong,
.maintenance-summary [data-action=REPLACE] strong {
  color: var(--app-primary, #2563eb);
}
.maintenance-summary .categories {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
  margin-top: 8px;
}
.maintenance-summary .category-chip {
  padding: 2px 7px;
  border-radius: 6px;
  border: 1px solid #e2e8f0;
  background: #ffffff;
  color: var(--app-text-secondary, #475569);
  font-size: 11.5px;
  line-height: 1.5;
  font-variant-numeric: tabular-nums;
}
</style>
