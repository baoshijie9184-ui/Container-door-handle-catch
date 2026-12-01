<template>
  <section v-if="task && compact" class="board-context" aria-label="当前复检任务">
    <header><strong>{{ folderName }}</strong><span>{{ value('assignee') || '待分派' }}</span><StatusBadge domain="flow" :code="value('flowStatus')" /></header>
    <details><summary>任务信息</summary><div>任务号 <TaskNumber :task-id="task.taskId" :number="task.verificationNumber || task.taskNumber" stage="JY" /><span v-if="value('dueAt')"> · 截止 {{ deadline }}</span></div></details>
  </section>
  <section v-else-if="task" class="quality-task-context" aria-label="当前复检任务">
    <header><span class="quality-context-icon"><AppIcon :name="operationIcon" :size="20" /></span><div><small>当前任务</small><strong><TaskNumber :task-id="task.taskId" :number="task.verificationNumber || task.taskNumber" stage="JY" /></strong></div><StatusBadge domain="flow" :code="value('flowStatus')" /></header>
    <dl><div><dt>责任人</dt><dd>{{ value('assignee') || '未记录责任人' }}</dd></div><div><dt>截止时间</dt><dd>{{ deadline }}</dd></div><div><dt>复检</dt><dd><StatusBadge domain="review" :code="value('reviewStatus')" :historical-self-review="value('historicalSelfReview')" /></dd></div><div><dt>已记录的确认缺陷数</dt><dd>{{ confirmedDefects }}</dd></div></dl>
    <p>{{ operationNote }}</p>
  </section>
</template>

<script setup>
import { computed } from 'vue'
import AppIcon from './AppIcon.vue'
import StatusBadge from './StatusBadge.vue'
import { qualityReviewCountText } from '@/utils/qualityRecords'
import { recordFolderLabel } from '@/utils/imageFolderLabel'
import { beijingDateTime } from '@/utils/beijingTime'
const props=defineProps({task:Object,compact:Boolean,operation:{type:String,default:'review'}})
const value = key => props.task?.[key] ?? props.task?.result?.[key]
const folderName=computed(()=>recordFolderLabel({...props.task?.result, ...props.task}, 'JY'))
const deadline=computed(()=>{const due=value('dueAt');return due?beijingDateTime(due)||'时间未记录':'未记录截止时间'})
const confirmedDefects=computed(()=>qualityReviewCountText(value('reviewStatus'),value('confirmedDefectCount')))
const operationIcon=computed(()=>({review:'Search',assignment:'User',disposition:'DocumentChecked',rework:'Edit'})[props.operation]||'Tickets')
const operationNote=computed(()=>({
  review:'对照原图、模型输出及人工判断后提交复检。复检结论与任务放行、报告审批分别记录。',
  assignment:'从员工账号中选择责任人，文字姓名不代替账号选择；核对站点、截止时间与本次分派对象。',
  disposition:'按复检结论选择后续处置；不满足条件时不能直接放行，报告仍需独立审批。',
  rework:'回填返工事实与证据。原处置要求重新检测时，返工记录不能代替实际重新检测。'
})[props.operation]||'提交前请核对当前任务与操作内容。')
</script>

<style scoped>
.board-context{margin-bottom:16px;padding-bottom:12px;border-bottom:1px solid var(--app-border)}
.board-context header{display:flex;align-items:center;flex-wrap:wrap;gap:6px 14px}
.board-context strong{font-size:16px;overflow-wrap:anywhere}.board-context span,.board-context details{color:var(--app-text-secondary);font-size:13px}
.board-context details{margin-top:6px;overflow-wrap:anywhere}.board-context summary{width:fit-content;cursor:pointer}

.quality-task-context { margin-bottom:20px; padding:16px; border:1px solid var(--app-border); border-radius:10px; background:var(--app-primary-light); }
.quality-task-context header { display:flex; align-items:flex-start; flex-wrap:wrap; gap:10px; }
.quality-context-icon { display:grid; place-items:center; flex:0 0 36px; height:36px; width:36px; border-radius:9px; color:var(--app-primary); background:var(--app-primary-soft); }
.quality-task-context header > div { flex:1 1 180px; min-width:0; display:grid; gap:4px; }
.quality-task-context header small { color:var(--app-text-secondary); font-size:12px; }
.quality-task-context header strong { font-size:13px; font-weight:650; color:var(--app-text); overflow-wrap:anywhere; line-height:1.7; }
.quality-task-context dl { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:14px; margin:18px 0 0; }
.quality-task-context dl > div { min-width:0; }
.quality-task-context dt { font-size:12px; line-height:1.85; color:var(--app-text-secondary); }
.quality-task-context dd { margin:4px 0 0; font-size:12px; line-height:1.8; color:var(--app-text); overflow-wrap:anywhere; }
.quality-task-context p { margin:14px 0 0; padding-top:12px; border-top:1px solid var(--app-border); font-size:12px; color:var(--app-text-secondary); line-height:1.85; }
@media(max-width:480px) { .quality-task-context { padding:12px; } .quality-task-context dl { grid-template-columns:minmax(0,1fr); gap:10px; } }
</style>
