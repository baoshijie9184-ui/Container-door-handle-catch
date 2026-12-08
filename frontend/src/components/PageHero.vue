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
.ui-page-heading { display:flex; flex-flow:row wrap; align-items:center; gap:11px; width:100%; min-width:0; padding:0 0 2px; border:0; border-radius:0; background:transparent; box-shadow:none; overflow:visible; }
.ui-page-symbol { display:grid; place-items:center; flex:0 0 36px; width:36px; height:36px; margin-top:0; border-radius:9px; color:var(--app-primary-deep); background:var(--app-primary-soft); }
.ui-page-symbol :deep(svg) { width:18px; height:18px; }
.ui-page-heading > :deep(div:first-of-type) { flex:1 1 220px; min-width:0; }
.ui-page-heading :deep(.page-hero-title) { margin:0; font-size:var(--app-font-title); font-weight:680; line-height:1.25; letter-spacing:-.02em; color:var(--app-text); text-wrap:balance; }
.ui-page-heading :deep(.page-hero-label),.ui-page-heading :deep(.industrial-kicker) { display:none; }
.ui-page-heading :deep(.page-hero-text) { max-width:72ch; margin:4px 0 0; font-size:13.5px; line-height:1.55; color:var(--app-text-secondary); }
.ui-page-heading > :deep(.panel-actions) { flex:0 1 auto; display:flex; flex-wrap:wrap; justify-content:flex-end; align-items:center; gap:8px; padding-top:0; }
.ui-page-heading :deep(.panel-actions .el-button + .el-button) { margin-left:0; }
.ui-page-heading :deep(.hero-side-note) { display:grid; gap:3px; flex:0 1 260px; max-width:260px; padding:8px 12px; border:1px solid var(--app-border); border-radius:8px; background:var(--app-surface); font-size:13px; line-height:1.5; color:var(--app-text-secondary); }
.ui-page-heading :deep(.hero-side-note strong) { display:flex; align-items:center; gap:6px; color:var(--app-text); font-size:13px; font-weight:600; }
.ui-page-heading :deep(.hero-side-note strong > .el-icon) { flex:none; color:var(--app-primary); }
@media(max-width:700px) {
  .ui-page-heading { gap:9px; padding-bottom:2px; }
  .ui-page-heading :deep(.page-hero-title) { font-size:19px; }
  .ui-page-heading > :deep(div:first-of-type) { flex-basis:calc(100% - 46px); }
  .ui-page-heading > :deep(.panel-actions),.ui-page-heading > :deep(.hero-side-note) { flex-basis:100%; max-width:100%; justify-content:flex-start; margin-left:0; }
}
</style>
