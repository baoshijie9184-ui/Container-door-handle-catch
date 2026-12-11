import { defineStore } from 'pinia'
import { ref } from 'vue'
import request, { captureAccountRequest } from '../api/request'
import { accountSession } from '../utils/accountContext'
import { resourceVersion, mutationHeaders, responseResourceVersion } from '../utils/mutationVersion'
import { ElMessage, ElNotification } from 'element-plus'
import { useTaskStore } from './taskStore'
import { knownCount } from '../utils/countPresentation'

export function estimateDetectionDuration(totalImages, processedImages = 0) {
  const total = Number(totalImages) > 0 ? Number(totalImages) : 0
  const done = Number(processedImages) > 0 ? Number(processedImages) : 0
  const remaining = total > 0 ? Math.max(0, total - done) : 10
  if (total > 0 && remaining === 0) return '即将完成'
  const overhead = done > 0 ? 4 : 12
  const seconds = Math.max(12, Math.round(overhead + remaining * 1.8))
  if (seconds < 60) return `约 ${seconds} 秒`
  if (seconds < 300) {
    const mins = Math.floor(seconds / 60)
    const rem = seconds % 60
    return rem >= 10 ? `约 ${mins} 分 ${rem} 秒` : `约 ${mins} 分钟`
  }
  if (seconds < 3600) return `约 ${Math.ceil(seconds / 60)} 分钟`
  return `约 ${(seconds / 3600).toFixed(1)} 小时`
}

export const usePollingStore = defineStore('polling', () => {
  // ==================== 全局轮询管理 ====================

  // 单个全局定时器，管理所有任务的轮询
  let globalPollingTimer = null
  let backgroundDetectTimer = null
  let readEpoch = 0
  const backgroundDetections = ref([])
  const invalidateTaskReads = () => { readEpoch++ }
  accountSession.onReset(() => {
    invalidateTaskReads()
    if (globalPollingTimer) clearInterval(globalPollingTimer)
    globalPollingTimer = null
    if (backgroundDetectTimer) clearInterval(backgroundDetectTimer)
    backgroundDetectTimer = null
    backgroundDetections.value = []
  })
  const POLLING_INTERVAL = 3000 // 3秒轮询一次

  function dismissBackgroundDetection(taskId) {
    backgroundDetections.value = backgroundDetections.value.filter(item => item.taskId !== taskId)
  }

  function stopBackgroundDetectPolling() {
    if (backgroundDetectTimer) {
      clearInterval(backgroundDetectTimer)
      backgroundDetectTimer = null
    }
  }

  async function pollBackgroundDetectionEntry(entry) {
    const openedRead = readEpoch
    const lifetimeRequest = captureAccountRequest()
    const res = await lifetimeRequest.get(`/api/detection/tasks/${encodeURIComponent(entry.taskId)}`)
    if (openedRead !== readEpoch || res.data?.code !== 200 || !res.data?.data) return
    lifetimeRequest.assert()
    const data = res.data.data
    const idx = backgroundDetections.value.findIndex(item => item.taskId === entry.taskId)
    if (idx === -1) return
    const current = backgroundDetections.value[idx]
    const total = Number(data.totalImages ?? current.totalImages ?? 0)
    const processed = Number(data.processedImages ?? data.successfulImages ?? current.processedImages ?? 0)
    const status = String(data.status || '').toUpperCase()
    const label = data.detectionNumber || data.taskNumber || current.taskNumber || current.folderName || current.taskId

    if (status === 'COMPLETED' || status === 'PARTIAL_FAILED') {
      const defects = Number(data.defectCount ?? 0)
      backgroundDetections.value[idx] = {
        ...current,
        taskNumber: label,
        totalImages: total,
        processedImages: processed || total,
        defectCount: defects,
        status: 'completed',
        progressPercent: 100,
        estimatedText: '已完成',
        message: status === 'PARTIAL_FAILED'
          ? `检测已结束（部分失败，共处理 ${processed}/${total} 张，检出缺陷 ${defects} 处）`
          : `模型检测已完成（共 ${total} 张，检出缺陷 ${defects} 处），可前往查看结果并填写初检报告`
      }
      ElNotification.success({
        title: '图片检测任务已完成',
        message: `「${label}」已完成模型推理（共 ${total} 张，检出缺陷 ${defects} 处），请前往查看结果并填写初检报告。`,
        duration: 0
      })
      return
    }
    if (status === 'FAILED' || status === 'CANCELLED') {
      const errText = data.message || '模型检测未能完成，请查看详情或重试'
      backgroundDetections.value[idx] = {
        ...current,
        taskNumber: label,
        totalImages: total,
        processedImages: processed,
        status: 'failed',
        estimatedText: '',
        message: errText
      }
      ElNotification.warning({
        title: '图片检测任务异常',
        message: `「${label}」检测未完成：${errText}`,
        duration: 0
      })
      return
    }
    const percent = total > 0 ? Math.min(96, Math.max(8, Math.round((processed / total) * 100))) : (status === 'QUEUED' ? 15 : 45)
    const eta = estimateDetectionDuration(total, processed)
    backgroundDetections.value[idx] = {
      ...current,
      taskNumber: label,
      totalImages: total,
      processedImages: processed,
      status: 'running',
      progressPercent: percent,
      estimatedText: `预计剩余 ${eta}`,
      message: status === 'QUEUED'
        ? `已排队等待模型调度（共 ${total || '—'} 张，预计耗时 ${eta}）`
        : `模型推理进行中：已处理 ${processed} / ${total || '—'} 张（预计剩余 ${eta}）`
    }
  }

  function ensureBackgroundDetectPolling() {
    if (backgroundDetectTimer) return
    backgroundDetectTimer = setInterval(async () => {
      const active = backgroundDetections.value.filter(item => item.status === 'running')
      if (!active.length) {
        stopBackgroundDetectPolling()
        return
      }
      await Promise.allSettled(active.map(entry => pollBackgroundDetectionEntry(entry).catch(() => {})))
      if (!backgroundDetections.value.some(item => item.status === 'running')) {
        stopBackgroundDetectPolling()
      }
    }, 4000)
  }

  function trackBackgroundDetection({ taskId, taskNumber, folderName, totalImages, modelLabel } = {}) {
    if (!taskId) return ''
    const total = Number(totalImages || 0)
    const eta = estimateDetectionDuration(total, 0)
    const label = taskNumber || folderName || taskId
    const entry = {
      taskId,
      taskNumber: taskNumber || '',
      folderName: folderName || label,
      totalImages: total,
      processedImages: 0,
      defectCount: 0,
      modelLabel: modelLabel || '',
      status: 'running',
      progressPercent: 10,
      estimatedText: `预计耗时 ${eta}`,
      message: `图片检测已在后台运行（共 ${total || '—'} 张，预计耗时 ${eta}），您无需停留等待。`
    }
    const existingIdx = backgroundDetections.value.findIndex(item => item.taskId === taskId)
    if (existingIdx >= 0) backgroundDetections.value[existingIdx] = entry
    else backgroundDetections.value.unshift(entry)

    ElNotification.info({
      title: '图片检测已转入后台运行',
      message: `「${label}」（${total ? `共 ${total} 张，` : ''}预计耗时 ${eta}）正在后台执行模型推理，您可自由切换页面或随时询问智能助手进度，完成后将主动通知您。`,
      duration: 7000
    })
    ensureBackgroundDetectPolling()
    return eta
  }

  // 启动全局轮询
  const startGlobalPolling = () => {
    if (globalPollingTimer) return // 已经在运行

    globalPollingTimer = setInterval(async () => {
      const taskStore = useTaskStore()
      const tasksToPoll = taskStore.taskList.filter(
        t => (t.stage === 'queued' || t.stage === 'detecting') && t.taskId
      )

      // 并发轮询所有进行中的任务
      const promises = tasksToPoll.map(t =>
        pollTaskForId(t.taskId).catch(err => {
          console.error(`轮询任务 ${t.taskId} 失败:`, err)
        })
      )

      await Promise.allSettled(promises)

      // 如果没有需要轮询的任务了，停止全局轮询
      if (tasksToPoll.length === 0) {
        stopGlobalPolling()
      }
    }, POLLING_INTERVAL)

  }

  // 停止全局轮询
  const stopGlobalPolling = () => {
    if (globalPollingTimer) {
      clearInterval(globalPollingTimer)
      globalPollingTimer = null
    }
  }

  // 确保全局轮询在有任务时运行
  const ensurePolling = () => {
    const taskStore = useTaskStore()
    const hasActiveTasks = taskStore.taskList.some(
      t => t.stage === 'queued' || t.stage === 'detecting'
    )

    if (hasActiveTasks && !globalPollingTimer) {
      startGlobalPolling()
    }
  }

  // ==================== 单个任务轮询 ====================

  const pollTaskForId = async (taskId) => {
    const openedRead = readEpoch
    const taskStore = useTaskStore(),lifetimeRequest=captureAccountRequest()
    const progressResponse = await lifetimeRequest.get(`/api/detection/tasks/${taskId}`)
    if(openedRead!==readEpoch)return
    if (!progressResponse.data || progressResponse.data.code !== 200) {
      throw new Error(progressResponse.data?.message || '查询任务进度失败')
    }

    lifetimeRequest.assert()
    const progress = progressResponse.data.data
    const progressStatus = progress.status || ''
    const progressStage = progress.stage || ''
    const normalizedStage = progressStatus === 'FAILED'
      ? 'failed'
      : ((progressStatus === 'COMPLETED' || progressStatus === 'PARTIAL_FAILED')
        ? 'completed'
        : (progressStage === 'QUEUED' || progressStatus === 'QUEUED' || progressStage === 'UPLOADED' || progressStatus === 'UPLOADED' ? 'queued' : 'detecting'))
    const percentMap = { queued: 40, detecting: 65, completed: 100, failed: 0 }

    taskStore.updateTask(taskId, {
      stage: normalizedStage,
      ...(progress.taskType ? { taskType: progress.taskType } : {}),
      progressPercent: percentMap[normalizedStage] || progress.progressPercent || 0,
      message: progress.message || (normalizedStage === 'queued' ? '已交给模型处理，等待检测服务调度。' : (normalizedStage === 'detecting' ? '模型正在检测。' : '')),
      error: progressStatus === 'FAILED' ? (progress.message || '检测失败') : '',
      flowStatus: progress.flowStatus || '',
      status: progress.status,
      version: progress.version,
      mutationVersion: progress.version,
      qualityActions: progress.qualityActions,
      reviewStatus: progress.reviewStatus || '',
      reviewConclusion: progress.reviewConclusion || '',
      severityLevel: progress.severityLevel || '',
      confirmedDefectCount: progress.confirmedDefectCount || 0,
      falsePositiveCount: progress.falsePositiveCount || 0,
      reviewRemark: progress.reviewRemark || '',
      reviewer: progress.reviewer || '',
      reviewedAt: progress.reviewedAt || '',
      qualityStation: progress.qualityStation || '',
      assignee: progress.assignee || '',
      assignmentRevision: progress.assignmentRevision ?? null,
      assignmentRemark: progress.assignmentRemark || '',
      assignedAt: progress.assignedAt || '',
      dueAt: progress.dueAt || '',
      dispositionStatus: progress.dispositionStatus || '',
      dispositionAction: progress.dispositionAction || '',
      dispositionRemark: progress.dispositionRemark || '',
      dispositionOperator: progress.dispositionOperator || '',
      disposedAt: progress.disposedAt || '',
      recheckRequired: progress.recheckRequired || false,
      reworkResult: progress.reworkResult || '',
      reworkOperator: progress.reworkOperator || '',
      reworkRemark: progress.reworkRemark || '',
      reworkCompletedAt: progress.reworkCompletedAt || '',
      defectCount: progress.defectCount || 0,
      primaryDefectType: progress.primaryDefectType || '',
      maxDefectSeverity: progress.maxDefectSeverity || ''
    })

    if (progressStatus === 'COMPLETED' || progressStatus === 'PARTIAL_FAILED') {
      const resultResponse = await lifetimeRequest.get(`/api/detection/tasks/${taskId}/result`)
      if(openedRead!==readEpoch)return
      if (resultResponse.data && resultResponse.data.code === 200) {
        lifetimeRequest.assert()
        const result = resultResponse.data.data
        taskStore.updateTask(taskId, {
          result,
          stage: 'completed',
          status: result.status,
          flowStatus: result.flowStatus,
          version: result.version,
          mutationVersion: result.version,
          qualityActions: result.qualityActions,
          progressPercent: 100,
          message: '检测完成。',
          reviewStatus: result.reviewStatus ?? '',
          reviewConclusion: result.reviewConclusion ?? '',
          severityLevel: result.severityLevel ?? '',
          confirmedDefectCount: result.confirmedDefectCount ?? 0,
          falsePositiveCount: result.falsePositiveCount ?? 0,
          reviewRemark: result.reviewRemark ?? '',
          reviewer: result.reviewer ?? '',
          reviewedAt: result.reviewedAt ?? '',
          qualityStation: result.qualityStation ?? '',
          assignee: result.assignee ?? '',
          assignmentRevision: result.assignmentRevision ?? null,
          assignmentRemark: result.assignmentRemark ?? '',
          assignedAt: result.assignedAt ?? '',
          dueAt: result.dueAt ?? '',
          dispositionStatus: result.dispositionStatus ?? '',
          dispositionAction: result.dispositionAction ?? '',
          dispositionRemark: result.dispositionRemark ?? '',
          dispositionOperator: result.dispositionOperator ?? '',
          disposedAt: result.disposedAt ?? '',
          recheckRequired: result.recheckRequired ?? false,
          reworkResult: result.reworkResult ?? '',
          reworkOperator: result.reworkOperator ?? '',
          reworkRemark: result.reworkRemark ?? '',
          reworkCompletedAt: result.reworkCompletedAt ?? '',
          defectCount: result.defectCount || progress.defectCount || 0,
          primaryDefectType: result.primaryDefectType || progress.primaryDefectType || '',
          maxDefectSeverity: result.maxDefectSeverity || progress.maxDefectSeverity || '',
          defectEvidence: result.defectEvidence || []
        })
        taskStore.pushTaskLog(taskId, `远程检测任务 ${taskId} 已完成。`)
        ElMessage.success('远程检测任务已完成')
      }
      taskStore.saveTaskList()
    }

    if (progressStatus === 'FAILED') {
      taskStore.saveTaskList()
    }
  }

  // ==================== 检测任务启动 ====================

  const startTaskDetection = async (task, modelId, threshold) => {
    const account=accountSession.stamp(),lifetimeRequest=captureAccountRequest(),expectedVersion=resourceVersion(task)
    const taskStore = useTaskStore()

    if (!task.uploadedFiles || !task.uploadedFiles.length) {
      ElMessage.error('请先完成 OSS 原图上传')
      return
    }

    const taskId = task.taskId
    taskStore.updateTask(taskId, { stage: 'queued', message: `任务 ${taskId} 已提交，等待检测调度。`, progressPercent: 40 })
    taskStore.pushTaskLog(taskId, `任务 ${taskId} 已提交到 Kafka，等待检测服务消费。`)
    taskStore.saveTaskList()

    try {
      const response = await lifetimeRequest.post(`/api/detection/tasks/${taskId}/uploaded`, {
        modelId: modelId || null,
        threshold: threshold,
        uploadedFiles: task.uploadedFiles
      },{headers:mutationHeaders(expectedVersion)})
      if (!response.data || response.data.code !== 200) {
        throw new Error(response.data?.message || '提交检测任务失败')
      }

      lifetimeRequest.assert()
      const version=responseResourceVersion(response);if(version!==null)taskStore.updateTask(taskId,{version,mutationVersion:version})
      // 立即轮询一次
      await pollTaskForId(taskId)

      lifetimeRequest.assert()
      // 启动全局轮询（如果还没启动）
      startGlobalPolling()
    } catch (error) {
      if(!accountSession.current(account))return
      console.error('远程检测失败:', error)
      taskStore.updateTask(taskId, { stage: 'failed', message: '检测任务执行失败。', error: error.message || '未知错误' })
      taskStore.saveTaskList()
      ElMessage.error(`检测失败: ${error.message || '未知错误'}`)
    }
  }

  // ==================== 从后端同步任务列表 ====================

  const fetchTaskList = async (page = 1, size = 50, keyword = '', status = '', filters = {}) => {
    const openedRead = readEpoch
    const taskStore = useTaskStore()

    try {
      const params = { page, size }
      if (keyword) params.keyword = keyword
      if (status) params.status = status
      if (filters.collector) params.collector = filters.collector
      if (filters.deviceName) params.deviceName = filters.deviceName
      if (filters.region) params.region = filters.region
      if (filters.reviewStage) params.reviewStage = filters.reviewStage
      if (filters.completedResults === true) params.completedResults = true
      const response = await request.get('/api/detection/tasks', { params })
      if(openedRead!==readEpoch)return {records:[],total:null,ok:false,message:'任务授权范围已变化，请重新读取'}
      if (!response.data || response.data.code !== 200) return { records: [], total: null, ok: false, httpStatus:response.data?.code || response.status, message: response.data?.message || '任务记录暂不可读取' }

      const data = response.data.data
      if (!Array.isArray(data?.records) || data.records.some(task => !task || typeof task.taskId !== 'string' || !task.taskId.trim()) || new Set(data.records.map(task=>task.taskId)).size !== data.records.length) return {records:[],total:null,ok:false,message:'任务列表结构未完整读取，请重新核对'}
      const backendTasks = data.records
      const total = knownCount(data.total)

      for (const bt of backendTasks) {
        const existingIdx = taskStore.findTaskIndex(bt.taskId)
        const stage = taskStore.normalizeStage(bt.status, bt.stage)

        if (existingIdx === -1) {
          // 后端有但本地没有 → 新增
          taskStore.taskList.push({
            taskId: bt.taskId,
            taskType: bt.taskType,
            batchNo: bt.batchNo || '',
            workOrderNo: bt.workOrderNo || '',
            flowStatus: bt.flowStatus || '',
            status: bt.status,
            version: bt.version,
            mutationVersion: bt.version,
            qualityActions: bt.qualityActions,
            reviewStatus: bt.reviewStatus || '',
            reviewConclusion: bt.reviewConclusion || '',
            severityLevel: bt.severityLevel || '',
            confirmedDefectCount: bt.confirmedDefectCount || 0,
            falsePositiveCount: bt.falsePositiveCount || 0,
            reviewRemark: bt.reviewRemark || '',
            reviewer: bt.reviewer || '',
            reviewedAt: bt.reviewedAt || '',
            qualityStation: bt.qualityStation || '',
            assignee: bt.assignee || '',
            assignmentRevision: bt.assignmentRevision ?? null,
            assignmentRemark: bt.assignmentRemark || '',
            assignedAt: bt.assignedAt || '',
            dueAt: bt.dueAt || '',
            dispositionStatus: bt.dispositionStatus || '',
            dispositionAction: bt.dispositionAction || '',
            dispositionRemark: bt.dispositionRemark || '',
            dispositionOperator: bt.dispositionOperator || '',
            disposedAt: bt.disposedAt || '',
            recheckRequired: bt.recheckRequired || false,
            reworkResult: bt.reworkResult || '',
            reworkOperator: bt.reworkOperator || '',
            reworkRemark: bt.reworkRemark || '',
            reworkCompletedAt: bt.reworkCompletedAt || '',
            defectCount: bt.defectCount || 0,
            primaryDefectType: bt.primaryDefectType || '',
            maxDefectSeverity: bt.maxDefectSeverity || '',
            taskNumber: bt.taskNumber, uploadNumber: bt.uploadNumber, detectionNumber: bt.detectionNumber, verificationNumber: bt.verificationNumber,
            folderName: bt.folderName || '未知任务',
            imageCount: bt.totalImages || 0,
            progressPercent: bt.progressPercent || 0,
            stage,
            message: bt.message || '',
            error: bt.errorMessage || '',
            result: null,
            uploadedFiles: [],
            logs: [],
            updatedAt: bt.updatedAt || '',
            createdAt: bt.createdAt || '',
            finishedAt: bt.finishedAt || '',
            captureInfo: {
              captureDate: bt.captureDate || '',
              region: bt.region || '',
              collector: bt.collector || '',
              deviceName: bt.deviceName || '',
              imageFolderName: bt.imageFolderName || ''
            },
            sourceOssPrefix: bt.sourceOssPrefix || ''
          })
        } else {
          // 已存在 → 以后端状态为准更新
          const existing = taskStore.taskList[existingIdx]
          // 上传阶段保留前端逐文件真实进度，不被后端硬编码的 25% 覆盖
          const isUploadPhase = (stage === 'uploading' || stage === 'uploaded')
          const progressPercent = isUploadPhase
            ? existing.progressPercent
            : (bt.progressPercent != null ? bt.progressPercent : existing.progressPercent)
          taskStore.updateTask(bt.taskId, {
            stage,
            taskType: bt.taskType || existing.taskType,
            progressPercent,
            updatedAt: bt.updatedAt,
            createdAt: bt.createdAt || existing.createdAt,
            finishedAt: bt.finishedAt || existing.finishedAt,
            message: existing.uploadConfirmation && stage === 'uploading' ? existing.message : (bt.message || existing.message),
            error: bt.errorMessage || existing.error,
            batchNo: bt.batchNo || existing.batchNo || '',
            workOrderNo: bt.workOrderNo || existing.workOrderNo || '',
            flowStatus: bt.flowStatus ?? '',
            status: bt.status,
            version: bt.version,
            mutationVersion: bt.version,
            qualityActions: bt.qualityActions,
            reviewStatus: bt.reviewStatus ?? '',
            reviewConclusion: bt.reviewConclusion ?? '',
            severityLevel: bt.severityLevel ?? '',
            confirmedDefectCount: bt.confirmedDefectCount ?? 0,
            falsePositiveCount: bt.falsePositiveCount ?? 0,
            reviewRemark: bt.reviewRemark ?? '',
            reviewer: bt.reviewer ?? '',
            reviewedAt: bt.reviewedAt ?? '',
            qualityStation: bt.qualityStation ?? '',
            assignee: bt.assignee ?? '',
            assignmentRevision: bt.assignmentRevision ?? null,
            assignmentRemark: bt.assignmentRemark ?? '',
            assignedAt: bt.assignedAt ?? '',
            dueAt: bt.dueAt ?? '',
            // A cleared server field ends the previous disposition; never revive the cached value.
            dispositionStatus: bt.dispositionStatus ?? '',
            dispositionAction: bt.dispositionAction ?? '',
            dispositionRemark: bt.dispositionRemark ?? '',
            dispositionOperator: bt.dispositionOperator ?? '',
            disposedAt: bt.disposedAt ?? '',
            recheckRequired: bt.recheckRequired ?? false,
            reworkResult: bt.reworkResult ?? '',
            reworkOperator: bt.reworkOperator ?? '',
            reworkRemark: bt.reworkRemark ?? '',
            reworkCompletedAt: bt.reworkCompletedAt ?? '',
            defectCount: bt.defectCount ?? existing.defectCount ?? 0,
            primaryDefectType: bt.primaryDefectType || existing.primaryDefectType || '',
            maxDefectSeverity: bt.maxDefectSeverity || existing.maxDefectSeverity || '',
            taskNumber: bt.taskNumber, uploadNumber: bt.uploadNumber, detectionNumber: bt.detectionNumber, verificationNumber: bt.verificationNumber,
            folderName: bt.folderName || existing.folderName,
            imageCount: bt.totalImages || existing.imageCount,
            captureInfo: {
              captureDate: bt.captureDate || existing.captureInfo?.captureDate || '',
              region: bt.region || existing.captureInfo?.region || '',
              collector: bt.collector || existing.captureInfo?.collector || '',
              deviceName: bt.deviceName || existing.captureInfo?.deviceName || '',
              imageFolderName: bt.imageFolderName || existing.captureInfo?.imageFolderName || ''
            },
            sourceOssPrefix: bt.sourceOssPrefix || existing.sourceOssPrefix || ''
          })
        }
      }

      taskStore.saveTaskList()

      // 确保全局轮询在有任务时运行
      ensurePolling()

      return { records: backendTasks, total, ok: true }
    } catch (err) {
      console.error('从后端加载任务列表失败:', err)
      return { records: [], total: null, ok: false, httpStatus:err.response?.status, message: '任务记录暂不可读取，请重新核对' }
    }
  }

  // ==================== 生命周期相关 ====================

  const restoreFromSession = async () => {
    const taskStore = useTaskStore()
    const saved = taskStore.loadTaskList()
    if (!saved.length) return

    taskStore.taskList = saved.map(t => ({
      ...t,
      result: null,
      updatedAt: t.updatedAt || '',
      createdAt: t.createdAt || '',
      finishedAt: t.finishedAt || ''
    }))
    // 确保全局轮询在有任务时运行
    ensurePolling()
    taskStore.saveTaskList()
  }

  // 批量获取任务结果（用于检测记录页面）
  const fetchTaskResults = async (taskIds) => {
    const openedRead = readEpoch
    const taskStore = useTaskStore()
    const requestedIds = [...new Set((Array.isArray(taskIds) ? taskIds : []).filter(id => typeof id === 'string' && id.trim()))]
    const promises = requestedIds.map(async (taskId) => {
      try {
        const res = await request.get(`/api/detection/tasks/${taskId}/result`)
        if(openedRead!==readEpoch)return {taskId,ok:false,message:'任务授权范围已变化，请重新读取'}
        if (res.data && res.data.code === 200) {
          const result = res.data.data
          const invalidCollections = result && ['previewImages','defectEvidence'].some(key => result[key] != null && (!Array.isArray(result[key]) || result[key].some(item => !item || typeof item !== 'object' || Array.isArray(item))))
          const invalidObjects = result && ['captureInfo','statistics'].some(key => result[key] != null && (typeof result[key] !== 'object' || Array.isArray(result[key])))
          if (!result || result.taskId !== taskId || invalidCollections || invalidObjects) return { taskId,ok:false,message:'任务结果编号或预览资料未完整读取' }
          taskStore.updateTask(taskId, {
            result,
            status: result.status,
            flowStatus: result.flowStatus,
            version: result.version,
            mutationVersion: result.version,
            qualityActions: result.qualityActions,
            reviewStatus: result.reviewStatus || '',
            reviewConclusion: result.reviewConclusion || '',
            severityLevel: result.severityLevel || '',
            confirmedDefectCount: result.confirmedDefectCount || 0,
            falsePositiveCount: result.falsePositiveCount || 0,
            reviewRemark: result.reviewRemark || '',
            reviewer: result.reviewer || '',
            reviewedAt: result.reviewedAt || '',
            qualityStation: result.qualityStation || '',
            assignee: result.assignee || '',
            assignmentRevision: result.assignmentRevision ?? null,
            assignmentRemark: result.assignmentRemark || '',
            assignedAt: result.assignedAt || '',
            dueAt: result.dueAt || '',
            dispositionStatus: result.dispositionStatus || '',
            dispositionAction: result.dispositionAction || '',
            dispositionRemark: result.dispositionRemark || '',
            dispositionOperator: result.dispositionOperator || '',
            disposedAt: result.disposedAt || '',
            recheckRequired: result.recheckRequired || false,
            reworkResult: result.reworkResult || '',
            reworkOperator: result.reworkOperator || '',
            reworkRemark: result.reworkRemark || '',
            reworkCompletedAt: result.reworkCompletedAt || '',
            defectCount: result.defectCount || 0,
            primaryDefectType: result.primaryDefectType || '',
            maxDefectSeverity: result.maxDefectSeverity || '',
            defectEvidence: result.defectEvidence || []
          })
          return { taskId,ok:true,result }
        }
        return { taskId,ok:false,httpStatus:res.data?.code || res.status,message:'任务结果暂不可读取，请重新核对' }
      } catch (error) { return {taskId,ok:false,httpStatus:error.response?.status,message:'任务结果暂不可读取，请重新核对'} }
    })
    const receipts = await Promise.allSettled(promises)
    return receipts.map((receipt,index) => receipt.status === 'fulfilled' ? receipt.value : {taskId:requestedIds[index],ok:false,message:'任务结果读取未完成，请重新核对'})
  }

  return {
    backgroundDetections,
    trackBackgroundDetection,
    dismissBackgroundDetection,
    pollTaskForId,
    startTaskDetection,
    fetchTaskList,
    fetchTaskResults,
    restoreFromSession,
    stopGlobalPolling,
    ensurePolling,
    invalidateTaskReads
  }
})
