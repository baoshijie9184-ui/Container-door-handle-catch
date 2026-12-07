<template>
  <main class="field-dispatch-page">
    <header class="dispatch-header">
      <div class="dispatch-header-main">
        <span class="dispatch-mark" :class="isCollection ? 'is-collection' : 'is-maintenance'" aria-hidden="true">
          <AppIcon :name="pageConfig.icon" :size="22" />
        </span>
        <div class="dispatch-heading-copy">
          <div class="dispatch-title-row">
            <h1>{{ route.meta.title }}</h1>
            <span class="duty-badge" :class="isCollection ? 'is-collection' : 'is-maintenance'">
              <AppIcon name="Lock" :size="14" />
              {{ pageConfig.badge }}
            </span>
          </div>
        </div>
      </div>
      <div class="dispatch-header-actions">
        <el-button type="primary" size="large" @click="openCreateDialog">
          <AppIcon name="Plus" :size="16" />
          {{ pageConfig.createLabel }}
        </el-button>
      </div>
    </header>

    <section class="kpi-grid" :class="{ 'collection-kpis': isCollection }" aria-label="派发任务统计">
      <button
        type="button"
        class="kpi-card"
        :class="{ active: statusFilter === '' }"
        @click="selectStatus('')"
      >
        <div class="kpi-icon primary"><AppIcon name="Tickets" :size="20" /></div>
        <div class="kpi-body">
          <div class="kpi-value">{{ summary.total }}</div>
          <div class="kpi-label">{{ isCollection ? '采集派单总数' : '任务总数' }}</div>
        </div>
      </button>
      <div v-if="isCollection" class="kpi-card">
        <div class="kpi-icon success"><AppIcon name="FolderOpened" :size="20" /></div>
        <div class="kpi-body">
          <div class="kpi-value">{{ summary.uploaded }}</div>
          <div class="kpi-label">已上传记录（SC）</div>
        </div>
      </div>
      <button
        type="button"
        class="kpi-card"
        :class="{ active: statusFilter === 'ASSIGNED' }"
        @click="selectStatus('ASSIGNED')"
      >
        <div class="kpi-icon warning"><AppIcon name="Clock" :size="20" /></div>
        <div class="kpi-body">
          <div class="kpi-value">{{ summary.assigned }}</div>
          <div class="kpi-label">待执行</div>
        </div>
      </button>
      <button
        type="button"
        class="kpi-card"
        :class="{ active: statusFilter === 'IN_PROGRESS' }"
        @click="selectStatus('IN_PROGRESS')"
      >
        <div class="kpi-icon cyan"><AppIcon name="Operation" :size="20" /></div>
        <div class="kpi-body">
          <div class="kpi-value">{{ summary.inProgress }}</div>
          <div class="kpi-label">执行中</div>
        </div>
      </button>
      <button
        type="button"
        class="kpi-card"
        :class="{ active: statusFilter === 'COMPLETED' }"
        @click="selectStatus('COMPLETED')"
      >
        <div class="kpi-icon success"><AppIcon name="CircleCheck" :size="20" /></div>
        <div class="kpi-body">
          <div class="kpi-value">{{ summary.completed }}</div>
          <div class="kpi-label">已完成</div>
        </div>
      </button>
    </section>

    <section class="dispatch-panel" aria-label="派发任务列表">
      <div class="filter-bar">
        <div class="status-tabs" role="group" aria-label="按任务状态筛选">
          <button
            v-for="item in statusOptions"
            :key="item.value"
            type="button"
            class="status-tab"
            :aria-pressed="statusFilter === item.value"
            @click="selectStatus(item.value)"
          >
            {{ item.label }}
            <span v-if="item.count !== null" class="status-tab-count">{{ item.count }}</span>
          </button>
        </div>

        <form class="filter-search" role="search" @submit.prevent="loadTasks">
          <el-input
            v-model="keyword"
            maxlength="80"
            clearable
            :placeholder="isCollection ? '搜索 CJ、SC、员工或设备' : '搜任务编号、标题、工号、姓名或设备编号'"
            aria-label="关键词搜索"
            @clear="loadTasks"
          >
            <template #prefix><AppIcon name="Search" :size="15" /></template>
          </el-input>
          <el-button native-type="submit" type="primary" plain :loading="loading">查询</el-button>
          <el-button :loading="loading" @click="loadTasks">
            <AppIcon name="Refresh" :size="15" />
            刷新
          </el-button>
        </form>
      </div>

      <div v-if="listError" class="dispatch-error" role="alert">
        <AppIcon name="Warning" :size="17" />
        <span>{{ listError }}</span>
        <el-button link type="primary" :disabled="loading" @click="loadTasks">重新读取</el-button>
      </div>

      <div class="table-wrap" v-loading="loading">
        <el-table
          :data="visibleRecords"
          row-key="dispatchId"
          class="dispatch-table"
          :scrollbar-tabindex="0"
        >
          <template #empty>
            <div class="empty-block">
              <AppIcon :name="pageConfig.icon" :size="28" />
              <p>{{ statusFilter || keyword.trim() ? '当前筛选条件下暂无派发任务' : pageConfig.emptyText }}</p>
              <el-button v-if="!statusFilter && !keyword.trim()" type="primary" plain @click="openCreateDialog">
                <AppIcon name="Plus" :size="15" />
                {{ pageConfig.createLabel }}
              </el-button>
            </div>
          </template>

          <el-table-column :label="isCollection ? '采集派单号' : '任务编号'" min-width="190">
            <template #default="{ row }">
              <div class="cell-stack">
                <strong class="code-text">{{ row.dispatchId }}</strong>
                <small v-if="isCollection" class="muted-line">
                  {{ row.uploadNumber || (row.status === 'CANCELLED' ? '已取消' : '未上传') }}
                </small>
                <small v-else-if="row.completionNote" class="muted-line" :title="row.completionNote">
                  流转备注：{{ row.completionNote }}
                </small>
                <small v-else-if="row.remarks" class="muted-line" :title="row.remarks">
                  备注：{{ row.remarks }}
                </small>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="任务标题" min-width="200">
            <template #default="{ row }">
              <div class="cell-stack">
                <strong class="title-text" :title="row.title">{{ row.title }}</strong>
                <small v-if="row.city || row.portLocation" class="muted-line">{{ [row.city, row.portLocation].filter(Boolean).join(' · ') }}</small>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="负责员工" min-width="140">
            <template #default="{ row }">
              <div class="cell-stack">
                <strong class="primary-line clamp-two">
                  {{ row.employeeNumber || '—' }}<span v-if="row.employeeName"> · {{ row.employeeName }}</span>
                </strong>
                <small class="muted-line">{{ row.department || pageConfig.roleShortLabel }}</small>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="关联设备" min-width="180">
            <template #default="{ row }">
              <div class="cell-stack">
                <strong class="primary-line clamp-two" :title="[row.deviceCode, row.modelName].filter(Boolean).join(' · ')">
                  {{ row.deviceCode || '—' }}<span v-if="row.modelName"> · {{ row.modelName }}</span>
                </strong>
                <small class="muted-line">{{ row.stationCode ? '工位 ' + row.stationCode : '未登记工位' }}</small>
              </div>
            </template>
          </el-table-column>

          <el-table-column v-if="isCollection" label="图片数量" width="110">
            <template #default="{ row }">
              <div class="cell-stack">
                <strong class="metric-text">{{ row.uploadNumber ? row.imageCount : (row.targetCount ?? '—') }} <span class="metric-unit">张</span></strong>
                <small class="muted-line">{{ row.uploadNumber ? '已上传' : '计划采集' }}</small>
              </div>
            </template>
          </el-table-column>

          <el-table-column v-else label="故障与维修内容" min-width="150">
            <template #default="{ row }">
              <p class="fault-summary" :title="row.faultSummary">{{ row.faultSummary || '—' }}</p>
            </template>
          </el-table-column>

          <el-table-column label="优先级" width="84">
            <template #default="{ row }">
              <el-tag :type="priorityTagType(row.priority)" effect="light" size="small">
                {{ priorityLabel(row.priority) }}
              </el-tag>
            </template>
          </el-table-column>

          <el-table-column label="计划完成" width="118">
            <template #default="{ row }">
              <span class="date-text">{{ row.dueDate || '未指定' }}</span>
            </template>
          </el-table-column>

          <el-table-column label="状态" width="92">
            <template #default="{ row }">
              <el-tag :type="statusTagType(row.status)" effect="light" size="small">
                {{ statusLabel(row.status) }}
              </el-tag>
            </template>
          </el-table-column>

          <el-table-column label="派发人 / 时间" width="180">
            <template #default="{ row }">
              <div class="cell-stack">
                <span class="primary-line">{{ row.source === 'UPLOAD_REGISTER' ? '上传台账登记' : (row.dispatchedByUsername || '—') }}</span>
                <small class="muted-line">{{ formatDispatchTime(row.createdAt) }}</small>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="操作" width="238" fixed="right">
            <template #default="{ row }">
              <div class="row-actions">
                <router-link v-if="isCollection && !row.uploadNumber && !row.uploadStarted && row.source !== 'UPLOAD_REGISTER' && row.status === 'COMPLETED'"
                  :to="{name:'upload',query:{cj:row.dispatchId,collector:row.employeeNumber,device:row.deviceCode}}">上传原图</router-link>
                <span v-if="row.source === 'UPLOAD_REGISTER'" class="terminal-text">{{ row.uploadNumber ? '已归档' : '上传中' }}</span>
                <template v-else-if="row.status === 'ASSIGNED'">
                  <el-button
                    link
                    type="primary"
                    :loading="rowBusyId === row.dispatchId"
                    :disabled="Boolean(rowBusyId && rowBusyId !== row.dispatchId)"
                    @click="transitionStatus(row, 'IN_PROGRESS')"
                  >
                    开始执行
                  </el-button>
                  <el-button
                    link
                    type="success"
                    :disabled="Boolean(rowBusyId)"
                    @click="promptStatusTransition(row, 'COMPLETED')"
                  >
                    {{ isCollection ? '确认归还完成' : '标记完成' }}
                  </el-button>
                  <el-button
                    link
                    type="danger"
                    :disabled="Boolean(rowBusyId || row.uploadStarted)"
                    @click="promptStatusTransition(row, 'CANCELLED')"
                  >
                    取消
                  </el-button>
                </template>
                <template v-else-if="row.status === 'IN_PROGRESS'">
                  <el-button
                    link
                    type="success"
                    :disabled="Boolean(rowBusyId)"
                    @click="promptStatusTransition(row, 'COMPLETED')"
                  >
                    {{ isCollection ? '确认归还完成' : '标记完成' }}
                  </el-button>
                  <el-button
                    link
                    type="danger"
                    :disabled="Boolean(rowBusyId || row.uploadStarted)"
                    @click="promptStatusTransition(row, 'CANCELLED')"
                  >
                    取消
                  </el-button>
                </template>
                <span v-else class="terminal-text">
                  {{ row.status === 'COMPLETED' ? '已完成归档' : '任务已取消' }}
                </span>
              </div>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <footer class="panel-footer">
        <span>{{ loading ? '正在读取派发任务…' : `共 ${records.length} 条` }}</span>
        <el-pagination v-if="records.length > pageSize" v-model:current-page="page"
          :page-size="pageSize" :total="records.length" layout="prev, pager, next" />
      </footer>
    </section>

    <el-dialog
      v-model="createDialogVisible"
      :title="pageConfig.dialogTitle"
      width="min(680px, 95vw)"
      destroy-on-close
      :close-on-click-modal="false"
      :show-close="!submitting"
      :close-on-press-escape="!submitting"
    >
      <div class="dialog-duty-banner" :class="isCollection ? 'is-collection' : 'is-maintenance'">
        <AppIcon name="Lock" :size="16" />
        <span>{{ pageConfig.dutyAlert }}</span>
      </div>

      <el-form
        ref="createFormRef"
        :model="form"
        :rules="formRules"
        label-position="top"
        class="dispatch-form"
        @submit.prevent
      >
        <el-form-item label="任务标题" prop="title">
          <el-input
            v-model="form.title"
            maxlength="120"
            show-word-limit
            :placeholder="pageConfig.titlePlaceholder"
            :disabled="submitting"
          />
        </el-form-item>

        <el-form-item label="负责员工" prop="employeeId">
          <el-select
            v-model="form.employeeId"
            filterable
            remote
            clearable
            :remote-method="queueAssigneeSearch"
            :loading="assigneeLoading"
            :disabled="submitting"
            :placeholder="pageConfig.employeePlaceholder"
            class="full-width"
            @visible-change="handleAssigneeDropdownVisible"
          >
            <el-option
              v-for="item in assigneeOptions"
              :key="item.employeeId"
              :value="item.employeeId"
              :label="formatAssigneeLabel(item)"
            >
              <div class="select-option-row">
                <span class="select-option-main">
                  <strong>{{ item.employeeNumber }}</strong>
                  <span>{{ item.employeeName }}</span>
                </span>
                <span class="select-option-badge">{{ item.department || pageConfig.roleShortLabel }}</span>
              </div>
            </el-option>
          </el-select>
        </el-form-item>

        <el-form-item label="关联设备" prop="deviceId">
          <el-select
            v-model="form.deviceId"
            filterable
            remote
            clearable
            :remote-method="queueDeviceSearch"
            :loading="deviceLoading"
            :disabled="submitting"
            :placeholder="pageConfig.devicePlaceholder"
            class="full-width"
            @change="handleDeviceChange"
            @visible-change="handleDeviceDropdownVisible"
          >
            <el-option
              v-for="item in deviceOptions"
              :key="item.id"
              :value="item.id"
              :label="formatDeviceLabel(item)"
              :disabled="isDeviceDisabled(item)"
            >
              <div class="select-option-row">
                <span class="select-option-main">
                  <strong>{{ item.deviceCode }}</strong>
                  <span v-if="item.modelName">{{ item.modelName }}</span>
                  <small v-if="item.stationCode" class="option-station">{{ item.stationCode }}</small>
                </span>
                <span class="device-status-pill" :class="deviceStatusClass(item)">
                  {{ isDeviceDisabled(item) ? '不可选 · ' + formatDeviceStatus(item) : formatDeviceStatus(item) }}
                </span>
              </div>
            </el-option>
          </el-select>
          <p v-if="isCollection" class="field-hint">维护中或离线设备不可派单。</p>
        </el-form-item>

        <div class="form-row-two">
          <el-form-item v-if="isCollection" label="采集城市" prop="city">
            <CollectionCitySelect v-model="form.city" placeholder="选择城市" class="full-width" :disabled="submitting" />
          </el-form-item>
          <el-form-item :label="pageConfig.locationLabel" prop="portLocation">
            <el-input
              v-model="form.portLocation"
              maxlength="80"
              :placeholder="pageConfig.locationPlaceholder"
              :disabled="submitting"
            />
          </el-form-item>

          <el-form-item v-if="isCollection" label="目标采集张数" prop="targetCount">
            <el-input-number
              v-model="form.targetCount"
              :min="1"
              :max="100000"
              :step="10"
              controls-position="right"
              class="full-width"
              :disabled="submitting"
            />
          </el-form-item>

          <el-form-item v-else label="优先级" prop="priority">
            <el-select v-model="form.priority" class="full-width" :disabled="submitting">
              <el-option v-for="item in priorityOptions" :key="item.value" :label="item.label" :value="item.value" />
            </el-select>
          </el-form-item>
        </div>

        <el-form-item v-if="!isCollection" label="故障现象与维修内容" prop="faultSummary">
          <el-input
            v-model="form.faultSummary"
            type="textarea"
            :rows="3"
            maxlength="240"
            show-word-limit
            placeholder="请描述设备故障现象、异常表现及要求处理的维修内容"
            :disabled="submitting"
          />
        </el-form-item>

        <div class="form-row-two">
          <el-form-item v-if="isCollection" label="优先级" prop="priority">
            <el-select v-model="form.priority" class="full-width" :disabled="submitting">
              <el-option v-for="item in priorityOptions" :key="item.value" :label="item.label" :value="item.value" />
            </el-select>
          </el-form-item>

          <el-form-item label="计划完成日期" prop="dueDate">
            <el-date-picker
              v-model="form.dueDate"
              type="date"
              value-format="YYYY-MM-DD"
              placeholder="选择计划完成日期（可选）"
              class="full-width"
              :disabled="submitting"
            />
          </el-form-item>
        </div>

        <el-form-item label="补充备注" prop="remarks">
          <el-input
            v-model="form.remarks"
            type="textarea"
            :rows="2"
            maxlength="400"
            show-word-limit
            placeholder="可选，补充交接要求、物料说明或注意事项"
            :disabled="submitting"
          />
        </el-form-item>

        <el-alert v-if="saveError" type="error" :title="saveError" :closable="false" show-icon />
      </el-form>

      <template #footer>
        <el-button :disabled="submitting" @click="createDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitCreate">确认派发</el-button>
      </template>
    </el-dialog>
  </main>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import CollectionCitySelect from '@/components/CollectionCitySelect.vue'
import { captureAccountRequest } from '@/api/request'
import { useUserStore } from '@/stores/user'
import { beijingDateTime } from '@/utils/beijingTime'

const route = useRoute()
const userStore = useUserStore()
const api = captureAccountRequest()

const BASE_URL = '/api/operations/field-dispatch'

const dispatchType = computed(() => (route.meta.dispatchType === 'MAINTENANCE' ? 'MAINTENANCE' : 'COLLECTION'))
const isCollection = computed(() => dispatchType.value === 'COLLECTION')

const pageConfig = computed(() => {
  if (isCollection.value) {
    return {
      icon: 'Picture',
      badge: '在岗采集人员',
      roleShortLabel: '采集人员',
      createLabel: '新建采集派单',
      dialogTitle: '新建采集派单',
      dutyAlert: '采集员须绑定可用的采集设备。',
      employeePlaceholder: '按工号、姓名或部门查找采集员',
      devicePlaceholder: '输入设备编号、型号或工位搜索图像采集设备',
      titlePlaceholder: '例如：A1 产线门把手原图采集',
      locationLabel: '采集地点 / 工位',
      locationPlaceholder: '例如：A1-CAM-01 工位（留空默认取设备工位）',
      emptyText: '暂无采集派单。'
    }
  }
  return {
    icon: 'Setting',
    badge: '在岗维修人员',
    roleShortLabel: '设备维修人员',
    createLabel: '新建维修派单',
    dialogTitle: '新建维修派单',
    dutyAlert: '完工后自动更新设备维护记录。',
    employeePlaceholder: '按工号、姓名或部门查找维修员',
    devicePlaceholder: '输入设备编号、型号或工位搜索待维修的采集设备',
    titlePlaceholder: '例如：CAM-03 工业相机光源闪烁故障排查',
    locationLabel: '设备所在工位',
    locationPlaceholder: '例如：B2-ST-04 工位（留空默认取设备工位）',
    emptyText: '暂无维修派单。'
  }
})

const priorityOptions = [
  { value: 'NORMAL', label: '普通' },
  { value: 'HIGH', label: '高优先' },
  { value: 'URGENT', label: '紧急' }
]

const statusFilter = ref('')
const keyword = ref('')
const loading = ref(false)
const listError = ref('')
const records = ref([])
const pageSize = 20
const page = ref(1)
const visibleRecords = computed(() => records.value.slice((page.value - 1) * pageSize, page.value * pageSize))
const summary = reactive({
  total: 0,
  uploaded: 0,
  assigned: 0,
  inProgress: 0,
  completed: 0,
  cancelled: 0
})

const statusOptions = computed(() => [
  { value: '', label: '全部', count: summary.total },
  { value: 'ASSIGNED', label: '已派发', count: summary.assigned },
  { value: 'IN_PROGRESS', label: '执行中', count: summary.inProgress },
  { value: 'COMPLETED', label: '已完成', count: summary.completed },
  { value: 'CANCELLED', label: '已取消', count: summary.cancelled }
])

const createDialogVisible = ref(false)
const createFormRef = ref(null)
const submitting = ref(false)
const saveError = ref('')
const rowBusyId = ref('')

const assigneeOptions = ref([])
const assigneeLoading = ref(false)
const deviceOptions = ref([])
const deviceLoading = ref(false)

const form = reactive({
  title: '',
  employeeId: null,
  deviceId: null,
  city: '',
  portLocation: '',
  targetCount: 100,
  faultSummary: '',
  priority: 'NORMAL',
  dueDate: '',
  remarks: ''
})

const formRules = computed(() => ({
  title: [
    { required: true, message: '请输入任务标题', trigger: 'blur' },
    { max: 120, message: '任务标题不超过 120 个字符', trigger: 'blur' }
  ],
  employeeId: [
    { required: true, message: `请选择在岗${pageConfig.value.roleShortLabel}`, trigger: 'change' }
  ],
  deviceId: [
    { required: true, message: isCollection.value ? '请选择图像采集设备' : '请选择待维修设备', trigger: 'change' }
  ],
  targetCount: isCollection.value
    ? [{ required: true, type: 'number', min: 1, max: 100000, message: '目标采集张数须为 1 至 100000', trigger: 'change' }]
    : [],
  faultSummary: isCollection.value
    ? []
    : [{ required: true, message: '请填写故障现象与维修内容', trigger: 'blur' }]
}))

let listGen = 0
let assigneeGen = 0
let deviceGen = 0
let assigneeTimer = null
let deviceTimer = null

function unwrap(response) {
  if (response.data?.code !== 200) {
    const err = new Error(response.data?.message || '请求失败，请稍后重试')
    err.statusCode = response.data?.code
    throw err
  }
  return response.data.data
}

function errorMessage(err, fallback = '操作失败，请重试') {
  return err?.response?.data?.message || err?.message || fallback
}

function formatDispatchTime(value) {
  if (!value) return '—'
  const text = beijingDateTime(value)
  return text ? text.slice(0, 16) : String(value)
}

function formatAssigneeLabel(item) {
  if (!item) return ''
  return `${item.employeeNumber || ''}${item.employeeName ? ' · ' + item.employeeName : ''}`
}

function formatDeviceLabel(item) {
  if (!item) return ''
  return [item.deviceCode, item.modelName, item.stationCode].filter(Boolean).join(' · ')
}

const UNAVAILABLE_COLLECTION_STATUSES = new Set(['MAINTENANCE', 'OFFLINE', '维修中', '维护中', '离线'])

function isDeviceDisabled(item) {
  if (!isCollection.value) return false
  const rawStatus = String(item?.status || '').trim()
  return UNAVAILABLE_COLLECTION_STATUSES.has(rawStatus) || UNAVAILABLE_COLLECTION_STATUSES.has(rawStatus.toUpperCase())
}

function formatDeviceStatus(item) {
  const online = String(item?.onlineStatus || '').toUpperCase()
  const status = String(item?.status || '')
  if (online === 'ONLINE') return status ? `在线 · ${translateDeviceStatus(status)}` : '在线'
  if (online === 'OFFLINE') return status ? `离线 · ${translateDeviceStatus(status)}` : '离线'
  return translateDeviceStatus(status) || '状态未知'
}

function translateDeviceStatus(status) {
  const upper = String(status || '').toUpperCase()
  const map = {
    NORMAL: '正常',
    RUNNING: '运行中',
    ACTIVE: '正常',
    MAINTENANCE: '维修中',
    OFFLINE: '离线',
    FAULT: '故障'
  }
  return map[upper] || status || ''
}

function deviceStatusClass(item) {
  const online = String(item?.onlineStatus || '').toUpperCase()
  const rawStatus = String(item?.status || '').trim()
  const status = rawStatus.toUpperCase()
  if (status === 'MAINTENANCE' || status === 'FAULT' || rawStatus === '维修中' || rawStatus === '维护中') return 'is-warning'
  if (status === 'OFFLINE' || rawStatus === '离线' || online === 'OFFLINE') return 'is-offline'
  if (online === 'ONLINE') return 'is-online'
  return 'is-neutral'
}

function priorityLabel(priority) {
  return ({ NORMAL: '普通', HIGH: '高优先', URGENT: '紧急' })[priority] || priority || '普通'
}

function priorityTagType(priority) {
  return ({ NORMAL: 'info', HIGH: 'warning', URGENT: 'danger' })[priority] || 'info'
}

function statusLabel(status) {
  return ({
    ASSIGNED: '已派发',
    IN_PROGRESS: '执行中',
    COMPLETED: '已完成',
    CANCELLED: '已取消'
  })[status] || status || '未知'
}

function statusTagType(status) {
  return ({
    ASSIGNED: 'warning',
    IN_PROGRESS: 'primary',
    COMPLETED: 'success',
    CANCELLED: 'info'
  })[status] || 'info'
}

async function loadTasks() {
  const gen = ++listGen
  const currentType = dispatchType.value
  loading.value = true
  listError.value = ''
  try {
    const data = unwrap(await api.get(BASE_URL, {
      params: {
        taskType: currentType,
        status: statusFilter.value || undefined,
        keyword: keyword.value.trim() || undefined
      },
      headers: { 'Cache-Control': 'no-cache' }
    }))
    if (gen !== listGen || currentType !== dispatchType.value) return
    page.value = 1
    records.value = Array.isArray(data?.records) ? data.records : []
    const s = data?.summary || {}
    summary.total = Number(s.total || 0)
    summary.uploaded = Number(s.uploaded || 0)
    summary.assigned = Number(s.assigned || 0)
    summary.inProgress = Number(s.inProgress || 0)
    summary.completed = Number(s.completed || 0)
    summary.cancelled = Number(s.cancelled || 0)
  } catch (err) {
    if (gen === listGen) {
      listError.value = errorMessage(err, '无法读取派发任务列表')
    }
  } finally {
    if (gen === listGen) {
      loading.value = false
    }
  }
}

function selectStatus(value) {
  if (statusFilter.value === value) return
  statusFilter.value = value
  loadTasks()
}

function resetForm() {
  form.title = ''
  form.employeeId = null
  form.deviceId = null
  form.city = ''
  form.portLocation = ''
  form.targetCount = 100
  form.faultSummary = ''
  form.priority = 'NORMAL'
  form.dueDate = ''
  form.remarks = ''
  saveError.value = ''
}

function openCreateDialog() {
  resetForm()
  createDialogVisible.value = true
  searchAssignees('')
  searchDevices('')
}

function queueAssigneeSearch(term) {
  clearTimeout(assigneeTimer)
  assigneeLoading.value = true
  assigneeTimer = setTimeout(() => searchAssignees(term), 180)
}

async function searchAssignees(term = '') {
  const gen = ++assigneeGen
  const currentType = dispatchType.value
  assigneeLoading.value = true
  try {
    const data = unwrap(await api.get(`${BASE_URL}/assignees`, {
      params: { taskType: currentType, keyword: String(term || '').slice(0, 50) },
      headers: { 'Cache-Control': 'no-cache' }
    }))
    if (gen !== assigneeGen || currentType !== dispatchType.value) return
    assigneeOptions.value = Array.isArray(data) ? data : []
  } catch {
    if (gen === assigneeGen) assigneeOptions.value = []
  } finally {
    if (gen === assigneeGen) assigneeLoading.value = false
  }
}

function handleAssigneeDropdownVisible(visible) {
  if (visible && !assigneeOptions.value.length) {
    searchAssignees('')
  }
}

function queueDeviceSearch(term) {
  clearTimeout(deviceTimer)
  deviceLoading.value = true
  deviceTimer = setTimeout(() => searchDevices(term), 180)
}

async function searchDevices(term = '') {
  const gen = ++deviceGen
  const currentType = dispatchType.value
  deviceLoading.value = true
  try {
    const data = unwrap(await api.get(`${BASE_URL}/devices`, {
      params: { taskType: currentType, keyword: String(term || '').slice(0, 50) },
      headers: { 'Cache-Control': 'no-cache' }
    }))
    if (gen !== deviceGen || currentType !== dispatchType.value) return
    deviceOptions.value = Array.isArray(data) ? data : []
  } catch {
    if (gen === deviceGen) deviceOptions.value = []
  } finally {
    if (gen === deviceGen) deviceLoading.value = false
  }
}

function handleDeviceDropdownVisible(visible) {
  if (visible && !deviceOptions.value.length) {
    searchDevices('')
  }
}

function handleDeviceChange(deviceId) {
  const picked = deviceOptions.value.find(item => item.id === deviceId)
  if (picked?.stationCode && !form.portLocation.trim()) {
    form.portLocation = picked.stationCode
  }
}

async function submitCreate() {
  if (submitting.value || !createFormRef.value) return
  try {
    await createFormRef.value.validate()
  } catch {
    return
  }
  submitting.value = true
  saveError.value = ''
  try {
    const payload = {
      taskType: dispatchType.value,
      employeeId: form.employeeId,
      deviceId: form.deviceId,
      title: form.title.trim(),
      portLocation: form.portLocation.trim(),
      priority: form.priority,
      dueDate: form.dueDate || '',
      remarks: form.remarks.trim()
    }
    if (isCollection.value) {
      payload.city = form.city || undefined
      payload.targetCount = form.targetCount
    } else {
      payload.faultSummary = form.faultSummary.trim()
    }
    const created = unwrap(await api.post(BASE_URL, payload))
    createDialogVisible.value = false
    ElMessage.success(
      `已创建派发任务 ${created?.dispatchId || ''}，派发给 ${created?.employeeNumber || ''} ${created?.employeeName || ''}`.trim()
    )
    await loadTasks()
  } catch (err) {
    saveError.value = errorMessage(err, '创建派发任务失败')
  } finally {
    submitting.value = false
  }
}

async function transitionStatus(row, targetStatus, note = '') {
  if (rowBusyId.value) return
  rowBusyId.value = row.dispatchId
  try {
    unwrap(await api.post(`${BASE_URL}/${encodeURIComponent(row.dispatchId)}/status`, {
      status: targetStatus,
      note: note.trim(),
      expectedRevision: row.revision ?? null
    }))
    ElMessage.success(`任务 ${row.dispatchId} 已更新为「${statusLabel(targetStatus)}」`)
    await loadTasks()
  } catch (err) {
    const isConflict = err?.response?.status === 409
      || err?.response?.data?.code === 409
      || err?.statusCode === 409
    ElMessage.error(errorMessage(err, isConflict ? '任务状态已被其他操作更新，正在刷新列表' : '更新任务状态失败'))
    if (isConflict) {
      await loadTasks()
    }
  } finally {
    rowBusyId.value = ''
  }
}

async function promptStatusTransition(row, targetStatus) {
  const isComplete = targetStatus === 'COMPLETED'
  const collectionComplete = isComplete && isCollection.value
  try {
    const { value } = await ElMessageBox.prompt(
      collectionComplete
        ? `主管确认已收回设备「${row.deviceCode || '采集设备'}」并完成采集派单 ${row.dispatchId}？确认后设备使用记录将同步标记为「已归还」，随后可上传本批原图（可填写归还备注）：`
        : isComplete
          ? `确认将任务「${row.title}」标记为已完成？可填写完成结果说明（选填）：`
          : `确认取消任务「${row.title}」？取消后不可恢复${isCollection.value ? '，关联设备使用记录也将同步归还释放' : ''}，可填写取消原因（选填）：`,
      collectionComplete ? '主管确认归还并完成采集' : isComplete ? '标记任务完成' : '取消派发任务',
      {
        confirmButtonText: collectionComplete ? '确认归还完成' : isComplete ? '确认完成' : '确认取消任务',
        cancelButtonText: '返回',
        inputPlaceholder: collectionComplete ? '例如：设备完好已归还，原图硬盘已交接' : isComplete ? '例如：已完成现场采集 / 故障已修复并测试正常' : '例如：产线计划调整，改派其他班次',
        inputValidator: val => (!val || val.trim().length <= 300 ? true : '备注不超过 300 个字符'),
        type: isComplete ? 'success' : 'warning'
      }
    )
    await transitionStatus(row, targetStatus, value || '')
  } catch (action) {
    if (action === 'cancel' || action === 'close') return
  }
}

watch(
  dispatchType,
  () => {
    listGen++
    assigneeGen++
    deviceGen++
    clearTimeout(assigneeTimer)
    clearTimeout(deviceTimer)
    createDialogVisible.value = false
    statusFilter.value = ''
    keyword.value = ''
    assigneeOptions.value = []
    deviceOptions.value = []
    records.value = []
    listError.value = ''
    loadTasks()
  },
  { immediate: true }
)

watch(
  () => userStore.accountContext,
  () => {
    listGen++
    assigneeGen++
    deviceGen++
    createDialogVisible.value = false
    records.value = []
    if (userStore.isAuthenticated) {
      loadTasks()
    }
  }
)

onBeforeUnmount(() => {
  listGen++
  assigneeGen++
  deviceGen++
  clearTimeout(assigneeTimer)
  clearTimeout(deviceTimer)
})
</script>

<style scoped>
.field-dispatch-page {
  display: grid;
  gap: 16px;
  width: 100%;
  min-width: 0;
  color: var(--app-text);
  font-size: 18px;
}

.dispatch-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 14px 20px;
}

.dispatch-header-main {
  display: flex;
  align-items: flex-start;
  gap: 14px;
  min-width: 0;
  flex: 1 1 360px;
}

.dispatch-mark {
  display: grid;
  place-items: center;
  flex: 0 0 42px;
  width: 42px;
  height: 42px;
  border-radius: 10px;
  margin-top: 2px;
}

.dispatch-mark.is-collection {
  background: var(--app-primary-soft);
  color: var(--app-primary);
}

.dispatch-mark.is-maintenance {
  background: var(--app-warning-soft);
  color: var(--app-warning);
}

.dispatch-heading-copy {
  min-width: 0;
}

.dispatch-title-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px 12px;
}

.dispatch-title-row h1 {
  margin: 0;
  font-size: clamp(28px, 2.3vw, 33px);
  font-weight: 700;
  line-height: 1.25;
  color: var(--app-text);
}

.duty-badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 12px;
  border-radius: 999px;
  font-size: 16px;
  font-weight: 600;
  line-height: 1.4;
  white-space: nowrap;
}

.duty-badge.is-collection {
  background: var(--app-primary-soft);
  color: var(--app-primary-deep);
  border: 1px solid #c7d9fc;
}

.duty-badge.is-maintenance {
  background: var(--app-warning-soft);
  color: #92400e;
  border: 1px solid #f5d093;
}


.dispatch-header-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: 0 0 auto;
}

.kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
}

.kpi-card {
  display: flex;
  align-items: center;
  gap: 14px;
  width: 100%;
  padding: 16px 18px;
  border: 1px solid var(--app-border);
  border-radius: var(--app-radius-md);
  background: var(--app-surface);
  text-align: left;
  cursor: pointer;
  font: inherit;
  transition: border-color var(--app-transition-fast), box-shadow var(--app-transition-fast), background var(--app-transition-fast);
}

.kpi-card:hover {
  border-color: var(--app-border-focus);
  box-shadow: var(--app-shadow-sm);
}

.kpi-card.active {
  border-color: var(--app-primary);
  background: var(--app-primary-light);
}

.kpi-icon {
  display: grid;
  place-items: center;
  flex: 0 0 42px;
  width: 42px;
  height: 42px;
  border-radius: 10px;
}

.kpi-icon.primary {
  background: var(--app-primary-soft);
  color: var(--app-primary);
}

.kpi-icon.warning {
  background: var(--app-warning-soft);
  color: var(--app-warning);
}

.kpi-icon.cyan {
  background: var(--app-cyan-soft);
  color: var(--app-cyan);
}

.kpi-icon.success {
  background: var(--app-success-soft);
  color: var(--app-success);
}

.kpi-body {
  min-width: 0;
}

.kpi-value {
  font-size: 30px;
  font-weight: 700;
  line-height: 1.2;
  color: var(--app-text);
  font-variant-numeric: tabular-nums;
}

.kpi-label {
  margin-top: 4px;
  font-size: 17px;
  color: var(--app-text-secondary);
}

.dispatch-panel {
  width: 100%;
  min-width: 0;
  overflow: hidden;
  border: 1px solid var(--app-border);
  border-radius: var(--app-radius-md);
  background: var(--app-surface);
}

.filter-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px 16px;
  padding: 13px 16px;
  border-bottom: 1px solid var(--app-border);
}

.status-tabs {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.status-tab {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 40px;
  padding: 0 13px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--app-text-secondary);
  font: inherit;
  font-size: 17px;
  font-weight: 500;
  cursor: pointer;
  transition: background var(--app-transition-fast), color var(--app-transition-fast);
}

.status-tab:hover {
  background: var(--app-surface-muted);
  color: var(--app-primary);
}

.status-tab[aria-pressed='true'] {
  background: var(--app-primary-soft);
  color: var(--app-primary);
  font-weight: 650;
}

.status-tab-count {
  padding: 0 7px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.06);
  font-size: 15.5px;
  line-height: 1.5;
  font-variant-numeric: tabular-nums;
}

.status-tab[aria-pressed='true'] .status-tab-count {
  background: rgba(37, 99, 235, 0.14);
  color: var(--app-primary-deep);
}

.filter-search {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: 0 1 460px;
  max-width: 100%;
}

.filter-search :deep(.el-input) {
  min-width: 0;
  flex: 1 1 auto;
}

.filter-search :deep(.el-button) {
  flex: none;
}

.dispatch-error {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 11px 16px;
  background: var(--app-danger-soft);
  color: var(--app-danger);
  font-size: 16.5px;
  border-bottom: 1px solid var(--app-border);
}

.dispatch-error span {
  flex: 1 1 auto;
}

.table-wrap {
  width: 100%;
  min-width: 0;
}

.dispatch-table {
  width: 100%;
}

.dispatch-table :deep(th.el-table__cell) {
  background: var(--app-surface-muted);
  color: var(--app-text-secondary);
  font-size: 16.5px;
  font-weight: 600;
}

.dispatch-table :deep(td.el-table__cell) {
  padding: 11px 0;
  font-size: 16.5px;
  color: var(--app-text);
}

.dispatch-table :deep(.el-table__cell .cell) {
  padding-inline: 10px;
}

.cell-stack {
  display: grid;
  gap: 3px;
  min-width: 0;
}

.code-text {
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  font-size: 16px;
  font-weight: 650;
  color: var(--app-primary-deep);
  white-space: nowrap;
}

.title-text {
  font-size: 17.5px;
  font-weight: 600;
  line-height: 1.45;
  color: var(--app-text);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  overflow-wrap: anywhere;
}

.primary-line {
  font-size: 16.5px;
  font-weight: 550;
  color: var(--app-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.primary-line.clamp-two {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  line-height: 1.45;
  white-space: normal;
  overflow-wrap: anywhere;
}

.muted-line {
  font-size: 15.5px;
  color: var(--app-text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.metric-text {
  font-size: 18.5px;
  font-weight: 700;
  color: var(--app-primary-deep);
  font-variant-numeric: tabular-nums;
}

.metric-unit {
  font-size: 15.5px;
  font-weight: 500;
  color: var(--app-text-secondary);
}

.fault-summary {
  margin: 0;
  font-size: 16.5px;
  line-height: 1.5;
  color: var(--app-text);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.date-text {
  font-size: 16px;
  color: var(--app-text-secondary);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.row-actions {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  white-space: nowrap;
}

.row-actions :deep(.el-button.is-link) {
  font-size: 16px;
  padding-inline: 2px;
  min-height: 32px;
}

.row-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}

.terminal-text {
  font-size: 15.5px;
  color: var(--app-text-muted);
  white-space: nowrap;
}

.empty-block {
  display: grid;
  justify-items: center;
  gap: 10px;
  padding: 36px 16px;
  color: var(--app-text-secondary);
}

.empty-block p {
  margin: 0;
  font-size: 17.5px;
}

.panel-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 11px 16px;
  border-top: 1px solid var(--app-border);
  font-size: 16.5px;
  color: var(--app-text-secondary);
}

.dialog-duty-banner {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 14px;
  margin-bottom: 16px;
  border-radius: 8px;
  font-size: 16.5px;
  line-height: 1.5;
}

.dialog-duty-banner.is-collection {
  background: var(--app-primary-soft);
  color: var(--app-primary-deep);
  border: 1px solid #c7d9fc;
}

.dialog-duty-banner.is-maintenance {
  background: var(--app-warning-soft);
  color: #92400e;
  border: 1px solid #f5d093;
}

.dispatch-form :deep(.el-form-item__label) {
  font-size: 17.5px;
  font-weight: 600;
  color: var(--app-text);
}

.full-width {
  width: 100%;
}

.form-row-two {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 16px;
}

.field-hint {
  margin: 6px 0 0;
  font-size: 16px;
  line-height: 1.5;
  color: var(--app-text-secondary);
}

.select-option-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  min-width: 0;
}

.select-option-main {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  overflow: hidden;
  font-size: 17px;
}

.select-option-main strong {
  color: var(--app-text);
  font-weight: 600;
  white-space: nowrap;
}

.option-station {
  color: var(--app-text-muted);
  font-size: 15.5px;
  white-space: nowrap;
}

.select-option-badge {
  flex: none;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--app-primary-soft);
  color: var(--app-primary-deep);
  font-size: 15px;
  line-height: 1.5;
  white-space: nowrap;
}

.device-status-pill {
  flex: none;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 15px;
  line-height: 1.5;
  white-space: nowrap;
}

.device-status-pill.is-online {
  background: #eaf6ee;
  color: #166534;
}

.device-status-pill.is-warning {
  background: var(--app-warning-soft);
  color: var(--app-warning);
}

.device-status-pill.is-offline {
  background: var(--app-danger-soft);
  color: var(--app-danger);
}

.device-status-pill.is-neutral {
  background: var(--app-surface-muted);
  color: var(--app-text-secondary);
}

@media (max-width: 1024px) {
  .kpi-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 640px) {
  .kpi-grid,
  .form-row-two {
    grid-template-columns: minmax(0, 1fr);
  }
  .filter-search {
    flex-basis: 100%;
  }
}
@media (min-width: 1100px) {
  .kpi-grid.collection-kpis { grid-template-columns: repeat(5, minmax(0, 1fr)); }
}
</style>
