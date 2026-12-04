<template>
  <section v-if="rows.length || runId || active" ref="root" class="reply-process" :class="{ 'is-open': open, 'is-active': active }">
    <button type="button" class="reply-process-heading" :aria-expanded="open" :aria-controls="bodyId" @click="toggle">
      <span class="reply-process-title">{{ heading }}</span>
      <AppIcon v-if="active" name="Refresh" :size="14" class="reply-process-spin" />
      <AppIcon name="ArrowDown" :size="14" class="reply-process-chevron" />
      <small v-if="executionClockStatus==='UNRESOLVED'" :title="executionClockHint(executionClockStatus,executionSourceWallTimes)">历史关联时区未确认</small>
    </button>
    <div v-show="open" :id="bodyId" class="reply-process-body">
      <details v-if="steps.length" class="reply-process-group" open>
        <summary><AppIcon name="ArrowDown" :size="13" class="reply-process-chevron" /><span>{{ groupSummary }}</span></summary>
        <ol class="reply-process-steps">
          <li v-for="step in steps" :key="step.key">
            <details class="process-step" :data-kind="step.kind" :data-status="step.status">
              <summary>
                <span class="process-step-icon" :class="{ 'is-spinning': ['calling','awaiting-result'].includes(step.status) }"><AppIcon :name="['calling','awaiting-result'].includes(step.status) ? 'Refresh' : step.icon" :size="15" /></span>
                <span class="process-step-label">{{ step.label }}</span>
                <span class="process-step-dot" aria-hidden="true">·</span>
                <span class="process-step-desc" :title="step.desc">{{ step.desc }}</span>
                <span v-if="step.status==='failed'" class="process-step-flag is-failed">失败</span>
                <span v-else-if="step.status==='unconfirmed'" class="process-step-flag">未收到返回</span>
                <span v-if="toolTime(step.durationMs)" class="process-step-time">{{ toolTime(step.durationMs) }}</span>
              </summary>
              <div class="process-step-detail">
                <header><span>{{ step.tool ? '工具调用记录' : '模型调用记录' }}</span><button v-if="step.tool" type="button" class="tool-call-copy" aria-label="复制工具调用记录" @click="copy(step.tool)"><AppIcon name="DocumentCopy" :size="13" /></button></header>
                <dl v-if="step.tool">
                  <dt>工具</dt><dd>{{ step.tool.name }}</dd>
                  <template v-if="step.tool.args"><dt>参数</dt><dd class="process-step-code">{{ step.tool.args }}</dd></template>
                  <dt>调用编号</dt><dd>{{ step.tool.id }}</dd>
                  <dt>状态</dt><dd>{{ toolStatus(step.status) }}</dd>
                  <template v-if="step.tool.agent"><dt>执行助手</dt><dd>{{ step.tool.agent }}</dd></template>
                  <template v-if="toolTime(step.durationMs)"><dt>耗时</dt><dd>{{ toolTime(step.durationMs) }}</dd></template>
                </dl>
                <dl v-else>
                  <template v-if="step.route.agent"><dt>助手</dt><dd>{{ step.route.agent }}</dd></template>
                  <dt>模型</dt><dd>{{ step.route.text }}</dd>
                  <template v-if="toolTime(step.durationMs)"><dt>耗时</dt><dd>{{ toolTime(step.durationMs) }}</dd></template>
                </dl>
                <p v-if="step.tool?.result" class="process-step-result">{{ step.tool.result }}</p>
                <p v-if="copyState" role="status">{{ copyState }}</p>
              </div>
            </details>
          </li>
        </ol>
      </details>
      <p v-if="!steps.length && !saved.error" class="tool-execution-notice">{{ !saved.known || active ? '等待执行记录' : '本轮未记录模型或工具调用' }}</p>
      <button v-if="saved.known && !saved.complete && !saved.error" type="button" class="tool-execution-reload" @click="reader?.read()">继续读取记录</button>
      <p v-if="saved.truncated" class="tool-execution-notice">当前仅展示近期记录</p>
      <p v-if="saved.error" class="tool-execution-notice" role="status">{{ saved.error }}<button v-if="!saved.denied" type="button" class="tool-execution-reload" @click="reader?.read()">重新读取</button></p>
    </div>
  </section>
</template>
<script setup>
import {computed,onBeforeUnmount,onMounted,ref,watch} from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import {ToolExecutionReader,toolRows,modelRouteRows,toolTitle,toolStatus,toolTime,executionClockHint,processSteps,processSummary,processHeading,processDuration} from '@/utils/toolExecution'
import '@/assets/tool-execution.css'
const props=defineProps({sessionId:String,runId:String,events:{type:Array,default:()=>[]},active:Boolean,executionClockStatus:String,executionSourceWallTimes:Object})
const saved=ref({events:[],known:false,complete:true}),copyState=ref(''),open=ref(props.active),now=ref(Date.now())
const bodyId='reply-process-'+Math.random().toString(36).slice(2,10)
const mountedAt=Date.now()
let reader,ticker,observer
const root=ref(null)
// Finished runs read their summary once they scroll into view, so the heading can show the elapsed time.
onMounted(()=>{
  if(props.active||!props.runId||typeof IntersectionObserver==='undefined'||!root.value)return
  observer=new IntersectionObserver(entries=>{if(entries.some(entry=>entry.isIntersecting)){observer?.disconnect();observer=null;if(!saved.value.known&&!saved.value.denied)reader?.read()}},{rootMargin:'200px'})
  observer.observe(root.value)
})
watch(()=>[props.sessionId,props.runId],()=>{reader?.close();reader=new ToolExecutionReader({onChange:value=>{saved.value=value}});saved.value=reader.open(props.sessionId,props.runId,props.active);copyState.value=''}, {immediate:true})
watch(()=>props.active,value=>{reader?.setActive(value);open.value=value;tick(value)},{immediate:true})
function tick(value){clearInterval(ticker);ticker=value?setInterval(()=>{now.value=Date.now()},1000):null;now.value=Date.now()}
onBeforeUnmount(()=>{reader?.close();clearInterval(ticker);observer?.disconnect()})
const rows=computed(()=>saved.value.denied?[]:toolRows([...saved.value.events,...props.events]))
const displayRows=computed(()=>rows.value.map(tool=>!props.active&&['calling','awaiting-result'].includes(tool.status)?{...tool,status:'unconfirmed'}:tool))
const routes=computed(()=>saved.value.denied?[]:modelRouteRows(saved.value.models,saved.value.phase))
const steps=computed(()=>processSteps(routes.value,displayRows.value))
const groupSummary=computed(()=>processSummary(steps.value))
const phase=computed(()=>props.active?'RUNNING':saved.value.phase||'finished')
const elapsed=computed(()=>{
  const recorded=processDuration(saved.value.startedAt,props.active?'':saved.value.endedAt,now.value)
  return recorded ?? (props.active?now.value-mountedAt:null)
})
const heading=computed(()=>processHeading(phase.value,props.active,elapsed.value))
function toggle(){open.value=!open.value;if(open.value && props.runId && !saved.value.denied && (!saved.value.known || !saved.value.complete || saved.value.phase==='RUNNING'))reader?.read()}
async function copy(tool){try{await navigator.clipboard.writeText([toolTitle(tool.name),tool.name,toolStatus(tool.status),'调用编号 '+tool.id,tool.agent?'执行助手 '+tool.agent:'',toolTime(tool.durationMs)].filter(Boolean).join('\n'));copyState.value='已复制调用记录'}catch{copyState.value='复制未完成，请手动选择调用记录'}}
</script>
