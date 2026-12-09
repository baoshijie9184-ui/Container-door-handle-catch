<template>
  <div class="recent-uploads" :class="{ 'recent-uploads-compact': compact }">
    <template v-if="!compact">
    <div class="history-search-bar">
      <el-input
        id="upload-history-keyword"
        v-model="searchKeyword"
        aria-label="搜索上传编号或文件夹名" placeholder="搜索上传编号或文件夹名"
        clearable
        class="history-search-input"
      >
        <template #prefix><el-icon><Search /></el-icon></template>
      </el-input>
      <el-button :loading="historyLoading" aria-label="刷新上传历史" title="刷新上传历史" @click="loadUploadHistory"><el-icon><Refresh /></el-icon></el-button>
      <el-button aria-controls="upload-history-filters" :aria-expanded="advancedFiltersOpen" @click="advancedFiltersOpen=!advancedFiltersOpen">
        <AppIcon name="Filter" :size="15" />筛选
      </el-button>
    </div>
    <div v-show="advancedFiltersOpen" id="upload-history-filters" class="history-fields">
      <label class="upload-history-filter" for="upload-history-status"><span>处理阶段</span>
        <el-select id="upload-history-status" v-model="statusFilter" aria-label="全部状态" placeholder="全部状态" clearable>
          <el-option label="全部状态" value="" />
          <el-option label="未检测" value="uploaded" />
          <el-option label="检测中" value="detecting" />
          <el-option label="检测完成" value="completed" />
        </el-select>
      </label>
      <label class="upload-history-filter" for="upload-history-date"><span>最近更新日期</span>
        <el-date-picker id="upload-history-date" v-model="filterDate" aria-label="选择日期" placeholder="选择日期" value-format="YYYY-MM-DD" clearable />
      </label>
    </div>
    <div class="upload-history-scope">
      <span role="status">{{ historyLoading ? '正在读取…' : hasHistoryFilters ? `匹配 ${uploadHistory.length} 条已加载记录` : `已加载 ${uploadTasks.length} 条` }}</span>
      <el-button v-if="hasHistoryFilters && uploadHistory.length" link size="small" @click="resetHistoryFilters">清空筛选</el-button>
    </div>
    </template>
    <el-alert v-if="historyError && uploadHistory.length" :title="historyError + '；以下为先前已加载的记录，请刷新核对。'" type="error" show-icon :closable="false" />
    <CollectionEmptyState
      v-if="uploadHistory.length === 0"
      :loading="historyLoading"
      :error="historyError"
      :filtered="hasHistoryFilters"
      empty-title="暂无上传记录"
      empty-description="上传图片文件夹后可在这里查看进度。"
      @retry="loadUploadHistory"
      @reset="resetHistoryFilters"
    />
    <div v-else class="history-list">
      <div
        v-for="task in visibleHistory"
        :key="task.taskId"
        class="history-item"
      >
        <!-- 第一行：名称 + 数量 + 状态 -->
        <div class="history-item-row1">
          <span class="history-item-folder" :title="recordFolderLabel(task, 'SC')">{{ recordFolderLabel(task, 'SC') }}</span>
          <el-tag :type="taskStore.taskTagType(task)" class="history-item-tag">
            {{ taskStore.taskTagText(task) }}
          </el-tag>
        </div>
        <!-- 进度条（仅上传中显示） -->
        <el-progress
          v-if="task.stage === 'uploading'"
          :percentage="task.progressPercent"
          :stroke-width="6"
          size="small"
          style="margin: 6px 0 2px;"
        />
        <!-- 第二行：状态详情 + 时间 -->
        <div class="history-item-row2">
          <span
            class="history-item-status"
            :class="{
              'status-error': taskStore.taskStatusDetail(task).type === 'error',
              'status-warn': taskStore.taskStatusDetail(task).type === 'warn',
              'status-ok': taskStore.taskStatusDetail(task).type === 'success'
            }"
          >
            <el-icon v-if="taskStore.taskStatusDetail(task).type === 'success'"><CircleCheck /></el-icon>
            <el-icon v-else-if="taskStore.taskStatusDetail(task).type === 'warn' || taskStore.taskStatusDetail(task).type === 'error'"><Warning /></el-icon>
            <el-icon v-else><Clock /></el-icon>
            {{ taskStore.taskStatusDetail(task).text }}
          </span>
          <span class="history-item-time">
            {{ formatUploadTime(task.updatedAt || task.createdAt) }}
          </span>
        </div>
        <!-- 操作按钮 -->
        <div class="history-item-actions">
          <FolderMetadataLink :task-id="task.taskId" />
          <el-button v-if="task.stage === 'uploading' && (['CONTENT_VERIFIED', 'METADATA_FAILED'].includes(task.uploadPipelineStage) || task.uploadConfirmation)" link type="primary"
            :loading="uploadingToOss && activeUploadTaskId===task.taskId" :disabled="uploadingToOss"
            @click="uploadStore.retryUploadConfirmation(task.taskId)">重试完善元数据</el-button>
          <el-button v-else-if="task.stage === 'uploading' && task.uploadPipelineStage === 'INTEGRITY_FAILED'" link type="primary"
            :loading="uploadingToOss && activeUploadTaskId===task.taskId" :disabled="uploadingToOss"
            @click="uploadStore.reverifyContentAndFinalize(task.taskId)">重新校验完整性</el-button>
          <el-button v-else-if="task.stage === 'uploading' && ['PRESIGN_FAILED', 'TRANSFER_FAILED'].includes(task.uploadPipelineStage) && uploadStore.hasInMemoryFiles(task.taskId)" link type="primary"
            :loading="uploadingToOss && activeUploadTaskId===task.taskId" :disabled="uploadingToOss"
            @click="task.uploadPipelineStage === 'PRESIGN_FAILED' ? uploadStore.retryPresignAndContinue(task.taskId) : uploadStore.resumeUploadToOss(task.taskId)">重新签名续传</el-button>
          <router-link
            v-if="task.stage === 'uploaded' || task.stage === 'queued' || task.stage === 'detecting' || task.stage === 'completed'"
            :to="task.stage === 'uploaded' ? {name:'imageUploadRecords',query:task.uploadNumber ? {keyword:task.uploadNumber} : {}} : assignedTrace(task.taskId)"
            class="upload-next-link"
          >
            <el-icon aria-hidden="true"><Right /></el-icon>{{ task.stage === 'uploaded' ? '查看上传状态' : task.stage === 'completed' ? '查看检测结果' : '查看检测进度' }}
          </router-link>
          <el-button link size="small" :loading="removeCacheBusy===task.taskId" :disabled="uploadingToOss || !!removeCacheBusy" @click="removeCachedUploadTask(task)">
            <el-icon><Delete /></el-icon>清除本机缓存
          </el-button>
        </div>
      </div>
    </div>
    <div v-if="!compact && uploadHistory.length > 0" class="history-footer">
      <AppPagination
        :current-page="historyPage"
        :page-size="historyPageSize"
        :total="historyTotal"
        :loading="historyLoading"
        :scroll-to-top="false"
        compact
        @current-change="setHistoryPage"
        @size-change="setHistoryPageSize"
      />
    </div>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { ElMessage, ElMessageBox } from 'element-plus'
import { CircleCheck, Clock, Delete, Refresh, Right, Search, Warning } from '@element-plus/icons-vue'
import FolderMetadataLink from './FolderMetadataLink.vue'
import CollectionEmptyState from './CollectionEmptyState.vue'
import AppPagination from './AppPagination.vue'
import { useClientPagination } from '../composables/useClientPagination'
import { usePollingStore, useTaskStore, useUploadStore } from '../stores/detectionTask'
import { isBatchUploadTask } from '../stores/taskStore'
import { useUserStore } from '../stores/user'
import { beijingDateTime, businessTimestamp } from '../utils/beijingTime'
import { recordFolderLabel } from '../utils/imageFolderLabel'
import { assignedTrace } from '../utils/taskBoardNavigation'

const taskStore = useTaskStore()
const uploadStore = useUploadStore()
const pollingStore = usePollingStore()
const userStore = useUserStore()
const { taskList } = storeToRefs(taskStore)
const { uploadingToOss, activeUploadTaskId } = storeToRefs(uploadStore)
let pageActive = true
onBeforeUnmount(() => { pageActive = false })

// 搜索相关状态
const searchKeyword = ref('')
const statusFilter = ref('')
const filterDate = ref('')
const advancedFiltersOpen = ref(false)
const props = defineProps({ compact: Boolean, limit: { type: Number, default: 4 } })
const historyPreviewSize = Math.max(1, props.limit)
const hasHistoryFilters = computed(() => !!(searchKeyword.value.trim() || statusFilter.value || filterDate.value))
const historyLoading = ref(false)
const historyError = ref('')
const resetHistoryFilters = () => { searchKeyword.value = ''; statusFilter.value = ''; filterDate.value = '' }

const uploadTasks = computed(() => taskList.value.filter(task => isBatchUploadTask(task) || (!task.taskType && task.uploadConfirmation)))

// 上传历史：根据搜索条件过滤
const uploadHistory = computed(() => {
  let list = [...uploadTasks.value]

  // 关键字过滤
  const kw = searchKeyword.value.trim().toLowerCase()
  if (kw) {
    list = list.filter(t =>
      (t.taskId && t.taskId.toLowerCase().includes(kw)) ||
      (t.folderName && t.folderName.toLowerCase().includes(kw)) ||
      recordFolderLabel(t, 'SC').toLowerCase().includes(kw)
    )
  }

  // 日期过滤
  if (filterDate.value) {
    list = list.filter(t => {
      const date = t.updatedAt || t.createdAt
      return date && beijingDateTime(date).startsWith(filterDate.value)
    })
  }

  if (statusFilter.value) list = list.filter(task => task.stage === statusFilter.value)

  list.sort((a, b) => businessTimestamp(b.createdAt) - businessTimestamp(a.createdAt) || b.taskId.localeCompare(a.taskId))

  return list
})
const {
  page: historyPage,
  pageSize: historyPageSize,
  total: historyTotal,
  items: pagedUploadHistory,
  setPage: setHistoryPage,
  setPageSize: setHistoryPageSize,
  resetPage: resetHistoryPage
} = useClientPagination(uploadHistory)
watch([searchKeyword, statusFilter, filterDate], () => { resetHistoryPage() })
const visibleHistory = computed(() => props.compact ? uploadHistory.value.slice(0, historyPreviewSize) : pagedUploadHistory.value)

const formatUploadTime = (dateStr) => {
  return dateStr ? beijingDateTime(dateStr) || '时间格式未知' : '未记录'
}

const removeCacheBusy=ref('')
async function removeCachedUploadTask(task){
  const taskId=task?.taskId
  if(!pageActive || uploadingToOss.value || removeCacheBusy.value || typeof taskId!=='string' || !/^[A-Za-z0-9_-]{1,128}$/.test(taskId))return
  const scope=userStore.accountContext
  removeCacheBusy.value=taskId
  try {
    await ElMessageBox.confirm(`清除任务 ${taskId} 的本机缓存？后端任务与图片继续保留，服务器检测不会取消；重新读取后可能再次显示。`,'清除本机任务缓存',{type:'warning',confirmButtonText:'清除本机缓存',cancelButtonText:'保留缓存'})
    if(!pageActive || scope!==userStore.accountContext || uploadingToOss.value)return
    if(!taskList.value.some(row=>row.taskId===taskId)){ElMessage.info('此任务已不在当前本机缓存中，请重新读取核对');return}
    if (!taskStore.forgetTaskAccess([taskId])) throw new Error()
    ElMessage.success('已清除本机任务缓存，后端任务与图片保留')
  } catch(error){if(pageActive && scope===userStore.accountContext && !['cancel','close'].includes(error))ElMessage.error('本机缓存清理未完成，请重新读取核对')}
  finally {removeCacheBusy.value=''}
}
const loadUploadHistory = async () => {
  if (!pageActive || historyLoading.value) return
  historyLoading.value = true
  try {
    const result = await pollingStore.fetchTaskList()
    if (!pageActive) return
    if (!result?.ok) throw new Error(result?.message || '上传记录暂不可读取')
    historyError.value = ''
  } catch (error) {
    if (pageActive) historyError.value = error.message || '上传记录暂不可读取，请刷新核对'
  } finally {
    if (pageActive) historyLoading.value = false
  }
}

onMounted(async () => {
  if (!taskList.value.length) await pollingStore.restoreFromSession()
  await loadUploadHistory()
})
</script>

<style scoped>
.recent-uploads { padding:16px; min-width:0; }
.history-search-bar,.upload-history-scope,.history-footer { display:flex; align-items:center; gap:8px; }
.history-search-bar { max-width:700px; }
.history-search-input { min-width:0; }
.history-search-bar > .el-button { margin:0; }
.upload-history-scope { justify-content:space-between; }
.history-fields {
  display:grid;
  grid-template-columns:repeat(2,minmax(0,1fr));
  gap:9px;
  margin-top:10px;
}
.upload-history-filter { display:grid; gap:5px; min-width:0; color:var(--app-text-secondary); font-size:12px; }
.upload-history-filter :deep(.el-date-editor.el-input) { width:100%; }
.upload-history-scope {
  min-height:28px;
  margin-top:6px;
  color:var(--app-text-secondary);
  font-size:12px;
}
.recent-uploads :deep(.collection-empty) { min-height:180px; padding:18px 12px; }
.history-list { margin-top:2px; }
.history-item {
  padding:12px 0 9px;
  border-top:1px solid var(--app-border);
}
.history-item-row1,.history-item-row2,.history-item-actions {
  display:flex;
  align-items:center;
  flex-wrap:wrap;
  gap:6px 8px;
}
.history-item-row1 { justify-content:space-between; }
.history-item-folder {
  flex:1 1 160px;
  min-width:0;
  color:var(--app-text);
  font-size:14px;
  font-weight:600;
  overflow-wrap:anywhere;
}
.history-item-tag { flex:none; }
.history-item-row2 { margin-top:6px; color:var(--app-text-secondary); font-size:12px; }
.history-item-status { display:inline-flex; align-items:flex-start; gap:4px; min-width:0; overflow-wrap:anywhere; }
.history-item-status > .el-icon { flex:none; margin-top:2px; }
.history-item-status.status-error { color:var(--app-danger); }
.history-item-status.status-warn { color:var(--app-warning); }
.history-item-status.status-ok { color:var(--app-success); }
.history-item-time { margin-left:auto; }
.history-item-actions { gap:4px 8px; margin-top:4px; }
.history-item-actions :deep(.el-button) { margin:0; padding-inline:4px; font-size:12px; }
.upload-next-link {
  display:inline-flex;
  align-items:center;
  gap:5px;
  min-height:30px;
  padding:0 4px;
  border-radius:var(--app-radius-xs);
  color:var(--app-primary);
  font-size:12px;
  text-decoration:none;
}
.upload-next-link:hover { background:var(--app-primary-soft); }
.history-footer {
  justify-content:flex-end;
  flex-wrap:wrap;
  padding-top:9px;
  border-top:1px solid var(--app-border);
}
.recent-uploads-compact { padding:0; }
.recent-uploads-compact .history-item:first-child { border-top:0; padding-top:4px; }
.recent-uploads-compact .history-item-folder { font-size:15px; }
.recent-uploads-compact .history-item-row2,
.recent-uploads-compact .upload-next-link,
.recent-uploads-compact .history-item-actions :deep(.el-button) { font-size:14px; }
.recent-uploads-compact :deep(.collection-empty) { min-height:120px; padding:14px 12px; }


@media (max-width:500px) {
  .history-item-time { margin-left:0; }
}
</style>
