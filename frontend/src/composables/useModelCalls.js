import { ref, onMounted, onBeforeUnmount, watch } from 'vue'
import { captureAccountRequest } from '../api/request'
import { useUserStore } from '../stores/user'

export const callConfigUrl = '/api/models/call-configs'

export function useModelCalls() {
  const rows = ref([]), loading = ref(false), error = ref('')
  const user = useUserStore()
  let generation = 0
  async function load() {
    const attempt = ++generation
    loading.value = true
    error.value = ''
    try {
      const { data } = await captureAccountRequest().get(callConfigUrl)
      if (data?.code !== 200 || !Array.isArray(data.data)) throw Error(data?.message || '模型调用配置读取失败')
      if (attempt === generation) rows.value = data.data
    } catch (cause) {
      if (attempt === generation) error.value = cause.response?.data?.message || cause.message
    } finally {
      if (attempt === generation) loading.value = false
    }
  }
  watch(() => user.accountContext, () => { rows.value = []; load() })
  onMounted(load)
  onBeforeUnmount(() => { generation++ })
  return { rows, loading, error, load }
}
