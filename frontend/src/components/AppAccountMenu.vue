<template>
 <el-dropdown ref="menu" trigger="click" :placement="compact?'right-end':'bottom-end'" popper-class="app-account-popover" class="app-account-menu" :class="{'is-compact':compact}" @visible-change="opened=$event" @command="command">
  <button type="button" class="app-account-trigger" :class="{'is-compact':compact}" :aria-label="'账号菜单：'+accountName" :aria-expanded="opened" aria-haspopup="menu" :title="accountName">
   <span class="app-account-avatar" aria-hidden="true"><AppIcon name="User" :size="19" /></span>
   <span v-if="!compact" class="app-account-trigger-copy"><strong>{{ accountName }}</strong><small>{{ role || '角色未记录' }}</small></span>
   <AppIcon v-if="!compact" name="ArrowDown" :size="13" class="app-account-chevron" />
  </button>
  <template #dropdown><el-dropdown-menu>
   <el-dropdown-item disabled class="app-account-profile"><div><small>当前账号</small><strong>{{ accountName }}</strong><span>{{ role || '角色未记录' }}</span><span v-if="department">{{ department }}</span><small>{{ scope || '资料范围以当前授权为准' }}</small></div></el-dropdown-item>
   <div class="app-account-page-pref" @click.stop>
    <div class="app-account-page-pref-head">
     <span><AppIcon name="Setting" :size="14" />默认每页条数</span>
     <button v-if="isCustomDefault" type="button" class="app-account-page-pref-reset" @click="selectDefaultSize(systemDefaultPageSize)">恢复默认</button>
     <small v-else>默认 {{ systemDefaultPageSize }} 条</small>
    </div>
    <div class="app-account-page-pref-options" role="radiogroup" aria-label="默认每页条数设置">
     <button
      v-for="size in pageSizeOptions"
      :key="size"
      type="button"
      role="radio"
      class="app-account-page-pref-btn"
      :class="{'is-active': defaultPageSize === size}"
      :aria-checked="defaultPageSize === size"
      @click="selectDefaultSize(size)"
     >{{ size }}条</button>
    </div>
   </div>
   <el-dropdown-item command="home"><AppIcon name="HomeFilled" :size="16" />返回业务首页</el-dropdown-item>
   <el-dropdown-item divided command="logout" class="app-account-logout"><AppIcon name="Close" :size="16" />退出登录</el-dropdown-item>
  </el-dropdown-menu></template>
 </el-dropdown>
</template>
<script setup>
import {computed,ref,watch} from 'vue'
import {ElMessage} from 'element-plus'
import AppIcon from './AppIcon.vue'
import {useDefaultPageSize} from '@/composables/useDefaultPageSize'
const props=defineProps({username:String,role:String,department:String,scope:String,compact:Boolean})
const emit=defineEmits(['home','logout'])
const menu=ref(null),opened=ref(false)
const {defaultPageSize,systemDefaultPageSize,pageSizeOptions,isCustomDefault,setDefaultPageSize}=useDefaultPageSize()
const accountName=computed(()=>typeof props.username==='string' && props.username.trim()?props.username:'账号未记录')
function command(value){if(['home','logout'].includes(value))emit(value)}
function selectDefaultSize(size){
 const saved=setDefaultPageSize(size)
 ElMessage.success(saved===systemDefaultPageSize ? `已恢复默认每页 ${saved} 条` : `默认每页条数已设为 ${saved} 条`)
}
watch(()=>[props.username,props.role,props.department,props.scope],()=>{menu.value?.handleClose();opened.value=false})
</script>
<style scoped>
.app-account-menu { flex:0 0 auto; min-width:0; max-width:260px; }
.app-account-trigger { display:flex; align-items:center; gap:8px; min-width:0; max-width:100%; min-height:40px; padding:2px 8px; border:1px solid transparent; border-radius:7px; background:transparent; color:var(--app-text); font:inherit; cursor:pointer; transition:background-color 160ms ease,border-color 160ms ease,transform 160ms ease; }
.app-account-trigger:hover { border-color:var(--app-border); background:var(--app-surface-hover); }
.app-account-trigger:active { transform:scale(.98); }
.app-account-avatar { display:grid; place-items:center; flex:0 0 32px; width:32px; height:32px; border-radius:7px; color:var(--app-text-secondary); background:var(--app-surface-muted); font-size:15.5px; font-weight:600; }
.app-account-trigger-copy { display:grid; gap:2px; min-width:0; text-align:left; }
.app-account-trigger-copy strong { max-width:clamp(96px,12vw,180px); overflow:hidden; text-overflow:ellipsis; white-space:nowrap; font-size:16.5px; font-weight:550; line-height:1.4; }
.app-account-trigger-copy small { color:var(--app-text-muted); font-size:15px; line-height:1.35; }
.app-account-chevron { flex-shrink:0; color:var(--app-text-secondary); transition:transform 180ms ease; }
.app-account-trigger[aria-expanded=true] .app-account-chevron { transform:rotate(180deg); }
.app-account-menu.is-compact { width:36px; max-width:36px; }
.app-account-trigger.is-compact { justify-content:center; width:36px; min-height:36px; padding:1px; }
.app-account-trigger:focus-visible { outline:2px solid var(--app-primary); outline-offset:3px; }
@media(max-width:640px) { .app-account-trigger:not(.is-compact) { gap:5px; padding:4px; }.app-account-trigger-copy { display:none; }.app-account-trigger:not(.is-compact) .app-account-avatar { width:30px; height:30px; flex-basis:30px; } }
@media(prefers-reduced-motion:reduce) { .app-account-trigger,.app-account-chevron { transition:none; }.app-account-trigger:active { transform:none; } }
</style>
<style>
.app-account-popover { max-width:calc(100vw - 24px); border-color:var(--app-border); border-radius:10px; background:var(--app-surface); box-shadow:var(--app-shadow-md); }
.app-account-popover .el-dropdown-menu { min-width:252px; max-width:min(316px,calc(100vw - 28px)); padding:6px; border-radius:10px; }
.app-account-popover .el-dropdown-menu__item { gap:8px; min-height:42px; padding:9px 12px; border-radius:6px; color:var(--app-text-secondary); font-size:16.5px; line-height:1.7; }
.app-account-popover .el-dropdown-menu__item .el-icon { flex-shrink:0; margin-right:0; }
.app-account-popover .el-dropdown-menu__item.app-account-profile { height:auto; min-height:0; margin-bottom:6px; padding-bottom:14px; border-bottom:1px solid var(--app-border); border-radius:0; color:var(--app-text-secondary); cursor:default; user-select:text; }
.app-account-popover .app-account-profile > div { display:grid; gap:4px; min-width:0; max-width:100%; white-space:normal; overflow-wrap:anywhere; }
.app-account-popover .app-account-profile strong { color:var(--app-text); font-size:18px; line-height:1.7; font-weight:600; }
.app-account-popover .app-account-profile :is(small,span) { color:var(--app-text-secondary); font-size:15.5px; line-height:1.7; }
.app-account-popover .app-account-page-pref { display:grid; gap:8px; margin-bottom:6px; padding:6px 12px 12px; border-bottom:1px solid var(--app-border); }
.app-account-popover .app-account-page-pref-head { display:flex; align-items:center; justify-content:space-between; gap:8px; font-size:13.5px; color:var(--app-text-secondary); }
.app-account-popover .app-account-page-pref-head > span { display:inline-flex; align-items:center; gap:5px; font-weight:500; color:var(--app-text); }
.app-account-popover .app-account-page-pref-head small { font-size:12px; color:var(--app-text-muted); }
.app-account-popover .app-account-page-pref-reset { padding:0; border:0; background:transparent; color:var(--app-primary); font:inherit; font-size:12.5px; cursor:pointer; }
.app-account-popover .app-account-page-pref-reset:hover { text-decoration:underline; }
.app-account-popover .app-account-page-pref-options { display:grid; grid-template-columns:repeat(4,minmax(0,1fr)); gap:6px; }
.app-account-popover .app-account-page-pref-btn { height:30px; padding:0 4px; border:1px solid var(--app-border); border-radius:6px; background:var(--app-surface); color:var(--app-text-secondary); font:inherit; font-size:12.5px; font-variant-numeric:tabular-nums; cursor:pointer; transition:border-color 140ms ease,background-color 140ms ease,color 140ms ease; }
.app-account-popover .app-account-page-pref-btn:hover { border-color:var(--app-primary); color:var(--app-primary); }
.app-account-popover .app-account-page-pref-btn.is-active { border-color:var(--app-primary); background:var(--app-primary-soft,#eff6ff); color:var(--app-primary); font-weight:600; }
.app-account-popover .app-account-page-pref-btn:focus-visible { outline:2px solid var(--app-primary); outline-offset:1px; }
.app-account-popover .el-dropdown-menu__item.app-account-logout { color:var(--app-danger); }
.app-account-popover .app-account-logout:not(.is-disabled):is(:hover,:focus) { color:var(--app-danger); background:var(--app-danger-soft); }
.app-account-popover .el-dropdown-menu__item:not(.is-disabled):focus-visible { outline:2px solid var(--app-primary); outline-offset:-2px; }
</style>
