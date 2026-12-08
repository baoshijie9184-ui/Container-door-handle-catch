<template>
  <div class="page-shell personal-profile-page">
    <PageHero :title="supervisor ? '个人资料审批' : '个人信息'" icon="User" :description="supervisor ? undefined : '个人资料修改经主管审批后生效。'">
      <template #actions><el-button :loading="loading" :disabled="saving" @click="load()"><AppIcon name="Refresh" :size="16" />刷新记录</el-button></template>
    </PageHero>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <el-alert v-if="notice" :title="notice" type="success" :closable="false" show-icon />
    <CollaborationRefreshNotice :changed="collaborationChanged" :editing="saving || formOpen || detailOpen" :history-to="{path:'/operations/audit',query:{domain:'EMPLOYEE_PROFILE'}}" @refresh="refreshLatest" />
    <section v-if="!supervisor && profile" class="table-panel profile-official">
      <div class="collection-heading"><h2>当前正式资料</h2><el-button type="primary" :disabled="loading || saving || !!error || pending" @click="openForm()">申请修改</el-button></div>
      <dl class="profile-facts"><div v-for="item in facts" :key="item.label"><dt>{{ item.label }}</dt><dd>{{ item.value || '未填写' }}</dd></div></dl>
      <p class="profile-note">工号、人员类别、部门、入职日期及在岗状态由主管维护。</p>
      <el-alert v-if="pending" title="已有申请待主管审核。" type="warning" :closable="false" show-icon />
    </section>
    <section class="table-panel">
      <div class="collection-heading"><h2>{{ supervisor ? '资料修改申请' : '我的修改记录' }}</h2><span>{{ total===null ? '正在读取' : `共 ${total} 条` }}</span>
        <el-select v-model="status" aria-label="筛选资料申请状态" :disabled="loading || saving" @change="load(1)" style="width:160px"><el-option label="全部状态" value="" /><el-option v-for="(label,key) in profileStatus" :key="key" :label="label" :value="key" /></el-select>
      </div>
      <el-table :data="rows" v-loading="loading" aria-label="个人资料修改记录">
        <template #empty><CollectionEmptyState :loading="loading" :error="error" empty-title="暂无修改申请" @retry="load()" /></template>
        <el-table-column v-if="supervisor" label="申请人" min-width="160"><template #default="{row}"><strong>{{ row.applicantName }}</strong><div class="profile-note">{{ row.employeeNumber }} · {{ typeLabel(row.employeeType) }}</div></template></el-table-column>
        <el-table-column label="修改内容" min-width="180"><template #default="{row}">{{ changedLabels(row).join('、') }}</template></el-table-column>
        <el-table-column label="状态" min-width="140"><template #default="{row}"><el-tag :type="profileStatusType[row.status]">{{ profileStatus[row.status] || row.status }}</el-tag></template></el-table-column>
        <el-table-column label="提交时间" min-width="180"><template #default="{row}">{{ time(row.createdAt) }}</template></el-table-column>
        <el-table-column label="操作" width="140"><template #default="{row}"><el-button size="small" :type="supervisor && row.status==='PENDING' ? 'primary' : 'default'" :disabled="saving" @click="openDetail(row)">{{ supervisor && row.status==='PENDING' ? '审核' : '查看详情' }}</el-button></template></el-table-column>
      </el-table>
      <AppPagination v-if="total!==null" :current-page="page" :page-size="pageSize" :total="total" :loading="loading" :disabled="saving" @current-change="load" @size-change="changePageSize" />
    </section>

    <el-dialog v-model="formOpen" title="申请修改个人信息" width="min(600px,94vw)" :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving">
      <p class="profile-note">{{ profile?.employeeNumber }} · 审核通过后才更新正式资料。</p>
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top" :disabled="saving || uncertain" @submit.prevent="submit">
        <el-form-item label="姓名" prop="name"><el-input v-model="form.name" maxlength="50" /></el-form-item>
        <el-form-item label="性别"><el-select v-model="form.gender"><el-option label="未填写" value="" /><el-option label="男" value="男" /><el-option label="女" value="女" /></el-select></el-form-item>
        <el-form-item label="联系方式" prop="contact"><el-input v-model="form.contact" maxlength="50" placeholder="手机号或邮箱" /></el-form-item>
        <el-form-item label="修改说明" prop="reason"><el-input v-model="form.reason" type="textarea" :rows="3" maxlength="500" show-word-limit placeholder="说明需要更新资料的原因" /></el-form-item>
      </el-form>
      <el-alert v-if="actionError" :title="actionError" :type="uncertain ? 'warning' : 'error'" :closable="false" show-icon />
      <template #footer><el-button :disabled="saving" @click="formOpen=false">关闭</el-button><el-button type="primary" :loading="saving" @click="submit">{{ uncertain ? '重试本次提交' : '提交主管审核' }}</el-button></template>
    </el-dialog>
    <el-dialog v-model="detailOpen" :title="supervisor && selected?.status==='PENDING' ? '审核个人资料修改' : '修改申请详情'" width="min(720px,94vw)" :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving">
      <template v-if="selected">
        <div class="profile-detail-heading"><strong>{{ selected.applicantName }}（{{ selected.employeeNumber }}）</strong><el-tag :type="profileStatusType[selected.status]">{{ profileStatus[selected.status] }}</el-tag></div>
        <el-table :data="detailChanges" aria-label="个人信息修改前后对比"><el-table-column prop="label" label="修改项" width="100" /><el-table-column label="原资料" min-width="180"><template #default="{row}">{{ row.before || '未填写' }}</template></el-table-column><el-table-column label="申请修改为" min-width="180"><template #default="{row}"><strong>{{ row.after || '未填写' }}</strong></template></el-table-column></el-table>
        <p class="profile-reason"><strong>修改说明：</strong>{{ selected.reason }}</p>
        <p v-if="selected.reviewer" class="profile-reason">处理人：{{ selected.reviewer }} · {{ time(selected.finishedAt) }}<br />{{ selected.decisionReason }}</p>
        <el-form v-if="supervisor && selected.status==='PENDING'" label-position="top"><el-form-item label="审核说明（退回时必填）"><el-input v-model="reviewReason" :disabled="saving || uncertain" type="textarea" :rows="3" maxlength="500" show-word-limit /></el-form-item></el-form>
        <el-alert v-if="actionError" :title="actionError" :type="uncertain ? 'warning' : 'error'" :closable="false" show-icon />
      </template>
      <template #footer>
        <el-button :disabled="saving" @click="detailOpen=false">关闭</el-button>
        <el-button v-if="uncertain" type="primary" :loading="saving" @click="sendCommand">重试本次操作</el-button>
        <template v-else-if="selected?.status==='PENDING'">
          <template v-if="supervisor"><el-button type="danger" plain :disabled="saving" @click="decide('REJECT')">退回申请</el-button><el-button type="primary" :loading="saving" @click="decide('APPROVE')">审核通过</el-button></template>
          <el-button v-else type="warning" :loading="saving" @click="withdraw">撤回申请</el-button>
        </template>
        <el-button v-else-if="!supervisor && !pending && ['REJECTED','WITHDRAWN'].includes(selected?.status)" type="primary" :disabled="loading || !!error" @click="openForm(selected)">重新申请</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed,ref,reactive,watch,onBeforeUnmount } from 'vue'
import { useUserStore } from '../../stores/user'
import { captureAccountRequest } from '../../api/request'
import { employeeTypeLabel } from '../../utils/employeeNumbers'
import { beijingDateTime } from '../../utils/beijingTime'
import { profileFields,profileStatus,profileStatusType,profileChanges,profileHasChanges,profileApplyPayload } from '../../utils/personalProfile'
import CollectionEmptyState from '../../components/CollectionEmptyState.vue'
import AppPagination from '../../components/AppPagination.vue'
import CollaborationRefreshNotice from '../../components/CollaborationRefreshNotice.vue'
import { useResourceChanges } from '../../composables/useResourceChanges'
import { useDefaultPageSize } from '../../composables/useDefaultPageSize'
import { clampPage } from '../../utils/pagination'
const { defaultPageSize } = useDefaultPageSize()
const request=captureAccountRequest(),user=useUserStore(),supervisor=computed(()=>user.role==='SUPERVISOR')
const actor=computed(()=>JSON.stringify([user.userId,user.username,user.role,user.accountContext]))
const profile=ref(null),rows=ref([]),pending=ref(false),total=ref(null),page=ref(1),pageSize=ref(defaultPageSize.value),status=ref(supervisor.value?'PENDING':'')
const loading=ref(false),saving=ref(false),error=ref(''),notice=ref(''),actionError=ref(''),uncertain=ref(false)
const formOpen=ref(false),detailOpen=ref(false),formRef=ref(null),selected=ref(null),reviewReason=ref('')
const form=reactive({name:'',gender:'',contact:'',reason:''})
let active=true,generation=0,command=null
onBeforeUnmount(()=>{active=false;generation++})
const unwrap=response=>{if(response.data?.code!==200){const e=new Error(response.data?.message||'请求未成功');e.code=response.data?.code;throw e}return response.data.data}
const message=e=>e.response?.data?.message||e.message||'暂时无法读取，请重试'
const time=value=>value?beijingDateTime(value):'未记录'
const typeLabel=employeeTypeLabel
const facts=computed(()=>[{label:'工号',value:profile.value.employeeNumber},{label:'姓名',value:profile.value.name},{label:'人员类别',value:typeLabel(profile.value.employeeType)},{label:'联系方式',value:profile.value.contact},{label:'性别',value:profile.value.gender},{label:'部门 / 班组',value:profile.value.department},{label:'入职日期',value:profile.value.hireDate},{label:'在岗状态',value:({ACTIVE:'在岗',VACATION:'休假',RESIGNED:'离职'})[profile.value.status]||profile.value.status}])
const changedLabels=row=>profileFields.filter(({key})=>(row.before?.[key]??'')!==(row.changes?.[key]??'')).map(({label})=>label)
const detailChanges=computed(()=>selected.value?profileFields.filter(({key})=>(selected.value.before?.[key]??'')!==(selected.value.changes?.[key]??'')).map(field=>({...field,before:selected.value.before[field.key],after:selected.value.changes[field.key]})):[])
const rules={name:[{required:true,message:'请填写姓名',trigger:'blur'}],contact:[{required:true,message:'请填写联系方式',trigger:'blur'},{pattern:/^1[3-9][0-9]{9}$|^[^\s@]+@[^\s@]+\.[^\s@]+$/,message:'请填写有效手机号或邮箱',trigger:'blur'}],reason:[{required:true,message:'请说明修改原因',trigger:'blur'}]}
async function load(target=page.value,targetSize=pageSize.value){
  if(!active||saving.value)return;const stamp=++generation,scope=actor.value;loading.value=true;error.value=''
  try{
    const calls=[request.get('/api/profile-change-requests',{params:{scope:supervisor.value?'team':'mine',status:status.value||undefined,page:target,size:targetSize}})]
    if(!supervisor.value)calls.push(request.get('/api/personal-profile'),request.get('/api/profile-change-requests',{params:{scope:'mine',status:'PENDING',page:1,size:1}}))
    const result=await Promise.all(calls);if(!active||stamp!==generation||scope!==actor.value)return
    const list=unwrap(result[0]);if(!Array.isArray(list.records)||!Number.isSafeInteger(Number(list.total)))throw new Error('申请列表未完整读取')
    const count=Number(list.total)
    if(target>1&&!list.records.length&&count<=(target-1)*targetSize){
      const fallback=clampPage(target,count,targetSize)
      if(fallback!==target)return load(fallback,targetSize)
    }
    rows.value=list.records;total.value=count;page.value=target;pageSize.value=targetSize
    if(!supervisor.value){profile.value=unwrap(result[1]);pending.value=Number(unwrap(result[2]).total)>0}
  }catch(e){if(active&&stamp===generation&&scope===actor.value)error.value=message(e)}finally{if(active&&stamp===generation)loading.value=false}
}
function changePageSize(nextSize){return load(1,nextSize)}
watch(defaultPageSize,(next,prev)=>{if(pageSize.value===prev && pageSize.value!==next)changePageSize(next)})
function resetAction(){command=null;uncertain.value=false;actionError.value=''}
function openForm(previous){if(pending.value||!profile.value)return;resetAction();Object.assign(form,profileChanges(previous?.changes||profile.value),{reason:''});detailOpen.value=false;formOpen.value=true}
async function openDetail(row){
  resetAction();reviewReason.value='';const scope=actor.value
  try{
    const data=unwrap(await request.get('/api/profile-change-requests/'+row.id));if(!active||scope!==actor.value)return
    // A decision may have arrived while this list was open. Refresh the official
    // profile and pending count together before deriving resubmission actions.
    await load(page.value);if(!active||scope!==actor.value)return
    selected.value=data;detailOpen.value=true
  }catch(e){if(active&&scope===actor.value)error.value=message(e)}
}
async function submit(){
  if(saving.value)return
  if(!uncertain.value){
    if(!await formRef.value.validate().catch(()=>false))return
    if(!profileHasChanges(profile.value,profileChanges(form))){actionError.value='尚未修改个人信息';return}
    command={url:'/api/profile-change-requests',body:profileApplyPayload(profile.value,form,form.reason,crypto.randomUUID()),notice:'修改申请已提交，主管审核通过后生效。'}
  }
  await sendCommand()
}
async function decide(decision){
  if(saving.value)return
  if(decision==='REJECT'&&!reviewReason.value.trim()){actionError.value='退回时请填写说明';return}
  command={url:'/api/profile-change-requests/'+selected.value.id+'/decision',body:{requestId:crypto.randomUUID(),expectedVersion:selected.value.version,decision,reason:reviewReason.value.trim()},notice:decision==='APPROVE'?'审核已通过，正式个人资料已更新。':'申请已退回，正式资料保持不变。'}
  await sendCommand()
}
async function withdraw(){if(saving.value)return;command={url:'/api/profile-change-requests/'+selected.value.id+'/withdraw',body:{requestId:crypto.randomUUID(),expectedVersion:selected.value.version},notice:'申请已撤回，可以重新填写。'};await sendCommand()}
async function sendCommand(){
  if(!command||saving.value)return;const scope=actor.value;const current=command;saving.value=true;actionError.value=''
  try{unwrap(await request.post(current.url,current.body));if(!active||scope!==actor.value)return;notice.value=current.notice;formOpen.value=false;detailOpen.value=false;resetAction();saving.value=false;await load(1)}
  catch(e){if(!active||scope!==actor.value)return;const code=Number(e.response?.status||e.code);uncertain.value=!code||code>=500||code===408;actionError.value=uncertain.value?'操作结果未确认，可重试本次操作，系统会核对同一请求，避免重复处理。':message(e);if(!uncertain.value)command=null}
  finally{if(active&&scope===actor.value)saving.value=false}
}
watch(actor,()=>{generation++;profile.value=null;rows.value=[];total.value=null;pending.value=false;formOpen.value=false;detailOpen.value=false;saving.value=false;notice.value='';resetAction();status.value=supervisor.value?'PENDING':'';load(1)},{immediate:true})
const {changed:collaborationChanged,refreshLatest}=useResourceChanges({
  domains:['EMPLOYEE_PROFILE','EMPLOYEE'],
  isEditing:()=>saving.value||formOpen.value||detailOpen.value,
  refresh:()=>load(page.value)
})
</script>
<style scoped>
.personal-profile-page{display:grid;gap:20px}.profile-official{padding-bottom:20px}.profile-facts{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:24px;padding:8px 24px;margin:0}.profile-facts dt{font-size:13px;color:var(--text-secondary,#64748b);margin-bottom:8px}.profile-facts dd{margin:0;font-weight:600;overflow-wrap:anywhere}.profile-note{font-size:13px;color:var(--text-secondary,#64748b);line-height:1.6}.profile-official>.profile-note,.profile-official>.el-alert{margin:16px 24px 0;width:auto}.profile-detail-heading{display:flex;align-items:center;justify-content:space-between;gap:16px;margin-bottom:20px}.profile-reason{line-height:1.7;white-space:pre-wrap;overflow-wrap:anywhere}@media(max-width:1000px){.profile-facts{grid-template-columns:repeat(2,minmax(0,1fr))}}
</style>
