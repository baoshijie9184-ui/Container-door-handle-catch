<template>
  <el-menu ref="menu" :default-active="active" router unique-opened :collapse="collapsed" :collapse-transition="false" :default-openeds="activeGroup ? [activeGroup] : []" class="nav-menu" @select="$emit('navigate')">
    <template v-for="group in groups" :key="group.key">
      <el-menu-item v-if="group.items.length === 1" :index="group.items[0].path" :route="actionLocation(group.items[0])" :title="group.items[0].label" :aria-current="active===group.items[0].path ? 'page' : undefined">
        <el-icon aria-hidden="true"><component :is="group.icon" /></el-icon>
        <template #title><span>{{ group.items[0].label }}</span></template>
      </el-menu-item>
      <el-sub-menu v-else :index="group.key" @vue:mounted="mountedGroups.add(group.key)" @vue:before-unmount="mountedGroups.delete(group.key)" :aria-label="group.label" popper-class="workspace-nav-popover">
        <template #title><el-icon aria-hidden="true"><component :is="group.icon" /></el-icon><span>{{ group.label }}</span></template>
        <el-menu-item v-for="item in group.items" :key="item.path" :index="item.path" :route="actionLocation(item)" :title="item.desc || item.label" :aria-current="active===item.path ? 'page' : undefined">
          <span>{{ item.label }}</span>
        </el-menu-item>
      </el-sub-menu>
    </template>
  </el-menu>
</template>
<script setup>
import {computed,reactive,ref,watch} from 'vue'
import {actionLocation} from '@/utils/workspaceActions.js'
const props=defineProps({ groups: { type: Array, required: true }, active: String, collapsed: Boolean, homeGroup: String })
defineEmits(['navigate'])
const menu=ref(null)
const activeGroup=computed(()=>props.active==='/home' ? props.homeGroup : props.groups.find(group=>group.items.length>1&&group.items.some(item=>item.path===props.active))?.key)
const mountedGroups = reactive(new Set())
watch(() => [props.active, props.collapsed, activeGroup.value, mountedGroups.has(activeGroup.value)], () => {
  const group = activeGroup.value
  if (group && !props.collapsed && mountedGroups.has(group)) menu.value?.open(group)
}, { flush: 'post' })
</script>
<style scoped>
.nav-menu { width: 100%; border: 0; background: transparent; }
.nav-menu :deep(.el-menu-item),.nav-menu :deep(.el-sub-menu__title) { position:relative; height:50px; line-height:50px; border-radius:8px; margin:2px 0; font-size:17.5px; font-weight:500; color:var(--nav-label, var(--app-text-secondary)); white-space:nowrap; overflow:hidden; transition:background var(--app-transition-fast),color var(--app-transition-fast); }
.nav-menu :deep(.el-menu-item > span),.nav-menu :deep(.el-sub-menu__title > span) { min-width:0; overflow:hidden; text-overflow:ellipsis; }
.nav-menu :deep(.el-menu-item .el-icon),.nav-menu :deep(.el-sub-menu__title .el-icon) { font-size:20px; color:var(--nav-muted, var(--app-text-muted)); }
.nav-menu :deep(.el-menu-item:hover),.nav-menu :deep(.el-sub-menu__title:hover) { background:var(--nav-hover, var(--app-surface-hover)); color:var(--nav-accent, var(--app-text)); }
.nav-menu :deep(.el-menu-item.is-active) { background:var(--nav-selected, var(--app-primary-soft)); color:var(--nav-accent, var(--app-primary)); font-weight:650; }
.nav-menu :deep(.el-menu-item.is-active)::before { content:''; position:absolute; width:3px; height:18px; top:50%; left:0; border-radius:0 2px 2px 0; transform:translateY(-50%); background:var(--nav-accent, var(--app-primary)); }
.nav-menu :deep(.el-menu-item.is-active .el-icon) { color: var(--nav-accent, var(--app-primary)); }
.nav-menu :deep(.el-sub-menu.is-active > .el-sub-menu__title),.nav-menu :deep(.el-sub-menu.is-active > .el-sub-menu__title .el-icon) { color:var(--nav-accent, var(--app-primary)); }
.nav-menu :deep(.el-sub-menu.is-active > .el-sub-menu__title) { font-weight:650; }
.nav-menu :deep(.el-sub-menu .el-menu-item) { min-width:0; height:46px; line-height:46px; padding-left:44px !important; padding-right:10px !important; font-size:17px; white-space:nowrap; }
.nav-menu :deep(.el-sub-menu .el-menu) { background: transparent; }
.nav-menu :deep(.el-menu-item:focus-visible),.nav-menu :deep(.el-sub-menu__title:focus-visible) { outline:2px solid var(--nav-accent, var(--app-primary)); outline-offset:-2px; }
@media(prefers-reduced-motion:reduce) { .nav-menu :deep(.el-menu-item),.nav-menu :deep(.el-sub-menu__title) { transition:none; } }
</style>

<style>
.workspace-nav-popover { max-width:calc(100vw - 24px); --el-menu-bg-color:var(--app-surface,#fff); --el-menu-text-color:var(--app-text-secondary,#475569); --el-menu-active-color:var(--app-primary,#2563eb); }
.workspace-nav-popover .el-menu--popup { min-width:228px; max-width:min(320px,calc(100vw - 32px)); padding:5px; border:1px solid var(--app-border,#e2e8f0); border-radius:9px; background:var(--app-surface,#fff); box-shadow:var(--app-shadow-md); }
.workspace-nav-popover .el-menu-item { height:auto; min-height:46px; padding:10px 14px; border-radius:6px; font-size:16.5px; line-height:1.6; white-space:normal; overflow-wrap:anywhere; transition:background-color 160ms ease,color 160ms ease; }
.workspace-nav-popover .el-menu-item.is-active { background:var(--app-primary-soft,#eff5ff); color:var(--app-primary,#2563eb); font-weight:600; }
.workspace-nav-popover .el-menu-item:focus-visible { outline:2px solid var(--app-primary,#2563eb); outline-offset:-2px; }
@media(prefers-reduced-motion:reduce) { .workspace-nav-popover .el-menu-item { transition:none; } }
</style>
