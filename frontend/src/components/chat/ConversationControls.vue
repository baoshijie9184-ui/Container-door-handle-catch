<template>
 <div class="conversation-control-host">
  <el-dialog v-model="optionsOpen" class="queue-edit-dialog conversation-options-dialog" title="任务操作" width="min(560px,calc(100vw - 32px))" append-to-body :close-on-click-modal="!busy" :close-on-press-escape="!busy" :show-close="!busy">
  <div class="conversation-control-bar"><span role="status"><StatusBadge domain="executionPhase" :code="state.run?.phase" :label="state.run?controlPhaseLabels[state.run.phase]:'状态待核对'" /></span><div><slot name="navigation" />
   <el-button v-if="state.run?.local&&state.run.phase==='RUNNING'" size="small" :icon="VideoPause" :disabled="busy" @click="command('pause')">暂停任务</el-button>
   <el-button v-if="state.run?.local&&['PAUSED','PAUSE_REQUESTED'].includes(state.run.phase)" size="small" :icon="VideoPlay" :disabled="busy" @click="command('resume')">继续任务</el-button>
   <el-button v-if="state.run?.local&&state.run.runId" size="small" type="danger" plain :disabled="busy" @click="command('cancel')">取消任务</el-button>
   <el-button size="small" :icon="Refresh" :disabled="busy" @click="client.poll()">刷新</el-button>
  </div></div>
  <details class="control-help"><summary>执行说明</summary><p class="control-note">暂停在安全切点生效，当前调用可能继续完成；仅在服务进程存活期间继续。排队输入 15 分钟有效，失败不自动重试。</p></details>
  <details v-if="receipts.length" class="control-help"><summary>最近交付记录</summary><p v-for="item in receipts" :key="item.id" class="control-receipt"><span>{{ item.mode==='NEXT_STEP'?'补充要求':'消息' }}</span><StatusBadge domain="queuedInput" :code="item.status" :label="inputStatusLabels[item.status]" /><small>{{ item.id.slice(0,8) }}</small></p></details>
  <p v-if="error||state.error" class="control-error" role="alert">{{ error||state.error }}</p>
  <p v-if="state.queueEnabled===false" class="queue-preference">消息排队已关闭，已有消息继续处理<button type="button" @click="client.setQueueEnabled(true)">开启排队</button></p>
  <template #footer><el-button :disabled="busy" @click="optionsOpen=false">关闭</el-button></template>
  </el-dialog>
  <div v-if="(state.enabled&&!editing&&!optionsOpen&&(error||state.error)) || (deliveryNotice && !optionsOpen && !editing)" class="conversation-control-banners">
    <p v-if="state.enabled&&!editing&&!optionsOpen&&(error||state.error)" class="control-error conversation-control-error" role="alert">{{ error||state.error }}</p>
    <p v-if="deliveryNotice && !optionsOpen && !editing" class="control-note" role="status">{{ deliveryNotice }}</p>
  </div>
  <section v-if="showQueue" class="conversation-controls" aria-label="待处理消息队列">
  <p v-if="state.queueEnabled===false&&!optionsOpen" class="queue-preference" role="status"><AppIcon name="Clock" :size="14" /><span>消息排队已关闭</span><button type="button" :disabled="busy" @click="client.setQueueEnabled(true)">开启排队</button></p>
  <p v-if="pending.length" class="queue-count" role="status">{{ state.queueEnabled===false?'已有 ':'' }}{{ pending.length }} 条消息待处理</p>
  <TransitionGroup v-if="pending.length" name="queue-row" tag="ol" class="conversation-queue" aria-label="待处理消息" @dragstart="sorting.start" @dragover="sorting.over" @drop="sorting.drop" @dragend="sorting.end">
   <li v-for="(item,index) in pending" :key="item.id" :data-queue-id="item.id">
    <button v-if="canSort(item)" class="queue-grip" type="button" draggable="true" :disabled="busy"
      :aria-label="'调整第 '+(index+1)+' 条消息顺序'" title="拖动排序，或使用上下方向键"
      @keydown.up.prevent="sorting.adjacent(item.id,-1)" @keydown.down.prevent="sorting.adjacent(item.id,1)">
      <AppIcon name="Rank" :size="16" />
    </button>
    <svg v-else class="queue-entry-icon" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" aria-hidden="true"><path d="M3 3v6a3 3 0 0 0 3 3h14m-5-5 5 5-5 5" /></svg>
    <p class="queue-content" :title="item.content">{{ item.content }}</p>
    <span v-if="item.clockStatus==='UNRESOLVED'" class="queue-steering-status">历史时区未确认 · 需核对</span>
    <span v-else-if="item.mode==='NEXT_STEP'" class="queue-steering-status">等待引导</span>
    <button v-else type="button" class="queue-steer" :disabled="busy||!canGuide(state.run)" title="将这条消息发给当前 Agent" @click="steer(item)"><el-icon aria-hidden="true"><Right /></el-icon>引导</button>
    <button type="button" class="queue-icon-button" :aria-label="'撤回第 '+(index+1)+' 条待处理消息'" title="撤回消息" :disabled="busy||item.clockStatus==='UNRESOLVED'" @click="withdraw(item)"><el-icon aria-hidden="true"><Delete /></el-icon></button>
    <el-dropdown trigger="click" :disabled="busy||item.clockStatus==='UNRESOLVED'" @command="action=>rowAction(action,item)"><button type="button" class="queue-icon-button" aria-label="更多消息操作" title="更多消息操作" :disabled="busy||item.clockStatus==='UNRESOLVED'"><el-icon aria-hidden="true"><MoreFilled /></el-icon></button><template #dropdown><el-dropdown-menu><el-dropdown-item command="edit" :icon="Edit">编辑消息</el-dropdown-item><el-dropdown-item v-if="canSort(item)" command="up" :disabled="item.id===movable[0].id">上移</el-dropdown-item><el-dropdown-item v-if="canSort(item)" command="down" :disabled="item.id===movable.at(-1).id">下移</el-dropdown-item><el-dropdown-item command="close-queue" :icon="Close" :disabled="state.queueEnabled===false">关闭排队</el-dropdown-item></el-dropdown-menu></template></el-dropdown>
   </li>
  </TransitionGroup>
  </section>

  <el-dialog v-model="editing" class="queue-edit-dialog" title="编辑待处理消息" width="min(520px,calc(100vw - 32px))" append-to-body :close-on-click-modal="false" :close-on-press-escape="!busy" :show-close="!busy">
   <p class="control-edit-note">{{ editItem?.mode==='NEXT_STEP'?'此消息将在当前任务的安全切点交付':'此消息排到后续轮次处理' }}。保存失败时保留草稿，不会自动重试。</p>
   <el-input v-model="editText" type="textarea" :rows="4" :disabled="busy" show-word-limit :maxlength="editItem?.mode==='NEXT_STEP'?4000:8000" aria-label="待处理消息内容"/>
   <p v-if="editStale&&!busy" role="status" class="control-error">原消息已变化、交付或尚未读取，请先复制编辑内容，再关闭并核对当前队列。</p>
   <p v-if="error||state.error" class="control-error" role="alert">{{ error||state.error }}</p>
   <template #footer><el-button :disabled="busy" @click="editing=false">取消</el-button><el-button type="primary" :loading="busy" :disabled="editStale||!editText.trim()" @click="saveEdit">保存修改</el-button></template>
  </el-dialog>
 </div>
</template>
<script setup>
import {ref,computed,watch,onBeforeUnmount} from 'vue'
import {ElMessageBox} from 'element-plus'
import {VideoPause,VideoPlay,Refresh,Right,Delete,MoreFilled,Edit,Close} from '@element-plus/icons-vue'
import {ConversationControlClient,canGuide,controlPhaseLabels,inputStatusLabels,showConversationQueue,latestDeliveryNotice,visibleQueuedInputs} from '@/utils/conversationControl'
import {queueSorting} from '@/utils/conversationQueueSort'
import '@/assets/conversation-control.css'
const props=defineProps({sessionId:String}),emit=defineEmits(['snapshot','refresh','user-cancelled'])
const state=ref({enabled:false,run:null,inputs:[]}),busy=ref(false),error=ref(''),notice=ref(''),cancelledInputId=ref(''),editing=ref(false),editText=ref(''),editItem=ref(null)
const optionsOpen=ref(false),showQueue=computed(()=>showConversationQueue(state.value))
const client=new ConversationControlClient({base:(import.meta.env.VITE_API_URL||'').replace(/\/$/,'')+'/api/agent/conversations',onState:value=>{state.value=value;emit('snapshot',value)},onRefresh:session=>emit('refresh',session)})
let ready=Promise.resolve()
watch(()=>props.sessionId,session=>{error.value='';notice.value='';cancelledInputId.value='';editing.value=false;optionsOpen.value=false;busy.value=false;ready=client.open(session)},{immediate:true})
onBeforeUnmount(()=>client.close())
const deliveryNotice=computed(()=>{
 if(notice.value)return notice.value
 const latest=state.value.inputs?.[0]
 if(latest?.status==='FAILED'&&cancelledInputId.value&&(cancelledInputId.value==='__cancelled__'||cancelledInputId.value===latest.id))return '已停止本次回复，可直接继续对话。'
 return latestDeliveryNotice(state.value)
})
const pending=computed(()=>visibleQueuedInputs(state.value.inputs).reverse())
const movable=computed(()=>pending.value.filter(item=>item.clockStatus!=='UNRESOLVED'))
const canSort=item=>movable.value.length>1 && item.clockStatus!=='UNRESOLVED'
const sorting=queueSorting(()=>movable.value,order=>{if(!busy.value)mutate(()=>client.reorder(order)).catch(()=>{})})
function rowAction(action,item){
 if(action==='edit') edit(item)
 else if(action==='close-queue') client.setQueueEnabled(false)
 else sorting.adjacent(item.id,action==='up'?-1:1)
}
watch(()=>props.sessionId,sorting.end)
const receipts=computed(()=>state.value.inputs.filter(item=>item.status!=='QUEUED').slice(0,3))
const editStale=computed(()=>{const current=state.value.inputs.find(item=>item.id===editItem.value?.id);return !current||current.status!=='QUEUED'||current.revision!==editItem.value?.revision})
async function mutate(action){const generation=client.generation;busy.value=true;error.value='';notice.value='';try{return await action()}catch(cause){if(generation===client.generation)error.value=cause.message;throw cause}finally{if(generation===client.generation)busy.value=false}}
async function command(action){const generation=client.generation,runId=state.value.run?.runId;if(action==='cancel'){try{await ElMessageBox.confirm('取消本轮执行，排队消息保留并在本轮结束后处理。如需停止后续消息，请先逐条撤回。已完成的工具操作不会回滚。','取消任务',{confirmButtonText:'确认取消',cancelButtonText:'继续执行'})}catch{return}if(generation!==client.generation)return;const latestRun=state.value.run;if(!latestRun?.runId||latestRun.phase==='IDLE'||latestRun.phase==='AWAITING_RECOVERY'){cancelledInputId.value=state.value.inputs?.[0]?.id||'__cancelled__';emit('user-cancelled',runId);notice.value='当前任务已结束，可直接继续输入。';return}if(runId!==latestRun.runId){error.value='当前任务已变化，请重新核对后操作';return}cancelledInputId.value=state.value.inputs?.[0]?.id||'__cancelled__';emit('user-cancelled',runId)}try{await mutate(()=>client.command(action))}catch{/* 状态已显示，用户手动核对 */}}
function edit(item){error.value='';editItem.value=item;editText.value=item.content;editing.value=true}
async function saveEdit(){if(busy.value||editStale.value||!editText.value.trim())return;const generation=client.generation,item=editItem.value;try{await mutate(()=>client.change(item,editText.value));if(generation===client.generation&&editItem.value?.id===item.id)editing.value=false}catch{/* 保留草稿 */}}
async function withdraw(item){try{await mutate(()=>client.change(item,null))}catch{/* 结果已显示，不重试 */}}
async function steer(item){try{await mutate(()=>client.steer(item))}catch{/* 保留同一条消息，不重发 */}}
defineExpose({ready:async()=>{await ready;return client.enabled},submit:content=>mutate(()=>client.submit(content)),guide:(content,runId)=>mutate(()=>client.guide(content,runId)),cancel:()=>command('cancel'),openOptions:()=>{if(state.value.enabled)optionsOpen.value=true}})
</script>
