<template>
  <section class="page-hero ui-page-heading">
    <span class="ui-page-symbol"><AppIcon :name="icon || presentation.icon" :size="24" /></span>
    <slot>
      <div class="ui-page-copy"><h1 class="page-hero-title">{{ title || presentation.title }}</h1><p v-if="description" class="page-hero-text">{{ description }}</p></div>
    </slot>
    <div v-if="$slots.actions" class="panel-actions"><slot name="actions" /></div>
  </section>
</template>
<script setup>
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import AppIcon from './AppIcon.vue'
import { pagePresentation } from '../utils/pagePresentation'
defineProps({ title: String, description: String, icon: String })
const route = useRoute()
const presentation = computed(() => pagePresentation(route))
</script>
<style scoped>
.ui-page-heading { display:flex; flex-flow:row wrap; align-items:flex-start; gap:12px; width:100%; min-width:0; padding:0 0 4px; border:0; border-radius:0; background:transparent; box-shadow:none; overflow:visible; }
.ui-page-symbol { display:grid; place-items:center; flex:0 0 40px; width:40px; height:40px; margin-top:2px; border-radius:10px; color:var(--app-primary-deep); background:var(--app-primary-soft); }
.ui-page-symbol :deep(svg) { width:20px; height:20px; }
.ui-page-heading > :deep(div:first-of-type) { flex:1 1 260px; min-width:0; }
.ui-page-heading :deep(.page-hero-title) { margin:0; font-size:var(--app-font-title); font-weight:650; line-height:1.3; letter-spacing:-.025em; color:var(--app-text); }
.ui-page-heading :deep(.page-hero-label),.ui-page-heading :deep(.industrial-kicker) { display:none; }
.ui-page-heading :deep(.page-hero-text) { max-width:78ch; margin:5px 0 0; font-size:15.5px; line-height:1.6; color:var(--app-text-secondary); }
.ui-page-heading > :deep(.panel-actions) { flex:0 1 auto; display:flex; flex-wrap:wrap; justify-content:flex-end; align-items:center; gap:8px; padding-top:1px; }
.ui-page-heading :deep(.panel-actions .el-button + .el-button) { margin-left:0; }
.ui-page-heading :deep(.hero-side-note) { display:grid; gap:4px; flex:0 1 280px; max-width:280px; padding:10px 14px; border:1px solid var(--app-border); border-radius:8px; background:var(--app-surface); font-size:14.5px; line-height:1.55; color:var(--app-text-secondary); }
.ui-page-heading :deep(.hero-side-note strong) { display:flex; align-items:center; gap:6px; color:var(--app-text); font-size:14.5px; font-weight:600; }
.ui-page-heading :deep(.hero-side-note strong > .el-icon) { flex:none; color:var(--app-primary); }
@media(max-width:700px) {
  .ui-page-heading { gap:10px; padding-bottom:4px; }
  .ui-page-heading :deep(.page-hero-title) { font-size:23px; }
  .ui-page-heading > :deep(div:first-of-type) { flex-basis:calc(100% - 52px); }
  .ui-page-heading > :deep(.panel-actions),.ui-page-heading > :deep(.hero-side-note) { flex-basis:100%; max-width:100%; justify-content:flex-start; margin-left:0; }
}
</style>
