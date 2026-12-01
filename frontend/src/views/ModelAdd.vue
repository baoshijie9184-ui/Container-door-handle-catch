<template>
  <main class="page-shell">
    <PageHero title="添加模型" icon="Operation">
      <template #actions><el-button @click="router.push('/models')">返回模型管理</el-button></template>
    </PageHero>
    <section class="app-panel call-form">
      <el-form label-position="top" :disabled="saving" @submit.prevent="save">
        <el-form-item label="模型编号" for="register-model-id" required>
          <el-input id="register-model-id" v-model="number" inputmode="numeric" maxlength="10" placeholder="输入检测服务使用的数字编号" />
        </el-form-item>
        <el-form-item label="模型名称" for="register-model-name" required>
          <el-input id="register-model-name" v-model="name" maxlength="80" placeholder="输入模型名称" />
        </el-form-item>
        <el-alert v-if="failure" :title="failure" type="error" :closable="false" show-icon />
        <el-button type="primary" native-type="submit" :disabled="!number.trim() || !name.trim()" :loading="saving">保存模型</el-button>
      </el-form>
    </section>
  </main>
</template>

<script setup>
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { captureAccountRequest } from '../api/request'
import { createUiRequestId } from '../utils/requestIdentity'
import { callConfigUrl } from '../composables/useModelCalls'

const router = useRouter()
const api = captureAccountRequest()
const number = ref('')
const name = ref('')
const saving = ref(false)
const failure = ref('')
let previousBody = ''
let requestId = ''

async function save() {
  if (saving.value || !name.value.trim()) return
  const digits = number.value.trim()
  const modelId = Number(digits)
  if (!/^[0-9]+$/.test(digits) || modelId < 1 || modelId > 2147483647) {
    failure.value = '模型编号须为 1 至 2147483647 的整数'
    return
  }
  const body = { modelId, modelName: name.value.trim() }
  const serialized = JSON.stringify(body)
  if (previousBody !== serialized) {
    previousBody = serialized
    requestId = createUiRequestId()
  }
  saving.value = true
  failure.value = ''
  try {
    const { data } = await api.post(callConfigUrl, body, { headers: { 'X-Request-ID': requestId } })
    if (data?.code !== 200 || !data.data?.id) throw Error(data?.message || '未收到模型登记回执')
    ElMessage.success('模型已登记')
    await router.push('/models')
  } catch (error) {
    if (!error.accountContextChanged) failure.value = error.response?.data?.message || error.message
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.call-form { max-width: 740px; padding: 24px }
.call-form .el-form { max-width: 560px }
.call-form .el-alert { margin-bottom: 16px }
</style>
