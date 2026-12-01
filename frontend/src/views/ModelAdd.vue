<template>
  <main class="page-shell">
    <PageHero title="添加模型" icon="Operation"><template #actions><el-button @click="$router.push('/models')">返回模型管理</el-button></template></PageHero>
    <section class="app-panel call-form">
      <el-form label-position="top" :disabled="saving" @submit.prevent="save">
        <el-form-item label="调用配置名称" required><el-input v-model="name" aria-label="调用配置名称" maxlength="80" placeholder="填写便于选择的名称" /></el-form-item>
        <el-form-item label="部署模型" required>
          <el-select v-model="selectedId" aria-label="部署模型" :loading="loading" placeholder="选择已部署的 PTH 模型">
            <el-option v-for="item in deployed" :key="item.id" :value="item.id" :label="item.modelName+' · '+item.version+' · #'+item.modelId" />
          </el-select>
        </el-form-item>
        <el-form-item label="置信度阈值" required><el-input-number v-model="threshold" aria-label="置信度阈值" :min="0" :max="1" :step="0.0001" :precision="4" :controls="false" /></el-form-item>
        <p v-if="error" role="alert">{{ error }} <el-button link type="primary" @click="load">重新读取</el-button></p>
        <p v-else-if="!loading && !deployed.length" role="status">当前没有已部署的检测模型。</p>
        <el-alert v-if="failure" :title="failure" type="error" :closable="false" show-icon />
        <el-button type="primary" native-type="submit" :disabled="!name.trim() || !selected || !Number.isFinite(threshold)" :loading="saving">保存调用配置</el-button>
      </el-form>
    </section>
  </main>
</template>
<script setup>
import {computed, ref} from 'vue'
import {useRouter} from 'vue-router'
import {ElMessage} from 'element-plus'
import {captureAccountRequest} from '../api/request'
import {createUiRequestId} from '../utils/requestIdentity'
import {callConfigUrl, useModelCalls} from '../composables/useModelCalls'
const router=useRouter(), {rows, loading, error, load}=useModelCalls(), api=captureAccountRequest()
const name=ref(''), selectedId=ref(null), threshold=ref(0.5), saving=ref(false), failure=ref('')
const deployed=computed(()=>rows.value.filter(row=>row.builtIn && row.available))
const selected=computed(()=>deployed.value.find(row=>row.id===selectedId.value))
let prior='', requestId=''
async function save(){
  if(saving.value || !selected.value || !name.value.trim() || !Number.isFinite(threshold.value))return
  const body={name:name.value.trim(),modelId:selected.value.modelId,version:selected.value.version,threshold:threshold.value}
  const serialized=JSON.stringify(body)
  if(prior!==serialized){prior=serialized;requestId=createUiRequestId()}
  saving.value=true;failure.value=''
  try{
    const {data}=await api.post(callConfigUrl,body,{headers:{'X-Request-ID':requestId}})
    if(data?.code!==200 || !data.data?.id)throw Error(data?.message || '保存回执不完整')
    ElMessage.success('模型调用配置已保存')
    await router.push('/models')
  }catch(e){if(!e.accountContextChanged)failure.value=e.response?.data?.message || e.message}
  finally{saving.value=false}
}
</script>
<style scoped>
.call-form{max-width:740px;padding:24px}.call-form .el-form{max-width:560px}.call-form .el-select{width:100%}.call-form .el-alert{margin-bottom:16px}
</style>
