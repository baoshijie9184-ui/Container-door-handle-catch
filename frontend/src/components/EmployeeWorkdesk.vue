<template>
  <div class="employee-desk">
    <section class="inbox-panel" aria-labelledby="employee-inbox-title">
      <header class="desk-heading">
        <h2 id="employee-inbox-title">待我处理</h2>
        <router-link :to="{path:'/inspection/tasks',query:{inbox:'0'}}">全部任务<AppIcon name="ArrowRight" :size="14" /></router-link>
      </header>
      <div class="inbox-tabs" role="group" aria-label="筛选我的待办">
        <button v-for="tab in tabs" :key="tab.key" type="button" :aria-pressed="selected === tab.key" @click="selected = tab.key">
          {{ tab.label }} <span>{{ tab.count?.toLocaleString('zh-CN') ?? '—' }}</span>
        </button>
      </div>
      <template v-for="group in visibleGroups" :key="group.key">
        <p v-if="group.error" class="read-error" role="status">{{ group.label }}暂时无法读取。<button type="button" @click="$emit('retry', group.key)">重新读取</button></p>
      </template>
      <table v-if="preview.length" class="inbox-table">
        <thead><tr><th scope="col">任务编号</th><th scope="col">当前状态</th><th scope="col">图片数</th><th scope="col">操作</th></tr></thead>
        <tbody>
          <tr v-for="{kind, row, number} in preview" :key="kind + row.taskId">
            <th scope="row"><strong>{{ number }}</strong><small v-if="row.uploadNumber">原图 {{ row.uploadNumber }}</small></th>
            <td><TaskBoardStage :row="row" :verification="kind === 'verification'" compact /></td>
            <td class="image-count">{{ knownCount(row.totalImages)?.toLocaleString('zh-CN') ?? '—' }}</td>
            <td><router-link class="row-link" :to="destination(kind, row)" :aria-label="actionLabel(kind, row) + ' ' + number">{{ actionLabel(kind, row) }}<AppIcon name="ArrowRight" :size="13" /></router-link></td>
          </tr>
        </tbody>
      </table>
      <p v-if="reading" class="desk-note" role="status">正在读取待办…</p>
      <p v-else-if="!preview.length && visibleGroups.every(g => !g.error)" class="inbox-empty"><AppIcon name="CircleCheck" :size="19" />{{ selected === 'all' ? '当前没有待你处理的任务' : selected === 'detection' ? '当前没有待你检测的任务' : '当前没有待你复检的任务' }}</p>
      <div v-if="visibleGroups.some(g => g.total > g.items.length)" class="more-link"><router-link :to="pendingLocation">查看全部待办<AppIcon name="ArrowRight" :size="14" /></router-link></div>
    </section>
    <nav class="tools-panel" aria-labelledby="employee-tools-title">
      <h2 id="employee-tools-title">快捷操作</h2>
      <router-link v-for="tool in shortcuts" :key="tool.path" :to="tool.path">
        <span class="tool-icon"><AppIcon :name="tool.icon" :size="18" /></span><span>{{ tool.label }}</span><AppIcon name="ArrowRight" :size="14" />
      </router-link>
      <router-link class="personal-usage" to="/agent/model-quotas">
        <span class="usage-heading"><span>我的模型用量与额度</span><AppIcon name="ArrowRight" :size="14" /></span>
        <template v-if="usage.report">
          <span class="usage-period">近 7 天 · {{ usage.report.calls.toLocaleString('zh-CN') }} 次已结算调用</span>
          <span class="usage-volume"><strong>{{ usage.report.tokens.toLocaleString('zh-CN') }} <small>token</small></strong>
            <span v-if="usagePeak" class="spark" aria-hidden="true"><i v-for="d in usage.report.daily" :key="d.day" :style="{height:(100 * d.tokens / usagePeak)+'%'}"></i></span>
          </span>
        </template>
        <small v-else class="usage-period">{{ usage.error ? '用量暂不可读取，打开明细核对' : '正在读取近 7 天用量…' }}</small>
      </router-link>
    </nav>
  </div>
</template>
<script setup>
import { computed, ref } from 'vue'
import AppIcon from './AppIcon.vue'
import TaskBoardStage from './TaskBoardStage.vue'
import { knownCount } from '../utils/countPresentation'
import { recordFolderLabel } from '../utils/imageFolderLabel'
import { canReview, ownsQualityWork } from '../utils/taskBoardStages'

const props = defineProps({ queues: { type:Object, required:true }, canUpload:Boolean, username:String, usage:{type:Object, required:true} })
defineEmits(['retry'])
const selected = ref('all')
const groups = computed(() => [
  { key:'detection', label:'待我检测', ...props.queues.detection },
  { key:'verification', label:'待我复检', ...props.queues.verification }
])
const tabs = computed(() => [
  { key:'all', label:'全部', count:groups.value.every(g => g.total !== null) ? groups.value.reduce((n,g) => n + g.total, 0) : null },
  ...groups.value.map(g => ({key:g.key, label:g.label, count:g.total}))
])
const visibleGroups = computed(() => groups.value.filter(g => selected.value === 'all' || selected.value === g.key))
const preview = computed(() => visibleGroups.value.flatMap(group => group.items.map(row => ({
  kind:group.key, row, number:recordFolderLabel(row, group.key === 'verification' ? 'JY' : 'JC')
}))))
const reading = computed(() => visibleGroups.value.some(g => g.total === null && !g.error))
const pendingLocation = computed(() => ({ path:'/inspection/tasks', query:{ inbox:'1', kind:selected.value === 'all' ? undefined : selected.value } }))
const reviewReady = row => ownsQualityWork(row, props.username) && Number(row.independentVerifier) && canReview(row)
function actionLabel(kind, row) {
  if (kind === 'detection') {
    if (row.modelStatus === 'FAILED') return '处理失败任务'
    return row.modelStatus === 'READY' ? '处理检测' : '查看进度'
  }
  return reviewReady(row) ? '办理复检' : '查看任务'
}
function destination(kind, row) {
  const query = { inbox:'1', kind, keyword:row.taskNumber || row.taskId }
  if (kind === 'verification' && reviewReady(row)) Object.assign(query, { taskId:row.taskId, boardAction:'review' })
  return { path:'/inspection/tasks', query }
}
const usagePeak = computed(() => props.usage.report?.daily.reduce((max, d) => Math.max(max, d.tokens), 0) ?? 0)
const shortcuts = computed(() => [
  props.canUpload ? {label:'我的上传记录', icon:'FolderOpened', path:'/inspection/uploads/mine'} : {label:'设备使用记录',icon:'Monitor',path:'/device-records'},
  {label:'检测记录',icon:'Picture',path:'/inspection/history'},
  {label:'单图检测与对比',icon:'Operation',path:'/inspection/workbench'}
])
</script>
<style scoped>
.employee-desk { display:grid; grid-template-columns:minmax(0,2.2fr) minmax(214px,.85fr); gap:16px; align-items:start; }
.inbox-panel,.tools-panel { min-width:0; border:1px solid var(--app-border); border-radius:var(--app-radius-md); background:var(--app-surface); padding:18px 20px; }
.desk-heading,.desk-heading a,.row-link,.more-link a { display:flex; align-items:center; gap:5px; }
.desk-heading { justify-content:space-between; gap:12px; flex-wrap:wrap; }
.employee-desk h2 { margin:0; font-size:20px; font-weight:650; color:var(--app-text); line-height:1.4; }
.desk-heading a,.more-link a,.row-link,.read-error button { color:var(--app-primary-active); text-decoration:none; font-size:14px; font-weight:550; }
.inbox-tabs { display:flex; flex-wrap:wrap; gap:6px; margin:12px 0; }
.inbox-tabs button { min-height:34px; padding:3px 11px; background:transparent; color:var(--app-text-secondary); border:1px solid transparent; border-radius:var(--app-radius-sm); font:inherit; font-size:14px; cursor:pointer; }
.inbox-tabs button[aria-pressed=true] { background:var(--app-primary-soft); border-color:var(--el-color-primary-light-8); color:var(--app-primary-active); font-weight:600; }
.inbox-tabs button span { margin-left:3px; font-variant-numeric:tabular-nums; }
.inbox-table { width:100%; table-layout:fixed; border-collapse:collapse; color:var(--app-text); font-size:15px; }
.inbox-table th,.inbox-table td { padding:10px 4px; text-align:left; overflow-wrap:anywhere; }
.inbox-table thead th { border-block:1px solid var(--app-border); background:var(--app-surface-muted); font-size:13px; color:var(--app-text-secondary); font-weight:500; }
.inbox-table thead th:nth-child(1) { width:25%; }
.inbox-table thead th:nth-child(2) { width:42%; }
.inbox-table thead th:nth-child(3) { width:12%; }
.inbox-table th:first-child { padding-left:9px; }
.inbox-table tbody tr + tr { border-top:1px solid var(--app-border); }
.inbox-table tbody th strong,.inbox-table tbody th small { display:block; line-height:1.5; }
.inbox-table tbody th strong { font-weight:600; } .inbox-table tbody th small { font-size:12px; font-weight:400; color:var(--app-text-secondary); }
.inbox-table td.image-count { font-variant-numeric:tabular-nums; }
.row-link { display:inline-flex; min-height:32px; padding:2px 8px; background:var(--app-primary-soft); border-radius:var(--app-radius-sm); white-space:nowrap; }
.desk-note,.read-error,.inbox-empty { margin:13px 0; font-size:14px; color:var(--app-text-secondary); }
.read-error button { border:0; background:none; cursor:pointer; padding:5px; }
.inbox-empty { display:flex; gap:8px; align-items:center; min-height:54px; }
.more-link { display:flex; margin:8px 0 0; }
.tools-panel h2 { margin:0 0 7px; }
.tools-panel a { display:grid; grid-template-columns:auto minmax(0,1fr) auto; align-items:center; gap:10px; padding:8px 2px; color:var(--app-text); text-decoration:none; font-size:15px; }
.tools-panel a + a { border-top:1px solid var(--app-border); }
.tools-panel a>.el-icon { color:var(--app-text-muted); }
.tool-icon { display:grid; place-items:center; width:30px; height:30px; border-radius:var(--app-radius-sm); color:var(--app-primary); background:var(--app-primary-light); }
.tools-panel a.personal-usage { display:flex; flex-direction:column; align-items:stretch; gap:1px; margin-top:4px; padding:9px 3px 0; }
.usage-heading,.usage-volume { display:flex; align-items:baseline; justify-content:space-between; flex-wrap:wrap; gap:3px 8px; }
.usage-heading { font-weight:600; }
.usage-volume { flex-wrap:nowrap; }
.usage-heading .el-icon,.usage-period,.usage-volume small { color:var(--app-text-secondary); }
.usage-period,.usage-volume small { font-size:12px; font-weight:400; }
.usage-volume strong { font-size:21px; color:var(--app-text); font-weight:600; font-variant-numeric:tabular-nums; }
.spark { display:flex; align-items:flex-end; gap:3px; height:21px; flex:0 1 62px; min-width:20px; border-bottom:1px solid var(--app-border); }
.spark i { flex:1; border-radius:2px 2px 0 0; background:var(--app-primary); }
.employee-desk a:hover,.read-error button:hover { color:var(--app-primary-active); text-decoration:underline; }
.employee-desk :is(a,button):focus-visible { outline:2px solid var(--app-primary); outline-offset:2px; }
@container dashboard (max-width:850px) {
  .employee-desk { grid-template-columns:minmax(0,1fr); }
  .tools-panel { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:0 14px; }
  .tools-panel h2 { grid-column:1/-1; }
  .tools-panel a { border-top:1px solid var(--app-border); }
}
@container dashboard (max-width:510px) {
  .inbox-panel,.tools-panel { padding:14px 10px; }
  .inbox-table thead th:nth-child(2) { width:39%; } .row-link { padding-inline:3px; white-space:normal; } .row-link>.el-icon { display:none; }
}
</style>
