<template>
  <main class="task-board">
    <header class="board-heading">
      <div class="board-title">
        <span class="board-mark" aria-hidden="true"><AppIcon :name="boardIcon" :size="22" /></span>
        <h1>{{ uploadsOnly || taskList ? route.meta.title : inboxTitle || boardTitle }}</h1>
      </div>
      <nav class="board-links" aria-label="相关操作">
        <router-link v-if="supervisor && (uploadsOnly || taskList)" to="/inspection/tasks"><AppIcon name="Tickets" :size="16"/>个人检测任务</router-link>
        <router-link v-if="!supervisor && uploadsOnly && user.identity?.employeeType === 'DETECTION'" class="new-upload" to="/upload"><AppIcon name="Upload" :size="16"/>上传图片文件夹</router-link>
        <router-link v-if="employeeTasks" to="/inspection/history"><AppIcon name="DocumentCopy" :size="16"/>检测记录</router-link>
        <router-link v-if="!supervisor && uploadsOnly" :to="employeeScopeLink(true)"><AppIcon name="Tickets" :size="16"/>我的待办</router-link>
        <router-link v-if="supervisor && !uploadsOnly && !verificationList" to="/inspection/uploads/dispatch"><AppIcon name="Plus" :size="16"/>检测派单</router-link>
      </nav>
    </header>
    <InspectionFlowNav v-if="supervisor" class="board-flow" />
    <section class="board-panel" :aria-label="historyLedger ? '检测记录' : uploadsOnly ? '上传记录' : '任务列表'">
      <div v-if="uploadsOnly && !historyLedger" class="upload-navigation">
        <nav class="upload-scopes" aria-label="上传记录范围">
          <router-link v-if="supervisor" to="/inspection/uploads/dispatch" custom v-slot="{ href, navigate }">
            <a :href="href" :aria-current="awaitingDispatch && !reviewingUploads ? 'page' : undefined" @click="navigate">可派单</a>
          </router-link>
          <router-link v-if="supervisor" :to="{path:'/inspection/uploads/dispatch',query:{review:'1'}}" custom v-slot="{ href, navigate }">
            <a :href="href" :aria-current="reviewingUploads ? 'page' : undefined" @click="navigate">待审批上传</a>
          </router-link>
          <router-link to="/inspection/uploads/mine">我的上传</router-link>
          <router-link to="/inspection/uploads/all">全部上传</router-link>
        </nav>
        <form v-if="uploadScope==='mine'" class="colleague-search" role="search" aria-label="查他人上传" @submit.prevent="searchColleague">
          <el-input v-model="uploaderInput" maxlength="50" placeholder="输入员工工号" aria-label="上传人工号" clearable/>
          <el-button native-type="submit" :disabled="!uploaderInput.trim()">查他人上传</el-button>
        </form>
      </div>
      <div v-if="directory" class="directory-filter"><span>图片文件夹 <strong>{{ imageFolderLabel(directory) }}</strong></span><el-button link @click="changeFilters({ directory: undefined, page: undefined })">清除目录筛选</el-button></div>
        <div class="board-toolbar">
          <nav v-if="employeeTasks" class="upload-scopes worker-scopes" aria-label="我的任务范围">
            <router-link v-for="scope in employeeScopes" :key="scope.label" :to="employeeScopeLink(scope.inbox, scope.kind)" custom v-slot="{ href, navigate }">
              <a :href="href" :aria-current="inbox === scope.inbox && inboxKind === scope.kind ? 'page' : undefined" @click="navigate">{{ scope.label }}</a>
            </router-link>
          </nav>
          <div v-else-if="(!uploadsOnly || supervisor || uploadScope==='mine' || historyLedger) && !reviewingUploads && inboxKind!=='verification'" class="phases" role="group" aria-label="按任务阶段筛选">
            <button v-for="(label,key) in listPhases" :key="key" type="button" :aria-pressed="phase===key" @click="filter(key)">{{ label }}</button>
          </div>
          <form class="task-search" role="search" aria-label="筛选任务" @submit.prevent="search">
            <el-input v-if="uploadsOnly && uploadScope==='team'" v-model="uploaderInput" maxlength="50" placeholder="上传人工号" aria-label="上传人工号" clearable @clear="search"/>
            <el-input v-model="query" maxlength="255" :placeholder="uploadsOnly ? '搜文件夹或任务号' : '搜目录、任务或工号'" aria-label="搜索任务" clearable @clear="search">
              <template #prefix><AppIcon name="Search" :size="15" /></template>
            </el-input>
            <el-button native-type="submit" type="primary" plain>查询</el-button>
          </form>
        </div>
        <div v-if="employeeTasks && inboxKind !== 'verification'" class="employee-board-options">
          <details :open="!!phase">
            <summary>阶段筛选<span v-if="phase">{{ listPhases[phase] }}</span></summary>
            <div class="phases" role="group" aria-label="按任务阶段筛选">
              <button v-for="(label,key) in listPhases" :key="key" type="button" :aria-pressed="phase===key" @click="filter(key)">{{ label }}</button>
            </div>
          </details>
        </div>
        <div v-if="error" class="board-error" role="alert">
          <AppIcon name="Warning" :size="17" /><span>{{ error }}</span>
          <el-button link type="primary" :disabled="loading" @click="load()">重新读取</el-button>
        </div>
        <div ref="boardResultsEl" class="board-results" v-loading="loading" :aria-busy="loading">
        <div v-if="!rows.length" class="board-empty">
          <template v-if="!loading && !error">
            <AppIcon name="FolderOpened" :size="26" aria-hidden="true" />
            <p>{{ emptyMessage }}</p>
            <router-link v-if="awaitingDispatch || (uploadsOnly && uploadScope==='mine' && !keyword && !phase)" to="/inspection/uploads/all">查看全部上传</router-link>
            <router-link v-else-if="inbox && !keyword && !phase" :to="employeeScopeLink(false)">查看全部任务</router-link>
          </template>
        </div>
        <el-table v-else ref="boardTable" class="board-table" :class="{ 'task-list': !uploadsOnly }" :data="rows" row-key="taskId" border style="width: 100%">
          <el-table-column label="图片文件夹" :min-width="uploadsOnly ? 195 : 240"><template #default="{row}">
            <template v-if="uploadsOnly">
              <strong class="folder-name" :title="recordFolderLabel(row)">{{ recordFolderLabel(row) }}</strong>
              <div class="folder-metadata">
                <span>{{ row.totalImages ?? '—' }} 张图片</span>
                <FolderMetadataLink :task-id="row.taskId" :number="row.taskNumber" /> <span v-if="row.uploadNumber" class="stage-chain" aria-label="业务环节编号" :title="stageChain(row)">{{ stageChain(row) }}</span>
                <TaskNumber v-else-if="!row.taskNumber" :task-id="row.taskId" />
              </div>
            </template>
            <div v-else class="folder-inline-row" :title="[recordFolderLabel(row), stageChain(row)].filter(Boolean).join(' · ')">
              <strong class="folder-name">{{ recordFolderLabel(row) }}</strong>
              <FolderMetadataLink :task-id="row.taskId" :number="row.taskNumber" />
              <span v-if="row.uploadNumber" class="stage-chain-inline" aria-label="业务环节编号">{{ stageChain(row) }}</span>
              <TaskNumber v-else-if="!row.taskNumber" :task-id="row.taskId" />
            </div>
          </template></el-table-column>
          <el-table-column v-if="uploadsOnly" label="上传人" width="134"><template #default="{row}">
            <div><span class="person-label">工号：</span>{{ row.creator || '未关联' }}</div>
            <div><span class="person-label">姓名：</span>{{ row.creatorName || '—' }}</div>
          </template></el-table-column>
          <el-table-column v-if="uploadsOnly" label="登记时间" width="136"><template #default="{row}">
            {{ row.registeredAt || '—' }}
          </template></el-table-column>
          <el-table-column v-if="uploadsOnly" label="初次检测状态" min-width="148"><template #default="{row}">
            <strong :class="{ 'batch-available': initialDetectionStatus(row).available, 'stage-muted': initialDetectionStatus(row).muted }">{{ initialDetectionStatus(row).label }}</strong>
            <small v-if="initialDetectionStatus(row).person" class="batch-detector">{{ initialDetectionStatus(row).person }}</small>
            <small v-if="initialDetectionStatus(row).progress" class="batch-progress" :title="initialDetectionStatus(row).progress">{{ initialDetectionStatus(row).progress }}</small>
            <el-tooltip v-if="row.uploadApprovalStatus === 'REJECTED' && row.uploadApprovalReason" :content="row.uploadApprovalReason">
              <small class="batch-rejection">退回原因 {{ row.uploadApprovalReason }}</small>
            </el-tooltip>
          </template></el-table-column>
          <el-table-column v-if="uploadsOnly" label="复检状态" min-width="148"><template #default="{row}">
            <strong :class="{ 'batch-available': verificationStatus(row).done, 'stage-muted': verificationStatus(row).muted }">{{ verificationStatus(row).label }}</strong>
            <small v-if="verificationStatus(row).person" class="batch-detector">{{ verificationStatus(row).person }}</small>
            <small v-if="verificationStatus(row).progress" class="batch-progress" :title="verificationStatus(row).progress">{{ verificationStatus(row).progress }}</small>
          </template></el-table-column>
          <el-table-column v-if="uploadsOnly && historyLedger" label="主管审核" width="124"><template #default="{row}">
            <el-tag :type="reportApprovalPresentation(row).type" size="small" effect="light">{{ reportApprovalPresentation(row).label }}</el-tag>
            <small v-if="reportApprovalPresentation(row).person" class="batch-detector">{{ reportApprovalPresentation(row).person }}</small>
          </template></el-table-column>
          <el-table-column v-if="!uploadsOnly" :label="inboxKind==='detection' ? '待检测任务' : '初次检测任务状态'" min-width="200"><template #default="{row}">
            <TaskBoardStage :row="row" compact />
          </template></el-table-column>
          <el-table-column v-if="!uploadsOnly && inboxKind!=='detection'" label="复检" min-width="190"><template #default="{row}">
            <TaskBoardStage :row="row" verification compact />
          </template></el-table-column>
          <el-table-column v-if="!uploadsOnly && inboxKind!=='detection'" label="主管审核" min-width="150"><template #default="{row}">
            <el-tag :type="reportApprovalPresentation(row).type" size="small" effect="light" :title="`${reportApprovalPresentation(row).label}${reportApprovalPresentation(row).person ? `（${reportApprovalPresentation(row).person}）` : ''}`">
              {{ reportApprovalPresentation(row).label }}{{ reportApprovalPresentation(row).person ? `（${reportApprovalPresentation(row).person}）` : '' }}
            </el-tag>
          </template></el-table-column>
          <el-table-column label="操作" :width="uploadsOnly ? 300 : 260"><template #default="{row}">
            <TaskBoardActions v-bind="rowActions(row)" @start="start" @assign="openAssign" @dispatch="openNew" @recheck="startRecheck" @approval="openUploadApproval" @reassign-review="openReviewAssign" />
          </template></el-table-column>
        </el-table>
        <ul v-if="rows.length" class="board-cards" aria-label="任务与上传记录">
          <li v-for="row in rows" :key="row.taskId" class="board-card">
            <header class="board-card-heading">
              <div>
                <h2>{{ recordFolderLabel(row) }}</h2>
                <small v-if="row.totalImages != null">{{ row.totalImages }} 张图片</small>
                <small v-if="!supervisor && !uploadsOnly && row.registeredAt" class="card-task-date">登记 {{ beijingDateTime(row.registeredAt).slice(0, 16) }}</small>
              </div>
              <FolderMetadataLink :task-id="row.taskId" :number="row.taskNumber" /> <span v-if="row.uploadNumber" class="stage-chain" aria-label="业务环节编号" :title="stageChain(row)">{{ stageChain(row) }}</span>
              <TaskNumber v-else-if="!row.taskNumber" :task-id="row.taskId" />
            </header>
            <dl class="card-facts" :class="{ 'upload-facts': uploadsOnly }">
              <template v-if="uploadsOnly">
                <div><dt>上传人</dt><dd>{{ [row.creator, row.creatorName].filter(Boolean).join(' · ') || '未关联' }}</dd></div>
                <div><dt>登记时间</dt><dd>{{ row.registeredAt || '—' }}</dd></div>
                <div><dt>初次检测状态</dt><dd :class="{ 'batch-available': initialDetectionStatus(row).available, 'stage-muted': initialDetectionStatus(row).muted }">{{ initialDetectionStatus(row).label }}<small v-if="initialDetectionStatus(row).person" class="batch-detector">{{ initialDetectionStatus(row).person }}</small><small v-if="initialDetectionStatus(row).progress" class="batch-progress">{{ initialDetectionStatus(row).progress }}</small></dd></div>
                <div><dt>复检状态</dt><dd :class="{ 'batch-available': verificationStatus(row).done, 'stage-muted': verificationStatus(row).muted }">{{ verificationStatus(row).label }}<small v-if="verificationStatus(row).person" class="batch-detector">{{ verificationStatus(row).person }}</small><small v-if="verificationStatus(row).progress" class="batch-progress">{{ verificationStatus(row).progress }}</small></dd></div>
                <div v-if="historyLedger"><dt>主管审核</dt><dd><el-tag :type="reportApprovalPresentation(row).type" size="small" effect="light">{{ reportApprovalPresentation(row).label }}{{ reportApprovalPresentation(row).person ? `（${reportApprovalPresentation(row).person}）` : '' }}</el-tag></dd></div>
                <div v-if="row.uploadApprovalStatus === 'REJECTED' && row.uploadApprovalReason"><dt>退回原因</dt><dd>{{ row.uploadApprovalReason }}</dd></div>
              </template>
              <template v-else>
                <div><dt>{{ inboxKind==='detection' ? '待检测任务' : '初次检测任务状态' }}</dt><dd><TaskBoardStage :row="row" /></dd></div>
                <div v-if="inboxKind!=='detection'"><dt>复检</dt><dd><TaskBoardStage :row="row" verification /></dd></div>
                <div v-if="inboxKind!=='detection'"><dt>主管审核</dt><dd><el-tag :type="reportApprovalPresentation(row).type" size="small" effect="light">{{ reportApprovalPresentation(row).label }}{{ reportApprovalPresentation(row).person ? `（${reportApprovalPresentation(row).person}）` : '' }}</el-tag></dd></div>
              </template>
            </dl>
            <TaskBoardActions v-bind="rowActions(row)" class="board-card-actions" @start="start" @assign="openAssign" @dispatch="openNew" @recheck="startRecheck" @approval="openUploadApproval" @reassign-review="openReviewAssign" />
          </li>
        </ul>
        </div>
        <AppPagination
          :current-page="page"
          :page-size="pageSize"
          :page-sizes="boardPageSizes"
          :total="totalLoaded ? total : null"
          :loading="loading"
          :error="error"
          unit="项"
          @current-change="turn"
          @size-change="changeSize"
        />
    </section>
    <TaskDialogs v-if="dialogRequest" :key="dialogRequest.action + ':' + dialogRequest.taskId" :board-request="dialogRequest" @dismiss="closeAction" />
    <el-dialog v-model="dialog" :title="target ? '改派初次检测员工' : '分配初次检测任务'" width="min(620px, 95vw)" destroy-on-close :close-on-click-modal="false" :show-close="!busy" :close-on-press-escape="!busy">
      <el-form label-position="top" @submit.prevent>
        <el-form-item v-if="sourceUpload" label="原图文件夹">
          <strong>{{ recordFolderLabel(sourceUpload, 'SC') }}</strong><FolderMetadataLink :task-id="sourceUpload.taskId" :number="sourceUpload.uploadNumber" />
        </el-form-item>
        <el-form-item v-else-if="target" label="当前任务">
          <strong>{{ recordFolderLabel(target) }}</strong>
          <small v-if="target.detectorName || target.detectorEmployeeNumber" class="batch-detector">
            当前初次检测员工：{{ [target.detectorName, target.detectorEmployeeNumber].filter(Boolean).join(' · ') }}
          </small>
        </el-form-item>
        <el-form-item label="初次检测员工（工号 / 姓名）">
          <QualityAssigneePicker v-model="recipient.username" v-model:user-id="recipient.userId" v-model:revision="recipient.revision" include-supervisors account-label="初次检测员工（工号 / 姓名）" :disabled="busy"/>
        </el-form-item>
        <el-alert v-if="saveError" type="error" :title="saveError" :closable="false"/>
      </el-form>
      <template #footer><el-button :disabled="busy" @click="dialog=false">取消</el-button><el-button type="primary" :loading="busy" :disabled="!canSubmit" @click="save">{{ target ? '确认改派' : '确认分配' }}</el-button></template>
    </el-dialog>
    <el-dialog v-model="startDialog" :title="startTarget?.modelStatus === 'FAILED' ? '重试检测' : '开始检测'" width="min(560px, 95vw)" destroy-on-close
      :close-on-click-modal="false" :show-close="!busy" :close-on-press-escape="!busy">
      <el-form v-if="startTarget" label-position="top" @submit.prevent="confirmStart">
        <el-form-item label="当前任务">
          <strong>{{ recordFolderLabel(startTarget) }}</strong>
          <small v-if="startTarget.uploadNumber" class="batch-detector">{{ stageChain(startTarget) }}</small>
        </el-form-item>
        <el-form-item label="推理模型与参数">
          <DetectionCallFields v-model="callSelection" fallback="使用默认模型" :disabled="busy" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="busy" @click="startDialog=false">取消</el-button>
        <el-button type="primary" :loading="busy" @click="confirmStart">{{ startTarget?.modelStatus === 'FAILED' ? '确认重试检测' : '确认开始检测' }}</el-button>
      </template>
    </el-dialog>
    <el-dialog v-model="approvalDialog" :title="approvalTitle" width="min(460px, 95vw)" destroy-on-close
      :close-on-click-modal="false" :show-close="!approvalBusy" :close-on-press-escape="!approvalBusy">
      <el-form v-if="approval" label-position="top" @submit.prevent="saveUploadApproval">
        <p class="approval-summary">{{ recordFolderLabel(approval.row) }} · {{ approval.row.totalImages }} 张图片</p>
        <el-form-item v-if="approval.action === 'reject'" label="退回原因" required>
          <el-input v-model="approvalReason" type="textarea" :rows="3" maxlength="500" show-word-limit :disabled="approvalBusy"/>
        </el-form-item>
        <el-alert v-if="approvalError" :title="approvalError" type="error" :closable="false"/>
        <div class="approval-actions">
          <el-button :disabled="approvalBusy" @click="approvalDialog=false">取消</el-button>
          <el-button type="primary" native-type="submit" :loading="approvalBusy" :disabled="approval.action === 'reject' && !approvalReason.trim()">{{ approvalTitle }}</el-button>
        </div>
      </el-form>
    </el-dialog>
  </main>
</template>
<script setup>
import DetectionCallFields from '@/components/DetectionCallFields.vue'
import AppPagination from '@/components/AppPagination.vue'
import { useDefaultPageSize } from '@/composables/useDefaultPageSize'
import { DEFAULT_PAGE_SIZES, normalizePage, normalizePageSize } from '@/utils/pagination'

import {computed,defineAsyncComponent,onBeforeUnmount,onMounted,ref,watch} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {ElMessage,ElMessageBox} from 'element-plus'
import {captureAccountRequest} from '@/api/request'
import {imageFolderLabel,recordFolderLabel} from '@/utils/imageFolderLabel'
import {normalizedTaskNumber} from '@/utils/taskNumbers'
import InspectionFlowNav from '@/components/InspectionFlowNav.vue'
import FolderMetadataLink from '@/components/FolderMetadataLink.vue'
import QualityAssigneePicker from '@/components/QualityAssigneePicker.vue'
import TaskBoardActions from '@/components/TaskBoardActions.vue'
import TaskBoardStage from '@/components/TaskBoardStage.vue'
import {initialDetectionStatus, verificationStatus, uploadApprovalActions} from '@/utils/uploadAvailability'
import {DETECTION_LIFECYCLE_PHASES, normalizeRecordStage} from '@/utils/detectionRecordStages'
import {boardDialog,employeeInbox,listLocation} from '@/utils/taskBoardNavigation'
import {beijingDateTime} from '@/utils/beijingTime'
import {mutationHeaders} from '@/utils/mutationVersion'
import {useUserStore} from '@/stores/user'
import {usePollingStore} from '@/stores/detectionTask'
const TaskDialogs=defineAsyncComponent(()=>import('./ImageDetection.vue'))
const employeeScopes = [
  {inbox:true, label:'全部待办'}, {inbox:true, kind:'detection', label:'待我检测'},
  {inbox:true, kind:'verification', label:'待我复检'}, {inbox:false, label:'全部任务'}
]
const user=useUserStore(),pollingStore=usePollingStore(),supervisor=computed(()=>user.role==='SUPERVISOR'),api=captureAccountRequest()
const router=useRouter(),route=useRoute()
const uploadScope=computed(()=>route.meta.uploadScope)
const historyLedger=computed(()=>Boolean(route.meta.historyLedger))
const awaitingDispatch=computed(()=>Boolean(route.meta.awaitingDispatch))
const reviewingUploads=computed(()=>supervisor.value && awaitingDispatch.value && route.query.review==='1')
const uploadsOnly=computed(()=>Boolean(uploadScope.value))
const boardTitle=computed(()=>'个人检测任务')
const taskList=computed(()=>route.meta.taskList)
const verificationList=computed(()=>taskList.value==='verification')
const inbox=computed(()=>!uploadsOnly.value && !supervisor.value && employeeInbox(route.query))
const inboxKind=computed(()=>inbox.value && ['detection','verification'].includes(route.query.kind) ? route.query.kind : undefined)
const inboxTitle=computed(()=>({detection:'待我检测',verification:'待我复检'})[inboxKind.value])
const directory=computed(()=>typeof route.query.directory==='string' ? route.query.directory : '')
const phases = DETECTION_LIFECYCLE_PHASES
const inboxPhases={'':'全部待办',READY:'待初次检测',VERIFYING:'复检中'}
const verificationPhases={'':'全部',WAITING_CHECK:'初次检测完成',VERIFYING:'复检中',CHECKED:'复检完成'}
const pendingDetectionPhases={'':'全部待初次检测',READY:'待初次检测'}
const dispatchUploadPhases={'':'全部',READY:'待初次检测',MODEL_DONE:'初次检测完成'}
const listPhases=computed(()=>inboxKind.value==='verification' ? {} : inboxKind.value==='detection' ? pendingDetectionPhases : awaitingDispatch.value && !reviewingUploads.value ? dispatchUploadPhases : verificationList.value ? verificationPhases : inbox.value ? inboxPhases : phases)
const rawPhase=computed(()=>{
  if(typeof route.query.phase==='string' && route.query.phase)return route.query.phase
  if(historyLedger.value && typeof route.query.reviewStage==='string')return normalizeRecordStage(route.query.reviewStage)
  return ''
})
const phase=computed(()=>Object.hasOwn(listPhases.value,rawPhase.value) ? rawPhase.value : '')
const isInternalTaskId=value=>/^det_[a-z0-9_-]+$/i.test(String(value||'').trim())
const rawKeyword=computed(()=>typeof route.query.keyword==='string' ? route.query.keyword : '')
const keyword=computed(()=>isInternalTaskId(rawKeyword.value) ? '' : rawKeyword.value)
const assignedTaskId=computed(()=>!uploadsOnly.value && typeof route.query.assignedTaskId==='string' ? route.query.assignedTaskId : '')
const { defaultPageSize } = useDefaultPageSize()
const boardPageSizes = [...DEFAULT_PAGE_SIZES]
const page=computed(()=>normalizePage(route.query.page, 1))
const pageSize=computed(()=>route.query.size ? normalizePageSize(route.query.size, boardPageSizes, defaultPageSize.value) : defaultPageSize.value)
const query=ref(''),uploaderInput=ref(''),total=ref(0),totalLoaded=ref(false),rows=ref([]),loading=ref(false),error=ref('')
const boardIcon=computed(()=>historyLedger.value ? 'DocumentCopy' : uploadsOnly.value ? 'FolderOpened' : verificationList.value || inboxKind.value==='verification' ? 'CircleCheck' : 'Tickets')
const emptyMessage=computed(()=>{
  if(reviewingUploads.value)return '没有符合条件的待审批上传记录。'
  if(awaitingDispatch.value)return '没有符合条件的可派单记录。'
  if(inbox.value && !keyword.value && !phase.value) {
    return { detection:'当前没有待你处理的检测任务。', verification:'当前没有分派给你的复检任务。' }[inboxKind.value] || '当前没有待你处理的任务。'
  }
  if(historyLedger.value)return '没有符合条件的检测记录。'
  if(uploadsOnly.value && uploadScope.value==='mine' && !keyword.value && !phase.value)return '你还没有上传记录。'
  return uploadsOnly.value ? '没有符合条件的上传记录。' : '当前筛选下没有任务。'
})
const employeeTasks = computed(() => !supervisor.value && !uploadsOnly.value)
const hasCallOptions = computed(() => !uploadsOnly.value && rows.value.some(row => Number(row.mine) &&
  ['READY','FAILED'].includes(row.modelStatus) && row.flow !== 'RECHECK_REQUIRED'))
const callSelection=ref(null)
const startDialog=ref(false), startTarget=ref(null)
const dialog=ref(false),target=ref(null),recipient=ref({}),busy=ref(false),saveError=ref(''),requestId=ref('')
const sourceUpload=ref(null)
const approval=ref(null),approvalDialog=ref(false),approvalReason=ref(''),approvalBusy=ref(false),approvalError=ref('')
const approvalTitle=computed(()=>({submit:approval.value?.row.uploadApprovalStatus === 'REJECTED' ? '重新提交申请' : '提交申请',approve:'批准使用',reject:'退回申请'}[approval.value?.action] || '上传审批'))
const canSubmit=computed(()=>Boolean(recipient.value.userId && (target.value || sourceUpload.value?.usable === true)))
let read=0,timer
const url='/api/detection/board'
function data(response){if(response.data?.code!==200)throw Error(response.data?.message || '操作失败');return response.data.data}
const message=e=>e.response?.data?.message || e.message || '操作失败，请重试'
async function load(quiet=false){
  const generation=++read
  if(!quiet)loading.value=true
  try{
    const currentSize=pageSize.value
    const params={page:page.value,size:currentSize,keyword:keyword.value,phase:phase.value}
    if(uploadsOnly.value){
      params.scope=uploadScope.value
      if(reviewingUploads.value)params.approvalStatus='PENDING'
      else if(awaitingDispatch.value)params.awaitingDispatch=true
      if(uploadScope.value==='team' && typeof route.query.uploader==='string')params.uploader=route.query.uploader
    } else {
      params.inbox=inbox.value
      params.inboxKind=inboxKind.value
      params.directory=directory.value || undefined
      params.assignedTaskId=assignedTaskId.value || undefined
      params.taskList=taskList.value
      if(!taskList.value)params.mineOnly=true
    }
    const result=data(await api.get(uploadsOnly.value ? url+'/uploads' : url,{params}))
    if(generation!==read)return
    const lastPage=Math.max(1,Math.ceil(result.total/currentSize))
    if(!activeAction.value && page.value>lastPage){
      const scope=!uploadsOnly.value && !supervisor.value ? {inbox:inbox.value ? '1' : '0'} : {}
      await router.replace({path:route.path,query:{...route.query,...scope,page:lastPage===1 ? undefined : String(lastPage)}})
      return
    }
    rows.value=result.items;total.value=result.total;totalLoaded.value=true;error.value=''
  }catch(e){if(generation===read)error.value=message(e)}finally{if(generation===read)loading.value=false}
}
function changeFilters(values){
  const scope=!uploadsOnly.value && !supervisor.value ? {inbox:inbox.value ? '1' : '0'} : {}
  return router.push({path:route.path,query:{...route.query,...scope,...values}})
}
function employeeScopeLink(pending, kind) { return {path:'/inspection/tasks',query:{inbox:pending ? '1' : '0',kind}} }
function filter(key){changeFilters({phase:key || undefined,reviewStage:undefined,page:undefined})}
function searchColleague(){
  const uploader=uploaderInput.value.trim()
  if(!uploader)return
  if(uploader===user.username){
    uploaderInput.value=''
    return router.push({path:'/inspection/uploads/mine'})
  }
  return router.push({path:'/inspection/uploads/all',query:{uploader}})
}
function search(){changeFilters({keyword:query.value.trim() || undefined,assignedTaskId:undefined,uploader:uploadsOnly.value && uploadScope.value==='team' ? uploaderInput.value.trim() || undefined : undefined,page:undefined})}
function turn(value){if(value!==page.value)changeFilters({page:value===1 ? undefined : String(value)})}
function changeSize(value){
  const next=normalizePageSize(value, boardPageSizes, defaultPageSize.value)
  if(next!==pageSize.value)changeFilters({size:next===defaultPageSize.value ? undefined : String(next),page:undefined})
  else if(route.query.size && next===defaultPageSize.value)changeFilters({size:undefined,page:undefined})
}
watch(defaultPageSize,(next,prev)=>{
  if(next===prev || route.query.size)return
  if(route.name!=='folderTaskBoard' && !uploadsOnly.value && !taskList.value)return
  if(page.value!==1)changeFilters({page:undefined})
  else load()
})
function previewTaskId(row){return Number(row.canReadTask) ? row.taskId : row.myDetectionTaskId}
function reportApprovalPresentation(row) {
  const s = String(row?.reportApprovalStatus || 'NONE').toUpperCase()
  if (s === 'APPROVED') return { type: 'success', label: '审核通过', person: row?.latestReportDecider || '' }
  if (s === 'SUBMITTED') return { type: 'warning', label: '待主管审核', person: '' }
  if (s === 'REJECTED') return { type: 'danger', label: '审核退回', person: row?.latestReportDecider || '' }
  if (s === 'DRAFT') return { type: 'info', label: '已保存（待提交）', person: '' }
  if (row?.reviewStatus === 'REVIEWED') return { type: 'warning', label: '待提交报告', person: '' }
  return { type: 'info', label: '未开始审核', person: '' }
}
function approvalActions(row) {
  return uploadApprovalActions(row, {supervisor:supervisor.value, ownUpload:uploadScope.value === 'mine' && row.creator === user.username})
}
function stageChain(row) {
  const format = n => normalizedTaskNumber(n) || n
  if (row.stageNumbers?.length) return row.stageNumbers.map(format).join(' → ')
  const numbers = [row.collectionNumber || 'CJ' + row.uploadNumber.slice(2), row.uploadNumber]
  if (!uploadsOnly.value || row.canReadTask) numbers.push(row.detectionNumber, row.verificationNumber)
  return numbers.filter(Boolean).map(format).join(' → ')
}
function rowActions(row) {
  return {
    row, actionLink, previewTaskId: previewTaskId(row), dispatchReason: '',
    approvalActions: uploadsOnly.value ? approvalActions(row) : [],
    canDispatchUpload: supervisor.value && !reviewingUploads.value && row.usable === true,
    canDispatchReview: supervisor.value && !reviewingUploads.value && row.canDispatchReview === true,
    supervisor: supervisor.value, username: user.username, taskList: taskList.value,
    uploadsOnly: uploadsOnly.value, awaitingDispatch: awaitingDispatch.value, busy: busy.value || approvalBusy.value
  }
}
const activeAction=computed(()=>boardDialog(route.query,supervisor.value,uploadsOnly.value))
const inlineAction=ref(null)
const dialogRequest=computed(()=>activeAction.value || inlineAction.value)
const listPath=computed(()=>router.resolve(listLocation(route)).fullPath)
function actionLink(taskId,action){
  return {path:route.path,query:{...route.query,taskId,boardAction:action},hash:route.hash}
}
function openReviewAssign({ taskId }){
  if (!supervisor.value || !taskId) return
  inlineAction.value = { action: 'assign', taskId }
}
function closeAction(){
  if (inlineAction.value) {
    inlineAction.value = null
    load(true)
    return
  }
  if(!activeAction.value)return
  if(router.options.history.state.back===listPath.value)router.back()
  else router.replace(listLocation(route))
}
watch(activeAction,(current,previous)=>{
  if(!current && previous && (uploadsOnly.value || taskList.value || route.name==='folderTaskBoard'))load(true)
})
function openNew({upload}){
  if(upload?.usable !== true)return
  sourceUpload.value=upload
  target.value=null;recipient.value={};requestId.value=crypto.randomUUID();saveError.value='';dialog.value=true
}
function openAssign(row){sourceUpload.value=null;target.value=row;recipient.value={};saveError.value='';dialog.value=true}
function openUploadApproval({row, action}) {
  if (approvalBusy.value || !approvalActions(row).includes(action)) return
  approval.value={row,action}
  approvalReason.value=''
  approvalError.value=''
  approvalDialog.value=true
}
async function saveUploadApproval(){
  if (approvalBusy.value || !approval.value || !approvalDialog.value) return
  const {row,action}=approval.value
  const reason=approvalReason.value.trim()
  if (action === 'reject' && !reason) return
  approvalBusy.value=true
  approvalError.value=''
  try {
    data(await api.post(url+'/uploads/'+encodeURIComponent(row.taskId)+'/'+action,{
      expectedVersion:row.uploadApprovalVersion,
      ...(action === 'reject' ? {reason} : {})
    }))
    api.assert()
    approvalDialog.value=false
    ElMessage.success({submit:'申请已提交',approve:'上传记录已批准，可用于派单',reject:'申请已退回'}[action])
    await load()
  }catch(e){
    if (!e.accountContextChanged && approvalDialog.value) approvalError.value=message(e)
  }finally{approvalBusy.value=false}
}
async function save(){
  if(busy.value || !canSubmit.value)return
  busy.value=true;saveError.value=''
  try{
    let taskId=target.value?.taskId
    if(taskId)data(await api.post(url+'/'+taskId+'/assign',{version:target.value.assignmentVersion,recipient:recipient.value}))
    else taskId=data(await api.post(url,{requestId:requestId.value,prefix:sourceUpload.value.prefix,recipient:recipient.value},{timeout:60000}))
    const assignedName=recipient.value.username
    const isReassign = Boolean(target.value)
    const assignedToSelf = String(recipient.value.userId) === String(user.identity?.userId)
      || recipient.value.username === user.username
    dialog.value=false;ElMessage.success((isReassign ? '初次检测员工已改派给 ' : '初次检测任务已派单给 ')+assignedName)
    if (!isReassign && assignedToSelf && taskId) {
      await router.push({ path: '/inspection/tasks', query: { assignedTaskId: taskId } })
    } else if (uploadsOnly.value) {
      await load()
    } else {
      const searchKeyword = [target.value?.detectionNumber, target.value?.taskNumber, sourceUpload.value?.uploadNumber]
        .find(val => val && !isInternalTaskId(val))
      const destination={path:'/inspection/tasks',query:searchKeyword ? {keyword:searchKeyword} : {}}
      if(router.resolve(destination).fullPath===route.fullPath)await load()
      else await router.push(destination)
    }
  }catch(e){saveError.value=message(e)}finally{busy.value=false}
}
function start(row){
  if(busy.value)return
  startTarget.value=row
  callSelection.value=null
  startDialog.value=true
}
async function confirmStart(){
  const row=startTarget.value
  if(!row || busy.value)return
  busy.value=true
  const origin=route.fullPath
  try {
    const {modelId, threshold, name} = callSelection.value || {}
    data(await api.post(url+'/'+row.taskId+'/start',null,{params:{version:row.assignmentVersion,modelId,threshold}}))
    startDialog.value=false
    startTarget.value=null
    pollingStore.trackBackgroundDetection({
      taskId: row.taskId,
      taskNumber: row.detectionNumber || row.taskNumber || row.uploadNumber,
      folderName: recordFolderLabel(row),
      totalImages: row.totalImages,
      modelLabel: name || '使用默认模型'
    })
    if(route.fullPath!==origin)return
    if(inbox.value)await router.push({path:'/inspection/tasks',query:{inbox:'0',assignedTaskId:row.taskId}})
    else await load()
  }
  catch(e){ElMessage.error(message(e));await load()}finally{busy.value=false}
}
async function startRecheck(row){
  if(busy.value)return
  busy.value=true
  const origin=route.fullPath
  try {
    await ElMessageBox.confirm('将沿用此任务的原图和检测参数重新检测，当前检测结果、复检结论和处置状态将重置。', '重新检测', {
      confirmButtonText:'确认重新检测', cancelButtonText:'取消', type:'warning'
    })
    if(route.fullPath!==origin)return
    data(await api.post('/api/detection/tasks/'+encodeURIComponent(row.taskId)+'/retry',null,{headers:mutationHeaders(row.mutationVersion)}))
    pollingStore.trackBackgroundDetection({
      taskId: row.taskId,
      taskNumber: row.detectionNumber || row.taskNumber || row.uploadNumber,
      folderName: recordFolderLabel(row),
      totalImages: row.totalImages
    })
    if(route.fullPath===origin)await load()
  }catch(e){
    if(e==='cancel'||e==='close')return
    ElMessage.error(message(e))
    if(route.fullPath===origin)await load()
  }finally{busy.value=false}
}
let lastFilterKey=''
watch(listPath,()=>{
  if(route.name!=='folderTaskBoard' && !uploadsOnly.value && !taskList.value)return
  if(!activeAction.value && isInternalTaskId(rawKeyword.value)){
    router.replace({path:route.path,query:{...route.query,keyword:undefined},hash:route.hash})
    return
  }
  const filterKey=JSON.stringify([route.path,phase.value,keyword.value,directory.value,assignedTaskId.value,uploadScope.value,awaitingDispatch.value,reviewingUploads.value,inbox.value,inboxKind.value,route.query.uploader||''])
  query.value=keyword.value;uploaderInput.value=uploadScope.value==='team' && typeof route.query.uploader==='string' ? route.query.uploader : ''
  dialog.value=false;startDialog.value=false;approvalDialog.value=false;inlineAction.value=null;error.value=''
  if(filterKey!==lastFilterKey){rows.value=[];total.value=0;totalLoaded.value=false;lastFilterKey=filterKey}
  load()
},{immediate:true})
const boardResultsEl = ref(null), boardTable = ref(null)
let boardResizeObserver = null, boardLayoutFrame = 0
function syncBoardTableLayout() {
  if (boardLayoutFrame) cancelAnimationFrame(boardLayoutFrame)
  boardLayoutFrame = requestAnimationFrame(() => {
    boardLayoutFrame = 0
    boardTable.value?.doLayout?.()
  })
}
onMounted(()=>{
  timer=setInterval(()=>{if(!document.hidden&&!dialog.value&&!approvalDialog.value&&!dialogRequest.value&&!busy.value&&!approvalBusy.value&&!loading.value)load(true)},6000)
  if (typeof ResizeObserver !== 'undefined' && boardResultsEl.value) {
    boardResizeObserver = new ResizeObserver(syncBoardTableLayout)
    boardResizeObserver.observe(boardResultsEl.value)
  }
})
watch(()=>user.accountContext,()=>{callSelection.value=null;read++;lastFilterKey='';rows.value=[];total.value=0;totalLoaded.value=false;dialog.value=false;approvalDialog.value=false;approval.value=null;inlineAction.value=null})
onBeforeUnmount(()=>{
  clearInterval(timer);read++
  if (boardLayoutFrame) { cancelAnimationFrame(boardLayoutFrame); boardLayoutFrame = 0 }
  boardResizeObserver?.disconnect(); boardResizeObserver = null
})
</script>
<style scoped>
.employee-board-options { display:flex; align-items:flex-start; gap:6px 22px; flex-wrap:wrap; padding:0 17px; }
.employee-board-options:empty { display:none; }
.employee-board-options details { max-width:100%; }
.employee-board-options summary { cursor:pointer; padding:9px 0; font-size:14px; color:var(--app-text-secondary); }
.employee-board-options summary span { margin-left:8px; color:var(--app-primary-active); }
.employee-board-options details[open]>:last-child { padding-bottom:12px; }
.employee-board-options summary:focus-visible { outline:2px solid var(--app-primary); outline-offset:2px; }
.worker-scopes a { white-space:nowrap; }
.board-links .new-upload { background:var(--app-primary); color:var(--app-surface); border-color:var(--app-primary); }

.batch-available { color:var(--el-color-success-dark-2,#23815b); }
.stage-muted { font-weight:500; color:var(--app-text-secondary); }
.batch-detector { display:block; margin-top:2px; font-size:13px; font-weight:400; color:var(--app-text-secondary); }
.batch-progress { display:block; margin-top:2px; font-size:13px; font-weight:400; color:var(--app-text-secondary); font-variant-numeric:tabular-nums; }
.board-table small.batch-progress { white-space:normal; overflow:visible; text-overflow:clip; }
.batch-rejection { display:block; max-width:230px; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; color:var(--app-text-secondary); }
.approval-actions { display:flex; justify-content:flex-end; gap:8px; margin-top:24px; }
.approval-summary { font-weight:600; line-height:1.6; }

.task-board {
  display:grid; gap:14px; min-width:0; color:var(--app-text);
  container:inspection-board / inline-size;
}
.board-heading,.board-title,.board-links,.board-links a {
  display:flex; align-items:center; gap:10px;
}
.board-heading { justify-content:space-between; flex-wrap:wrap; min-height:44px; }
.board-title { min-width:0; }
.board-heading h1 { margin:0; font-size:clamp(28px, 2.3vw, 34px); font-weight:700; line-height:1.25; }
.board-mark {
  display:grid; place-items:center; flex:0 0 38px; height:38px; border-radius:8px;
  background:var(--app-primary-soft); color:var(--app-primary);
}
.board-links { flex-wrap:wrap; }
.board-links a { min-height:38px; color:var(--app-primary); text-decoration:none; font-size:16.5px; }
.board-links a:hover { text-decoration:underline; }
.board-flow { padding:5px 8px; }
.board-flow :deep(.flow-steps) { grid-template-columns:repeat(4,minmax(0,1fr)); gap:4px; }
.board-flow :deep(.flow-steps a) { min-height:46px; padding:6px 9px; }
.board-flow :deep(.step-icon) { width:28px; height:28px; }

.board-panel { min-width:0; overflow:hidden; border:1px solid var(--app-border); border-radius:12px; background:var(--app-surface); }
.upload-navigation {
  display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:0 16px;
  padding:0 16px; border-bottom:1px solid var(--app-border);
}
.upload-scopes { display:flex; flex-wrap:wrap; gap:8px 16px; }
.upload-scopes a {
  display:inline-flex; align-items:center; min-height:46px; padding:0 4px; border-bottom:2px solid transparent;
  text-decoration:none; color:var(--app-text-secondary); font-size:17px; font-weight:600;
}
.upload-scopes a[aria-current=page] { border-color:var(--app-primary); color:var(--app-primary); }
.colleague-search { display:flex; align-items:center; gap:8px; width:min(100%,290px); padding:5px 0; }
.colleague-search .el-input { min-width:0; }
.directory-filter {
  display:flex; align-items:center; gap:8px; flex-wrap:wrap; padding:10px 15px;
  background:var(--app-primary-soft); overflow-wrap:anywhere; font-size:16px;
}
.board-toolbar {
  display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap;
  gap:8px 12px; padding:10px 16px; border-bottom:1px solid var(--app-border);
}
.phases { display:flex; align-items:center; flex-wrap:wrap; gap:3px; flex:0 1 auto; min-width:0; overflow-x:auto; scrollbar-width:none; }
.phases::-webkit-scrollbar { display:none; }
.phases button {
  min-height:36px; padding:0 10px; border:0; border-radius:6px; cursor:pointer;
  background:transparent; color:var(--app-text-secondary); font:inherit; font-size:14.5px; white-space:nowrap;
}
.phases button:hover { background:var(--app-surface-muted); color:var(--app-primary); }
.phases button[aria-pressed=true] { background:var(--app-primary-soft); color:var(--app-primary); font-weight:650; }
.task-search { display:flex; align-items:center; flex-wrap:nowrap; flex:1 1 320px; max-width:360px; min-width:0; gap:8px; }
.phases + .task-search,.worker-scopes + .task-search { margin-left:auto; }
.task-search :deep(.el-input) { min-width:0; flex:1 1 0; }
.task-search:has(input[aria-label="上传人工号"]) { flex-basis:410px; max-width:460px; }
.task-search:has(input[aria-label="上传人工号"]) :deep(.el-input:first-child) { flex:0 1 136px; }
.task-search :deep(.el-button) { flex:none; }
.board-error {
  display:flex; align-items:center; flex-wrap:wrap; gap:8px; padding:10px 16px;
  background:var(--app-warning-soft); color:var(--app-warning); font-size:16.5px; overflow-wrap:anywhere;
}
.board-error span { flex:1 1 145px; }
.board-empty { display:grid; justify-items:center; gap:6px; padding:28px 16px; color:var(--app-text-secondary); text-align:center; }
.board-empty:empty { min-height:90px; }
.board-results[aria-busy=false] .board-empty:empty { display:none; }
.board-empty p { margin:0; }
.board-empty a { display:inline-flex; align-items:center; min-height:40px; color:var(--app-primary); text-decoration:none; }

.board-table :deep(th.el-table__cell) { background:var(--app-surface-muted); font-size:15px; }
.board-table :deep(td.el-table__cell) { padding:10px 0; }
.board-table.task-list :deep(th.el-table__cell) { font-size:14px; font-weight:600; padding:9px 0; }
.board-table.task-list :deep(td.el-table__cell) { padding:8px 0; }
.board-table.task-list :deep(.row-actions) { flex-wrap:wrap; gap:6px 8px; }
.board-panel :deep(.el-tag) { max-width:100%; height:auto; min-height:24px; white-space:normal; line-height:1.5; overflow-wrap:anywhere; }
.board-table.task-list :deep(.row-actions a),
.board-table.task-list :deep(.row-actions > button:not(.el-button)) { min-height:30px; font-size:14px; }
.board-table.task-list :deep(.row-actions .el-button) { min-height:30px; padding:4px 10px; font-size:13.5px; }
.board-table :deep(.el-table__cell .cell) { padding-inline:12px; }
.board-panel small { color:var(--app-text-secondary); font-size:16px; line-height:1.5; }
.board-table small { display:block; overflow-wrap:anywhere; }
.folder-name { display:block; font-size:18px; overflow-wrap:anywhere; }
.folder-inline-row {
  display:flex; align-items:center; gap:4px 12px; flex-wrap:wrap; min-width:0;
}
.folder-inline-row .folder-name { font-size:15px; flex:0 1 auto; min-width:0; }
.folder-inline-row :deep(.metadata-link) { flex:none; font-size:13.5px; }
.stage-chain-inline {
  flex-basis:100%; min-width:0; overflow-wrap:anywhere;
  color:var(--app-text-secondary); font-size:13.5px;
}
.folder-metadata {
  display:flex; align-items:center; gap:0 12px; flex-wrap:wrap; margin-top:3px;
  color:var(--app-text-secondary); font-size:16px;
}
.folder-metadata .stage-chain { flex-basis:100%; min-width:0; overflow-wrap:anywhere; }
.card-task-date { display:block; }
.person-label { color:var(--app-text-secondary); }
.board-table progress { display:block; width:min(100%,126px); height:6px; margin-top:4px; accent-color:var(--app-primary); }
.board-cards { display:none; }
.board-panel footer {
  display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:6px;
  padding:10px 15px; border-top:1px solid var(--app-border); color:var(--app-text-secondary); font-size:15.5px;
}

.folder-field,.path-bar,.folder-children { width:100%; }
.path-bar,.folder-status { display:flex; align-items:center; gap:8px; }
.folder-status { flex-wrap:wrap; margin:8px 0; color:var(--app-text-secondary); font-size:15.5px; overflow-wrap:anywhere; }
.folder-status strong { color:var(--app-text); }
.folder-status button:last-child { margin-left:auto; }
.folder-status button,.folder-children button { border:0; background:transparent; color:var(--app-primary); cursor:pointer; font:inherit; }
.folder-children {
  display:grid; max-height:190px; overflow:auto; min-height:36px; padding:6px; border-radius:6px;
  background:var(--app-surface-muted);
}
.folder-children button { display:flex; align-items:center; gap:7px; min-height:36px; padding:5px; text-align:left; }
.folder-children span,.picked-folder-metadata { font-size:15.5px; }
.picked-folder-metadata summary { color:var(--app-primary); cursor:pointer; }
.picked-folder-metadata dd { margin:3px 0; overflow-wrap:anywhere; }
.dispatch-duty-note { margin:8px 0 0; color:var(--app-text-secondary); font-size:16.5px; line-height:1.55; }
.board-heading a:focus-visible,.upload-scopes a:focus-visible,.phases button:focus-visible,.board-empty a:focus-visible {
  outline:2px solid var(--app-primary); outline-offset:2px;
}

@container inspection-board (max-width: 1200px) {
  .board-table { display:none; }
  .board-cards {
    display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:12px;
    margin:0; padding:13px; list-style:none; background:var(--app-surface-muted);
  }
  .board-card { min-width:0; display:flex; flex-direction:column; padding:16px; border-radius:9px; background:var(--app-surface); }
  .board-card-heading {
    display:grid; grid-template-columns:minmax(0,1fr) auto; align-items:center; gap:6px 12px;
  }
  .board-card-heading .stage-chain {
    grid-column:1 / -1; font-size:14px; line-height:1.6; overflow-wrap:anywhere;
    font-variant-numeric:tabular-nums; text-wrap:balance;
  }
  .board-card-heading > div { min-width:0; display:flex; align-items:baseline; flex-wrap:wrap; gap:4px 10px; }
  .board-card-heading small { white-space:nowrap; }
  .board-card-heading .card-task-date { flex-basis:100%; white-space:normal; }
  .board-card .card-facts { flex:1; margin:14px 0 0; gap:12px 16px; }
  .card-facts > div { min-width:0; }
  .card-facts > div:last-child:nth-child(odd) { grid-column:1 / -1; }
  .card-facts small { display:block; text-wrap:pretty; }

  .board-card-heading h2 { margin:0 0 2px; overflow-wrap:anywhere; font-size:18px; line-height:1.45; }
  .board-card-heading :deep(.metadata-link) { flex:none; }
  .card-facts { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); }
  .card-facts dt { color:var(--app-text-secondary); font-size:15.5px; line-height:1.5; }
  .card-facts dd { margin:3px 0 0; overflow-wrap:anywhere; font-size:16.5px; }
  .board-card-actions { margin-top:14px; padding-top:10px; border-top:1px solid var(--app-border); }
}
@container inspection-board (max-width: 930px) {
  .board-toolbar .task-search, .board-toolbar .task-search:has(input[aria-label="上传人工号"]) {
    flex-basis:100%; max-width:none; margin:0;
  }
  .board-cards { grid-template-columns:minmax(0,1fr); }
  .card-facts { grid-template-columns:repeat(3,minmax(0,1fr)); }
  .card-facts > div:last-child:nth-child(odd) { grid-column:auto; }
}
@container inspection-board (680px < width <= 930px) {
  .upload-facts { grid-template-columns:repeat(6,minmax(0,1fr)); }
  .upload-facts > div:nth-child(-n+2) { grid-column:span 3; display:flex; align-items:baseline; flex-wrap:wrap; gap:4px 12px; }
  .upload-facts > div:nth-child(n+3) { grid-column:span 2; }
  .upload-facts > div:nth-child(4):last-child { grid-column:span 3; }
  .upload-facts > div:nth-child(3):nth-last-child(2) { grid-column:span 3; }
}
@container inspection-board (max-width: 680px) {
  .card-facts { grid-template-columns:repeat(2,minmax(0,1fr)); }
}
@container inspection-board (max-width: 400px) {
  .card-facts { grid-template-columns:minmax(0,1fr); }
}
@container inspection-board (max-width: 560px) {
  .board-flow :deep(.flow-steps) { grid-template-columns:repeat(2,minmax(0,1fr)); }
  .board-toolbar { padding:9px 11px; gap:6px; }
  .task-search,.task-search:has(input[aria-label="上传人工号"]) { flex-basis:100%; margin:0; }
  .task-search:has(input[aria-label="上传人工号"]) { flex-wrap:wrap; }
  .task-search:has(input[aria-label="上传人工号"]) :deep(.el-input) { flex:1 1 112px; }
  .upload-navigation { padding-inline:11px; }
  .board-cards { grid-template-columns:minmax(0,1fr); padding:9px; }
  .board-card { padding-inline:12px; }
  .board-panel footer { padding-inline:11px; }
}
@media (pointer:coarse), (max-width:600px) {
  .board-heading .el-button,.board-heading a,.task-search :deep(.el-button),.task-search :deep(.el-input__wrapper),.phases button {
    min-height:44px;
  }
  .task-search :deep(input),.colleague-search :deep(input) { font-size:16px; }
  .board-card-heading :deep(.metadata-link) { min-height:44px; }
}
</style>
