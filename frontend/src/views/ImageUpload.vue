<template>
  <div class="page-shell upload-container">
    <PageHero title="图片上传">
      <template #actions>
        <router-link v-slot="{ navigate, href }" custom :to="{name:userStore.role === 'SUPERVISOR' ? 'allUploadRecords' : 'myUploadRecords'}">
          <el-button class="records-link" tag="a" :href="href" @click="navigate"><AppIcon name="Tickets" :size="16" />{{ userStore.role === 'SUPERVISOR' ? '全部上传记录' : '我的上传记录' }}</el-button>
        </router-link>
      </template>
    </PageHero>
    <InspectionFlowNav v-if="userStore.role === 'SUPERVISOR'" />

    <!-- 断点续传提示卡片 -->
    <el-alert
      v-if="resumeTaskInfo && !uploadingToOss"
      class="resume-alert"
      type="warning"
      show-icon
      :closable="false"
    >
      <template #default>
        <div class="resume-content">
          <div>
            <strong>继续上传（五阶段断点恢复）</strong>
            <p>
              「{{ recordFolderLabel(resumeTaskInfo, 'SC') }}」
              已完成 {{ resumeTaskInfo.uploadedCount }}/{{ resumeTaskInfo.totalCount }} 张，
              {{ resumeTaskInfo.defectiveFiles?.length ? `完整性待修复 ${resumeTaskInfo.defectiveFiles.length} 张，` : (resumeTaskInfo.failedCount > 0 ? `待补传 ${resumeTaskInfo.failedCount} 张，` : '') }}
              请选择原图片文件夹继续完成校验与落盘。
            </p>
          </div>
          <div class="resume-actions">
            <el-button type="primary" size="small" :disabled="uploadingToOss" @click="triggerResumeFolderSelect">
              选择文件夹继续
            </el-button>
            <el-button size="small" :disabled="uploadingToOss" @click="dismissResume">暂不提示</el-button>
          </div>
        </div>
      </template>
    </el-alert>

    <!-- 续传专用隐藏文件选择器 -->
    <input
      ref="resumeFolderInput"
      type="file"
      webkitdirectory
      directory
      multiple
      style="display: none"
      @change="handleResumeFolderSelect"
    />

    <p v-if="!canUpload && userStore.identity" role="status">图片上传由主管或检测人员办理。</p>
    <el-card v-if="canUpload" class="upload-card" shadow="never">
      <template #header><h2 class="upload-card-title">新建图片上传</h2></template>
      <el-form label-position="top" @submit.prevent>
        <section aria-label="本次上传图片">
          <input
            ref="folderInput"
            type="file"
            webkitdirectory
            directory
            multiple
            hidden
            @change="handleFolderSelect"
          />
          <button v-if="!folderInfo.imageCount" type="button" class="folder-picker" aria-labelledby="upload-folder-label" aria-describedby="upload-image-format" :disabled="uploadingToOss" @click="triggerFolderSelect">
            <span class="folder-picker-icon"><el-icon><FolderOpened /></el-icon></span>
            <strong id="upload-folder-label">选择图片文件夹</strong>
            <span id="upload-image-format">JPG / PNG / BMP / WebP 等</span>
          </button>
          <template v-else>
            <div class="selected-folder">
              <span class="selected-folder-icon"><el-icon><FolderOpened /></el-icon></span>
              <div class="selected-folder-name">
                <strong :title="selectedFolder">{{ selectedFolder || '所选文件夹' }}</strong>
                <span id="upload-selection-status" role="status">{{ folderInfo.imageCount }} 张图片 · {{ metadataStatus }}</span>
              </div>
              <el-button class="replace-folder" :disabled="uploadingToOss" @click="triggerFolderSelect">更换文件夹</el-button>
            </div>
            <p v-if="selectionNotice" class="upload-selection-note" role="status">{{ selectionNotice }}</p>
          </template>
        </section>

        <section v-if="folderInfo.imageCount" class="capture-section" aria-labelledby="capture-heading">
          <h3 id="capture-heading">采集信息</h3>
          <div class="capture-meta-form">
            <el-form-item label="采集派单">
              <el-select v-model="folderInfo.collectionNumber" filterable clearable aria-label="采集派单"
                placeholder="上传前选择已完成的采集单" :disabled="formLocked" @change="selectHandoff">
                <el-option v-for="order in handoffs" :key="order.collectionNumber" :value="order.collectionNumber"
                  :label="[order.collectionNumber, order.collectorName, order.deviceCode].filter(Boolean).join(' · ')" />
              </el-select>
              <p v-if="handoffError || (folderInfo.collectionNumber && !selectedHandoff)" class="capture-read-error" role="alert">
                {{ handoffError || '此派单不在待上传列表，请核对采集状态。' }}<button type="button" @click="loadHandoffs">刷新派单</button>
              </p>
              <span v-else-if="canGenerate && !selectedHandoff" class="capture-count">可先生成元数据，上传需关联已完成的采集单。</span>
            </el-form-item>
            <el-form-item label="采集人" required>
              <el-select v-model="folderInfo.collector" filterable allow-create default-first-option clearable
                aria-label="采集人" placeholder="选择或填写采集人" :disabled="formLocked || !!selectedHandoff" :loading="loadingEmployees">
                <el-option v-for="emp in captureEmployees" :key="emp.employeeNumber"
                  :label="[emp.name, emp.employeeNumber].filter(Boolean).join(' · ')" :value="emp.employeeNumber" />
              </el-select>
              <p v-if="employeeError && !selectedHandoff" class="capture-read-error">人员列表暂不可用，可填写采集人或<button type="button" @click="fetchEmployees">重新读取</button></p>
            </el-form-item>
            <el-form-item label="采集地" required class="capture-wide">
              <div class="capture-location">
                <el-select v-model="captureCity" filterable allow-create default-first-option aria-label="采集城市" placeholder="选择或输入城市"
                  :loading="loadingCities" :disabled="formLocked || (!collectionCities.length && loadingCities)">
                  <el-option v-for="city in collectionCities" :key="city" :label="city" :value="city" :disabled="!!orderCity && city !== orderCity" />
                </el-select>
                <el-input v-model="folderInfo.captureLocation" aria-label="详细地址" maxlength="200"
                  placeholder="具体地点，例如港区、车间或产线" :disabled="formLocked">
                  <template #prepend>详细地址</template>
                </el-input>
              </div>
              <p v-if="cityError" class="capture-read-error" role="alert">城市列表读取失败<button type="button" @click="loadCities">重新读取</button></p>
              <p v-else-if="cityIssue" class="capture-read-error" role="alert">{{ cityIssue }}</p>
            </el-form-item>
            <el-form-item label="采集时间" required>
              <el-date-picker v-model="folderInfo.captureTime" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss"
                format="YYYY-MM-DD HH:mm:ss" aria-label="采集时间" :placeholder="folderInfo.captureDate || '选择实际采集日期和时间'" :disabled="formLocked" />
            </el-form-item>
            <el-form-item label="采集照片数" required>
              <el-input-number v-model="folderInfo.photoCount" :min="1" :step="1" step-strictly :controls="false"
                aria-label="采集照片数" :disabled="formLocked" />
              <span class="capture-count">所选文件夹共 {{ folderInfo.imageCount }} 张</span>
              <p v-if="countMismatch" class="capture-read-error" role="alert">填写的照片数与所选图片数量不一致。</p>
            </el-form-item>
            <el-form-item label="存储设备" required>
              <el-input v-model="folderInfo.storageDevice" maxlength="128" aria-label="存储设备"
                placeholder="硬盘名称、卷标或资产编号" :disabled="formLocked" />
            </el-form-item>
            <el-form-item label="图片文件夹">
              <output class="capture-folder-name" aria-label="图片文件夹">{{ selectedFolder }}</output>
            </el-form-item>
          </div>
          <p v-if="metadataError || folderError" class="capture-read-error" role="alert">{{ folderError || metadataError }}
            <button v-if="metadataError && !folderError" type="button" :disabled="formLocked" @click="clearMetadata">移除 JSON 后填写</button>
          </p>
        </section>

        <div v-if="folderInfo.imageCount || uploadingToOss" class="upload-footer">
          <div v-if="folderInfo.imageCount" class="upload-submit-row">
            <div class="selected-folder-actions">
              <SelectedImageFiles :key="selectionVersion" :files="folderInfo.files" :scope-key="accountScope()" />
              <el-button aria-haspopup="dialog" @click="captureDetailsOpen=true">详细数据</el-button>
              <el-button :disabled="!canGenerate" @click="exportFolderMetadata">生成元数据</el-button>
            </div>
            <el-button v-if="!uploadAttempted || uploadingToOss || draftCreationState.status === 'failed'" type="primary" class="upload-action" size="large"
              aria-describedby="upload-selection-status"
              :disabled="formLocked || !canUploadBatch"
              :loading="uploadingToOss" @click="handleUploadBatch">
              <el-icon v-if="!uploadingToOss"><UploadFilled /></el-icon>
              {{ uploadingToOss ? '正在执行五阶段上传…' : (draftCreationState.status === 'failed' ? '重试创建草稿并上传' : '上传原图和元数据') }}
            </el-button>
          </div>
          <el-alert
            v-if="uploadingToOss"
            type="info"
            show-icon
            :closable="false"
            class="bg-upload-inline-tip"
            title="上传任务已在后台运行，您可自由切换其他页面继续工作，无需停留等待；随时可向智能助手询问上传进度，完成后系统会主动通知您。"
          />
          <Transition name="upload-feedback"><div v-if="pipelineDisplayTask || draftCreationState.status !== 'idle'" class="upload-progress-card" role="region" aria-label="五阶段上传状态">
            <div v-if="pipelineDisplayTask" class="upload-progress-header">
              <span>{{ recordFolderLabel(pipelineDisplayTask, 'SC') }}</span>
              <span>{{ pipelineDisplayTask.imageCount }} 张</span>
            </div>
            <ol class="upload-stage-stepper" aria-label="上传五阶段进度">
              <li v-for="step in activeStepperSteps" :key="step.key" class="upload-stage-step" :data-status="step.status">
                <span class="upload-stage-index">{{ step.status === 'done' ? '✓' : step.status === 'error' ? '!' : step.index }}</span>
                <span class="upload-stage-label">{{ step.label }}</span>
              </li>
            </ol>
            <el-progress v-if="pipelineDisplayTask" :percentage="pipelineDisplayTask.progressPercent" :status="hasStageError ? 'warning' : (pipelineDisplayTask.stage === 'uploaded' ? 'success' : undefined)" :stroke-width="8" />
            <p class="upload-progress-msg" :class="{ 'is-error': hasStageError }">
              {{ draftCreationState.status === 'failed' ? `草稿创建未成功：${draftCreationState.error}` : (pipelineDisplayTask?.error ? `${pipelineDisplayTask.message}（${pipelineDisplayTask.error}）` : pipelineDisplayTask?.message) }}
            </p>
            <ul v-if="pipelineDisplayTask?.defectiveFiles?.length" class="upload-defect-list" aria-label="完整性异常文件清单">
              <li v-for="item in pipelineDisplayTask.defectiveFiles.slice(0, 6)" :key="item.objectKey">
                {{ item.summary }}
              </li>
              <li v-if="pipelineDisplayTask.defectiveFiles.length > 6" class="upload-defect-more">
                另有 {{ pipelineDisplayTask.defectiveFiles.length - 6 }} 张异常图片待修复…
              </li>
            </ul>
            <div v-if="!uploadingToOss && pipelineDisplayTask?.stage === 'uploading' && ['CONTENT_VERIFIED', 'METADATA_FAILED'].includes(pipelineDisplayTask.uploadPipelineStage)" class="upload-stage5-notes">
              <el-input v-model="batchMetadata.notes" maxlength="1000" clearable placeholder="可在落盘前补充或修正上传备注（选填）" aria-label="完善元数据上传备注" />
            </div>
          </div></Transition>
          <div v-if="(uploadAttempted || draftCreationState.status === 'failed') && !uploadingToOss" class="upload-attempt-note" role="status">
            <div class="upload-recovery-actions">
              <el-button v-if="currentBatch?.stage === 'uploading' && currentBatch.uploadPipelineStage === 'PRESIGN_FAILED'"
                type="primary" @click="recoverCurrentBatch('PRESIGN')">检查权限并重新申请预签名</el-button>
              <el-button v-else-if="currentBatch?.stage === 'uploading' && currentBatch.uploadPipelineStage === 'TRANSFER_FAILED'"
                type="primary" @click="recoverCurrentBatch('TRANSFER')">重新申请预签名并续传剩余图片</el-button>
              <template v-else-if="currentBatch?.stage === 'uploading' && currentBatch.uploadPipelineStage === 'INTEGRITY_FAILED'">
                <el-button type="primary" @click="recoverCurrentBatch('INTEGRITY')">重新申请签名并修复异常图片</el-button>
                <el-button @click="uploadStore.reverifyContentAndFinalize(registeredTaskId)">重新校验完整性</el-button>
              </template>
              <el-button v-else-if="currentBatch?.stage === 'uploading' && (['CONTENT_VERIFIED', 'METADATA_FAILED'].includes(currentBatch.uploadPipelineStage) || currentBatch.uploadConfirmation)"
                type="primary" @click="retryFinalizeWithCurrentNotes">重试完善元数据并封存</el-button>
              <router-link v-if="registeredTaskId" :to="{name:'myUploadRecords',query:{keyword:registeredUploadKeyword}}">{{ userStore.role !== 'SUPERVISOR' && currentBatch?.stage === 'uploaded' ? '去上传记录提交申请' : '查看本次上传记录' }}</router-link>
            </div>
            <el-button @click="resetBatchState">清空本次选择</el-button>
          </div>
        </div>
      </el-form>
    </el-card>

    <el-dialog v-if="folderInfo.imageCount" v-model="captureDetailsOpen" title="详细数据"
      class="upload-capture-dialog" width="min(640px, 94vw)" append-to-body destroy-on-close>
      <div class="capture-json-row">
        <input ref="metadataInput" type="file" accept="application/json,.json" hidden @change="chooseMetadata" />
        <div class="capture-json-state">
          <AppIcon name="Document" :size="16" />
          <span role="status">{{ metadataReading ? '正在读取 JSON…' : metadataName || '采集资料 JSON' }}</span>
        </div>
        <div class="capture-json-actions">
          <el-button link type="primary" :disabled="uploadingToOss || uploadAttempted || metadataReading" @click="metadataInput?.click()">{{ metadataName ? '更换 JSON' : '导入 JSON' }}</el-button>
          <el-button v-if="!metadataName" link :disabled="metadataReading" @click="exportFolderMetadata">下载模板</el-button>
          <el-button v-if="metadataName || metadataError" link :disabled="uploadingToOss || uploadAttempted" @click="clearMetadata">移除 JSON</el-button>
        </div>
      </div>
      <p v-if="metadataError" class="capture-read-error" role="alert">{{ metadataError }}</p>
      <dl class="capture-summary">
        <div><dt>采集地</dt><dd>{{ [captureCity, folderInfo.captureLocation].filter(Boolean).join(' · ') || '待填写' }}</dd></div>
        <div><dt>采集人</dt><dd>{{ collectorLabel || '待填写' }}</dd></div>
        <div><dt>采集时间</dt><dd>{{ folderInfo.captureTime?.replace('T', ' ') || folderInfo.captureDate || '待填写' }}</dd></div>
        <div><dt>照片数量</dt><dd>{{ folderInfo.imageCount }} 张</dd></div>
        <div><dt>存储设备</dt><dd>{{ folderInfo.storageDevice || '待填写' }}</dd></div>
        <div><dt>图片文件夹</dt><dd>{{ selectedFolder }}</dd></div>
        <div v-if="folderInfo.deviceName"><dt>采集设备</dt><dd>{{ folderInfo.deviceName }}</dd></div>
      </dl>
      <UploadMetadataContent :notes="batchMetadata.notes" :images="batchMetadata.images" />
      <template #footer><el-button type="primary" @click="captureDetailsOpen=false">完成</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup>
import InspectionFlowNav from '@/components/InspectionFlowNav.vue'
import { recordFolderLabel } from '@/utils/imageFolderLabel'
import { createFolderMetadata, downloadMetadata, folderRoot, handoffDefaultCaptureTime, imageContentType, MAX_METADATA_BYTES, parseUploadMetadata } from '@/utils/uploadMetadata'
import { resolveUploadStepper } from '@/utils/uploadPipelineStateMachine'
import { computed, onMounted, onBeforeUnmount, reactive, ref, toRaw } from 'vue'
import { storeToRefs } from 'pinia'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { FolderOpened, UploadFilled } from '@element-plus/icons-vue'
import { useCollectionCities } from '../composables/useCollectionCities'
import { fetchCollectionHandoffs, fetchEmployeesForSelect } from '../api/resourceOptions'
import { useTaskStore, useUploadStore, usePollingStore } from '../stores/detectionTask'
import SelectedImageFiles from '../components/SelectedImageFiles.vue'
import UploadMetadataContent from '../components/UploadMetadataContent.vue'
import { useUserStore } from '../stores/user'

const route = useRoute()
const taskStore = useTaskStore()
const userStore = useUserStore()
const uploadStore = useUploadStore()
const pollingStore = usePollingStore()
const { uploadingToOss, activeUploadTaskId, draftCreationState } = storeToRefs(uploadStore)
const { taskList } = storeToRefs(taskStore)

const folderInput = ref(null)
const metadataInput = ref(null)
const resumeFolderInput = ref(null)
const batchMetadata=ref({notes:'',images:[]}), metadataName=ref(''), metadataError=ref(''), metadataReading=ref(false)
const captureDetailsOpen = ref(false), selectionVersion = ref(0)
let metadataRead=0
const { cities: collectionCities, loading: loadingCities, error: cityError, load: loadCities } = useCollectionCities()
const cityHint = ref('')
const employeeList = ref([])
const loadingEmployees = ref(false)
const employeeError = ref(''), folderError = ref(''), selectionNotice = ref(''), uploadAttempted = ref(false)
const registeredTaskId = ref('')
let pageActive = true, employeeRequest = 0
const accountScope=()=>JSON.stringify([userStore.identity?.userId || userStore.username || '',userStore.role,userStore.isAuthenticated])
onBeforeUnmount(() => { pageActive = false; employeeRequest++ })

// 断点续传相关状态
const resumeTaskInfo = ref(null) // { taskId, folderName, uploadedCount, totalCount }

const canUpload = computed(() => userStore.role === 'SUPERVISOR' || userStore.identity?.employeeType === 'DETECTION')
const handoffs = ref([])
const handoffError = ref('')
const selectedHandoff = computed(() => handoffs.value.find(row => row.collectionNumber === folderInfo.collectionNumber))
let lastHandoffLocation = ''
let lastHandoffCaptureTime = ''
const captureEmployees = computed(() => {
  const order = selectedHandoff.value
  const people = employeeList.value.filter(person => person.employeeType === 'COLLECTION' || /^COL-/.test(person.employeeNumber))
  if (!order || people.some(person => person.employeeNumber === order.collector)) return people
  return [...people, { employeeNumber: order.collector, name: order.collectorName }]
})
const collectorName = computed(() => captureEmployees.value.find(person => person.employeeNumber === folderInfo.collector)?.name)
const collectorLabel = computed(() => [collectorName.value, folderInfo.collector].filter(Boolean).join(' · '))
function selectHandoff() {
  const order = selectedHandoff.value
  folderInfo.deviceName = order?.deviceCode || ''
  if (!folderInfo.captureLocation || folderInfo.captureLocation === lastHandoffLocation)
    folderInfo.captureLocation = order?.captureLocation || ''
  lastHandoffLocation = order?.captureLocation || ''
  const defaultTime = handoffDefaultCaptureTime(order)
  if (!folderInfo.captureTime || folderInfo.captureTime === lastHandoffCaptureTime)
    folderInfo.captureTime = defaultTime
  lastHandoffCaptureTime = defaultTime
  if (order) folderInfo.collector = order.collector
}
function fillHandoffDetails() {
  const order = selectedHandoff.value
  if (!order) return
  folderInfo.collector = order.collector
  folderInfo.deviceName = order.deviceCode
  folderInfo.captureLocation ||= order.captureLocation || ''
  lastHandoffLocation = order.captureLocation || ''
  const defaultTime = handoffDefaultCaptureTime(order)
  folderInfo.captureTime ||= defaultTime
  lastHandoffCaptureTime = defaultTime
}
async function loadHandoffs() {
  const scope = accountScope()
  try {
    const res = await fetchCollectionHandoffs()
    if (!pageActive || scope !== accountScope()) return
    if (res.data?.code !== 200 || !Array.isArray(res.data.data)) throw new Error()
    handoffs.value = res.data.data
    handoffError.value = ''
    fillHandoffDetails()
  } catch {
    if (pageActive && scope === accountScope()) { handoffs.value = []; handoffError.value = '待上传派单暂不可读取。' }
  }
}
const orderFromRoute = () => typeof route.query.cj === 'string' && /^CJ-[0-9]{3,19}$/.test(route.query.cj) ? route.query.cj : ''
const folderInfo = reactive({
  collectionNumber: orderFromRoute(),
  imageCount: 0,
  captureDate: '',
  captureTime: '',
  captureLocation: '',
  photoCount: null,
  storageDevice: '',
  collector: '',
  deviceName: '',
  files: []
})

const selectedFolder = computed(() => folderRoot(folderInfo.files))
const formLocked = computed(() => uploadingToOss.value || uploadAttempted.value || metadataReading.value)
const countMismatch = computed(() => folderInfo.photoCount !== folderInfo.imageCount)
const requiredFields = ['captureLocation', 'collector', 'captureTime', 'storageDevice']
const canGenerate = computed(() => folderInfo.imageCount > 0 && !!selectedFolder.value && !metadataReading.value && !metadataError.value && !folderError.value &&
  !countMismatch.value && requiredFields.every(key => folderInfo[key]?.trim()) && !!captureCity.value)
const canUploadBatch = computed(() => canGenerate.value && !!selectedHandoff.value &&
  folderInfo.collector === selectedHandoff.value.collector && folderInfo.deviceName === selectedHandoff.value.deviceCode)
const captureValues = computed(() => ({
  captureDate: folderInfo.captureTime?.slice(0, 10) || folderInfo.captureDate,
  captureTime: folderInfo.captureTime || '',
  region: captureCity.value,
  captureLocation: folderInfo.captureLocation.trim(),
  collector: folderInfo.collector?.trim() || '',
  deviceName: folderInfo.deviceName,
  imageFolderName: selectedHandoff.value ? 'SC' + selectedHandoff.value.collectionNumber.slice(2) : selectedFolder.value,
  imageCount: folderInfo.photoCount,
  storageDevice: folderInfo.storageDevice.trim(),
  storageFolder: selectedFolder.value
}))

const metadataStatus = computed(() => {
  if (metadataReading.value) return '正在读取元数据'
  if (metadataError.value || folderError.value) return '元数据读取失败'
  if (!canGenerate.value) return '采集信息待补全'
  return metadataName.value ? '元数据已导入' : '采集信息已填写'
})

// 当前展示的五阶段任务与步骤状态
const uploadingTask = computed(() => {
  return uploadingToOss.value && activeUploadTaskId.value
    ? taskList.value.find(task => task.taskId === activeUploadTaskId.value && task.stage === 'uploading') || null
    : null
})

const currentBatch = computed(() => taskList.value.find(task => task.taskId === registeredTaskId.value))
const registeredUploadKeyword = computed(() =>
  currentBatch.value?.uploadNumber
  || currentBatch.value?.taskNumber
  || (selectedHandoff.value ? 'SC' + selectedHandoff.value.collectionNumber.slice(2) : '')
  || registeredTaskId.value
)
const pipelineDisplayTask = computed(() => uploadingTask.value || currentBatch.value || null)
const activeStepperSteps = computed(() => {
  if (draftCreationState.value.status === 'creating') return resolveUploadStepper('DRAFT_CREATING')
  if (draftCreationState.value.status === 'failed' && !pipelineDisplayTask.value) return resolveUploadStepper('DRAFT_FAILED')
  if (pipelineDisplayTask.value) {
    return resolveUploadStepper(pipelineDisplayTask.value.uploadPipelineStage, pipelineDisplayTask.value.stage)
  }
  return resolveUploadStepper('DRAFT_CREATING')
})
const hasStageError = computed(() => {
  if (draftCreationState.value.status === 'failed' && !pipelineDisplayTask.value) return true
  const stage = pipelineDisplayTask.value?.uploadPipelineStage || ''
  return stage.endsWith('_FAILED')
})

function matchCity(value) {
  const name = value?.trim()
  if (!name) return ''
  return collectionCities.value.find(city => city === name || city === name + '市') || (name.endsWith('市') ? name : name + '市')
}

const orderCity = computed(() => matchCity(selectedHandoff.value?.city))
const cityIssue = computed(() => {
  if (!collectionCities.value.length || !cityHint.value) return ''
  const city = matchCity(cityHint.value)
  if (!city) return '采集城市不在名单内，请重新选择。'
  if (orderCity.value && orderCity.value !== city) return '采集城市与派单不符，请选择' + orderCity.value + '。'
  return ''
})
const captureCity = computed({
  get: () => cityIssue.value ? '' : matchCity(cityHint.value) || orderCity.value,
  set: city => { cityHint.value = city || '' }
})

const triggerFolderSelect = () => {
  if (uploadingToOss.value || !folderInput.value) return
  folderInput.value.value = ''
  folderInput.value.click()
}

function clearMetadata() {
  metadataRead++
  metadataName.value='';metadataError.value='';metadataReading.value=false
  batchMetadata.value={notes:'',images:[]}
}

async function readMetadata(file) {
  const read=++metadataRead, scope=accountScope()
  const current=()=>pageActive && read===metadataRead && scope===accountScope()
  metadataReading.value=true
  metadataError.value=''
  try {
    if (file.size>MAX_METADATA_BYTES) throw new Error('JSON 文件不能超过 256 KB')
    const contents=await file.text()
    if (!current()) return
    const {captureInfo,collectionNumber,notes,images}=parseUploadMetadata(contents,folderInfo.files,selectedFolder.value)
    if (captureInfo.deviceName && !/^CAM-(?!000)[0-9]{3}$/.test(captureInfo.deviceName)) captureInfo.deviceName = ''
    const indicated = orderFromRoute() || diskOrderNumber(selectedFolder.value)
    if (collectionNumber && indicated && collectionNumber !== indicated)
      throw new Error('元数据中的采集派单号与所选派单不符')
    if (collectionNumber) folderInfo.collectionNumber = collectionNumber
    if (Object.hasOwn(captureInfo, 'region')) cityHint.value = captureInfo.region
    if (captureInfo.imageCount != null) folderInfo.photoCount = captureInfo.imageCount
    for (const key of [...requiredFields, 'captureDate', 'deviceName']) {
      if (Object.hasOwn(captureInfo, key)) folderInfo[key] = captureInfo[key]
    }
    fillHandoffDetails()
    batchMetadata.value={notes,images}
    metadataName.value=file.name
  } catch (error) {
    if (current()) metadataError.value=error.message || 'JSON 文件暂不可读取'
  } finally {
    if (current()) metadataReading.value=false
  }
}

function chooseMetadata(event) {
  const file=event.target.files?.[0]
  event.target.value=''
  if (file && !uploadingToOss.value && !uploadAttempted.value) readMetadata(file)
}

function exportFolderMetadata() {
  const capture = { ...captureValues.value }
  if (collectorName.value) capture.collectorName = collectorName.value
  downloadMetadata(createFolderMetadata(capture, folderInfo.files, folderInfo.collectionNumber, batchMetadata.value))
}

const diskOrderNumber = folder => /^CJ-(?!0+$)[0-9]{3,19}$/i.test(folder) ? folder.toUpperCase() : ''
const handleFolderSelect = (event) => {
  if (uploadingToOss.value) return
  const files = Array.from(event.target.files || [])
  const imageFiles = files.filter(file => imageContentType(file))
  if (!files.length) return
  if (!imageFiles.length) {
    resetBatchState()
    ElMessage.warning('所选文件夹中没有可用图片')
    return
  }
  resetBatchState()
  selectionVersion.value++

  // Only the shared directory describes the selection when several subfolders are chosen.
  const dirSegments = (imageFiles[0].webkitRelativePath || '').split('/').slice(0, -1)
  for (const entry of imageFiles) {
    const parts = (entry.webkitRelativePath || '').split('/').slice(0, -1)
    let shared = 0
    while (shared < dirSegments.length && dirSegments[shared] === parts[shared]) shared++
    dirSegments.length = shared
  }
  const autoParse = dirSegments.length >= 5 && /^\d{4}-\d{2}-\d{2}$/.test(dirSegments[0])
  folderInfo.collectionNumber = orderFromRoute()
  folderInfo.imageCount = imageFiles.length
  folderInfo.photoCount = imageFiles.length
  folderInfo.captureDate = autoParse ? (dirSegments[0] || '') : ''
  cityHint.value = autoParse ? dirSegments[1] : ''
  const collectorField = autoParse ? dirSegments[2] : ''
  const candidates = employeeList.value.filter(person => person.employeeNumber===collectorField || person.name===collectorField)
  folderInfo.collector = candidates.length===1 ? candidates[0].employeeNumber : ''
  folderInfo.deviceName = autoParse && /^CAM-(?!000)[0-9]{3}$/.test(dirSegments[3] || '') ? dirSegments[3] : ''
  if (folderInfo.collectionNumber) {
    folderInfo.collector ||= typeof route.query.collector === 'string' ? route.query.collector : ''
    folderInfo.deviceName ||= typeof route.query.device === 'string' ? route.query.device : ''
  }
  folderInfo.files = imageFiles.map(file => ({
    file,
    fileName: file.name,
    contentType: imageContentType(file),
    relativePath: file.webkitRelativePath || file.name,
    fileSize: file.size
  }))
  const root = selectedFolder.value
  if (!root) {
    folderError.value = '未能读取图片文件夹名称，请重新选择文件夹'
    return
  }
  const diskNumber = diskOrderNumber(root)
  if (diskNumber && orderFromRoute() && diskNumber !== orderFromRoute()) {
    folderError.value = '硬盘文件夹名与所选派单号不符，请重新选择文件夹'
    return
  }
  folderInfo.collectionNumber = diskNumber || orderFromRoute()
  fillHandoffDetails()
  const metadata=files.filter(file => (file.webkitRelativePath || file.name).toLowerCase()===(root ? `${root}/metadata.json` : 'metadata.json').toLowerCase())
  const skipped=files.length-imageFiles.length-metadata.length
  selectionNotice.value=skipped ? `${skipped} 个其他文件未列入上传` : ''
  if (metadata.length===1) readMetadata(metadata[0])
  if (metadata.length>1) metadataError.value='文件夹内有多个同名 JSON，请选择其中一份导入'
}

const handleUploadBatch = async () => {
  if (uploadingToOss.value || (uploadAttempted.value && registeredTaskId.value) || metadataReading.value || metadataError.value) return
  if (!folderInfo.files.length) {
    ElMessage.error('请先选择图片文件夹')
    return
  }
  if (!canUploadBatch.value) {
    ElMessage.error('请先选择已完成的采集派单，并补全采集资料')
    return
  }

  const filesData = folderInfo.files.map(item => ({
    file: toRaw(item.file),
    fileName: item.fileName,
    contentType: item.contentType,
    relativePath: item.relativePath,
    fileSize: item.fileSize
  }))

  const captureInfo = {
    collectionNumber: folderInfo.collectionNumber,
    ...captureValues.value,
    folderLabel: `${captureCity.value} / ${selectedFolder.value}`
  }

  uploadAttempted.value = true
  const scope = accountScope()
  await uploadStore.uploadBatchToOss(filesData, captureInfo, taskId => {
    if (pageActive && scope === accountScope()) registeredTaskId.value = taskId
  }, { rootDirectory: selectedFolder.value, ...toRaw(batchMetadata.value) })
  if (pageActive && scope === accountScope() && !registeredTaskId.value) uploadAttempted.value = false
}

const recoverCurrentBatch = async (mode) => {
  const id = registeredTaskId.value
  if (!id || uploadingToOss.value) return
  if (uploadStore.hasInMemoryFiles(id)) {
    if (mode === 'PRESIGN') {
      await uploadStore.retryPresignAndContinue(id)
    } else {
      await uploadStore.resumeUploadToOss(id)
    }
    return
  }
  resumeTaskInfo.value = { taskId: id, imageCount: currentBatch.value?.imageCount || 0 }
  triggerResumeFolderSelect()
}

const retryFinalizeWithCurrentNotes = async () => {
  const id = registeredTaskId.value
  if (!id || uploadingToOss.value) return
  const metadataPayload = {
    ...(selectedFolder.value ? { rootDirectory: selectedFolder.value } : {}),
    ...toRaw(batchMetadata.value)
  }
  await uploadStore.retryUploadConfirmation(id, metadataPayload)
}

const resetBatchState = () => {
  if (uploadingToOss.value) return
  uploadStore.resetDraftCreationState()
  clearMetadata()
  captureDetailsOpen.value = false
  uploadAttempted.value = false
  registeredTaskId.value = ''
  selectionNotice.value = ''
  if (folderInput.value) folderInput.value.value = ''
  folderInfo.collectionNumber = orderFromRoute()
  folderInfo.imageCount = 0
  folderInfo.captureDate = ''
  folderInfo.captureTime = ''
  folderInfo.captureLocation = ''
  folderInfo.photoCount = null
  folderInfo.storageDevice = ''
  lastHandoffLocation = ''
  lastHandoffCaptureTime = ''
  folderError.value = ''
  cityHint.value = ''
  folderInfo.collector = ''
  folderInfo.deviceName = ''
  folderInfo.files = []
}

// ==================== 断点续传 ====================

const triggerResumeFolderSelect = () => {
  if (uploadingToOss.value) return
  resumeFolderInput.value?.click()
}

const handleResumeFolderSelect = (event) => {
  if (uploadingToOss.value) return
  const files = Array.from(event.target.files || [])
  const imageFiles = files.filter(file => imageContentType(file))
  if (!imageFiles.length) {
    ElMessage.warning('所选文件夹中没有可用图片')
    return
  }

  const info = resumeTaskInfo.value
  if (!info) return

  const task = taskList.value.find(item => item.taskId === info.taskId)
  if (task?.imageCount && imageFiles.length !== task.imageCount) {
    ElMessage.warning(`请选择登记时的完整图片文件夹（应含 ${task.imageCount} 张，当前选择 ${imageFiles.length} 张）`)
    return
  }
  const filesData = imageFiles.map(file => ({
    file,
    fileName: file.name,
    contentType: imageContentType(file),
    relativePath: file.webkitRelativePath || file.name,
    fileSize: file.size
  }))

  registeredTaskId.value = info.taskId
  uploadAttempted.value = true
  resumeTaskInfo.value = null
  uploadStore.resumeUploadToOss(info.taskId, filesData)
}

const dismissResume = () => {
  if (uploadingToOss.value) return
  resumeTaskInfo.value = null
}

// ==================== 数据加载 ====================

const fetchEmployees = async () => {
  if (!pageActive) return
  const request = ++employeeRequest
  loadingEmployees.value = true
  employeeError.value = ''
  try {
    const res = await fetchEmployeesForSelect()
    if (!pageActive || request !== employeeRequest) return
    const page = res.data?.data, rows = Array.isArray(page) ? page : page?.records
    if (res.data?.code !== 200 || !Array.isArray(rows) || rows.some(row => !row || typeof row.name !== 'string')) throw new Error('员工候选格式不完整')
    employeeList.value = rows
  } catch (err) {
    if (!pageActive || request !== employeeRequest) return
    if ([401, 403].includes(err.response?.status)) employeeList.value = []
    employeeError.value = '采集员候选暂不可读取，原有采集信息保留。'
  } finally {
    if (pageActive && request === employeeRequest) loadingEmployees.value = false
  }
}

// ==================== 生命周期 ====================

onMounted(async () => {
  if (!taskList.value.length) await pollingStore.restoreFromSession()
  if (!pageActive) return
  if (!uploadingToOss.value) resumeTaskInfo.value = taskStore.getResumeTaskList()[0] || null
  if (canUpload.value) await Promise.all([fetchEmployees(), loadCities(), loadHandoffs()])
})
</script>

<style scoped>
.upload-container { display:grid; }

.records-link { text-decoration:none; }
.records-link :deep(.el-icon) { margin-right:6px; }

.upload-card { min-width:0; }
.upload-next-step { margin:5px 0 0; font-size:14px; line-height:1.55; color:var(--app-text-secondary); }
.upload-card-title {
  margin:0;
  color:var(--app-text);
  font-size:var(--app-font-section);
  font-weight:650;
}

.resume-alert { border-radius:var(--app-radius-sm); }
.resume-alert :deep(.el-alert__content) { flex:1; }
.resume-content,.resume-actions {
  display:flex;
  align-items:center;
  flex-wrap:wrap;
  gap:8px 12px;
}
.resume-content { justify-content:space-between; padding-right:12px; }
.resume-content p { margin:3px 0 0; overflow-wrap:anywhere; }
.resume-actions :deep(.el-button) { margin:0; }

.folder-picker {
  display:flex;
  flex-direction:column;
  align-items:center;
  justify-content:center;
  gap:9px;
  width:100%;
  min-height:184px;
  padding:24px;
  border:1px dashed var(--app-border-focus);
  border-radius:var(--app-radius-md);
  background:var(--app-primary-light);
  color:var(--app-primary-deep);
  font:inherit;
  text-align:center;
  cursor:pointer;
}
.folder-picker:hover:not(:disabled) {
  border-color:var(--app-primary);
  background:var(--app-primary-soft);
}
.folder-picker:disabled { cursor:not-allowed; opacity:.6; }
.folder-picker strong { font-size:16px; font-weight:650; }
#upload-image-format { color:var(--app-text-secondary); font-size:12px; line-height:1.8; }
.folder-picker-icon,.selected-folder-icon {
  display:grid;
  place-items:center;
  flex:none;
  width:44px;
  height:44px;
  border-radius:var(--app-radius-sm);
  color:var(--app-primary);
  background:var(--app-primary-soft);
  font-size:23px;
}
.selected-folder {
  display:flex;
  align-items:center;
  gap:12px;
  padding:12px;
  border:1px solid var(--app-border);
  border-radius:var(--app-radius-sm);
  background:var(--app-primary-light);
}
.selected-folder-name {
  display:grid;
  flex:1;
  gap:3px;
  min-width:0;
}
.selected-folder-name strong {
  font-size:14px;
  font-weight:650;
  color:var(--app-text);
  overflow-wrap:anywhere;
}
.selected-folder-name span { font-size:12px; color:var(--app-text-secondary); }
.upload-selection-note { margin:9px 0 0; color:var(--app-text-secondary); font-size:12px; }

.capture-json-row,.capture-json-state,.capture-json-actions {
  display:flex;
  align-items:center;
  flex-wrap:wrap;
  gap:6px 12px;
}
.capture-json-row {
  justify-content:space-between;
  padding:5px 10px;
  border-radius:var(--app-radius-sm);
  background:var(--app-surface-muted);
}
.capture-json-state {
  flex:1 1 180px;
  align-items:flex-start;
  flex-wrap:nowrap;
  gap:7px;
  min-width:0;
  color:var(--app-text-secondary);
  font-size:12px;
  line-height:1.8;
  overflow-wrap:anywhere;
}
.capture-json-state > .el-icon { flex:none; margin-top:3px; color:var(--app-primary); }
.capture-json-actions :deep(.el-button) { margin:0; }
.capture-meta-form {
  display:grid;
  grid-template-columns:repeat(2,minmax(0,1fr));
  gap:10px 16px;
  margin-top:14px;
}
.capture-section { margin-top:20px; }
.capture-section h3 { margin:0; font-size:16px; color:var(--app-text); }
.capture-wide { grid-column:1/-1; }
.capture-location { display:grid; grid-template-columns:minmax(130px, 1fr) 2fr; gap:10px; width:100%; }
.capture-location :deep(.el-input-group__prepend) { padding:0 12px; color:var(--app-text-secondary); background:var(--app-surface-muted); font-size:15px; font-weight:550; }
.capture-count { margin-left:10px; color:var(--app-text-secondary); font-size:12px; }
.capture-folder-name { min-width:0; max-width:100%; overflow-wrap:anywhere; }
.capture-summary { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:12px; }
.capture-summary dt { color:var(--app-text-secondary); font-size:12px; }
.capture-summary dd { margin:4px 0 0; overflow-wrap:anywhere; }
.capture-meta-form :deep(.el-form-item) { min-width:0; margin:0; }
.capture-meta-form :deep(.el-form-item__label) { margin-bottom:6px; }
.capture-meta-form :deep(.el-select),.capture-meta-form :deep(.el-date-editor.el-input) { width:100%; }
.capture-read-error {
  flex-basis:100%;
  margin:7px 0 0;
  color:var(--app-warning);
  font-size:12px;
  line-height:1.8;
  overflow-wrap:anywhere;
}
.capture-read-error button {
  margin-left:7px;
  padding:3px 0;
  border:0;
  background:transparent;
  color:var(--app-primary);
  font:inherit;
  cursor:pointer;
}
.capture-read-error button:disabled { color:var(--app-text-muted); cursor:default; }

.upload-footer { margin-top:18px; padding-top:14px; border-top:1px solid var(--app-border); }
.upload-submit-row,.upload-attempt-note {
  display:flex;
  align-items:center;
  justify-content:flex-end;
  flex-wrap:wrap;
  gap:8px 12px;
}
.upload-submit-row { justify-content:space-between; }
.selected-folder-actions { display:flex; flex-wrap:wrap; align-items:center; gap:8px; }
.selected-folder-actions :deep(.el-button) { margin:0; }
.upload-action { min-width:176px; }
.upload-attempt-note { justify-content:space-between; margin-top:12px; }
.upload-attempt-note a { font-size:13px; }

.upload-progress-card {
  display:grid;
  gap:8px;
  padding:13px;
  border:1px solid var(--app-border);
  border-radius:var(--app-radius-sm);
  background:var(--app-primary-light);
}
.upload-submit-row + .upload-progress-card { margin-top:12px; }
.upload-progress-header {
  display:flex;
  align-items:center;
  justify-content:space-between;
  flex-wrap:wrap;
  gap:8px;
  color:var(--app-text);
  font-weight:600;
  overflow-wrap:anywhere;
}
.upload-progress-msg { margin:0; color:var(--app-text-secondary); font-size:12px; line-height:1.6; }
.upload-progress-msg.is-error { color:var(--app-warning); font-weight:550; }
.upload-stage-stepper {
  display:grid;
  grid-template-columns:repeat(5, minmax(0, 1fr));
  gap:6px;
  list-style:none;
  margin:2px 0 4px;
  padding:0;
}
.upload-stage-step {
  display:flex;
  align-items:center;
  gap:6px;
  padding:6px 8px;
  border:1px solid var(--app-border);
  border-radius:var(--app-radius-xs);
  background:var(--app-surface);
  color:var(--app-text-muted);
  font-size:12px;
  min-width:0;
}
.upload-stage-index {
  display:inline-grid;
  place-items:center;
  flex:none;
  width:18px;
  height:18px;
  border-radius:50%;
  background:var(--app-surface-muted);
  font-size:11px;
  font-weight:700;
}
.upload-stage-label { overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
.upload-stage-step[data-status="done"] { border-color:#bbf7d0; background:#f0fdf4; color:#15803d; }
.upload-stage-step[data-status="done"] .upload-stage-index { background:#22c55e; color:#fff; }
.upload-stage-step[data-status="active"] { border-color:var(--app-border-focus); background:var(--app-primary-soft); color:var(--app-primary); font-weight:600; }
.upload-stage-step[data-status="active"] .upload-stage-index { background:var(--app-primary); color:#fff; }
.upload-stage-step[data-status="error"] { border-color:#fed7aa; background:#fff7ed; color:#c2410c; font-weight:600; }
.upload-stage-step[data-status="error"] .upload-stage-index { background:#ea580c; color:#fff; }
.upload-defect-list {
  margin:2px 0 0;
  padding:8px 12px 8px 24px;
  border-radius:var(--app-radius-xs);
  border:1px solid #fed7aa;
  background:#fffaf5;
  color:#9a3412;
  font-size:12px;
  line-height:1.65;
}
.upload-defect-more { color:var(--app-text-secondary); list-style:none; margin-left:-12px; }
.upload-stage5-notes { margin-top:2px; }
.upload-recovery-actions { display:flex; align-items:center; flex-wrap:wrap; gap:8px 12px; }
.upload-recovery-actions :deep(.el-button) { margin:0; }
@media (max-width:720px) {
  .upload-stage-stepper { grid-template-columns:repeat(2, minmax(0, 1fr)); }
}
.upload-feedback-enter-active,.upload-feedback-leave-active { transition:opacity var(--app-transition-base); }
.upload-feedback-enter-from,.upload-feedback-leave-to { opacity:0; }

@media (max-width:500px) {
  .folder-picker { min-height:158px; padding:15px; }
  .selected-folder { gap:8px; padding:9px; }
  .selected-folder-icon { width:34px; height:34px; font-size:19px; }
  .replace-folder { padding-inline:8px; font-size:12px; }
  .capture-meta-form, .capture-location { grid-template-columns:1fr; gap:9px; }
  .capture-json-row { padding:6px 9px; }
  .upload-submit-row { align-items:stretch; flex-direction:column; }
  .upload-action { width:100%; }
}
:global(.upload-capture-dialog) { display:flex; flex-direction:column; max-height:88dvh; }
:global(.upload-capture-dialog .el-dialog__body) { min-height:0; overflow:auto; overscroll-behavior:contain; }
@media (prefers-reduced-motion:reduce) {
  .upload-feedback-enter-active,.upload-feedback-leave-active { transition:none; }
}
</style>
