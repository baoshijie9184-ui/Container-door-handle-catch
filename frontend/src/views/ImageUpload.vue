<template>
  <div class="page-shell upload-container">
    <PageHero title="图片上传">
      <template v-if="userStore.role === 'SUPERVISOR'" #actions>
        <router-link class="records-link" :to="{name:'allUploadRecords'}">全部上传记录<AppIcon name="ArrowRight" :size="16" /></router-link>
      </template>
    </PageHero>
    <InspectionFlowNav />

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
            <strong>继续上传</strong>
            <p>
              「{{ recordFolderLabel(resumeTaskInfo, 'SC') }}」
              已完成 {{ resumeTaskInfo.uploadedCount }}/{{ resumeTaskInfo.totalCount }} 张，
              {{ resumeTaskInfo.failedCount > 0 ? `失败 ${resumeTaskInfo.failedCount} 张，` : '' }}
              请重新选择同一文件夹继续上传。
            </p>
          </div>
          <div class="resume-actions">
            <el-button type="primary" size="small" :disabled="uploadingToOss" @click="triggerResumeFolderSelect">
              选择文件夹继续
            </el-button>
            <el-button size="small" :disabled="uploadingToOss" @click="dismissResume">放弃续传</el-button>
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
      <template #header><h2 class="upload-card-title">新建上传批次</h2></template>
      <el-form label-position="top" @submit.prevent>
        <el-form-item v-if="folderInfo.imageCount" label="采集派单" required>
          <el-select v-model="folderInfo.collectionNumber" filterable placeholder="选择这批图片对应的已完成派单"
            aria-label="选择已完成采集派单" :disabled="uploadingToOss || uploadAttempted" @change="selectHandoff">
            <el-option v-for="order in handoffs" :key="order.collectionNumber" :value="order.collectionNumber"
              :label="[order.collectionNumber, order.collectorName, order.deviceCode].filter(Boolean).join(' · ')" />
          </el-select>
          <p v-if="handoffError || (folderInfo.collectionNumber && !selectedHandoff)" class="capture-read-error" role="alert">
            {{ handoffError || '此采集单不在待上传列表。请核对编号、采集完成状态及上传记录。' }}
            <button type="button" @click="loadHandoffs">刷新派单</button>
          </p>
        </el-form-item>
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
            <span id="upload-image-format">选择采集硬盘中的文件夹 · JPG / PNG · 自动读取 metadata.json</span>
          </button>
          <template v-else>
            <div class="selected-folder">
              <span class="selected-folder-icon"><el-icon><FolderOpened /></el-icon></span>
              <div class="selected-folder-name">
                <strong :title="folderInfo.name">{{ folderInfo.imageFolderName || imageFolderLabel(folderInfo.name) || '所选文件夹' }}</strong>
                <span id="upload-selection-status" role="status">{{ folderInfo.imageCount }} 张图片 · {{ metadataStatus }}</span>
              </div>
              <el-button class="replace-folder" :disabled="uploadingToOss" @click="triggerFolderSelect">更换文件夹</el-button>
            </div>
            <p v-if="selectionNotice" class="upload-selection-note" role="status">{{ selectionNotice }}</p>
          </template>
        </section>

        <div v-if="folderInfo.imageCount || uploadingToOss" class="upload-footer">
          <div v-if="folderInfo.imageCount" class="upload-submit-row">
            <div class="selected-folder-actions">
              <SelectedImageFiles :key="selectionVersion" :files="folderInfo.files" :scope-key="accountScope()" />
              <el-button aria-haspopup="dialog" @click="captureDetailsOpen=true">详细数据</el-button>
            </div>
            <el-button v-if="!uploadAttempted || uploadingToOss" type="primary" class="upload-action" size="large"
              aria-describedby="upload-selection-status"
              :disabled="uploadingToOss || metadataReading || !!metadataError || !!missingCaptureFields.length || uploadAttempted"
              :loading="uploadingToOss" @click="handleUploadBatch">
              <el-icon v-if="!uploadingToOss"><UploadFilled /></el-icon>
              {{ uploadingToOss ? '正在上传原图…' : '上传原图' }}
            </el-button>
          </div>
          <Transition name="upload-feedback"><div v-if="uploadingTask" class="upload-progress-card">
            <div class="upload-progress-header">
              <span>{{ recordFolderLabel(uploadingTask, 'SC') }}</span>
              <span>{{ uploadingTask.imageCount }} 张</span>
            </div>
            <el-progress :percentage="uploadingTask.progressPercent" :stroke-width="8" />
            <p class="upload-progress-msg">{{ uploadingTask.message }}</p>
          </div></Transition>
          <div v-if="uploadAttempted && !uploadingToOss" class="upload-attempt-note" role="status">
            <el-button v-if="currentBatch?.stage === 'uploading' && currentBatch.uploadConfirmation"
              type="primary" @click="uploadStore.retryUploadConfirmation(registeredTaskId)">重试上传确认</el-button>
            <router-link :to="{name:'myUploadRecords',query:registeredTaskId ? {keyword:registeredTaskId} : {}}">{{ registeredTaskId ? '查看本次上传记录' : '查看我的上传记录' }}</router-link>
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
          <el-button v-if="!metadataName" link :disabled="metadataReading" @click="downloadTemplate">下载模板</el-button>
          <el-button v-if="metadataName || metadataError" link :disabled="uploadingToOss || uploadAttempted" @click="clearMetadata">移除 JSON</el-button>
        </div>
      </div>
      <p v-if="metadataError" class="capture-read-error" role="alert">{{ metadataError }}</p>
      <el-form label-position="top" @submit.prevent>
        <div class="capture-meta-form">
          <el-form-item label="采集日期" required>
            <el-date-picker
              v-model="folderInfo.captureDate"
              :disabled="uploadingToOss || uploadAttempted"
              value-format="YYYY-MM-DD"
              aria-label="采集日期" placeholder="选择采集日期"
            />
          </el-form-item>
          <el-form-item label="城市" required>
            <el-select v-model="folderInfo.region" filterable aria-label="采集城市" placeholder="选择采集城市"
              :loading="loadingCities" :disabled="uploadingToOss || uploadAttempted || !collectionCities.length">
              <el-option v-for="city in collectionCities" :key="city" :label="city" :value="city" />
            </el-select>
            <p v-if="cityError" class="capture-read-error" role="alert">采集城市读取失败<button type="button" @click="loadCities">重新读取</button></p>
          </el-form-item>
          <el-form-item label="采集员" required>
            <el-select
              v-model="folderInfo.collector"
              aria-label="选择采集员" placeholder="选择采集员"
              filterable
              :disabled="uploadingToOss || uploadAttempted"
              :no-data-text="employeeError ? '候选读取失败，请重新读取' : loadingEmployees || !employeeLoaded ? '正在核对候选' : '当前已加载范围无候选'"
              :loading="loadingEmployees"
              clearable
            >
              <el-option
                v-for="emp in captureEmployees"
                :key="emp.id"
                :value="emp.employeeNumber"
                :label="`${emp.name} (${emp.employeeNumber || ''})`"
              >
                <span>{{ emp.name }}</span>
                <span class="capture-option-detail">{{ emp.employeeNumber }}</span>
              </el-option>
            </el-select>
            <p v-if="employeeError" class="capture-read-error" role="alert">{{ employeeError }}<button type="button" :disabled="loadingEmployees || uploadingToOss" @click="fetchEmployees">重新读取</button></p>
          </el-form-item>
          <el-form-item label="采集设备" required>
            <el-select
              v-model="folderInfo.deviceName"
              aria-label="选择采集设备" placeholder="选择采集设备"
              filterable
              :disabled="uploadingToOss || uploadAttempted"
              :no-data-text="deviceError ? '候选读取失败，请重新读取' : loadingDevices || !deviceLoaded ? '正在核对候选' : '当前已加载范围无候选'"
              :loading="loadingDevices"
              clearable
            >
              <el-option
                v-for="dev in deviceList"
                :key="dev.id"
                :value="dev.deviceCode"
                :label="`${dev.deviceCode} ${dev.modelName || ''}`"
              >
                <span>{{ dev.deviceCode }}</span>
                <span class="capture-option-detail">{{ dev.modelName }}</span>
              </el-option>
            </el-select>
            <p v-if="deviceError" class="capture-read-error" role="alert">{{ deviceError }}<button type="button" :disabled="loadingDevices || uploadingToOss" @click="fetchDevices">重新读取</button></p>
          </el-form-item>
          <el-form-item label="批次名称" required class="capture-batch-name">
            <el-input v-model="folderInfo.imageFolderName" :disabled="uploadingToOss || uploadAttempted" aria-label="图片文件夹名称" placeholder="输入批次名称" />
          </el-form-item>
        </div>
      </el-form>
      <p v-if="missingCaptureFields.length" class="capture-read-error" role="status">请补全{{ missingCaptureFields.join('、') }}</p>
      <UploadMetadataContent :notes="batchMetadata.notes" :images="batchMetadata.images" />
      <template #footer><el-button type="primary" @click="captureDetailsOpen=false">完成</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup>
import InspectionFlowNav from '@/components/InspectionFlowNav.vue'
import { imageFolderLabel, recordFolderLabel } from '@/utils/imageFolderLabel'
import { downloadMetadata, folderRoot, MAX_METADATA_BYTES, parseUploadMetadata } from '@/utils/uploadMetadata'
import { computed, onMounted, onBeforeUnmount, reactive, ref, toRaw } from 'vue'
import { storeToRefs } from 'pinia'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { FolderOpened, UploadFilled } from '@element-plus/icons-vue'
import { fetchCollectionCities, fetchCollectionHandoffs, fetchDevicesForSelect, fetchEmployeesForSelect } from '../api/resourceOptions'
import { useTaskStore, useUploadStore, usePollingStore } from '../stores/detectionTask'
import SelectedImageFiles from '../components/SelectedImageFiles.vue'
import UploadMetadataContent from '../components/UploadMetadataContent.vue'
import { useUserStore } from '../stores/user'

const route = useRoute()
const taskStore = useTaskStore()
const userStore = useUserStore()
const uploadStore = useUploadStore()
const pollingStore = usePollingStore()
const { uploadingToOss, activeUploadTaskId } = storeToRefs(uploadStore)
const { taskList } = storeToRefs(taskStore)

const folderInput = ref(null)
const metadataInput = ref(null)
const resumeFolderInput = ref(null)
const batchMetadata=ref({notes:'',images:[]}), metadataName=ref(''), metadataError=ref(''), metadataReading=ref(false)
const captureDetailsOpen = ref(false), selectionVersion = ref(0)
let metadataRead=0
const collectionCities = ref([])
const loadingCities = ref(false)
const cityError = ref(false)
let folderCityHint = ''
const employeeList = ref([])
const deviceList = ref([])
const loadingEmployees = ref(false)
const loadingDevices = ref(false)
const employeeError = ref(''), deviceError = ref(''), selectionNotice = ref(''), uploadAttempted = ref(false)
const registeredTaskId = ref('')
const employeeLoaded = ref(false), deviceLoaded = ref(false)
let pageActive = true, employeeRequest = 0, deviceRequest = 0
const accountScope=()=>JSON.stringify([userStore.identity?.userId || userStore.username || '',userStore.role,userStore.isAuthenticated])
onBeforeUnmount(() => { pageActive = false; employeeRequest++; deviceRequest++ })

// 断点续传相关状态
const resumeTaskInfo = ref(null) // { taskId, folderName, uploadedCount, totalCount }

const canUpload = computed(() => userStore.role === 'SUPERVISOR' || userStore.identity?.employeeType === 'DETECTION')
const handoffs = ref([])
const handoffError = ref('')
const selectedHandoff = computed(() => handoffs.value.find(row => row.collectionNumber === folderInfo.collectionNumber))
const captureEmployees = computed(() => {
  const order = selectedHandoff.value
  if (!order || employeeList.value.some(person => person.employeeNumber === order.collector)) return employeeList.value
  return [...employeeList.value, { id: order.collector, employeeNumber: order.collector, name: order.collectorName }]
})
function selectHandoff() {
  if (!selectedHandoff.value) return
  folderInfo.collector = selectedHandoff.value.collector
  folderInfo.deviceName = selectedHandoff.value.deviceCode
}
function fillHandoffDetails() {
  if (!selectedHandoff.value) return
  folderInfo.collector ||= selectedHandoff.value.collector
  folderInfo.deviceName ||= selectedHandoff.value.deviceCode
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
  name: '',
  imageCount: 0,
  captureDate: '',
  region: '',
  collector: '',
  deviceName: '',
  imageFolderName: '',
  files: []
})

const missingCaptureFields = computed(() => [
  ['collectionNumber', '采集派单'], ['captureDate', '采集日期'], ['region', '城市'], ['collector', '采集员'],
  ['deviceName', '采集设备'], ['imageFolderName', '批次名称']
].filter(([key]) => {
  if (!String(folderInfo[key] || '').trim()) return true
  if (key==='collectionNumber') return !selectedHandoff.value
  if (key==='region') return !collectionCities.value.includes(folderInfo.region)
  if (key==='deviceName') return !deviceList.value.some(item => item.deviceCode === folderInfo.deviceName)
  if (!metadataName.value) return false
  if (key==='collector') return !captureEmployees.value.some(item=>item.employeeNumber===folderInfo.collector)
  return false
}).map(([, label]) => label))

const metadataStatus = computed(() => {
  if (metadataReading.value) return '正在读取元数据'
  if (metadataError.value) return '元数据读取失败'
  if (missingCaptureFields.value.length) return '采集信息待补全'
  return metadataName.value ? '元数据已导入' : '采集信息已填写'
})

// 当前正在上传的任务
const uploadingTask = computed(() => {
  return uploadingToOss.value && activeUploadTaskId.value
    ? taskList.value.find(task => task.taskId === activeUploadTaskId.value && task.stage === 'uploading') || null
    : null
})

const currentBatch = computed(() => taskList.value.find(task => task.taskId === registeredTaskId.value))

function cityFromFolder(value) {
  return collectionCities.value.find(city => city === value || city.slice(0, -1) === value) || ''
}

async function loadCities() {
  if (loadingCities.value) return
  loadingCities.value = true
  cityError.value = false
  try {
    const { data } = await fetchCollectionCities()
    if (data?.code !== 200 || !Array.isArray(data.data) || !data.data.length) throw new Error()
    if (!pageActive) return
    collectionCities.value = data.data
    folderInfo.region = cityFromFolder(folderInfo.region || folderCityHint) || folderInfo.region
  } catch {
    if (pageActive) cityError.value = true
  } finally {
    loadingCities.value = false
  }
}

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
    const {captureInfo,collectionNumber,notes,images}=parseUploadMetadata(contents,folderInfo.files,folderRoot(folderInfo.files))
    if (captureInfo.region) captureInfo.region=cityFromFolder(captureInfo.region) || captureInfo.region
    if (captureInfo.deviceName && !/^CAM-(?!000)[0-9]{3}$/.test(captureInfo.deviceName)) captureInfo.deviceName = ''
    const indicated = orderFromRoute() || diskOrderNumber(folderRoot(folderInfo.files))
    if (collectionNumber && indicated && collectionNumber !== indicated)
      throw new Error('元数据中的采集派单号与所选派单不符')
    if (collectionNumber) folderInfo.collectionNumber = collectionNumber
    Object.assign(folderInfo,captureInfo)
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

function downloadTemplate() {
  const {captureDate,region,collector,deviceName,imageFolderName,files}=folderInfo
  const root=folderRoot(files)
  downloadMetadata({schemaVersion:1,...(folderInfo.collectionNumber ? {collectionNumber:folderInfo.collectionNumber} : {}),captureInfo:{captureDate,region,collector,deviceName,imageFolderName},notes:'',
    images:files.map(file=>({path:root ? file.relativePath.slice(root.length+1) : file.relativePath,notes:''}))})
}

const diskOrderNumber = folder => /^CJ-(?!0+$)[0-9]{3,19}$/i.test(folder) ? folder.toUpperCase() : ''
const handleFolderSelect = (event) => {
  if (uploadingToOss.value) return
  const files = Array.from(event.target.files || [])
  const imageFiles = files.filter(file => ['image/jpeg', 'image/png', 'image/jpg'].includes(file.type))
  if (!imageFiles.length) {
    ElMessage.warning('所选文件夹中没有可用图片')
    return
  }
  clearMetadata()
  captureDetailsOpen.value = false
  selectionVersion.value++
  uploadAttempted.value = false
  registeredTaskId.value = ''

  // Only the shared directory describes the selection when several subfolders are chosen.
  const dirSegments = (imageFiles[0].webkitRelativePath || '').split('/').slice(0, -1)
  for (const entry of imageFiles) {
    const parts = (entry.webkitRelativePath || '').split('/').slice(0, -1)
    let shared = 0
    while (shared < dirSegments.length && dirSegments[shared] === parts[shared]) shared++
    dirSegments.length = shared
  }
  const autoParse = dirSegments.length >= 5
  folderInfo.name = dirSegments.join('/')
  folderInfo.collectionNumber = orderFromRoute()
  folderInfo.imageCount = imageFiles.length
  folderInfo.captureDate = autoParse ? (dirSegments[0] || '') : ''
  folderCityHint = autoParse ? dirSegments[1] : ''
  folderInfo.region = cityFromFolder(folderCityHint)
  const collectorField = autoParse ? dirSegments[2] : ''
  const candidates = employeeList.value.filter(person => person.employeeNumber===collectorField || person.name===collectorField)
  folderInfo.collector = candidates.length===1 ? candidates[0].employeeNumber : ''
  folderInfo.deviceName = autoParse && /^CAM-(?!000)[0-9]{3}$/.test(dirSegments[3] || '') ? dirSegments[3] : ''
  if (folderInfo.collectionNumber) {
    folderInfo.collector ||= typeof route.query.collector === 'string' ? route.query.collector : ''
    folderInfo.deviceName ||= typeof route.query.device === 'string' ? route.query.device : ''
  }
  folderInfo.imageFolderName = autoParse ? (dirSegments[4] || '') : ''

  folderInfo.files = imageFiles.map(file => ({
    file,
    fileName: file.name,
    contentType: file.type || 'image/jpeg',
    relativePath: file.webkitRelativePath || file.name,
    fileSize: file.size
  }))
  const root=folderRoot(folderInfo.files)
  const diskNumber = diskOrderNumber(root)
  if (diskNumber && orderFromRoute() && diskNumber !== orderFromRoute()) {
    metadataError.value = '硬盘文件夹名与所选派单号不符，请重新选择文件夹'
    return
  }
  folderInfo.collectionNumber = diskNumber || orderFromRoute()
  folderInfo.imageFolderName ||= root
  fillHandoffDetails()
  const metadata=files.filter(file => (file.webkitRelativePath || file.name).toLowerCase()===(root ? `${root}/metadata.json` : 'metadata.json').toLowerCase())
  const skipped=files.length-imageFiles.length-metadata.length
  selectionNotice.value=skipped ? `${skipped} 个其他文件未列入上传` : ''
  if (metadata.length===1) readMetadata(metadata[0])
  if (metadata.length>1) metadataError.value='文件夹内有多个同名 JSON，请选择其中一份导入'
}

const handleUploadBatch = async () => {
  if (uploadingToOss.value || uploadAttempted.value || metadataReading.value || metadataError.value) return
  if (!folderInfo.files.length) {
    ElMessage.error('请先选择图片文件夹')
    return
  }
  if (missingCaptureFields.value.length) {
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
    captureDate: folderInfo.captureDate,
    region: folderInfo.region,
    collector: folderInfo.collector,
    deviceName: folderInfo.deviceName,
    imageFolderName: folderInfo.imageFolderName,
    imageCount: folderInfo.imageCount,
    folderLabel: `${folderInfo.region || '未知'} / ${folderInfo.imageFolderName || '未命名'}`
  }

  uploadAttempted.value = true
  const scope = accountScope()
  await uploadStore.uploadBatchToOss(filesData, captureInfo, taskId => {
    if (pageActive && scope === accountScope()) registeredTaskId.value = taskId
  }, { rootDirectory:folderRoot(filesData), ...toRaw(batchMetadata.value) })
  if (pageActive && scope === accountScope() && !registeredTaskId.value) uploadAttempted.value = false
}

const resetBatchState = () => {
  if (uploadingToOss.value) return
  clearMetadata()
  captureDetailsOpen.value = false
  uploadAttempted.value = false
  registeredTaskId.value = ''
  selectionNotice.value = ''
  if (folderInput.value) folderInput.value.value = ''
  folderInfo.name = ''
  folderInfo.collectionNumber = orderFromRoute()
  folderInfo.imageCount = 0
  folderInfo.captureDate = ''
  folderCityHint = ''
  folderInfo.region = ''
  folderInfo.collector = ''
  folderInfo.deviceName = ''
  folderInfo.imageFolderName = ''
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
  const imageFiles = files.filter(file => ['image/jpeg', 'image/png', 'image/jpg'].includes(file.type))
  if (!imageFiles.length) {
    ElMessage.warning('所选文件夹中没有可用图片')
    return
  }

  const info = resumeTaskInfo.value
  if (!info) return

  // 加载已完成的文件列表
  const fileState = taskStore.loadFileState(info.taskId)
  const completedNames = new Set(fileState?.completed || [])

  // 按文件名匹配，筛选出未完成的文件
  const remainingFiles = imageFiles.filter(f => !completedNames.has(f.name))
  const skippedCount = imageFiles.length - remainingFiles.length

  if (!remainingFiles.length) {
    ElMessage.success('所有文件已上传完成，无需续传')
    taskStore.removeFileState(info.taskId)
    resumeTaskInfo.value = null
    return
  }

  ElMessage.info(`匹配到 ${skippedCount} 个已完成文件，剩余 ${remainingFiles.length} 个待上传`)

  // 使用原任务的捕获信息（从 taskList 中获取）
  const originalTask = taskList.value.find(t => t.taskId === info.taskId)
  const filesData = remainingFiles.map(file => ({
    file: file, // File 对象不需要 toRaw，resumeUploadToOss 内部处理
    fileName: file.name,
    contentType: file.type || 'image/jpeg',
    relativePath: file.webkitRelativePath || file.name,
    fileSize: file.size
  }))

  // 开始续传
  uploadStore.resumeUploadToOss(info.taskId, filesData)
  resumeTaskInfo.value = null
}

const dismissResume = () => {
  if (uploadingToOss.value) return
  const info = resumeTaskInfo.value
  if (info) {
    taskStore.removeFileState(info.taskId)
    // 更新任务状态为失败
    const task = taskList.value.find(t => t.taskId === info.taskId)
    if (task && task.stage === 'uploading') {
      taskStore.updateTask(info.taskId, { stage: 'failed', message: '用户放弃续传', error: '用户放弃续传' })
      taskStore.saveTaskList()
    }
  }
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
    employeeLoaded.value = true
  } catch (err) {
    if (!pageActive || request !== employeeRequest) return
    if ([401, 403].includes(err.response?.status)) { employeeList.value = []; employeeLoaded.value = false }
    employeeError.value = '采集员候选暂不可读取，原有采集信息保留。'
  } finally {
    if (pageActive && request === employeeRequest) loadingEmployees.value = false
  }
}

const fetchDevices = async () => {
  if (!pageActive) return
  const request = ++deviceRequest
  loadingDevices.value = true
  deviceError.value = ''
  try {
    const res = await fetchDevicesForSelect()
    if (!pageActive || request !== deviceRequest) return
    const data = res.data?.data, rows = Array.isArray(data) ? data : data?.records
    if (res.data?.code !== 200 || !Array.isArray(rows) || rows.some(row => !row || typeof row.deviceCode !== 'string')) throw new Error('设备候选格式不完整')
    deviceList.value = rows
    deviceLoaded.value = true
  } catch (err) {
    if (!pageActive || request !== deviceRequest) return
    if ([401, 403].includes(err.response?.status)) { deviceList.value = []; deviceLoaded.value = false }
    deviceError.value = '采集设备候选暂不可读取，原有采集信息保留。'
  } finally {
    if (pageActive && request === deviceRequest) loadingDevices.value = false
  }
}

// ==================== 生命周期 ====================

onMounted(async () => {
  if (!taskList.value.length) await pollingStore.restoreFromSession()
  if (!pageActive) return
  if (!uploadingToOss.value) resumeTaskInfo.value = taskStore.getResumeTaskList()[0] || null
  await Promise.all([fetchEmployees(), fetchDevices(), loadCities(), ...(canUpload.value ? [loadHandoffs()] : [])])
})
</script>

<style scoped>
.upload-container { display:grid; }

.records-link { display:inline-flex; align-items:center; gap:6px; min-height:38px; color:var(--app-primary); text-decoration:none; }
.records-link:hover { text-decoration:underline; }

.upload-card { min-width:0; }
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
.capture-option-detail { margin-left:8px; color:var(--app-text-secondary); font-size:12px; }
.capture-meta-form {
  display:grid;
  grid-template-columns:repeat(2,minmax(0,1fr));
  gap:10px 16px;
  margin-top:14px;
}
.capture-batch-name { grid-column:1/-1; }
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
.upload-progress-msg { margin:0; color:var(--app-text-secondary); font-size:12px; }
.upload-feedback-enter-active,.upload-feedback-leave-active { transition:opacity var(--app-transition-base); }
.upload-feedback-enter-from,.upload-feedback-leave-to { opacity:0; }

@media (max-width:500px) {
  .folder-picker { min-height:158px; padding:15px; }
  .selected-folder { gap:8px; padding:9px; }
  .selected-folder-icon { width:34px; height:34px; font-size:19px; }
  .replace-folder { padding-inline:8px; font-size:12px; }
  .capture-meta-form { gap:9px; }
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
