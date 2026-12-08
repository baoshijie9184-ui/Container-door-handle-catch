<template>
  <section class="table-panel">
    <div class="collection-heading"><h2>模型目录</h2><span>{{ rows.length }} 项</span></div>
    <el-alert v-if="error || failure" :title="error || failure" type="error" :closable="false" />
    <el-table :data="pagedRows" v-loading="loading" aria-label="模型目录" empty-text="暂无检测模型">
      <el-table-column prop="modelId" label="模型编号" width="130" />
      <el-table-column label="模型名称" min-width="190"><template #default="{ row }"><strong>{{ row.modelName }}</strong></template></el-table-column>
      <el-table-column label="服务状态" width="130"><template #default="{ row }"><el-tag :type="row.available ? 'success' : 'info'">{{ row.available ? '可调用' : '待映射' }}</el-tag></template></el-table-column>
      <el-table-column v-if="supervisor && rows.some(removable)" label="操作" width="110"><template #default="{ row }"><el-button v-if="removable(row)" link type="danger" :disabled="removing" @click="remove(row)">移除</el-button><span v-else class="catalog-no-action" aria-label="暂无可用操作">—</span></template></el-table-column>
    </el-table>
    <AppPagination
      v-if="rows.length > 0"
      :current-page="page"
      :page-size="pageSize"
      :total="total"
      :loading="loading"
      :scroll-to-top="false"
      unit="项"
      @current-change="setPage"
      @size-change="setPageSize"
    />
  </section>
</template>
<script setup>
import { ref } from 'vue'
import { ElMessageBox } from 'element-plus'
import { callConfigUrl, useModelCalls } from '../composables/useModelCalls'
import { useClientPagination } from '../composables/useClientPagination'
import AppPagination from './AppPagination.vue'
import { captureAccountRequest } from '../api/request'
defineProps({ supervisor: Boolean })
const { rows, loading, error, load } = useModelCalls(), failure = ref(''), removing = ref(false)
const { page, pageSize, total, items: pagedRows, setPage, setPageSize } = useClientPagination(rows)
const api = captureAccountRequest()
defineExpose({ load })
const removable = row => !row.builtIn && !row.available
async function remove(row) {
  try { await ElMessageBox.confirm('移除“' + row.modelName + '”的模型登记？', '移除模型登记', { confirmButtonText: '移除', cancelButtonText: '取消' }) }
  catch { return }
  removing.value = true; failure.value = ''
  try {
    const { data } = await api.delete(callConfigUrl + '/' + encodeURIComponent(row.id))
    if (data?.code !== 200) throw Error(data?.message || '移除失败')
    await load()
  } catch (e) { if (!e.accountContextChanged) failure.value = e.response?.data?.message || e.message }
  finally { removing.value = false }
}
</script>
<style scoped>
.catalog-no-action { color: var(--app-text-muted, #94a3b8); }
</style>
