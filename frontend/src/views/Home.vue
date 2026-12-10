<template>
  <div class="home-page">
    <div role="status" class="dashboard-refresh-note">
      <AppIcon name="Clock" :size="14" />
      <span v-if="refreshing || pageLoading">正在刷新…</span>
      <span v-else-if="lastUpdated">最近更新 {{ lastUpdated }}</span>
      <span v-else>等待更新</span>
      <el-button text size="small" :loading="refreshing || pageLoading" @click="refreshAll">
        <el-icon><Refresh /></el-icon>
        刷新
      </el-button>
      <el-alert v-if="failedSections.length" type="warning" :closable="false"
        :title="`未更新：${failedSections.join('、')}。显示上次数据或“—”。`" />
    </div>
    <header class="dashboard-hero">
      <div>
        <h1>{{ isSupervisor ? '企业质量工作台' : employeeTitle }}</h1>
      </div>
      <nav v-if="isSupervisor" class="shared-directories" aria-label="公共资料">
        <router-link to="/employees"><AppIcon name="User" :size="17" />人员目录</router-link>
        <router-link to="/devices"><AppIcon name="Monitor" :size="17" />设备目录</router-link>
        <router-link to="/models"><AppIcon name="Cpu" :size="17" />检测模型</router-link>
      </nav>
      <div v-else class="employee-heading-actions">
        <router-link class="employee-profile" to="/personal-profile" :aria-label="'个人信息 · ' + (userStore.identity?.employeeName || '') + ' ' + userStore.username"><AppIcon name="User" :size="16" />{{ userStore.identity?.employeeName || '个人信息' }}</router-link>
        <router-link v-if="canUpload" class="employee-upload" to="/upload"><AppIcon name="Upload" :size="17" />上传图片文件夹</router-link>
      </div>
    </header>
    <EmployeeWorkdesk v-if="!isSupervisor" :queues="inboxQueues" :usage="employeeUsage" :can-upload="canUpload" :username="userStore.username" @retry="readInboxGroup" />
    <section v-else class="action-deck" aria-label="工作台快捷入口">
      <button type="button" class="focus-action" :disabled="pageLoading" @click="focusApplications">
        <span class="focus-stat">待审批上传数<span><strong>{{ formatNumber(pendingUploadTotal) }}</strong>项</span></span>
        <span class="focus-cta">待审批上传<AppIcon name="ArrowRight" :size="16" /></span>
      </button>
      <div class="work-entry">
        <InspectionFlowNav overview />
        <div class="work-tools shared-directories">
          <router-link to="/inspection/history"><AppIcon name="Picture" :size="17" />检测记录</router-link>
          <router-link to="/operations/audit"><AppIcon name="Document" :size="17" />系统审计日志</router-link>
          <router-link to="/quality/reports"><AppIcon name="DocumentChecked" :size="17" />检测报告</router-link>
          <router-link to="/inspection/workbench"><AppIcon name="Operation" :size="17" />图片检测</router-link>
        </div>
      </div>
    </section>
    <template v-if="pageLoading"><div class="skeleton dashboard-loading-strip" role="status" aria-label="正在读取工作台数据"></div></template>
    <template v-else>
    <div v-if="isSupervisor" class="dashboard-overview" :class="{ 'with-history': historicalSummary, 'single-panel': !historicalSummary }">
      <section v-if="isSupervisor" ref="taskPanel" class="quality-overview" tabindex="-1" aria-labelledby="quality-overview-title" :aria-busy="applicationsLoading">
        <header>
          <div class="quality-heading">
            <span class="quality-heading-icon"><AppIcon name="DocumentChecked" :size="21" /></span>
            <div><h2 id="quality-overview-title">待审批上传</h2></div>
          </div>
          <div class="application-row-actions">
            <router-link :to="{path:'/inspection/uploads/dispatch',query:{review:'1'}}">查看全部</router-link>
          </div>
        </header>
        <el-alert v-if="applicationsError" :title="applicationsError" type="warning" :closable="false"/>
        <p v-else-if="pendingUploadTotal === null" role="status">正在读取待审批上传…</p>
        <div v-else-if="!pendingUploadTotal" class="queue-empty">
          <AppIcon name="CircleCheck" :size="22" /><strong>当前没有待审批的上传批次</strong>
        </div>
        <ul v-else class="application-list" aria-label="待审批的上传批次">
          <li v-for="row in pendingUploads" :key="row.taskId" data-status="PENDING">
            <div>
              <strong>{{ row.creatorName || row.creator }}（{{ row.creator }}）</strong>
              <small>待审批 · {{ row.totalImages }} 张图片</small>
              <small>{{ row.folder }}</small>
            </div>
            <router-link :to="{path:'/inspection/uploads/dispatch',query:{review:'1',keyword:row.uploadNumber || row.taskNumber || row.taskId}}">处理审批</router-link>
          </li>
        </ul>
        <router-link v-if="pendingUploadTotal > pendingUploads.length" :to="{path:'/inspection/uploads/dispatch',query:{review:'1'}}">查看全部 {{ pendingUploadTotal }} 条待审批上传</router-link>
      </section>
      <HistoricalDetectionOverview v-if="historicalSummary && isSupervisor" :summary="historicalSummary" />
    </div>

    <div v-if="!isSupervisor" class="employee-progress">
      <section class="workflow-summary app-panel">
        <h2>我的工作单元</h2>
        <DashboardStageCounts v-if="workUnitSummary" :summary="workUnitSummary" type="work" />
        <p v-else role="status">{{ failedSections.includes('工作单元') ? '工作单元暂不可读取。' : '正在读取工作单元…' }}</p>
        <p v-if="workUnitSummary && failedSections.includes('工作单元')" role="status">本次刷新失败，显示上次统计。</p>
        <details class="duplicate-detail">
          <summary>重复图片复查<span>{{ knownCount(duplicateSummary?.activeCount)?.toLocaleString('zh-CN') ?? '—' }} 项未完成</span></summary>
          <p v-if="duplicateSummary?.activeCount === 0">暂无未完成的复查任务。</p>
          <DashboardStageCounts v-else-if="duplicateSummary" :summary="duplicateSummary" type="duplicate" />
          <p v-else>复查任务数据尚未加载成功。</p>
          <p v-if="duplicateSummary && failedSections.includes('复查任务')" role="status">本次刷新失败，显示上次统计。</p>
        </details>
      </section>
      <CollaborationTodos ref="employeeTodosRef" :show-refresh="false" />
    </div>

    <!-- ── 图表 + 摘要区（主管端展示企业全局分析，员工端聚焦个人待办与快捷入口） ── -->
    <section v-if="isSupervisor" class="content-grid">
      <!-- 检测量统计：按时间 / 按模型统一切换 (左侧宽) -->
      <el-card class="chart-card-wide">
        <template #header>
          <div class="panel-header">
            <div>
              <h3 ref="trendHeading" tabindex="-1" class="app-panel-title">检测量统计</h3>
            </div>
            <div class="volume-header-controls">
              <div class="volume-dim-switch" role="tablist" aria-label="检测量统计维度">
                <button type="button" role="tab" :aria-selected="volumeDimension === 'time'" :class="{ active: volumeDimension === 'time' }" @click="volumeDimension = 'time'">按时间</button>
                <button type="button" role="tab" :aria-selected="volumeDimension === 'model'" :class="{ active: volumeDimension === 'model' }" @click="volumeDimension = 'model'">按模型</button>
              </div>
              <el-radio-group v-if="volumeDimension === 'time'" v-model="detectionTimeRange" size="small" aria-label="检测趋势统计范围">
                <el-radio-button label="week">近 7 天</el-radio-button>
                <el-radio-button label="month">近 12 个月</el-radio-button>
                <el-radio-button label="year">全部年份</el-radio-button>
              </el-radio-group>
            </div>
          </div>
        </template>
        <div v-show="volumeDimension === 'time'" class="volume-panel-pane">
          <el-radio-group v-model="trendMetric" size="small" aria-label="检测趋势统计指标" class="trend-metric">
            <el-radio-button value="total">任务图片</el-radio-button>
            <el-radio-button value="targets">目标分布</el-radio-button>
          </el-radio-group>
          <div ref="detectionTrendChartRef" class="chart" role="img" :aria-label="`${trendScopeLabel}检测趋势：${trendMetric === 'targets' ? '各类已记录目标数' : '任务图片数'}`" :aria-busy="trendLoading"></div>
          <ChartDataDetails title="查看趋势数据" :columns="trendColumns" :rows="chartReadouts.trend.rows" :scope="chartReadouts.trend.scope || trendScopeLabel" :loaded="chartReadouts.trend.loaded" :loading="trendLoading" :read-error="failedSections.includes('检测趋势')?'趋势统计暂不可读取。':''" />
        </div>
        <div v-show="volumeDimension === 'model'" class="volume-panel-pane">
          <CollectionEmptyState v-if="!modelStats.length" :loading="modelStatsLoading" :error="failedSections.includes('模型') ? '模型使用量暂不可读取，请重新读取。' : ''" empty-title="暂无模型使用记录" empty-description="完成检测任务后，这里会显示各模型的累计使用量。" @retry="fetchModelStats" />
          <p v-else-if="failedSections.includes('模型')" class="dashboard-data-note" role="status">本次读取失败，保留上次模型统计，请刷新核对。</p>
          <ModelUsageOverview v-if="modelStats.length" :models="modelStats" />
        </div>
      </el-card>

      <!-- 复检修正统计 (右侧窄) -->
      <el-card class="chart-card-narrow review-correction-dashboard-card">
        <template #header>
          <div class="panel-header">
            <div>
              <h3 class="app-panel-title">复检修正统计</h3>
            </div>
            <router-link class="correction-panel-link" :to="{ path: '/inspection/history', query: { reviewStage: 'DONE' } }">
              已复检记录<AppIcon name="ArrowRight" :size="14" />
            </router-link>
          </div>
        </template>
        <CollectionEmptyState
          v-if="!hasDashboardReviewCorrections"
          :loading="reviewCorrectionLoading"
          :error="failedSections.includes('复检修正') ? '复检修正统计暂不可读取，请重新读取。' : ''"
          empty-title="暂无复检修正记录"
          empty-description="在复检中调整标注类别（如弯曲 → 形变）并保存后，这里会自动汇总数量。"
          @retry="fetchReviewCorrectionStats"
        />
        <div v-else class="dashboard-corrections-body">
          <p v-if="failedSections.includes('复检修正')" class="dashboard-data-note" role="status">本次读取失败，保留上次统计，请刷新核对。</p>
          <dl class="dashboard-correction-kpis">
            <div class="kpi-primary">
              <dt>类别修正</dt>
              <dd>{{ formatNumber(reviewCorrectionStats.labelChangedCount) }}<small>处</small></dd>
            </div>
            <div>
              <dt>修正图片</dt>
              <dd>{{ formatNumber(reviewCorrectionStats.editedImageCount) }}<small>张</small></dd>
            </div>
            <div>
              <dt>涉及任务</dt>
              <dd>{{ formatNumber(reviewCorrectionStats.editedTaskCount) }}<small>个</small></dd>
            </div>
          </dl>

          <div v-if="dashboardTransitionRows.length" class="dashboard-transition-section">
            <div class="dashboard-transition-header">
              <h4 class="dashboard-transition-heading">类别修正明细</h4>
              <button
                v-if="dashboardTransitionRows.length > 5"
                type="button"
                class="dashboard-transition-toggle"
                @click="showAllTransitions = !showAllTransitions"
              >
                {{ showAllTransitions ? '收起' : `查看全部 (${dashboardTransitionRows.length})` }}
              </button>
            </div>
            <ul class="dashboard-transition-list" :class="{ 'is-expanded': showAllTransitions }" aria-label="模型识别到人工修正的类别数量排行">
              <li v-for="row in visibleDashboardTransitionRows" :key="row.key" class="dashboard-transition-row">
                <div class="transition-row-top">
                  <span class="transition-pair">
                    <span class="transition-from">{{ row.fromName }}</span>
                    <span class="transition-arrow" aria-hidden="true">→</span>
                    <span class="transition-to">{{ row.toName }}</span>
                  </span>
                  <strong class="transition-count">{{ formatNumber(row.count) }} 处</strong>
                </div>
                <span class="transition-meter" aria-hidden="true"><i :style="{ width: row.width }" /></span>
              </li>
            </ul>
          </div>

          <div v-if="dashboardExtraSummary.length" class="dashboard-extra-grid">
            <div
              v-for="group in dashboardExtraSummary"
              :key="group.key"
              class="extra-summary-cell"
              :class="'kind-' + group.kind"
            >
              <div class="extra-summary-head">
                <span class="extra-summary-label">{{ group.label }}</span>
                <strong class="extra-summary-value">{{ formatNumber(group.total) }}<small>处</small></strong>
              </div>
              <p v-if="group.detail" class="extra-summary-detail" :title="group.fullDetail">{{ group.detail }}</p>
            </div>
          </div>
        </div>
      </el-card>

      <!-- 城市采集量 (左半) -->
      <el-card class="chart-card-half">
        <template #header>
          <div class="panel-header">
            <div>
              <h3 class="app-panel-title">城市图片采集量</h3>
              <p v-if="chartReadouts.region.unassignedTasks" class="app-panel-subtitle">城市待确认 {{ chartReadouts.region.unassignedImages.toLocaleString('zh-CN') }} 张（{{ chartReadouts.region.unassignedTasks }} 个任务）</p>
            </div>
          </div>
        </template>
        <div ref="regionChartRef" class="chart" role="img" aria-label="登记城市的累计任务图片数与任务数"></div>
        <ChartDataDetails title="查看城市数据" :columns="regionColumns" :rows="chartReadouts.region.rows" scope="批量采集任务（含单张图片）· 按登记城市" :loaded="chartReadouts.region.loaded" :loading="refreshing" :read-error="failedSections.includes('城市采集')?'城市统计暂不可读取。':''" />
      </el-card>

      <!-- 检测结果分布 (右半) -->
      <el-card class="chart-card-half">
        <template #header>
          <div class="panel-header">
            <div>
              <h3 class="app-panel-title">检测结果分布</h3>
            </div>
          </div>
        </template>
        <div ref="detectionDistributionChartRef" class="chart" role="img" aria-label="六类检测目标与对应三类维修类别累计分布"></div>
        <div v-if="chartReadouts.distribution.maintenance.length" class="distribution-maintenance-strip" aria-label="对应三类维修类别汇总">
          <div v-for="group in chartReadouts.distribution.maintenance" :key="group.code" class="dist-maint-item" :data-action="group.code">
            <div class="dist-maint-head">
              <span class="dist-maint-dot" :style="{ background: group.color }" aria-hidden="true"></span>
              <span class="dist-maint-title">{{ group.actionLabel }}</span>
              <span class="dist-maint-pct">{{ group.percentText }}</span>
            </div>
            <div class="dist-maint-count">{{ formatNumber(group.count) }} <small>个</small></div>
            <div class="dist-maint-cats">{{ group.categoriesText }}</div>
          </div>
        </div>
        <ChartDataDetails title="查看分类与维修数据" :columns="targetColumns" :rows="chartReadouts.distribution.rows" scope="企业累计完成任务（含部分失败），按检测目标与对应维修类别汇总" :loaded="chartReadouts.distribution.loaded" :loading="refreshing" :read-error="failedSections.includes('检测分布')?'分类统计暂不可读取。':''" />
      </el-card>

      <!-- 设备状态分布 -->
      <el-card class="chart-card-quarter">
        <template #header>
          <div class="panel-header">
            <div>
              <h3 class="app-panel-title">设备状态分布</h3>
            </div>
          </div>
        </template>
        <div ref="deviceStatusChartRef" class="chart" role="img" aria-label="登记设备的当前状态分布"></div>
        <ChartDataDetails title="查看设备状态数" :columns="deviceColumns" :rows="deviceStatusRows" scope="全部登记设备的当前业务状态，不表示实时在线心跳" :loaded="deviceStatusRows.every(row=>row.count!==null)" :loading="refreshing" :read-error="failedSections.includes('设备')?'设备统计暂不可读取。':''" />
      </el-card>

      <!-- 人员状态分布 -->
      <el-card class="chart-card-quarter">
        <template #header>
          <div class="panel-header">
            <div>
              <h3 class="app-panel-title">人员状态分布</h3>
            </div>
          </div>
        </template>
        <div ref="employeeStatusChartRef" class="chart" role="img" aria-label="登记人员的当前状态分布"></div>
        <ChartDataDetails title="查看人员状态数" :columns="employeeColumns" :rows="employeeStatusRows" scope="全部登记人员的当前在岗状态" :loaded="employeeStatusRows.every(row=>row.count!==null)" :loading="refreshing" :read-error="failedSections.includes('人员')?'人员统计暂不可读取。':''" />
      </el-card>

      <!-- 采集设备领用情况 -->
      <el-card class="chart-card-quarter">
        <template #header>
          <div class="panel-header">
            <div>
              <h3 class="app-panel-title">采集设备领用情况</h3>
            </div>
          </div>
        </template>
        <div class="summary-list">
          <router-link v-for="item in deviceAllocationRows" :key="item.key" class="summary-item interactive" to="/devices">
            <div class="sm-left">
              <div class="sm-icon" :class="`sm-icon-${item.tone}`">
                <el-icon><Monitor /></el-icon>
              </div>
              <div>
                <div class="summary-name">{{ item.label }}</div>
                <div class="summary-meta">{{ item.desc }}</div>
              </div>
            </div>
            <div class="sm-value-block">
              <div class="summary-value">{{ formatNumber(item.value) }} <small>台</small></div>
              <div v-if="ratio(item.value, totalDevices) !== null" class="sm-bar-track" aria-hidden="true">
                <div class="sm-bar-fill" :class="`sm-bar-${item.tone}`"
                  :style="{ width: ratio(item.value, totalDevices) + '%' }"></div>
              </div>
            </div>
            <el-icon class="sm-arrow"><ArrowRight /></el-icon>
          </router-link>
        </div>
      </el-card>

      <!-- 人员类型概览 -->
      <el-card class="chart-card-quarter">
        <template #header>
          <div class="panel-header">
            <div>
              <h3 class="app-panel-title">人员类型概览</h3>
            </div>
          </div>
        </template>
        <div class="summary-list">
          <router-link v-for="item in employeeTypeItems" :key="item.key" class="summary-item interactive" to="/employees">
            <div class="sm-left">
              <div class="sm-icon" :class="`sm-icon-${item.tone}`">
                <el-icon><User /></el-icon>
              </div>
              <div>
                <div class="summary-name">{{ item.label }}</div>
                <div class="summary-meta">{{ item.desc }}</div>
              </div>
            </div>
            <div class="sm-value-block">
              <div class="summary-value">{{ formatNumber(item.value) }} <small>人</small></div>
              <div v-if="ratio(item.value, totalEmployees) !== null" class="sm-bar-track" aria-hidden="true">
                <div class="sm-bar-fill" :class="`sm-bar-${item.tone}`"
                  :style="{ width: ratio(item.value, totalEmployees) + '%' }"></div>
              </div>
            </div>
            <el-icon class="sm-arrow"><ArrowRight /></el-icon>
          </router-link>
        </div>
      </el-card>

    </section>
    <section v-if="!isSupervisor" class="employee-reference" aria-label="企业资料">
      <nav class="employee-shortcuts app-panel" aria-labelledby="employee-shortcuts-title">
        <h2 id="employee-shortcuts-title">常用入口</h2>
        <div class="shared-directories">
          <router-link to="/operations/audit"><AppIcon name="Document" :size="17" />系统审计日志</router-link>
          <router-link to="/employees"><AppIcon name="User" :size="17" />人员目录</router-link>
          <router-link to="/devices"><AppIcon name="Monitor" :size="17" />设备目录</router-link>
          <router-link to="/models"><AppIcon name="Cpu" :size="17" />检测模型</router-link>
        </div>
      </nav>
      <details v-if="historicalSummary" class="employee-history-summary app-panel">
        <summary>企业历史检测数据<AppIcon name="ArrowRight" :size="16" class="summary-chevron" /></summary>
        <HistoricalDetectionOverview :summary="historicalSummary" />
      </details>
    </section>
    </template>
  </div>
</template>

<script setup>
import { ElMessage } from 'element-plus'
import EmployeeWorkdesk from '@/components/EmployeeWorkdesk.vue'
import { useAccountOperationScope } from '@/composables/useAccountOperationScope'
import InspectionFlowNav from '@/components/InspectionFlowNav.vue'
import CollaborationTodos from '../components/CollaborationTodos.vue'
import { useResourceChanges } from '../composables/useResourceChanges'
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useUserStore } from '../stores/user'
import {beijingDateTime} from '@/utils/beijingTime'
import { knownCount } from '@/utils/countPresentation'
import { readModelInsights } from '@/utils/modelQuotaInsights'
import CollectionEmptyState from '@/components/CollectionEmptyState.vue'
import DashboardStageCounts from '@/components/DashboardStageCounts.vue'
import ChartDataDetails from '@/components/ChartDataDetails.vue'
import HistoricalDetectionOverview from '@/components/HistoricalDetectionOverview.vue'
import ModelUsageOverview from '@/components/ModelUsageOverview.vue'
import { detectionTrendRows, TREND_TARGETS } from '@/utils/dashboardTrend'
import { maintenanceActionForCategory, summarizeMaintenanceDistribution } from '@/utils/modelMaintenance'
import * as echarts from 'echarts'
import {
  User, Monitor,
  DataAnalysis, Refresh, ArrowRight
} from '@element-plus/icons-vue'
import { captureAccountRequest } from '../api/request'
const request=captureAccountRequest()
import { formatReviewCorrectionItems, hasReviewCorrections } from '../utils/reviewCorrections'
import { getWorkUnitSummary, getDuplicateSummary } from '../api/dashboard'

const userStore = useUserStore()

const pageLoading = ref(true)
const workUnitSummary = ref(null)
const duplicateSummary = ref(null)
async function fetchDuplicateSummary() {
  try {
    const response = await getDuplicateSummary()
    if (response.data?.code !== 200 || !response.data?.data?.counts) throw new Error('复查任务统计异常')
    duplicateSummary.value = response.data.data
    failedSections.value = failedSections.value.filter(item => item !== '复查任务')
  } catch {
    if (!failedSections.value.includes('复查任务')) failedSections.value.push('复查任务')
  }
}

async function fetchWorkUnitSummary() {
  try {
    const response = await getWorkUnitSummary()
    if (response.data?.code !== 200 || !response.data?.data?.counts) throw new Error('工作单元统计异常')
    workUnitSummary.value = response.data.data
    failedSections.value = failedSections.value.filter(item => item !== '工作单元')
  } catch {
    if (!failedSections.value.includes('工作单元')) failedSections.value.push('工作单元')
  }
}
const refreshing = ref(false)
const lastUpdated = ref('')
const failedSections = ref([])
let refreshTimer
let disposed = false

async function dashboardRequest(section, url, config) {
  try {
    const response = await request.get(url, config)
    if (response.data?.code !== 200 || response.data?.data == null) {
      throw new Error('统计接口返回异常')
    }
    failedSections.value = failedSections.value.filter(item => item !== section)
    return response
  } catch (error) {
    if (!failedSections.value.includes(section)) failedSections.value.push(section)
    throw error
  }
}

function markSectionFailed(section) {
  if (!failedSections.value.includes(section)) failedSections.value.push(section)
}

const totalDetections = ref(null)
const companyDetections = ref(null)
const trendHeading = ref(null)
const completedDetectionHistory = {path:'/inspection/history',query:{completedResults:'1'}}
const companyScope = { scope: 'COMPANY' }
const historicalSummary = ref(null)
const isSupervisor = computed(() => userStore.isAuthenticated && ['SUPERVISOR', 'ADMIN'].includes(userStore.role))
const historicalAccountScope = () => JSON.stringify([userStore.identity?.userId, userStore.username, userStore.role, userStore.isAuthenticated])
watch(historicalAccountScope, () => { historicalSummary.value = null }, { flush: 'sync' })
const totalEmployees = ref(null)
const totalDevices = ref(null)
const volumeDimension = ref('time')
const detectionTimeRange = ref('month')
const trendMetric = ref('total')
const modelStats = ref([])
const modelStatsLoading = ref(false)
const reviewCorrectionStats = ref(null)
const reviewCorrectionLoading = ref(false)
const showAllTransitions = ref(false)
const hasDashboardReviewCorrections = computed(() => hasReviewCorrections(reviewCorrectionStats.value))
const dashboardCorrectionItems = computed(() => formatReviewCorrectionItems(reviewCorrectionStats.value))
const dashboardTransitionRows = computed(() => {
  const rows = dashboardCorrectionItems.value.filter(item => item.kind === 'transition')
  const peak = Math.max(1, ...rows.map(item => Number(item.count) || 0))
  return rows.map(item => ({ ...item, width: `${Math.max(8, Math.round(((Number(item.count) || 0) / peak) * 100))}%` }))
})
const visibleDashboardTransitionRows = computed(() =>
  showAllTransitions.value ? dashboardTransitionRows.value : dashboardTransitionRows.value.slice(0, 5)
)
const dashboardExtraCorrections = computed(() => dashboardCorrectionItems.value.filter(item => item.kind !== 'transition'))
const dashboardExtraSummary = computed(() => {
  const stats = reviewCorrectionStats.value
  if (!stats) return []
  const groups = []
  const removedItems = dashboardExtraCorrections.value.filter(item => item.kind === 'removed')
  const addedItems = dashboardExtraCorrections.value.filter(item => item.kind === 'added')
  const formatSub = items => items.slice(0, 2).map(item => `${item.text.replace(/^(移除|新增)\s*/, '')} ${item.count}`).join(' · ')
  const formatFull = items => items.map(item => `${item.text.replace(/^(移除|新增)\s*/, '')} ${item.count}`).join(' · ')
  const removedTotal = Number(stats.removedCount) || removedItems.reduce((sum, i) => sum + (Number(i.count) || 0), 0)
  const addedTotal = Number(stats.addedCount) || addedItems.reduce((sum, i) => sum + (Number(i.count) || 0), 0)
  const boxTotal = Number(stats.boxAdjustedCount) || 0
  if (removedTotal > 0) {
    groups.push({ key: 'removed', kind: 'removed', label: '移除误检', total: removedTotal, detail: formatSub(removedItems), fullDetail: formatFull(removedItems) })
  }
  if (addedTotal > 0) {
    groups.push({ key: 'added', kind: 'added', label: '新增漏检', total: addedTotal, detail: formatSub(addedItems), fullDetail: formatFull(addedItems) })
  }
  if (boxTotal > 0) {
    groups.push({ key: 'box', kind: 'box', label: '仅调框位置', total: boxTotal, detail: '边界微调', fullDetail: '仅调整标注框位置或尺寸' })
  }
  return groups
})
const trendLoading = ref(false)
const trendScopeLabel = computed(() => ({ week: '近 7 天，按日', month: '近 12 个月，按月', year: '全部年份，按年' })[detectionTimeRange.value])
let trendRequestGeneration = 0
let renderedTrendRange = null

const deviceStatus = reactive({
  inUse: null, offline: null, maintenance: null, fault: null, unused: null
})

// Reading alternatives use the same validated values as the charts, without another request.
const chartReadouts=reactive({trend:{rows:[],loaded:false,scope:''},region:{rows:[],loaded:false},distribution:{rows:[],maintenance:[],loaded:false}})
const trendColumns=[{key:'period',label:'统计分组'},{key:'coverage',label:'任务记录'},{key:'classificationCoverage',label:'分类覆盖'},...Object.entries({total:'图片数（张）',normal:'正常目标（个）',bent:'弯曲目标（个）',deformed:'形变目标（个）',rusty:'锈蚀目标（个）',missing:'缺失目标（个）',compromised:'结构损伤目标（个）'}).map(([key,label])=>({key,label,numeric:true}))]
const regionColumns=[{key:'label',label:'登记城市'},{key:'images',label:'图片数（张）',numeric:true},{key:'tasks',label:'任务数（个）',numeric:true}]
const targetColumns=[{key:'label',label:'检测类别'},{key:'maintenance',label:'对应维修类别'},{key:'count',label:'目标数（个）',numeric:true}]
const deviceColumns=[{key:'label',label:'设备业务状态'},{key:'count',label:'设备数（台）',numeric:true}]
const employeeColumns=[{key:'label',label:'人员状态'},{key:'count',label:'人数（人）',numeric:true}]
const deviceStatusRows=computed(()=>Object.entries({inUse:'使用中',offline:'离线',maintenance:'维护中',fault:'故障',unused:'正常 / 未使用'}).map(([key,label])=>({label,count:deviceStatus[key]})))

const employeeStatus = reactive({
  active: null, vacation: null, resigned: null,
  detection: null, collection: null, maintenance: null, supervisor: null
})
const employeeStatusRows=computed(()=>Object.entries({active:'在岗',vacation:'休假',resigned:'离职'}).map(([key,label])=>({label,count:employeeStatus[key]})))

const detectionTrendChartRef = ref(null)
const detectionDistributionChartRef = ref(null)
const deviceStatusChartRef = ref(null)
const employeeStatusChartRef = ref(null)
const regionChartRef = ref(null)

const charts = {
  detectionTrend: null,
  detectionDistribution: null,
  deviceStatus: null,
  employeeStatus: null,
  region: null
}
let chartObserver

const chartMotionPreference = window.matchMedia('(prefers-reduced-motion: reduce)')
function chartMotionOptions() {
  return { animation: !chartMotionPreference.matches, animationDuration: 200, animationDurationUpdate: 200 }
}
function updateChartMotion() {
  Object.values(charts).forEach(chart => chart && chart.setOption(chartMotionOptions()))
}

const DETECTION_CATEGORY_LABELS = {
  Normal: '正常', Bent: '弯曲', Deformed: '形变',
  Rusty: '锈蚀', Missing: '缺失', Compromised: '结构损伤'
}

// ── 计算属性 ──

const allocation = reactive({ assigned: null, collectionAssigned: null, maintenanceAssigned: null, unassigned: null })
const deviceAllocationRows = computed(() => [
  { key: 'collection', label: '采集领用', desc: '采集人员领用中', value: allocation.collectionAssigned, tone: 'cyan' },
  { key: 'maintenance', label: '维修领用', desc: '维修人员领用中', value: allocation.maintenanceAssigned, tone: 'amber' },
  { key: 'unassigned', label: '未分配', desc: '待领用 / 闲置可用', value: allocation.unassigned, tone: 'indigo' }
])

const employeeTypeItems = computed(() => [
  { key: 'detection', label: '检测人员', value: employeeStatus.detection, desc: '负责检测任务执行', tone: 'steel' },
  { key: 'collection', label: '采集人员', value: employeeStatus.collection, desc: '负责图像采集与上传', tone: 'blue' },
  { key: 'maintenance', label: '维修人员', value: employeeStatus.maintenance, desc: '负责设备维护和异常处理', tone: 'amber' },
  { key: 'supervisor', label: '主管', value: employeeStatus.supervisor, desc: '负责审核调度与全局管理', tone: 'indigo' }
])

// ── 生命周期 ──

watch(volumeDimension, mode => {
  if (mode === 'time') nextTick(() => charts.detectionTrend?.resize())
})
watch(detectionTimeRange, () => updateDetectionTrendChart())
watch(trendMetric, () => renderDetectionTrend())

onMounted(async () => {
  chartMotionPreference.addEventListener('change', updateChartMotion)
  await refreshAll()
  if (disposed) return
  await initCharts()
  if (disposed) return
  chartObserver = new ResizeObserver(entries => {
    for (const entry of entries) echarts.getInstanceByDom(entry.target)?.resize()
  })
  Object.values(charts).forEach(chart => { if (chart) chartObserver.observe(chart.getDom()) })
  refreshTimer = window.setInterval(() => {
    if (!document.hidden) refreshAll()
  }, 30000)
})

onBeforeUnmount(() => {
  disposed = true
  chartMotionPreference.removeEventListener('change', updateChartMotion)
  window.clearInterval(refreshTimer)
  chartObserver?.disconnect()
  Object.values(charts).forEach(c => c && c.dispose())
})

// ── 数据获取 ──

const taskPanel=ref(null)
const employeeTodosRef=ref(null)
const applicationsLoading=ref(false), applicationsError=ref('')
const pendingUploads=ref([]),pendingUploadTotal=ref(null)
let applicationRead=0
function focusApplications() {
  taskPanel.value?.focus({preventScroll:true})
  taskPanel.value?.scrollIntoView({block:'start'})
}
async function loadApplications() {
  if(!isSupervisor.value)return
  const read=++applicationRead
  applicationsLoading.value=true
  try {
    const uploads=await request.get('/api/detection/board/uploads',{params:{scope:'team',approvalStatus:'PENDING',page:1,size:5}})
    if(uploads.data?.code!==200 || !Array.isArray(uploads.data.data?.items))throw Error()
    if(disposed || read!==applicationRead)return
    pendingUploads.value=uploads.data.data.items
    pendingUploadTotal.value=uploads.data.data.total
    applicationsError.value=''
  } catch {
    if(!disposed && read===applicationRead){
      pendingUploads.value=[]
      pendingUploadTotal.value=null
      applicationsError.value='待审批上传暂不可读取，请点击上方刷新重试。'
    }
  } finally {
    if(!disposed && read===applicationRead)applicationsLoading.value=false
  }
}

const canUpload = computed(() => userStore.identity?.employeeType === 'DETECTION')
const employeeTitle = computed(() => ({DETECTION:'我的检测工作台', COLLECTION:'我的采集工作台', MAINTENANCE:'我的维修工作台'})[userStore.identity?.employeeType] || '我的工作台')
const emptyQueue = () => ({ total:null, items:[], error:false })
const inboxQueues = reactive({ detection:emptyQueue(), verification:emptyQueue() })
const employeeUsage = ref({report:null, error:false})
const inboxScope = useAccountOperationScope(() => {
  employeeUsage.value = {report:null, error:false}
  inboxQueues.detection = emptyQueue()
  inboxQueues.verification = emptyQueue()
})
const inboxReads = { detection:inboxScope.channel(), verification:inboxScope.channel() }
const usageRead = inboxScope.channel()
async function readEmployeeUsage() {
  const token = usageRead.begin()
  try {
    const response = await request.get('/api/agent/model-quotas/analytics', {params:{scope:'mine',days:7}, signal:token.signal})
    if (response.data?.code !== 200) throw new Error('个人用量读取失败')
    const report = readModelInsights(response.data.data, 'mine', 7)
    if (usageRead.current(token)) employeeUsage.value = {report, error:false}
  } catch {
    if (usageRead.current(token)) employeeUsage.value = {report:null, error:true}
  }
}
async function readInboxGroup(kind) {
  const channel = inboxReads[kind], token = channel.begin()
  try {
    const response = await request.get('/api/detection/board', { params:{ inbox:true, inboxKind:kind, size:3 }, signal:token.signal })
    const result = response.data?.data, total = knownCount(result?.total)
    if (response.data?.code !== 200 || total === null || !Array.isArray(result.items) ||
        result.items.length !== Math.min(3,total) || result.items.some(row => !row?.taskId)) throw new Error('任务清单未完整读取')
    if (channel.current(token)) inboxQueues[kind] = {total, items:result.items, error:false}
  } catch {
    if (channel.current(token)) inboxQueues[kind] = {total:null,items:[],error:true}
  }
}
async function refreshAll() {
  if (refreshing.value || disposed) return
  refreshing.value = true
  try {
    const roleReads = isSupervisor.value
      ? [loadApplications(), fetchDeviceData(), fetchEmployeeData(), fetchModelStats(), fetchReviewCorrectionStats()]
      : [readInboxGroup('detection'), readInboxGroup('verification'), readEmployeeUsage(), fetchWorkUnitSummary(), fetchDuplicateSummary(), employeeTodosRef.value?.refresh?.()]
    await Promise.all([...roleReads, fetchDashboardStats()])
    if (!disposed && isSupervisor.value) await updateChartData()
    if (!disposed && !failedSections.value.length && !trendLoading.value && (isSupervisor.value ? charts.region : !inboxQueues.detection.error && !inboxQueues.verification.error)) lastUpdated.value = beijingDateTime()
  } finally {
    pageLoading.value = false
    refreshing.value = false
  }
}

async function initCharts() {
  await nextTick()
  if (disposed) return
  if (!isSupervisor.value) return
  if (detectionTrendChartRef.value) charts.detectionTrend = echarts.init(detectionTrendChartRef.value)
  if (detectionDistributionChartRef.value) charts.detectionDistribution = echarts.init(detectionDistributionChartRef.value)
  if (deviceStatusChartRef.value) charts.deviceStatus = echarts.init(deviceStatusChartRef.value)
  if (employeeStatusChartRef.value) charts.employeeStatus = echarts.init(employeeStatusChartRef.value)
  if (regionChartRef.value) charts.region = echarts.init(regionChartRef.value)
  await updateChartData()
  if (!failedSections.value.length && !trendLoading.value) lastUpdated.value = beijingDateTime()
}

async function updateChartData() {
  updateDeviceStatusChart()
  updateEmployeeStatusChart()
  await Promise.all([updateDetectionTrendChart(), updateDetectionDistributionChart(), updateRegionChart()])
}

async function fetchDashboardStats() {
  const owner = historicalAccountScope()
  try {
    const res = await dashboardRequest('总览', '/api/dashboard/stats')
    const s = res.data?.data || {}
    if (disposed) return
    totalDetections.value = knownCount(s.detectionCount)
    companyDetections.value = knownCount(s.companyDetectionCount)
    if (owner === historicalAccountScope()) historicalSummary.value = userStore.isAuthenticated && s.historicalSummary && typeof s.historicalSummary === 'object' && !Array.isArray(s.historicalSummary) ? s.historicalSummary : null
    if (totalDetections.value === null || companyDetections.value === null) markSectionFailed('总览')
  } catch { /* 保留旧值，统一显示失败提示。 */ }
}

async function fetchDeviceData() {
  try {
    const res = await dashboardRequest('设备', '/api/devices/stats')
    const stats = res.data?.data || {}
    if (disposed) return
    deviceStatus.inUse = knownCount(stats.inUse)
    deviceStatus.offline = knownCount(stats.offline)
    deviceStatus.maintenance = knownCount(stats.maintenance)
    deviceStatus.fault = knownCount(stats.fault) ?? 0
    deviceStatus.unused = knownCount(stats.idle)
    totalDevices.value = knownCount(stats.total)
    allocation.assigned = knownCount(stats.assigned)
    allocation.collectionAssigned = knownCount(stats.collectionAssigned)
    allocation.maintenanceAssigned = knownCount(stats.maintenanceAssigned)
    allocation.unassigned = knownCount(stats.unassigned)
    if ([totalDevices.value, ...Object.values(deviceStatus), ...Object.values(allocation)].some(value => value === null)) markSectionFailed('设备')
  } catch { /* 保留旧值。 */ }
}

async function fetchEmployeeData() {
  try {
    const res = await dashboardRequest('人员', '/api/employees/stats')
    const stats = res.data?.data || {}
    if (disposed) return
    employeeStatus.active = knownCount(stats.active)
    employeeStatus.vacation = knownCount(stats.vacation)
    employeeStatus.resigned = knownCount(stats.resigned)
    employeeStatus.detection = knownCount(stats.detection)
    employeeStatus.collection = knownCount(stats.collection)
    employeeStatus.maintenance = knownCount(stats.maintenance)
    employeeStatus.supervisor = knownCount(stats.supervisor)
    totalEmployees.value = knownCount(stats.total)
    if ([totalEmployees.value, ...Object.values(employeeStatus)].some(value => value === null)) markSectionFailed('人员')
  } catch { /* 保留旧值。 */ }
}

async function fetchModelStats() {
  if (modelStatsLoading.value || disposed) return
  modelStatsLoading.value = true
  try {
    const res = await dashboardRequest('模型', '/api/dashboard/model-stats', { params: companyScope })
    if (disposed) return
    if (!Array.isArray(res.data?.data) || res.data.data.some(item => !item || typeof item.modelName !== 'string' || !item.modelName.trim() || item.modelId == null)) throw new Error('模型统计格式异常')
    modelStats.value = res.data.data
  } catch { if (!disposed) markSectionFailed('模型') }
  finally { if (!disposed) modelStatsLoading.value = false }
}

async function fetchReviewCorrectionStats() {
  if (reviewCorrectionLoading.value || disposed) return
  reviewCorrectionLoading.value = true
  try {
    const res = await dashboardRequest('复检修正', '/api/dashboard/review-correction-stats', { params: companyScope })
    if (disposed) return
    const data = res.data?.data
    if (!data || typeof data !== 'object') throw new Error('复检修正统计格式异常')
    reviewCorrectionStats.value = data
  } catch { if (!disposed) markSectionFailed('复检修正') }
  finally { if (!disposed) reviewCorrectionLoading.value = false }
}

// ── 图表更新 ──

const CHART_COLORS = {
  blue: '#2563eb', steel: '#52749a', amber: '#d97706',
  violet: '#7c3aed', red: '#dc2626', slate: '#94a3b8',
  purple: '#8b5cf6', cyan: '#0891b2', pale: '#cbd5e1'
}

async function updateDetectionTrendChart() {
  if (!charts.detectionTrend) return
  const generation = ++trendRequestGeneration
  const timeRange = detectionTimeRange.value
  trendLoading.value = true
  // Clear the previous range immediately so it cannot appear under a new range label.
  if (renderedTrendRange !== timeRange) {
    charts.detectionTrend.setOption(buildEmptyOption('正在读取所选范围…'), true)
    chartReadouts.trend={rows:[],loaded:false,scope:trendScopeLabel.value}
  }
  try {
    const res = await request.get('/api/statistics/detection-trend', { params: { ...companyScope, timeRange } })
    if (disposed || generation !== trendRequestGeneration) return
    if (res.data?.code !== 200 || !Array.isArray(res.data?.data)) throw new Error('趋势统计格式异常')
    failedSections.value = failedSections.value.filter(item => item !== '检测趋势')
    renderedTrendRange = timeRange
    chartReadouts.trend = { rows: detectionTrendRows(res.data.data, timeRange), loaded: true, scope: trendScopeLabel.value }
    renderDetectionTrend()
  } catch {
    if (!disposed && generation === trendRequestGeneration) {
      markSectionFailed('检测趋势')
      renderedTrendRange = null
      charts.detectionTrend.setOption(buildEmptyOption('趋势加载失败，请刷新重试'), true)
    }
  } finally {
    if (!disposed && generation === trendRequestGeneration) trendLoading.value = false
  }
}

function renderDetectionTrend() {
  if (!charts.detectionTrend || !chartReadouts.trend.loaded || renderedTrendRange !== detectionTimeRange.value) return
  const rows = chartReadouts.trend.rows
  const targetView = trendMetric.value === 'targets'
  const metrics = targetView ? TREND_TARGETS : [['total', '任务图片']]
  const available = rows.some(row => metrics.some(([key]) => row[key] !== null))
  if (!rows.length) {
    charts.detectionTrend.setOption(buildEmptyOption('所选时段没有已完成或部分失败的检测任务'), true)
    return
  }
  const formatAxisK = v => v >= 10000 ? `${(v / 10000).toFixed(v % 10000 === 0 ? 0 : 1)}万` : v >= 1000 ? `${(v / 1000).toFixed(v % 1000 === 0 ? 0 : 1)}k` : String(v)
  charts.detectionTrend.setOption({
    ...chartMotionOptions(),
    color: targetView ? [CHART_COLORS.steel, CHART_COLORS.amber, CHART_COLORS.violet, CHART_COLORS.red, CHART_COLORS.purple, CHART_COLORS.cyan] : [CHART_COLORS.blue],
    title: available ? undefined : { text: targetView ? '所选时段无完整分类记录' : '所选时段没有已完成任务记录',
      left: 'center', top: 'middle', textStyle: { color: '#475569', fontSize: 14, fontWeight: 500 } },
    tooltip: {
      trigger: 'axis',
      backgroundColor: '#fff',
      borderColor: '#e2e8f0',
      borderWidth: 1,
      textStyle: { color: '#0f172a', fontSize: 12.5 },
      extraCssText: 'box-shadow:0 8px 24px rgba(15,23,42,0.10);border-radius:10px;padding:10px 12px;',
      axisPointer: { type: 'shadow', shadowStyle: { color: 'rgba(37,99,235,0.06)' } },
      renderMode: 'richText',
      formatter: params => {
        const row = rows[params[0]?.dataIndex]
        if (!row) return ''
        const lines = metrics.map(([key, label]) => `${label}  ${formatNumber(row[key])}`)
        const coverage = targetView && row.classificationCoverage ? [row.classificationCoverage] : []
        return [row.period, row.coverage, ...coverage, ...lines].join('\n')
      }
    },
    legend: { show: targetView, top: 0, icon: 'roundRect', itemWidth: 10, itemHeight: 10, textStyle: { color: '#475569', fontSize: 12 }, itemGap: 14 },
    grid: { left: 12, right: 16, bottom: 14, top: targetView ? 48 : 34, containLabel: true },
    xAxis: {
      type: 'category', data: rows.map(row => row.period),
      axisLine: { lineStyle: { color: '#e2e8f0' } },
      axisTick: { show: false },
      axisLabel: {
        color: '#64748b', fontSize: 11.5, hideOverlap: true, margin: 10,
        interval: detectionTimeRange.value === 'month' ? 0 : 'auto',
        formatter: (label, index) => detectionTimeRange.value === 'month' && index > 0 && !label.endsWith('-01')
          ? `${Number(label.slice(5))}月` : label
      }
    },
    yAxis: {
      type: 'value', name: targetView ? '目标数' : '图片数', nameTextStyle: { color: '#94a3b8', fontSize: 11.5, padding: [0, 0, 0, 6] }, minInterval: 1,
      splitLine: { lineStyle: { color: '#eef2f6', type: 'dashed' } },
      axisLabel: { color: '#64748b', fontSize: 11.5, formatter: formatAxisK }
    },
    series: metrics.map(([key, label]) => ({
      name: label, type: 'bar', stack: targetView ? 'result' : undefined, barMaxWidth: 28,
      itemStyle: targetView ? { borderRadius: [2, 2, 0, 0] } : {
        borderRadius: [6, 6, 0, 0],
        color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
          { offset: 0, color: '#2563eb' },
          { offset: 1, color: '#60a5fa' }
        ])
      },
      emphasis: { itemStyle: { shadowBlur: 10, shadowColor: 'rgba(37,99,235,0.22)' } },
      data: rows.map(row => row[key])
    }))
  }, true)
}

async function updateDetectionDistributionChart() {
  if (!charts.detectionDistribution) return
  try {
    const res = await dashboardRequest('检测分布', '/api/statistics/detection-distribution', { params: companyScope })
    if (disposed) return
    charts.detectionDistribution.clear()
    const resultMap = { 正常: null, 弯曲: null, 形变: null, 锈蚀: null, 缺失: null, 结构损伤: null }
    const data = res.data?.data
    if (!Array.isArray(data)) throw new Error('分布统计格式异常')
    if (!data.length) { chartReadouts.distribution={rows:[],maintenance:[],loaded:true};charts.detectionDistribution.setOption(buildEmptyOption('暂无分布数据')); return }
    if (data.every(item => item?.count == null)) { chartReadouts.distribution={rows:[],maintenance:[],loaded:false};charts.detectionDistribution.setOption(buildEmptyOption('尚无已记录的分类统计')); return }
    data.forEach(item => {
      const label = DETECTION_CATEGORY_LABELS[item.result] || item.result
      if (Object.hasOwn(resultMap, label)) resultMap[label] = knownCount(item.count)
    })
    if (Object.values(resultMap).some(v => v === null)) throw new Error('分布统计字段不完整')
    const maintenanceGroups = summarizeMaintenanceDistribution(resultMap)
    chartReadouts.distribution = {
      rows: Object.entries(resultMap).map(([label, count]) => ({
        label,
        maintenance: maintenanceActionForCategory(label),
        count
      })),
      maintenance: maintenanceGroups,
      loaded: true
    }
    if (Object.values(resultMap).every(v => v === 0)) {
      chartReadouts.distribution.maintenance = []
      charts.detectionDistribution.setOption(buildEmptyOption('暂无分布数据'))
      return
    }

    const totalTargets = Object.values(resultMap).reduce((s, v) => s + (v || 0), 0) || 1
    const normalRate = ((resultMap.正常 / totalTargets) * 100).toFixed(1) + '%'
    charts.detectionDistribution.setOption({
      ...chartMotionOptions(),
      color: [CHART_COLORS.steel, CHART_COLORS.amber, CHART_COLORS.violet, CHART_COLORS.red, CHART_COLORS.purple, CHART_COLORS.cyan],
      title: {
        text: normalRate, subtext: '正常占比', left: 'center', top: '36.5%',
        textStyle: { fontSize: 17, fontWeight: 700, color: '#0f172a' },
        subtextStyle: { fontSize: 11, color: '#64748b' },
        itemGap: 3
      },
      tooltip: {
        trigger: 'item',
        backgroundColor: '#fff',
        borderColor: '#e2e8f0',
        borderWidth: 1,
        textStyle: { color: '#0f172a', fontSize: 12.5 },
        extraCssText: 'box-shadow:0 8px 24px rgba(15,23,42,0.10);border-radius:10px;padding:8px 12px;',
        renderMode: 'richText',
        formatter: params => {
          if (params.seriesIndex === 0) {
            return `维修类别：${params.name}\n包含：${params.data?.categoriesText || ''}\n目标数：${formatNumber(params.value)}（${params.percent}%）`
          }
          return `检测目标：${params.name}\n对应维修类别：${maintenanceActionForCategory(params.name)}\n目标数：${formatNumber(params.value)}（${params.percent}%）`
        }
      },
      legend: {
        bottom: 0, itemGap: 12, icon: 'circle', itemWidth: 9, itemHeight: 9,
        textStyle: { color: '#475569', fontSize: 12 },
        data: ['正常', '弯曲', '形变', '锈蚀', '缺失', '结构损伤']
      },
      series: [
        {
          name: '维修类别',
          type: 'pie',
          radius: ['30%', '45%'],
          center: ['50%', '43%'],
          label: {
            position: 'inner',
            fontSize: 11,
            fontWeight: 600,
            color: '#fff',
            formatter: params => (params.percent >= 10 ? (params.data?.shortName || params.name) : '')
          },
          labelLine: { show: false },
          itemStyle: { borderRadius: 6, borderColor: '#fff', borderWidth: 2 },
          emphasis: { scaleSize: 4 },
          data: maintenanceGroups.map(group => ({
            name: group.actionLabel,
            shortName: group.label,
            value: group.count,
            categoriesText: group.categoriesText,
            itemStyle: { color: group.color }
          }))
        },
        {
          name: '检测目标',
          type: 'pie',
          radius: ['52%', '68%'],
          center: ['50%', '43%'],
          avoidLabelOverlap: true,
          label: { formatter: '{b}\n{d}%', fontSize: 11.5, color: '#475569' },
          labelLine: { length: 8, length2: 8 },
          itemStyle: { borderRadius: 8, borderColor: '#fff', borderWidth: 2.5 },
          emphasis: { scaleSize: 6, label: { fontSize: 12.5, fontWeight: 'bold' } },
          data: [
            { name: '正常', value: resultMap.正常 },
            { name: '弯曲', value: resultMap.弯曲 },
            { name: '形变', value: resultMap.形变 },
            { name: '锈蚀', value: resultMap.锈蚀 },
            { name: '缺失', value: resultMap.缺失 },
            { name: '结构损伤', value: resultMap.结构损伤 }
          ]
        }
      ]
    })
  } catch { if (!disposed) { markSectionFailed('检测分布'); charts.detectionDistribution.setOption(buildEmptyOption('分布加载失败，请刷新重试'), true) } }
}

function updateDeviceStatusChart() {
  if (!charts.deviceStatus) return
  charts.deviceStatus.clear()
  const counts = Object.values(deviceStatus)
  if (counts.some(value => value === null)) {
    charts.deviceStatus.setOption(buildEmptyOption('设备状态统计尚未完整读取'), true)
    return
  }
  if (counts.every(value => value === 0)) {
    charts.deviceStatus.setOption(buildEmptyOption('暂无已登记的设备状态'), true)
    return
  }
  const deviceItems = [
    { name: '使用中', value: deviceStatus.inUse },
    { name: '正常 / 未使用', value: deviceStatus.unused },
    { name: '维护中', value: deviceStatus.maintenance },
    { name: '故障', value: deviceStatus.fault },
    { name: '离线', value: deviceStatus.offline }
  ]
  const deviceValueMap = Object.fromEntries(deviceItems.map(i => [i.name, i.value]))
  const deviceTotal = deviceItems.reduce((s, i) => s + (i.value || 0), 0)
  charts.deviceStatus.setOption({
    ...chartMotionOptions(),
    color: [CHART_COLORS.blue, CHART_COLORS.pale, CHART_COLORS.amber, '#dc2626', CHART_COLORS.slate],
    title: {
      text: `${deviceTotal}`, subtext: '登记设备(台)', left: 'center', top: '30%',
      textStyle: { fontSize: 20, fontWeight: 700, color: '#0f172a' },
      subtextStyle: { fontSize: 11, color: '#64748b' },
      itemGap: 4
    },
    tooltip: { trigger: 'item', backgroundColor: '#fff', borderColor: '#e2e8f0', textStyle: { color: '#0f172a', fontSize: 12.5 }, extraCssText: 'box-shadow:0 8px 24px rgba(15,23,42,0.10);border-radius:10px;padding:8px 12px;', formatter: '{b}：{c} 台（{d}%）' },
    legend: {
      bottom: 2, itemGap: 10, icon: 'circle', itemWidth: 8, itemHeight: 8,
      textStyle: { color: '#475569', fontSize: 11.5 },
      formatter: name => `${name} ${deviceValueMap[name] ?? 0}台`
    },
    series: [{
      type: 'pie', radius: ['46%', '68%'], center: ['50%', '38%'],
      label: { show: false },
      labelLine: { show: false },
      itemStyle: { borderRadius: 10, borderColor: '#fff', borderWidth: 3 },
      emphasis: { scaleSize: 6 },
      data: deviceItems
    }]
  })
}

function updateEmployeeStatusChart() {
  if (!charts.employeeStatus) return
  charts.employeeStatus.clear()
  const counts = [employeeStatus.active, employeeStatus.vacation, employeeStatus.resigned]
  if (counts.some(value => value === null)) {
    charts.employeeStatus.setOption(buildEmptyOption('人员状态统计尚未完整读取'), true)
    return
  }
  if (counts.every(value => value === 0)) {
    charts.employeeStatus.setOption(buildEmptyOption('暂无已登记的人员状态'), true)
    return
  }
  const empItems = [
    { name: '在岗', value: employeeStatus.active },
    { name: '休假', value: employeeStatus.vacation },
    { name: '离职', value: employeeStatus.resigned }
  ]
  const empTotal = empItems.reduce((s, i) => s + (i.value || 0), 0) || 1
  const empMap = Object.fromEntries(empItems.map(i => [i.name, `${i.value}人 (${((i.value / empTotal) * 100).toFixed(1)}%)`]))
  charts.employeeStatus.setOption({
    ...chartMotionOptions(),
    color: [CHART_COLORS.steel, CHART_COLORS.amber, CHART_COLORS.slate],
    title: {
      text: `${empTotal}`, subtext: '登记人员(人)', left: 'center', top: '30%',
      textStyle: { fontSize: 20, fontWeight: 700, color: '#0f172a' },
      subtextStyle: { fontSize: 11, color: '#64748b' },
      itemGap: 4
    },
    tooltip: { trigger: 'item', backgroundColor: '#fff', borderColor: '#e2e8f0', textStyle: { color: '#0f172a', fontSize: 12.5 }, extraCssText: 'box-shadow:0 8px 24px rgba(15,23,42,0.10);border-radius:10px;padding:8px 12px;', formatter: '{b}：{c} 人（{d}%）' },
    legend: {
      bottom: 2, itemGap: 8, icon: 'circle', itemWidth: 8, itemHeight: 8,
      textStyle: { color: '#475569', fontSize: 11.5 },
      formatter: name => `${name} ${empMap[name] || ''}`
    },
    series: [{
      type: 'pie', radius: ['46%', '68%'], center: ['50%', '38%'],
      label: { show: false },
      labelLine: { show: false },
      itemStyle: { borderRadius: 10, borderColor: '#fff', borderWidth: 3 },
      emphasis: { scaleSize: 6 },
      data: empItems
    }]
  })
}

async function updateRegionChart() {
  if (!charts.region) return
  try {
    const res = await dashboardRequest('城市采集', '/api/dashboard/region-stats', { params: { ...companyScope, includeUnassigned: true } })
    if (disposed) return
    charts.region.clear()
    const summary = res.data?.data
    const data = summary?.regions
    const unassignedImages = knownCount(summary?.unassignedImages)
    const unassignedTasks = knownCount(summary?.unassignedTasks)
    if (!Array.isArray(data) || unassignedImages === null || unassignedTasks === null) throw new Error('城市统计格式异常')
    const regions = data.map(i => i.region)
    const imageCounts = data.map(i => knownCount(i.imageCount))
    const taskCounts = data.map(i => knownCount(i.taskCount))
    if ([...imageCounts, ...taskCounts].some(value => value === null)) throw new Error('城市统计字段不完整')
    chartReadouts.region={rows:data.map((item,index)=>({label:item.region,images:imageCounts[index],tasks:taskCounts[index]})),loaded:true,unassignedImages,unassignedTasks}
    if (!data.length) { charts.region.setOption(buildEmptyOption(unassignedTasks ? '暂无可确认城市的采集记录' : '暂无城市数据')); return }

    const formatCityAxis = v => v >= 10000 ? `${(v / 10000).toFixed(v % 10000 === 0 ? 0 : 1)}万` : v >= 1000 ? `${(v / 1000).toFixed(0)}k` : String(v)
    charts.region.setOption({
      ...chartMotionOptions(),
      color: [CHART_COLORS.cyan, CHART_COLORS.blue],
      tooltip: {
        trigger: 'axis',
        backgroundColor: '#fff',
        borderColor: '#e2e8f0',
        borderWidth: 1,
        textStyle: { color: '#0f172a', fontSize: 12.5 },
        extraCssText: 'box-shadow:0 8px 24px rgba(15,23,42,0.10);border-radius:10px;padding:10px 12px;',
        axisPointer: { type: 'shadow', shadowStyle: { color: 'rgba(8,145,178,0.06)' } }
      },
      legend: { top: 0, icon: 'roundRect', itemWidth: 10, itemHeight: 10, textStyle: { color: '#475569', fontSize: 12 }, itemGap: 16 },
      grid: { left: 16, right: 24, bottom: 26, top: 42, containLabel: true },
      xAxis: {
        type: 'category', data: regions,
        axisLine: { lineStyle: { color: '#e2e8f0' } },
        axisTick: { show: false },
        axisLabel: { color: '#64748b', fontSize: 11.5, interval: 0, rotate: regions.length > 6 ? 28 : 0 }
      },
      yAxis: [
        {
          type: 'value', name: '图片数', nameTextStyle: { color: '#94a3b8', fontSize: 11.5 },
          splitLine: { lineStyle: { color: '#eef2f6', type: 'dashed' } },
          axisLabel: { color: '#64748b', fontSize: 11.5, formatter: formatCityAxis }
        },
        {
          type: 'value', name: '任务数', nameTextStyle: { color: '#94a3b8', fontSize: 11.5 },
          splitLine: { show: false },
          axisLabel: { color: '#64748b', fontSize: 11.5 }
        }
      ],
      series: [
        {
          name: '采集图片数', type: 'bar', barMaxWidth: 26,
          itemStyle: { borderRadius: [6, 6, 0, 0], color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
            { offset: 0, color: '#0891b2' },
            { offset: 1, color: '#67e8f9' }
          ])},
          data: imageCounts
        },
        {
          name: '采集任务数', type: 'line', yAxisIndex: 1,
          smooth: true, symbolSize: 7, symbol: 'circle',
          lineStyle: { width: 2.5, color: CHART_COLORS.blue },
          itemStyle: { color: CHART_COLORS.blue, borderColor: '#fff', borderWidth: 2 },
          data: taskCounts
        }
      ]
    })
  } catch { if (!disposed) { markSectionFailed('城市采集'); chartReadouts.region={rows:[],loaded:false}; charts.region.setOption(buildEmptyOption('城市数据加载失败，请刷新重试'), true) } }
}

function buildEmptyOption(text) {
  return {
    ...chartMotionOptions(),
    title: {
      text, left: 'center', top: 'center',
      textStyle: { color: '#475569', fontSize: 14, fontWeight: 500 }
    }
  }
}

// ── 工具函数 ──

function formatNumber(value) { return knownCount(value)?.toLocaleString('zh-CN') ?? '—' }

function ratio(numerator, denominator) {
  const count = knownCount(numerator)
  const total = knownCount(denominator)
  if (count === null || total === null || total === 0 || count > total) return null
  return (count / total * 100).toFixed(1)
}

useResourceChanges({refresh:()=>refreshAll()})
</script>

<style scoped>
.employee-heading-actions,.employee-heading-actions a { display:flex; align-items:center; gap:8px; flex-wrap:wrap; }
.employee-heading-actions { gap:12px; }
.employee-heading-actions a { min-height:34px; padding:4px 10px; text-decoration:none; font-size:13.5px; border-radius:var(--app-radius-sm); }
.employee-heading-actions .employee-profile { color:var(--app-text-secondary); }
.employee-heading-actions .employee-upload { border:1px solid var(--el-color-primary-light-7); background:var(--app-surface); color:var(--app-primary-active); padding-inline:12px; font-weight:600; }
.employee-heading-actions .employee-upload:hover { border-color:var(--app-primary); background:var(--app-primary-soft); }
.employee-progress { display:grid; grid-template-columns:minmax(0,1fr) minmax(0,1fr); gap:14px; align-items:stretch; }
.employee-progress .workflow-summary h2 { margin:0; font-size:16px; font-weight:650; }
.employee-progress > .collaboration-todos { margin:0; }
.duplicate-detail { margin-top:14px; padding:12px 14px; border:1px solid var(--app-border); border-radius:var(--app-radius-md); background:var(--app-surface-muted); }
.duplicate-detail summary { display:flex; align-items:center; flex-wrap:wrap; gap:4px 10px; cursor:pointer; color:var(--app-text); font-size:14px; font-weight:600; line-height:1.5; }
.duplicate-detail summary span { margin-left:auto; color:var(--app-text-secondary); font-size:13px; font-weight:500; font-variant-numeric:tabular-nums; }
.duplicate-detail[open] summary { margin-bottom:10px; }
.employee-heading-actions a:focus-visible,.duplicate-detail summary:focus-visible { outline:2px solid var(--app-primary); outline-offset:2px; }
@container dashboard (max-width:700px) { .employee-progress {grid-template-columns:1fr} .employee-heading-actions{gap:5px} }

.dashboard-hero { display:flex; align-items:center; justify-content:space-between; gap:14px; }
.dashboard-hero h1 { margin:0; color:var(--app-text); font-size:clamp(20px,1.8vw,24px); font-weight:650; line-height:1.3; letter-spacing:-.02em; }
.shared-directories { display:flex; flex-wrap:wrap; gap:8px; }
.shared-directories a { display:inline-flex; align-items:center; gap:6px; padding:6px 12px; border:1px solid var(--app-border-strong); border-radius:8px; background:white; color:var(--app-text-secondary); font-size:13.5px; }
.shared-directories a:hover, .shared-directories a:focus-visible { color:var(--app-primary); border-color:var(--app-border-focus); }
.action-deck { display:grid; grid-template-columns:minmax(220px,.56fr) minmax(0,1.75fr); gap:14px; }
.action-deck > .focus-action { display:flex; flex-direction:column; min-width:0; min-height:120px; padding:16px 20px; border-radius:var(--app-radius-lg); text-decoration:none; }
button.focus-action { border:0;cursor:pointer;text-align:left;font:inherit }
.application-list { list-style:none;padding:0 6px 32px 0;margin:0;max-height:330px;overflow-y:auto;scroll-padding-bottom:32px;-webkit-mask-image:linear-gradient(to bottom,#000 0,#000 calc(100% - 40px),transparent 100%);mask-image:linear-gradient(to bottom,#000 0,#000 calc(100% - 40px),transparent 100%) }
.application-list li:last-child { border-bottom:0 }
.application-list li { display:grid;grid-template-columns:minmax(0,1fr) auto;align-items:center;gap:8px 16px;padding:9px 0;border-bottom:1px solid var(--app-border) }
.application-list li>div { min-width:0;overflow-wrap:anywhere;font-size:14px }.application-list small { display:block;margin-top:2px;font-size:12.5px;color:var(--app-text-secondary) }
.application-list li a { display:inline-flex;align-items:center;min-height:30px;font-size:13px;color:var(--app-primary);font-weight:600;flex-shrink:0;white-space:nowrap }
.application-row-actions { display:flex;flex-wrap:wrap;align-items:center;gap:6px 10px; }
.application-list li > .application-row-actions { flex-wrap:nowrap;justify-content:flex-end;white-space:nowrap; }
.application-row-actions :deep(.el-button) { min-height:30px;margin-left:0; }
.application-notice { margin:0 0 8px;font-size:13px;color:var(--app-text-secondary); }
.work-entry { min-width:0;display:grid;align-content:center;background:var(--app-surface,#fff);border:1px solid var(--app-border);border-radius:var(--app-radius-lg) }
.work-entry :deep(.inspection-flow) { border:0;padding:12px 16px 8px }.work-entry :deep(.flow-steps a){padding:9px 11px;gap:8px}
.work-tools { display:flex;flex-wrap:wrap;gap:8px;margin:4px 16px 0;padding:10px 0 12px;border-top:1px solid var(--app-border) }
.work-tools a { text-decoration:none;line-height:1.4 }
.focus-action { position:relative; isolation:isolate; overflow:hidden; align-items:flex-start; justify-content:space-between; gap:8px; background:var(--app-primary-deep); color:white; }
.focus-action::before { content:''; position:absolute; z-index:-1; inset:0; background:linear-gradient(95deg,#132e51 11%,#163d69ef 42%,#204d7e55 100%),url('../assets/images/container-lock.webp') 73% 58% / cover; background-color:var(--app-primary-deep); background-blend-mode:normal,luminosity; }
.focus-stat { font-size:14px; font-weight:600; }
.focus-stat > span { display:flex; align-items:baseline; gap:6px; font-size:13.5px; }
.focus-stat strong { font-size:clamp(24px,2.2vw,30px); font-variant-numeric:tabular-nums; font-weight:700; letter-spacing:-.03em; line-height:1.2; }
.focus-cta { display:inline-flex; align-items:center; gap:8px; min-height:32px; padding:5px 12px; border-radius:7px; background:white; color:var(--app-primary-deep); font-size:13.5px; font-weight:600; }
.focus-action:hover .focus-cta { background:var(--app-primary-soft); }
.dashboard-loading-strip {min-height:100px}
.dashboard-overview { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); align-items:start; gap:14px; }
.dashboard-overview.single-panel { grid-template-columns:minmax(0,1fr); }
.dashboard-overview > * { min-width:0; }
.dashboard-overview .quality-overview,.dashboard-overview .history-overview { align-self:stretch; }
@container dashboard (max-width:780px) { .dashboard-overview { grid-template-columns:minmax(0,1fr); } }
@container dashboard (max-width:560px) {
  .dashboard-hero { align-items:flex-start; flex-wrap:wrap; gap:8px; }
  .shared-directories a { min-height:30px; }
  .action-deck { grid-template-columns:minmax(0,1fr); gap:9px; }
  .action-deck > .focus-action { min-height:104px; padding:14px; }
  .action-deck .focus-action { grid-column:1/-1; flex-direction:row; align-items:center; min-height:84px; }

}
.queue-empty { display:flex; align-items:flex-start; gap:10px; padding:14px 16px; border-radius:9px; background:var(--app-primary-light); color:var(--app-primary-deep); }
.queue-empty strong { font-size:14px; }
.home-page > .dashboard-refresh-note { display:inline-flex; align-items:center; flex-wrap:wrap; gap:8px; width:fit-content; max-width:100%; margin:0; padding:4px 10px 4px 12px; border:1px solid var(--surface-line, #e4e9f0); border-radius:999px; background:#ffffffd9; box-shadow:0 1px 2px #0f172a08; font-size:12.5px; color:var(--app-text-secondary); font-variant-numeric:tabular-nums; }
.home-page > .dashboard-refresh-note :deep(.el-button) { height:24px; padding:0 8px; border-radius:999px; font-size:12.5px; font-weight:550; color:var(--app-primary); }
.home-page > .dashboard-refresh-note :deep(.el-button:hover) { background:var(--app-primary-soft); }
.home-page .hero-panel > .app-panel-title { font-size:16px; font-weight:600; margin-bottom:12px; }
.home-page .hero-panel .hero-telemetry { margin:0 0 14px; gap:10px; }
.home-page .hero-panel .metric-chip { padding:0; min-height:22px; border:0; border-radius:0; background:transparent; color:var(--app-text-muted); font-weight:400; }
.home-page .hero-highlights { gap:0; margin-top:0; }
.home-page .hero-highlights > a:first-child { border-left:0; }
.home-page .hl-header { margin-bottom:10px; }
.home-page .hl-icon { width:28px; height:28px; border-radius:7px; background:var(--app-surface-muted); color:var(--app-text-secondary); }
.home-page .hl-label { line-height:1.45; font-size:13px; }
.home-page .hl-trend { color:var(--app-text-muted); background:transparent; font-weight:500; font-size:12px; }

/* ═══════════════════════════════════════════════════════
   Home Dashboard — 仪表板样式
   ═══════════════════════════════════════════════════════ */

.home-page {
  container: dashboard / inline-size;
  display: flex;
  flex-direction: column;
  gap:14px;
}

/* ── Hero + 运行态势 ── */

.hero-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.55fr) minmax(320px, 0.95fr);
  gap: 14px;
  align-items: stretch;
}

.hero-left-stack {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
}

.workflow-summaries.in-hero-stack {
  margin: 0;
  flex: 1;
}

.hero-panel, .status-panel {
  padding: 18px 20px;
}

.hero-panel {
  position: relative;
  overflow: hidden;
  background: var(--app-surface);
}

/* Hero Badge */
.hero-title {
  margin: 12px 0 6px;
  font-size: 24px;
  line-height: 1.25;
  font-weight: 750;
  letter-spacing: -0.025em;
  color: var(--app-text);
}

.hero-text {
  max-width: 660px;
  margin: 0;
  color: var(--app-text-secondary);
  line-height: 1.6;
  font-size: 13.5px;
}

.hero-telemetry {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 14px;
}

.hero-actions {
  display: flex;
  gap: 8px;
  margin-top: 16px;
}

/* Hero Highlights */
.hero-highlights {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin-top: 20px;
}

.highlight-card {
  position: relative;
  overflow: hidden;
  padding: 15px 16px;
  border-radius: 12px;
  background: var(--app-surface);
  border: 1px solid rgba(37, 99, 235, 0.10);
  transition: border-color var(--app-transition-fast), background-color var(--app-transition-fast), box-shadow var(--app-transition-fast), transform var(--app-transition-fast);
  box-shadow: var(--app-shadow-xs);
}

button.highlight-card { text-align:left; font:inherit; color:inherit; cursor:pointer; }

.highlight-card::after {
  content: none;
}

.highlight-card:hover {
  border-color: rgba(37, 99, 235, 0.18);
  box-shadow: var(--app-shadow-command);
  transform: translateY(-2px);
}

.hl-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 6px;
}

.hl-icon {
  width: 30px; height: 30px;
  border-radius: 8px;
  display: grid;
  place-items: center;
  font-size: 15px;
}
.hl-icon-blue   { color: var(--app-primary); background: var(--app-primary-soft); }
.hl-icon-steel  { color: var(--app-success); background: var(--app-success-soft); }


.hl-trend {
  font-size: 12px; font-weight: 600;
  padding: 2px 7px; border-radius: 999px;
  background: var(--app-surface-muted);
  color: var(--app-text-secondary);
}


.hl-value {
  display: block;
  font-size: 26px;
  font-weight: 750;
  letter-spacing: -0.02em;
  color: var(--app-text);
  line-height: 1.15;
}
.hl-value small { font-size: 15px; font-weight: 600; color: var(--app-text-secondary); }

.hl-label {
  display: block;
  margin-top: 4px;
  font-size: 13px;
  color: var(--app-text-muted);
}

/* ── 运行态势 ── */

.status-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.status-list {
  display: grid;
  gap: 10px;
  margin-top: 14px;
}

.status-item {
  display: flex;
  gap: 12px;
  padding: 12px 14px;
  border-radius: 12px;
  background: var(--app-surface);
  border: 1px solid rgba(15, 23, 42, 0.05);
  transition: border-color var(--app-transition-fast), background-color var(--app-transition-fast), box-shadow var(--app-transition-fast), transform var(--app-transition-fast);
}
.status-item.interactive {
  cursor: pointer;
  align-items: center;
}
.status-item.interactive:hover {
  border-color: rgba(37, 99, 235, 0.14);
  background: var(--app-surface-strong);
  transform: translateX(2px);
  box-shadow: var(--app-shadow-sm);
}
.status-item.interactive:hover .si-arrow {
  opacity: 1;
  transform: translateX(0);
}
.si-arrow {
  flex-shrink: 0;
  color: var(--app-text-muted);
  opacity: 0;
  transform: translateX(-4px);
  transition: opacity var(--app-transition-fast), transform var(--app-transition-fast);
}

.si-indicator {
  width: 34px; height: 34px;
  border-radius: 9px;
  display: grid;
  place-items: center;
  flex-shrink: 0;
  font-size: 15px;
}
.si-online   { color: var(--app-success); background: var(--app-success-soft); }
.si-maintain { color: var(--app-warning); background: var(--app-warning-soft); }
.si-schedule { color: var(--app-primary); background: var(--app-primary-soft); }

.si-body { flex: 1; min-width: 0; }

.si-title {
  font-weight: 650;
  color: var(--app-text);
  font-size: 14px;
}
.si-title em {
  font-style: normal;
  font-weight: 750;
  font-size: 16px;
  margin: 0 2px;
}

.si-desc {
  margin-top: 3px;
  font-size: 12.5px;
  color: var(--app-text-muted);
}
.si-metric { color: var(--app-text-secondary); }
.si-sep { margin: 0 6px; color: var(--app-border-strong); }

.si-bar {
  height: 4px;
  border-radius: 2px;
  background: var(--app-border);
  margin-top: 8px;
  overflow: hidden;
}
.si-bar-fill {
  height: 100%;
  border-radius: 2px;
  background: var(--app-success);
  transition: width var(--app-transition-base);
}
.si-bar-warn { background: var(--app-warning); }
.si-bar-blue { background: var(--app-primary); }

/* ── 图表面板 ── */

.content-grid {
  display: grid;
  grid-template-columns: repeat(12, minmax(0, 1fr));
  gap: 16px;
  align-items: stretch;
}

.chart-card-full    { grid-column: span 12; }
.chart-card-wide    { grid-column: span 8; }
.chart-card-narrow  { grid-column: span 4; }
.chart-card-half    { grid-column: span 6; }
.chart-card-third   { grid-column: span 4; }
.chart-card-quarter { grid-column: span 3; }

.content-grid > .el-card {
  display: flex;
  flex-direction: column;
}
.content-grid > .el-card :deep(.el-card__body) {
  display: flex;
  flex-direction: column;
  flex: 1 1 auto;
}
.content-grid > .el-card :deep(.chart-data-details) {
  margin-top: auto;
}

.panel-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 12px;
}
.panel-header :deep(.el-radio-group) {
  flex-shrink: 0;
  flex-wrap: nowrap;
  white-space: nowrap;
}
.volume-header-controls {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.volume-dim-switch {
  display: inline-flex;
  gap: 2px;
  padding: 2px;
  border-radius: 8px;
  background: var(--app-surface-muted, #f1f5f9);
}
.volume-dim-switch button {
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--app-text-secondary, #64748b);
  padding: 4px 12px;
  font: inherit;
  font-size: 13px;
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
  transition: background-color 0.15s ease, color 0.15s ease;
}
.volume-dim-switch button.active {
  background: var(--app-surface, #fff);
  color: var(--app-primary, #2563eb);
  font-weight: 600;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08);
}
.volume-panel-pane {
  display: flex;
  flex-direction: column;
  flex: 1 1 auto;
}

.chart {
  width: 100%;
  height: 320px;
}

.distribution-maintenance-strip {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  margin-top: 10px;
}
.dist-maint-item {
  padding: 9px 11px;
  border-radius: 10px;
  background: var(--app-surface-muted);
  border: 1px solid var(--app-border);
  min-width: 0;
}
.dist-maint-head {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.dist-maint-dot {
  width: 8px;
  height: 8px;
  border-radius: 999px;
  flex-shrink: 0;
}
.dist-maint-title {
  font-size: 13px;
  font-weight: 700;
  color: var(--app-text);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.dist-maint-pct {
  margin-left: auto;
  font-size: 12px;
  font-weight: 600;
  color: var(--app-text-secondary);
  font-variant-numeric: tabular-nums;
  flex-shrink: 0;
}
.dist-maint-count {
  margin-top: 4px;
  font-size: 19px;
  font-weight: 800;
  line-height: 1.2;
  color: var(--app-text);
  font-variant-numeric: tabular-nums;
}
.dist-maint-count small {
  font-size: 12px;
  font-weight: 500;
  color: var(--app-text-muted);
}
.dist-maint-item[data-action="REPAIR"] .dist-maint-count {
  color: #b45309;
}
.dist-maint-item[data-action="REPLACE"] .dist-maint-count {
  color: #b91c1c;
}
.dist-maint-cats {
  margin-top: 3px;
  font-size: 11.5px;
  line-height: 1.35;
  color: var(--app-text-secondary);
}
@media (max-width: 640px) {
  .distribution-maintenance-strip {
    grid-template-columns: 1fr;
  }
}

/* ── 摘要列表 ── */

.summary-list {
  display: grid;
  gap: 12px;
  min-height: 320px;
  align-content: start;
}

.summary-list-horizontal {
  grid-template-columns: repeat(3, minmax(0, 1fr));
  min-height: auto;
}

.trend-metric { margin:0 0 10px; }
.employee-reference { display:grid; gap:14px; }
.employee-shortcuts { display:flex; align-items:center; flex-wrap:wrap; gap:10px 18px; padding:16px 18px; }
.employee-shortcuts h2 { margin:0; font-size:16px; font-weight:650; color:var(--app-text); line-height:1.4; }
.employee-shortcuts .shared-directories { flex:1 1 auto; gap:8px; }
.employee-shortcuts .shared-directories a { text-decoration:none; }
.employee-history-summary { padding:16px 18px; }
.employee-history-summary > summary { display:flex; align-items:center; gap:8px; cursor:pointer; list-style:none; color:var(--app-text); font-size:16px; font-weight:650; line-height:1.4; }
.employee-history-summary > summary::-webkit-details-marker { display:none; }
.employee-history-summary > summary .summary-chevron { margin-left:auto; color:var(--app-text-secondary); transition:transform .18s ease; }
.employee-history-summary[open] > summary .summary-chevron { transform:rotate(90deg); }
.employee-history-summary[open] > summary { margin-bottom:16px; }
.employee-history-summary > summary:focus-visible { outline:2px solid var(--app-primary); outline-offset:3px; border-radius:4px; }
.text-danger { color: var(--app-danger); }
.text-success { color: var(--app-success); }

/* ── 首页复检修正统计卡片 ── */
.correction-panel-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 13px;
  font-weight: 550;
  color: var(--app-primary);
  text-decoration: none;
  white-space: nowrap;
}
.correction-panel-link:hover { text-decoration: underline; }
.dashboard-corrections-body {
  display: flex;
  flex-direction: column;
  gap: 16px;
  flex: 1 1 auto;
}
.dashboard-correction-kpis {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 0;
  margin: 0;
  padding: 12px 6px;
  border-radius: 12px;
  background: linear-gradient(180deg, #f8fbff 0%, #f1f6fe 100%);
  border: 1px solid #dbe6f6;
  font-variant-numeric: tabular-nums;
}
.dashboard-correction-kpis > div {
  padding: 0 12px;
}
.dashboard-correction-kpis > div + div {
  border-left: 1px solid #dbe6f6;
}
.dashboard-correction-kpis dt {
  font-size: 12px;
  color: var(--app-text-secondary);
}
.dashboard-correction-kpis dd {
  margin: 4px 0 0;
  font-size: 22px;
  font-weight: 700;
  line-height: 1.2;
  color: var(--app-text);
}
.dashboard-correction-kpis .kpi-primary dd {
  color: var(--app-primary);
}
.dashboard-correction-kpis small {
  margin-left: 2px;
  font-size: 12px;
  font-weight: 500;
  color: var(--app-text-muted);
}
.dashboard-transition-section {
  display: grid;
  gap: 10px;
}
.dashboard-transition-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.dashboard-transition-heading {
  margin: 0;
  font-size: 13px;
  font-weight: 600;
  color: var(--app-text-secondary);
}
.dashboard-transition-toggle {
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--app-primary);
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
}
.dashboard-transition-toggle:hover {
  text-decoration: underline;
}
.dashboard-transition-list {
  display: grid;
  gap: 12px;
  margin: 0;
  padding: 0;
  list-style: none;
  font-variant-numeric: tabular-nums;
}
.dashboard-transition-list.is-expanded {
  max-height: 240px;
  overflow-y: auto;
  padding-right: 4px;
}
.dashboard-transition-row {
  display: grid;
  gap: 6px;
}
.transition-row-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-size: 13.5px;
}
.transition-pair {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.transition-from {
  color: var(--app-text-secondary);
}
.transition-arrow {
  color: var(--app-primary);
  font-weight: 650;
}
.transition-to {
  color: var(--app-primary-deep, #143967);
  font-weight: 650;
}
.transition-count {
  color: var(--app-text);
  font-weight: 650;
  white-space: nowrap;
}
.transition-meter {
  display: block;
  height: 7px;
  border-radius: 999px;
  background: var(--app-primary-soft, #e8f0fe);
  overflow: hidden;
}
.transition-meter i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, #2563eb 0%, #3b82f6 100%);
}
.dashboard-extra-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  margin-top: auto;
  padding-top: 12px;
  border-top: 1px solid var(--app-border);
  font-variant-numeric: tabular-nums;
}
.extra-summary-cell {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 9px 10px;
  border-radius: 10px;
  border: 1px solid transparent;
  min-width: 0;
}
.extra-summary-cell.kind-removed {
  background: #fef6f6;
  border-color: #f8dada;
}
.extra-summary-cell.kind-added {
  background: #f3fbf7;
  border-color: #cfeeda;
}
.extra-summary-cell.kind-box {
  background: #f6f8fb;
  border-color: #e2e8f0;
}
.extra-summary-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 4px;
}
.extra-summary-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--app-text-secondary);
  white-space: nowrap;
}
.extra-summary-cell.kind-removed .extra-summary-value { color: #c53030; }
.extra-summary-cell.kind-added .extra-summary-value { color: #15803d; }
.extra-summary-cell.kind-box .extra-summary-value { color: #334155; }
.extra-summary-value {
  font-size: 16px;
  font-weight: 700;
  line-height: 1.2;
  white-space: nowrap;
}
.extra-summary-value small {
  margin-left: 1px;
  font-size: 11px;
  font-weight: 500;
  opacity: 0.75;
}
.extra-summary-detail {
  margin: 0;
  font-size: 11.5px;
  color: var(--app-text-muted);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.extra-correction-pill {
  display: inline-flex;
  align-items: center;
  padding: 3px 9px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 550;
  border: 1px solid #d5e1f2;
  background: #f8fafd;
  color: var(--app-text-secondary);
}
.extra-correction-pill.kind-removed {
  border-color: #f3c8c8;
  background: #fff6f6;
  color: #9f2424;
}
.extra-correction-pill.kind-added {
  border-color: #bfe4d5;
  background: #f2fbf7;
  color: #136b50;
}

.summary-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  padding: 14px 16px;
  border-radius: 14px;
  background: var(--app-surface-muted);
  border: 1px solid transparent;
  transition: border-color var(--app-transition-fast), background-color var(--app-transition-fast), transform var(--app-transition-fast);
}
.summary-item.interactive {
  cursor: pointer;
}
.summary-item.interactive:hover {
  border-color: var(--app-border);
  background: var(--app-surface-strong);
  transform: translateX(2px);
}
.summary-item.interactive:hover .sm-arrow {
  opacity: 1;
  transform: translateX(0);
}
.sm-arrow {
  flex-shrink: 0;
  color: var(--app-text-muted);
  opacity: 0;
  transform: translateX(-4px);
  transition: opacity var(--app-transition-fast), transform var(--app-transition-fast);
}

.sm-left {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.sm-icon {
  width: 40px; height: 40px;
  border-radius: 12px;
  display: grid;
  place-items: center;
  font-size: 18px;
  flex-shrink: 0;
}
.sm-icon-cyan   { color: #0891b2; background: rgba(8,145,178,0.1); }
.sm-icon-indigo { color: #4f46e5; background: rgba(79,70,229,0.1); }
.sm-icon-steel  { color: var(--app-success); background: var(--app-success-soft); }
.sm-icon-blue   { color: #2563eb; background: rgba(37,99,235,0.1); }
.sm-icon-amber  { color: #d97706; background: rgba(217,119,6,0.1); }

.summary-name {
  font-weight: 650;
  font-size: 14px;
  color: var(--app-text);
  white-space: nowrap;
}

.summary-meta {
  margin-top: 2px;
  color: var(--app-text-secondary);
  font-size: 12.5px;
  line-height: 1.45;
}

.summary-meta-second {
  margin-top: 2px;
  color: var(--app-text-muted);
  font-size: 12px;
}

.sm-value-block {
  text-align: right;
  flex-shrink: 0;
  min-width: 68px;
}

.summary-value {
  font-size: 20px;
  font-weight: 750;
  color: var(--app-text);
  line-height: 1.15;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.summary-value small {
  font-size: 13px;
  font-weight: 500;
  color: var(--app-text-muted);
}

.sm-bar-track {
  height: 4px;
  border-radius: 2px;
  background: var(--app-border);
  margin-top: 6px;
  overflow: hidden;
  min-width: 60px;
}
.sm-bar-fill {
  height: 100%;
  border-radius: 2px;
  transition: width var(--app-transition-base);
}
.sm-bar-cyan   { background: #0891b2; }
.sm-bar-indigo { background: #4f46e5; }
.sm-bar-steel  { background: var(--app-success); }
.sm-bar-blue   { background: #2563eb; }
.sm-bar-amber  { background: #d97706; }

.chart-card-quarter .summary-list {
  gap: 10px;
}
.chart-card-quarter .summary-item {
  padding: 12px 12px;
  gap: 8px;
}
.chart-card-quarter .sm-left {
  gap: 10px;
  flex: 1 1 auto;
  min-width: 0;
}
.chart-card-quarter .sm-left > div {
  min-width: 0;
}
.chart-card-quarter .sm-icon {
  width: 34px;
  height: 34px;
  border-radius: 10px;
  font-size: 16px;
}
.chart-card-quarter .summary-name {
  font-size: 15px;
}
.chart-card-quarter .summary-meta {
  font-size: 12.5px;
  line-height: 1.35;
}
.chart-card-quarter .sm-value-block {
  min-width: 56px;
}
.chart-card-quarter .summary-value {
  font-size: 20px;
}
.chart-card-quarter .summary-value small {
  font-size: 13.5px;
}
.chart-card-quarter .sm-bar-track {
  min-width: 48px;
}
.chart-card-quarter .sm-arrow {
  display: none;
}

/* ── 响应式 ── */

@media (max-width: 1200px) {
  .hero-grid {
    grid-template-columns: 1fr 1fr;
  }
  .chart-card-full,
  .chart-card-wide,
  .chart-card-narrow,
  .chart-card-half,
  .chart-card-third {
    grid-column: span 12;
  }
  .chart-card-quarter {
    grid-column: span 6;
  }
  .summary-list-horizontal {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 768px) {
  .hero-grid,
  .hero-highlights {
    grid-template-columns: 1fr;
  }
  .chart-card-quarter {
    grid-column: span 12;
  }
  .hero-panel, .status-panel {
    padding: 20px;
  }
  .hero-title { font-size: 24px; }
  .hero-actions { flex-direction: column; }
  .chart { height: 260px; }
  .hl-value { font-size: 26px; }
}
.dashboard-refresh-note { margin-bottom: 10px; font-size: 12.5px; color: var(--app-text-muted); }
.count-scope summary { width:fit-content; cursor:pointer; color:var(--app-primary-deep); }
.count-scope p { margin:5px 0 0; }
.dashboard-data-note { margin: 0; color: var(--app-text-secondary); font-size: 13px; line-height: 1.6; overflow-wrap: anywhere; }
.dashboard-source-note { margin-top: 14px; padding-top: 10px; border-top: 1px solid var(--app-border); color: var(--app-text-secondary); font-size: 13px; line-height: 1.6; }
.dashboard-source-note summary { width: fit-content; max-width: 100%; cursor: pointer; color: var(--app-text); font-weight: 550; }
.dashboard-source-note summary .app-icon { margin-right: 5px; vertical-align: middle; }
.dashboard-source-note p { max-width: 80ch; }
.workflow-summaries { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14px; margin: 14px 0; }
.workflow-summary { padding: 16px 18px; min-width: 0; }
.workflow-summary h3 { font-size: 15.5px; margin: 0 0 6px; }
.workflow-summary p { font-size: 13px; line-height: 1.6; color: var(--app-text-muted); }
@media (max-width: 900px) { .workflow-summaries { grid-template-columns: 1fr; } }
</style>
