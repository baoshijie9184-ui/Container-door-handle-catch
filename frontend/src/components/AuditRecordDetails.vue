<template>
  <section v-if="record" class="audit-record-details">
    <div class="audit-detail-summary"><span class="audit-detail-icon"><AppIcon name="DocumentChecked" :size="23" /></span><div><strong>{{ auditDomainLabel(record.domain) }}</strong><p>业务变更记录 · {{ auditScopeLabel(record.scope) }}</p></div><StatusBadge domain="audit" :code="record.result" /></div>
    <div class="record-details">
      <section v-for="group in groups" :key="group.id" class="record-details-group" :aria-label="group.label">
        <h3 class="record-details-heading"><AppIcon :name="group.icon" :size="15" />{{ group.label }}</h3>
        <RecordedFactList :fields="group.fields" />
      </section>
      <details class="record-details-identifiers">
        <summary><AppIcon name="DocumentCopy" :size="15" /><span>核对审计与请求编号</span><AppIcon class="record-details-chevron" name="ArrowDown" :size="13" /></summary>
        <RecordedFactList :fields="identifiers" />
      </details>
    </div>
    <router-link v-if="auditPageLink(record.domain)" :to="auditPageLink(record.domain)" class="audit-source-link"><AppIcon name="ArrowRight" :size="15" />打开对应业务列表</router-link>
  </section>
</template>
<script setup>
import {computed} from 'vue'
import {auditDomainLabel,auditScopeLabel,auditActionLabel,auditTime,auditValue,auditActorFullLabel,auditPageLink} from '@/utils/auditPresentation'
import RecordedFactList from './RecordedFactList.vue'
import '@/assets/record-details.css'
const props=defineProps({record:Object})
const fields=entries=>entries.map(([label,value])=>({label,value:auditValue(value)}))
const groups=computed(()=>{
  const row=props.record||{}
  return [
    {id:'resource',label:'登记与资源',icon:'Document',fields:fields([
      ['操作人',auditActorFullLabel(row)],['资源编号',row.resource_id],['资源版本',row.resource_version],['记录时间',auditTime(row.created_at)]
    ])},
    {id:'action',label:'动作信息',icon:'Operation',fields:fields([
      ['业务域代码',row.domain],['操作',auditActionLabel(row.action)],['动作代码',row.action]
    ])}
  ]
})
const identifiers=computed(()=>{
  const row=props.record||{}
  return fields([['审计编号',row.id],['请求编号',row.request_id]])
    .map(field=>({...field,identifier:true}))
})
</script>
<style scoped>
.audit-detail-summary { display:flex; align-items:flex-start; flex-wrap:wrap; gap:12px; padding-bottom:18px; border-bottom:1px solid var(--app-border); }
.audit-detail-icon { display:grid; place-items:center; width:42px; height:42px; flex:none; border-radius:11px; background:var(--app-primary-soft); color:var(--app-primary); }
.audit-detail-summary > div { flex:1; min-width:min(150px,100%); }
.audit-detail-summary strong { font-size:16px; color:var(--app-text); overflow-wrap:anywhere; }
.audit-detail-summary p { margin:6px 0 0; color:var(--app-text-secondary); font-size:12px; line-height:1.85; }
.audit-source-link { display:inline-flex; align-items:center; gap:6px; min-height:34px; padding:6px 0; color:var(--app-primary); font-size:13px; text-decoration:none; transition:color 180ms ease; }
.audit-source-link:hover { color:var(--app-primary-hover); text-decoration:underline; }
.audit-source-link:focus-visible { outline:2px solid var(--app-primary); outline-offset:3px; }
@media(prefers-reduced-motion:reduce) { .audit-source-link { transition:none; } }
</style>
