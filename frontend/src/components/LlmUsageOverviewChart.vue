<template>
  <section v-if="items.length" class="budget-overview" aria-labelledby="budget-overview-title">
    <div class="budget-heading"><h2 id="budget-overview-title">企业额度概览</h2><span>单位为 {{ unit }}</span></div>
    <dl class="budget-metrics">
      <div><dt>累计已报告用量</dt><dd>{{ amount(total('spent')) }}</dd></div>
      <div><dt>仍在预留</dt><dd>{{ amount(total('reserved')) }}</dd></div>
      <div><dt>已设上限的模型</dt><dd>{{ limited }}<small> / {{ items.length }}</small></dd></div>
    </dl>
    <table class="budget-comparison"><caption>各模型累计用量与登记上限<small>含已导入历史 · 蓝条以用量最高的模型为基准</small></caption>
      <thead><tr><th scope="col">模型</th><th scope="col">累计已报告用量</th><th scope="col">仍在预留</th><th scope="col">登记上限</th></tr></thead>
      <tbody><tr v-for="item in sorted" :key="item.name">
        <th scope="row">{{ item.name }}</th><td><b>{{ amount(item.spent) }}</b><i class="budget-track" aria-hidden="true"><i :style="{width:(peak ? (knownCount(item.spent) ?? 0) * 100 / peak : 0) + '%'}"></i></i></td>
        <td>{{ amount(item.reserved) }}</td><td>{{ item.limit === null ? '未设上限' : amount(item.limit) }}</td>
      </tr></tbody>
    </table>
  </section>
</template>
<script setup>
import { computed } from 'vue'
import { knownCount } from '../utils/countPresentation'
const props = defineProps({ items: { type: Array, default: () => [] }, unit: { type: String, default: 'token' } })
const amount = value => knownCount(value)?.toLocaleString('zh-CN') ?? '—'
const sorted = computed(() => [...props.items].sort((a,b) => (knownCount(b.spent) ?? -1) - (knownCount(a.spent) ?? -1)))
const peak = computed(() => knownCount(sorted.value[0]?.spent))
const limited = computed(() => props.items.some(i => i.limit !== null && knownCount(i.limit) === null) ? '—' : props.items.filter(i => i.limit !== null).length)
function total(field) {
  const counts = props.items.map(i => knownCount(i[field]))
  return counts.includes(null) ? null : counts.reduce((a,b) => a + b, 0)
}
</script>
<style scoped>
.budget-overview { padding:20px clamp(16px,2vw,30px); background:var(--app-surface); border:1px solid var(--app-border); border-radius:var(--app-radius-md); }
.budget-heading { display:flex; gap:12px; justify-content:space-between; align-items:baseline; flex-wrap:wrap; }
.budget-heading h2 { margin:0; font-size:18px; }
.budget-heading span,.budget-metrics dt { font-size:13px; color:var(--app-text-secondary); }
.budget-metrics { display:grid; grid-template-columns:repeat(3,minmax(0,1fr)); margin:18px 0 22px; gap:15px; }
.budget-metrics dd { margin:3px 0 0; font-size:clamp(21px,2vw,32px); font-weight:650; letter-spacing:-.035em; overflow-wrap:anywhere; }
.budget-metrics small { font-size:16px; color:var(--app-text-secondary); }
.budget-overview { font-variant-numeric:tabular-nums; }
.budget-comparison { border-collapse:collapse; width:100%; table-layout:fixed; line-height:1.55; font-size:14px; text-align:right; }
.budget-comparison caption { text-align:left; font-weight:600; padding-bottom:8px; }
.budget-comparison caption small { display:inline-block; margin-left:12px; font-size:12px; font-weight:400; color:var(--app-text-secondary); }
.budget-comparison th,.budget-comparison td { padding:8px 5px; overflow-wrap:anywhere; border-top:1px solid var(--app-border); }
.budget-comparison thead { color:var(--app-text-secondary); font-size:13px; }
.budget-comparison thead th,.budget-comparison tbody th { font-weight:500; }
.budget-comparison th:first-child { text-align:left; width:37%; padding-left:0; }
.budget-track { height:5px; display:block; overflow:hidden; background:var(--app-info-soft); border-radius:3px; }
.budget-track i { height:100%; display:block; background:var(--app-primary); border-radius:inherit; }
@media(max-width:650px) { .budget-comparison { font-size:12px; } .budget-comparison th:first-child { width:29%; } .budget-metrics { gap:7px; } }
</style>
