<template>
  <div class="operation-page cc-budgets-page cc-surface">
    <header class="cc-page-header">
      <div class="cc-page-title-wrap">
        <span class="cc-page-icon" aria-hidden="true"><AppIcon name="Tickets" :size="18" /></span>
        <div>
          <h2>企业模型额度</h2>
          <p>登记企业级模型免费/预算额度，追加供应商控制台余额核对记录（本站用量仅含 AgentScope（智能体框架）请求）</p>
        </div>
      </div>
      <div class="cc-page-actions">
        <router-link to="/agent/model-quotas" class="cc-btn">
          <AppIcon name="DataAnalysis" :size="14" />
          <span>用量统计</span>
        </router-link>
        <router-link v-if="user.capabilities?.agentModelConfig === true" to="/agent/model-config" class="cc-btn">
          <AppIcon name="Key" :size="14" />
          <span>供应商</span>
        </router-link>
        <button type="button" class="cc-btn" :disabled="loading" @click="load">
          <AppIcon name="Refresh" :size="14" />
          <span>{{ loading ? '刷新中…' : '刷新' }}</span>
        </button>
        <button type="button" class="cc-btn cc-btn-primary" @click="configure(null)">
          <AppIcon name="Plus" :size="14" />
          <span>登记企业额度</span>
        </button>
      </div>
    </header>
    <el-alert v-if="error && rows.length" :title="error" type="warning" :closable="false" />
    <el-alert v-if="budgetChanged" title="模型额度已有新记录 当前登记或核对内容已保留" type="warning" :closable="false"><el-button text :disabled="busy" @click="readLatestBudgets">核对最新额度</el-button></el-alert>
    <LlmUsageOverviewChart v-if="rows.length" :items="visualItems" unit="token" />
    <section class="operation-cards" aria-label="各模型额度">
      <article v-for="row in rows" :key="row.model_id" class="operation-card cc-budget-card">
        <div class="cc-budget-card-head">
          <span class="cc-provider-badge lg" :style="budgetBadgeStyle(row.model_id)" aria-hidden="true">{{ providerMeta(row.model_id).code }}</span>
          <div class="cc-budget-card-title">
            <h3>{{ stripProviderPrefix(row.model_id) }}</h3>
            <small>{{ providerMeta(row.model_id).label }} · {{ row.model_id }}</small>
          </div>
          <el-tag :type="warning(row.alert)?'warning':'info'">{{ labels[row.alert]||row.alert }}</el-tag>
        </div>
        <LlmQuotaBar label="企业额度消耗进度" :limit="row.total_tokens" :spent="row.usage?.reportedTokens" :reserved="row.reserved_tokens" :available="row.available_tokens" :warning-percent="Number(row.warning_percent || 80)" unit="Tokens" />
        <div class="operation-metrics">
          <div><strong>{{ row.providerObservation ? count(row.providerObservation.remaining_tokens) : '尚未核对' }}</strong><span>供应商剩余 · 上次核对值</span></div>
          <div><strong>{{ row.total_tokens === null ? '未设上限' : count(row.total_tokens) }}</strong><span>企业登记总额度 Tokens</span></div>
          <div><strong>{{ count(row.usage?.reportedTokens) }}</strong><span>已报告消耗 · 含已导入历史</span></div>
          <div><strong>{{ count(row.reserved_tokens) }}</strong><span>已预留 Tokens</span></div>
          <div><strong>{{ enterpriseAvailableValue(row) }}</strong><span>企业账面可用 Tokens</span></div>
          <div><strong>{{ count(row.usage?.unknownAttempts) }}</strong><span>用量尚未核实的尝试</span></div>
        </div>
        <p v-if="row.providerObservation">核对时间 {{ utcDisplay(row.providerObservation.observed_at) }} · {{ row.providerObservation.source_note }}</p>
        <p>已记录 {{ count(row.usage?.attempts) }} 次尝试 · {{ count(row.usage?.activeAttempts) }} 次未取得终态</p>
        <p v-if="Number(row.unreconciled_legacy_attempts) > 0" class="operation-muted">其中 {{ count(row.unreconciled_legacy_attempts) }} 条历史用量待核实。已报告消耗是已知下限；有限企业额度暂停新增调用。调整总量或记录供应商余额不会清除这些历史记录。</p>
        <p>提醒阈值 {{ row.warning_percent }}% · 到期时间 {{ utcDisplay(row.expires_at) }}</p>
        <ResourceMutationSummary v-if="user.capabilities?.changeHistory" :latest="budgetChanges[row.model_id]" :revision="String(row.version ?? '')||null" resource-type="LLM_MODEL" :resource-id="row.model_id" domain="MODEL_BUDGET" />
        <div class="operation-actions"><el-button v-if="!row.shared_free_tier" @click="configure(row)">调整登记</el-button><el-button type="primary" plain @click="observe(row)">记录供应商额度</el-button><el-button link @click="history(row)">核对历史</el-button></div>
      </article>
    </section>
    <CollectionEmptyState v-if="!rows.length" :loading="loading" :error="error" empty-title="登记每个模型的免费额度" empty-description="先选择模型并登记额度；剩余值只有在核对供应商后才显示。" @retry="load" />
    <el-dialog v-model="policyVisible" title="模型额度登记" width="min(520px,94vw)" :close-on-click-modal="!busy" :close-on-press-escape="!busy" :before-close="closePolicy"><form class="operation-form" @submit.prevent="savePolicy"><label>模型标识<el-input v-model="policy.modelId" :disabled="!!selected||busy" placeholder="从实际模型目录选择或输入完整标识" required /></label><el-select v-if="!selected&&models.length" v-model="policy.modelId" aria-label="实际模型目录" placeholder="选择当前模型"><el-option v-for="model in models" :key="model.id" :label="model.id" :value="model.id" /></el-select><label>登记总额度 Tokens<el-input-number v-model="policy.totalTokens" :precision="0" :min="0" :max="1000000000000" :disabled="busy" /></label><label>本站消耗提醒阈值 %<el-input-number v-model="policy.warningPercent" :min="1" :max="100" :precision="0" :disabled="busy" /></label><label>免费额度到期时间<input v-model="expiry" type="datetime-local" :disabled="busy" /></label><p class="operation-muted">按你当前的使用方式，新增登记预填每模型 1,000,000 Tokens。保存登记不会申请额度，也不会修改供应商的免费额度限制或连接凭证。</p><el-alert v-if="formError" :title="formError" type="error" :closable="false" /><el-button type="primary" native-type="submit" :loading="busy" :disabled="!policy.modelId.trim()">保存登记</el-button></form></el-dialog>
    <el-dialog v-model="observationVisible" title="记录供应商额度" width="min(520px,94vw)" :close-on-click-modal="!busy" :close-on-press-escape="!busy" :before-close="closeObservation"><form class="operation-form" @submit.prevent="saveObservation"><p>{{ observation.modelId }}</p><label>核对时剩余 Tokens<el-input-number v-model="observation.remainingTokens" :precision="0" :min="0" :max="1000000000000" :disabled="busy" /></label><label>核对时间<input v-model="observedAt" type="datetime-local" required :disabled="busy" /></label><label>来源说明<el-input v-model="observation.sourceNote" type="textarea" maxlength="500" :disabled="busy" required placeholder="记录本次核对的控制台位置或账单依据" /></label><p class="operation-muted">核对记录追加保存，历史值不会被覆盖。未接入供应商实时余额，不把本站推算值作为实际剩余额度。</p><el-alert v-if="formError" :title="formError" type="error" :closable="false" /><el-button type="primary" native-type="submit" :loading="busy" :disabled="!observedAt||!observation.sourceNote.trim()||!Number.isSafeInteger(observation.remainingTokens)">保存核对记录</el-button></form></el-dialog>
    <el-drawer v-model="historyVisible" title="供应商额度核对历史" size="min(650px,100vw)">
      <el-alert v-if="historyError" :title="historyError" type="error" :closable="false" />
      <p v-else-if="observations === null" class="operation-muted" role="status">正在读取核对记录…</p>
      <p v-else-if="!observations.length" class="operation-muted">暂无供应商核对记录</p>
      <article v-for="(item,index) in observations" :key="item.observationId||index" class="operation-chunk"><h3>{{ count(item.remaining_tokens) }} Tokens</h3><p>{{ utcDisplay(item.observed_at) }} · {{ item.source_note }}</p><p class="operation-muted">登记时间 {{ utcDisplay(item.created_at) }}</p><router-link v-if="user.capabilities?.changeHistory && item.observationId" :to="resourceHistoryLink('MODEL_QUOTA_OBSERVATION',item.observationId,'MODEL_BUDGET')">查看本次额度核对的修改记录</router-link></article>
    </el-drawer>
  </div>
</template>
<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { captureAccountRequest } from '../api/request'
const request=captureAccountRequest()
import { useAccountOperationScope } from '../composables/useAccountOperationScope'
import { useResourceChanges } from '../composables/useResourceChanges'
import { useLatestChanges } from '../composables/useLatestChanges'
import ResourceMutationSummary from '../components/ResourceMutationSummary.vue'
import { useUserStore } from '../stores/user'
import { resourceHistoryLink } from '../utils/changeHistory'
import { operationData, operationError, utcDisplay } from '../utils/qualityOperations'
import { knownCount } from '../utils/countPresentation'
import { enterpriseAvailableValue } from '../utils/modelQuotaPresentation'
import { beijingDateTime } from '../utils/beijingTime'
import AppIcon from '../components/AppIcon.vue'
import LlmQuotaBar from '../components/LlmQuotaBar.vue'
import LlmUsageOverviewChart from '../components/LlmUsageOverviewChart.vue'
import CollectionEmptyState from '../components/CollectionEmptyState.vue'
import { providerMeta, stripProviderPrefix } from '../utils/ccSwitchProviders'
import '../assets/quality-operations.css'
import '../assets/cc-switch-hub.css'
function budgetBadgeStyle(id) {
  const m = providerMeta(id)
  return { color: m.color, background: m.bg, borderColor: m.border }
}
const rows=ref([]),models=ref([]),loading=ref(false),error=ref(''),busy=ref(false),formError=ref(''),policyVisible=ref(false),observationVisible=ref(false),selected=ref(null),expiry=ref(''),observedAt=ref(''),historyVisible=ref(false),observations=ref(null),historyError=ref('')
const visualItems = computed(() => rows.value.map(row => ({
  name: row.model_id, limit: row.total_tokens, spent: row.usage?.reportedTokens,
  reserved: row.reserved_tokens, available: row.available_tokens
})))
const user=useUserStore()
const {latest:budgetChanges}=useLatestChanges(rows,'LLM_MODEL','MODEL_BUDGET','model_id')
const {changed:budgetChanged}=useResourceChanges({domains:['MODEL_BUDGET'],isEditing:()=>busy.value||policyVisible.value||observationVisible.value,refresh:load})
async function readLatestBudgets(){if(busy.value)return;await load();if(!error.value)budgetChanged.value=false}
const policy=reactive({modelId:'',totalTokens:1000000,warningPercent:80,expectedVersion:0,requestId:''}),observation=reactive({modelId:'',remainingTokens:undefined,sourceNote:'',requestId:''})
const scope=useAccountOperationScope(()=>{rows.value=[];models.value=[];observations.value=null;policyVisible.value=false;observationVisible.value=false;historyVisible.value=false;loading.value=false;busy.value=false;error.value='';formError.value='';historyError.value='';selected.value=null;expiry.value='';observedAt.value='';policy.modelId='';policy.requestId='';observation.modelId='';observation.sourceNote='';observation.remainingTokens=undefined;observation.requestId=''}),listing=scope.channel(),historyRead=scope.channel()
const base='/api/agent/model-budgets',headers={'X-Budget-Action':'update'},count=value=>knownCount(value)?.toLocaleString('zh-CN')??'未核对'
const labels={UNCONFIGURED:'未设企业上限',USAGE_INCOMPLETE:'本站用量报告不完整',LOCAL_LIMIT_REACHED:'消耗与预留已达登记上限',LOCAL_WARNING:'消耗与预留达到提醒阈值',LOCAL_NORMAL:'本站记录未达提醒阈值',LAST_OBSERVATION_EXHAUSTED:'上次核对额度已耗尽',LAST_OBSERVATION_WARNING:'上次核对剩余达到提醒阈值',EXPIRED:'登记额度已到期'}
const warning=state=>['USAGE_INCOMPLETE','LOCAL_LIMIT_REACHED','LOCAL_WARNING','LAST_OBSERVATION_EXHAUSTED','LAST_OBSERVATION_WARNING','EXPIRED'].includes(state)
async function load(){const token=listing.begin();loading.value=true;error.value='';try{const data=operationData(await request.get(base,{signal:token.signal}));if(!listing.current(token))return;if(!Array.isArray(data))throw new Error('额度列表未完整读取');rows.value=data.map(row => row.limit_unbounded === true ? { ...row, total_tokens: null } : row)}catch(e){if(listing.current(token)){rows.value=[];error.value=operationError(e,true)}}finally{if(listing.current(token))loading.value=false}}
function configure(row){if(busy.value)return;selected.value=row;Object.assign(policy,{modelId:row?.model_id||'',totalTokens:row?.total_tokens??1000000,warningPercent:row?.warning_percent??80,expectedVersion:row?.version??0,requestId:crypto.randomUUID()});expiry.value=row?.expires_at?utcDisplay(row.expires_at).replace(' ','T').slice(0,16):'';formError.value='';policyVisible.value=true}
function observe(row){if(busy.value)return;Object.assign(observation,{modelId:row.model_id,remainingTokens:undefined,sourceNote:'',requestId:crypto.randomUUID()});observedAt.value=beijingDateTime().replace(' ','T').slice(0,16);formError.value='';observationVisible.value=true}
function closePolicy(done){if(!busy.value)done()}function closeObservation(done){if(!busy.value)done()}
async function savePolicy(){if(busy.value)return;const token=scope.stamp();busy.value=true;formError.value='';try{operationData(await request.put(base,{...policy,expiresAt:expiry.value?expiry.value+':00+08:00':null},{headers}));if(!scope.current(token))return;policyVisible.value=false;await load()}catch(e){if(scope.current(token))formError.value=operationError(e)+'；同内容重试保留本次请求编号 '+policy.requestId+'，内容或版本变化请重读后重新确认'}finally{if(scope.current(token))busy.value=false}}
async function saveObservation(){if(busy.value)return;const token=scope.stamp();busy.value=true;formError.value='';try{operationData(await request.post(base+'/observations',{...observation,observedAt:observedAt.value+':00+08:00'},{headers}));if(!scope.current(token))return;observationVisible.value=false;await load()}catch(e){if(scope.current(token))formError.value=operationError(e)+'；重试保留本次核对编号'}finally{if(scope.current(token))busy.value=false}}
async function history(row){const token=historyRead.begin();historyVisible.value=true;historyError.value='';observations.value=null;try{const data=operationData(await request.get(base+'/observations',{params:{modelId:row.model_id},signal:token.signal}));if(historyRead.current(token)){if(!Array.isArray(data))throw new Error('核对历史未完整读取');observations.value=data}}catch(e){if(historyRead.current(token))historyError.value=operationError(e)}}
onMounted(async()=>{await load();const token=scope.stamp();if(!scope.current(token))return;try{const response=await request.get('/agui/models');const value=response.data?.models;if(scope.current(token)&&Array.isArray(value))models.value=value.filter(row=>typeof row.id==='string' && row.sharedFreeTier!==true)}catch{/* Manual policy registration remains available without activating a model. */}})
</script>
<style scoped>
.cc-budgets-page { max-width: 1240px; width: 100%; margin: 0 auto; }
.cc-budget-card { background: #ffffff; border: 1px solid #e5e7eb; border-radius: 12px; box-shadow: none; }
.cc-budget-card-head { display: flex; align-items: center; flex-wrap: wrap; gap: 10px 12px; margin-bottom: 12px; }
.cc-budget-card-title { flex: 1 1 180px; min-width: 0; }
.cc-budget-card-title h3 { margin: 0; font-size: 15.5px; font-weight: 650; color: #18181b; overflow-wrap: anywhere; }
.cc-budget-card-title small { display: block; margin-top: 2px; font-size: 12px; color: #71717a; overflow-wrap: anywhere; }
</style>
