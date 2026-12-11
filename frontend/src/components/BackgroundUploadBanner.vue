<template>
  <div v-if="uploadVisible || detectionCards.length" class="bg-task-dock" aria-label="后台任务进度通知">
    <transition name="bg-upload-slide">
      <aside
        v-if="uploadVisible"
        class="bg-upload-banner"
        :class="`is-${uploadStatus}`"
        role="status"
        aria-live="polite"
        aria-label="后台图片上传进度"
      >
        <div class="bg-upload-head">
          <span class="bg-upload-title">
            <AppIcon :name="uploadStatusIcon" :size="16" />
            <strong>{{ uploadStatusTitle }}</strong>
          </span>
          <button
            v-if="uploadStatus !== 'running'"
            type="button"
            class="bg-upload-close"
            aria-label="关闭上传提示"
            @click="uploadStore.dismissBackgroundUploadNotice()"
          >
            <AppIcon name="Close" :size="14" />
          </button>
        </div>

        <p class="bg-upload-batch">{{ batchLabel }}<span v-if="totalCount"> · 共 {{ totalCount }} 张</span></p>
        <el-progress
          v-if="uploadStatus === 'running'"
          :percentage="progressPercent"
          :stroke-width="6"
          class="bg-upload-progress"
        />
        <p class="bg-upload-msg">{{ liveMessage }}</p>

        <div class="bg-upload-actions">
          <el-button
            v-if="uploadStatus === 'running' && route.path !== '/upload'"
            size="small"
            plain
            @click="router.push('/upload')"
          >查看上传页</el-button>
          <el-button
            v-if="uploadStatus === 'running'"
            size="small"
            type="primary"
            plain
            @click="askAssistantProgress"
          >询问助手进度</el-button>
          <el-button
            v-if="uploadStatus === 'completed'"
            size="small"
            type="primary"
            @click="goUploadRecords"
          >查看上传记录</el-button>
          <el-button
            v-if="uploadStatus === 'failed'"
            size="small"
            type="warning"
            @click="router.push('/upload')"
          >前往处理</el-button>
        </div>
      </aside>
    </transition>

    <aside
      v-for="item in detectionCards"
      :key="item.taskId"
      class="bg-upload-banner"
      :class="`is-${item.status}`"
      role="status"
      aria-live="polite"
      aria-label="后台图片检测进度"
    >
      <div class="bg-upload-head">
        <span class="bg-upload-title">
          <AppIcon :name="item.status === 'completed' ? 'CircleCheck' : item.status === 'failed' ? 'Warning' : 'Picture'" :size="16" />
          <strong>{{ item.status === 'completed' ? '图片检测已完成' : item.status === 'failed' ? '图片检测异常' : '后台模型检测中' }}</strong>
        </span>
        <span v-if="item.status === 'running' && item.estimatedText" class="bg-eta-pill">{{ item.estimatedText }}</span>
        <button
          type="button"
          class="bg-upload-close"
          aria-label="关闭检测提示"
          @click="pollingStore.dismissBackgroundDetection(item.taskId)"
        >
          <AppIcon name="Close" :size="14" />
        </button>
      </div>

      <p class="bg-upload-batch">
        {{ item.taskNumber || item.folderName || item.taskId }}
        <span v-if="item.totalImages"> · {{ item.processedImages || 0 }} / {{ item.totalImages }} 张</span>
      </p>
      <el-progress
        v-if="item.status === 'running'"
        :percentage="item.progressPercent"
        :stroke-width="6"
        class="bg-upload-progress"
      />
      <p class="bg-upload-msg">{{ item.message }}</p>

      <div class="bg-upload-actions">
        <el-button
          v-if="item.status === 'running'"
          size="small"
          type="primary"
          plain
          @click="askAssistantProgress"
        >询问助手进度</el-button>
        <el-button
          size="small"
          :type="item.status === 'completed' ? 'primary' : 'default'"
          :plain="item.status !== 'completed'"
          @click="openDetectionDetail(item)"
        >{{ item.status === 'completed' ? '查看结果与填写报告' : '查看任务' }}</el-button>
      </div>
    </aside>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { storeToRefs } from 'pinia'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from './AppIcon.vue'
import { useUploadStore, useTaskStore, usePollingStore } from '@/stores/detectionTask'
import { useUserStore } from '@/stores/user'
import { useChatAssistantStore } from '@/stores/chatAssistant'

const route = useRoute()
const router = useRouter()
const uploadStore = useUploadStore()
const taskStore = useTaskStore()
const pollingStore = usePollingStore()
const userStore = useUserStore()
const chatAssistantStore = useChatAssistantStore()

const { uploadingToOss, activeUploadTaskId, backgroundUploadNotice } = storeToRefs(uploadStore)
const { taskList } = storeToRefs(taskStore)
const { backgroundDetections } = storeToRefs(pollingStore)

const activeTask = computed(() => {
  const id = activeUploadTaskId.value || backgroundUploadNotice.value.taskId
  return id ? taskList.value.find(item => item.taskId === id) || null : null
})

const uploadStatus = computed(() => {
  if (uploadingToOss.value) return 'running'
  return backgroundUploadNotice.value.status || 'idle'
})

const uploadVisible = computed(() => {
  if (uploadStatus.value === 'running') return route.path !== '/upload'
  return backgroundUploadNotice.value.visible && ['completed', 'failed'].includes(uploadStatus.value)
})

const detectionCards = computed(() => backgroundDetections.value.slice(0, 3))

const uploadStatusTitle = computed(() => ({
  running: '后台上传运行中',
  completed: '图片上传已完成',
  failed: '后台上传待处理'
}[uploadStatus.value] || '上传状态'))

const uploadStatusIcon = computed(() => ({
  running: 'Upload',
  completed: 'CircleCheck',
  failed: 'Warning'
}[uploadStatus.value] || 'Upload'))

const batchLabel = computed(() =>
  activeTask.value?.uploadNumber
  || backgroundUploadNotice.value.uploadNumber
  || activeTask.value?.folderName
  || backgroundUploadNotice.value.folderName
  || '当前图片批次'
)

const totalCount = computed(() =>
  Number(activeTask.value?.imageCount || backgroundUploadNotice.value.totalCount || 0)
)

const progressPercent = computed(() =>
  Math.min(100, Math.max(0, Number(activeTask.value?.progressPercent ?? 0)))
)

const liveMessage = computed(() => {
  if (uploadStatus.value === 'running') {
    return activeTask.value?.message || backgroundUploadNotice.value.message || '正在后台上传原图，无需停留等待…'
  }
  return backgroundUploadNotice.value.message || activeTask.value?.message || ''
})

function askAssistantProgress() {
  chatAssistantStore.open()
}

function goUploadRecords() {
  const keyword = activeTask.value?.uploadNumber || backgroundUploadNotice.value.uploadNumber || ''
  const target = userStore.role === 'SUPERVISOR' ? '/inspection/uploads/all' : '/inspection/uploads/mine'
  uploadStore.dismissBackgroundUploadNotice()
  router.push({ path: target, query: keyword ? { keyword } : {} })
}

function openDetectionDetail(item) {
  if (item.status !== 'running') {
    pollingStore.dismissBackgroundDetection(item.taskId)
  }
  router.push({
    path: '/inspection/tasks',
    query: { taskId: item.taskId, boardAction: 'trace' }
  })
}
</script>

<style scoped>
.bg-task-dock {
  position: fixed;
  right: 22px;
  bottom: 24px;
  z-index: 45;
  width: min(352px, calc(100vw - 28px));
  display: grid;
  gap: 10px;
}
.bg-upload-banner {
  padding: 14px 16px;
  border-radius: 12px;
  border: 1px solid #cbd5e1;
  background: #ffffff;
  box-shadow: 0 12px 32px -12px rgba(15, 23, 42, 0.22);
  display: grid;
  gap: 8px;
}
.bg-upload-banner.is-running {
  border-color: #93c5fd;
  background: linear-gradient(180deg, #f8fbff 0%, #ffffff 100%);
}
.bg-upload-banner.is-completed {
  border-color: #86efac;
  background: linear-gradient(180deg, #f0fdf4 0%, #ffffff 100%);
}
.bg-upload-banner.is-failed {
  border-color: #fcd34d;
  background: linear-gradient(180deg, #fffbeb 0%, #ffffff 100%);
}
.bg-upload-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.bg-upload-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13.5px;
  color: var(--app-text, #0f172a);
}
.bg-eta-pill {
  margin-left: auto;
  padding: 1px 7px;
  border-radius: 999px;
  background: #dbeafe;
  color: #1d4ed8;
  font-size: 11.5px;
  font-weight: 600;
  white-space: nowrap;
}
.bg-upload-banner.is-running .bg-upload-title .el-icon { color: var(--app-primary, #2563eb); }
.bg-upload-banner.is-completed .bg-upload-title .el-icon { color: #16a34a; }
.bg-upload-banner.is-failed .bg-upload-title .el-icon { color: #d97706; }
.bg-upload-close {
  border: 0;
  background: transparent;
  color: var(--app-text-muted, #64748b);
  cursor: pointer;
  padding: 2px;
  display: grid;
  place-items: center;
  border-radius: 4px;
}
.bg-upload-close:hover { background: #f1f5f9; color: var(--app-text, #0f172a); }
.bg-upload-batch {
  margin: 0;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--app-text, #0f172a);
  overflow-wrap: anywhere;
}
.bg-upload-batch span {
  font-weight: 400;
  color: var(--app-text-secondary, #475569);
}
.bg-upload-msg {
  margin: 0;
  font-size: 12px;
  line-height: 1.55;
  color: var(--app-text-secondary, #475569);
}
.bg-upload-actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 2px;
}
.bg-upload-slide-enter-active,
.bg-upload-slide-leave-active {
  transition: opacity 180ms ease, transform 180ms ease;
}
.bg-upload-slide-enter-from,
.bg-upload-slide-leave-to {
  opacity: 0;
  transform: translateY(10px);
}
</style>
