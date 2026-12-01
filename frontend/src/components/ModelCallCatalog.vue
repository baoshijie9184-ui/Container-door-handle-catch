<template>
  <section class="table-panel">
    <div class="collection-heading"><h2>模型调用配置</h2><span>{{ rows.length }} 项</span></div>
    <el-alert v-if="error || failure" :title="error || failure" type="error" :closable="false" />
    <el-table :data="rows" v-loading="loading" aria-label="模型调用配置" empty-text="暂无可用的检测模型">
      <el-table-column label="配置名称" min-width="190"><template #default="{row}"><strong>{{ row.name }}</strong></template></el-table-column>
      <el-table-column label="推理模型" min-width="180"><template #default="{row}">{{ row.modelName }} · #{{ row.modelId }}</template></el-table-column>
      <el-table-column prop="version" label="版本" min-width="130"/>
      <el-table-column prop="threshold" label="置信度阈值" width="120"/>
      <el-table-column label="状态" width="110"><template #default="{row}"><el-tag :type="row.available ? 'success':'info'">{{ row.available ? '可调用':'不可用' }}</el-tag></template></el-table-column>
      <el-table-column v-if="supervisor" label="操作" width="110"><template #default="{row}"><el-button v-if="!row.builtIn" link type="danger" :disabled="removing" @click="remove(row)">移除</el-button></template></el-table-column>
    </el-table>
  </section>
</template>
<script setup>
import {ref} from 'vue'
import {ElMessageBox} from 'element-plus'
import {callConfigUrl, useModelCalls} from '../composables/useModelCalls'
import {captureAccountRequest} from '../api/request'
defineProps({supervisor:Boolean})
const {rows,loading,error,load}=useModelCalls(), failure=ref(''), removing=ref(false)
const api=captureAccountRequest()
defineExpose({load})
async function remove(row){
  try {await ElMessageBox.confirm('移除“'+row.name+'”调用配置？','移除调用配置',{confirmButtonText:'移除',cancelButtonText:'取消'})}
  catch{return}
  removing.value=true;failure.value=''
  try{
    const {data}=await api.delete(callConfigUrl+'/'+encodeURIComponent(row.id))
    if(data?.code!==200)throw Error(data?.message || '移除失败')
    await load()
  }catch(e){if(!e.accountContextChanged)failure.value=e.response?.data?.message || e.message}
  finally{removing.value=false}
}
</script>
