import { defineStore } from 'pinia'
import { ref } from 'vue'
import request from '../api/request'
import { accountSession } from '../utils/accountContext'
import { resourceVersion, mutationHeaders, responseResourceVersion } from '../utils/mutationVersion'
import { createUiRequestId } from '../utils/requestIdentity'
import { createOssBatchUploader, isPostPolicyValid } from '../utils/ossDirectUpload'
import { classifyPresignFailure, reconcileDefectiveFiles } from '../utils/uploadPipelineStateMachine'
import { ElMessage, ElNotification } from 'element-plus'
import { useTaskStore } from './taskStore'

const CONCURRENCY = 8

export const useUploadStore = defineStore('upload', () => {
  const uploadingToOss = ref(false)
  const activeUploadTaskId = ref(null)
  const draftCreationState = ref({ status: 'idle', error: '' })
  const backgroundUploadNotice = ref({
    visible: false,
    status: 'idle',
    taskId: '',
    uploadNumber: '',
    folderName: '',
    totalCount: 0,
    message: ''
  })
  const activeBatchPolicies = new Map()
  const activeDraftSessions = new Map()

  function dismissBackgroundUploadNotice() {
    backgroundUploadNotice.value = {
      visible: false,
      status: 'idle',
      taskId: '',
      uploadNumber: '',
      folderName: '',
      totalCount: 0,
      message: ''
    }
  }

  function notifyBackgroundStarted(task) {
    if (!task) return
    const label = task.uploadNumber || task.folderName || task.taskId
    const totalCount = Number(task.imageCount || 0)
    backgroundUploadNotice.value = {
      visible: true,
      status: 'running',
      taskId: task.taskId,
      uploadNumber: task.uploadNumber || '',
      folderName: task.folderName || label,
      totalCount,
      message: '上传任务已在后台运行，您可自由切换页面继续工作，无需等待。'
    }
    ElNotification.info({
      title: '图片上传已转入后台运行',
      message: `「${label}」（共 ${totalCount} 张）正在后台上传，您可自由切换页面或随时询问智能助手进度，完成后将主动通知您。`,
      duration: 6000
    })
  }

  function notifyBackgroundCompleted(task, totalCount) {
    if (!task) return
    const label = task.uploadNumber || task.folderName || task.taskId
    backgroundUploadNotice.value = {
      visible: true,
      status: 'completed',
      taskId: task.taskId,
      uploadNumber: task.uploadNumber || '',
      folderName: task.folderName || label,
      totalCount,
      message: `已完成 ${totalCount} 张原图上传与完整性校验。`
    }
    ElNotification.success({
      title: '图片上传任务已完成',
      message: `「${label}」（共 ${totalCount} 张）已全部上传并校验完成，可前往上传记录查看或派单。`,
      duration: 0
    })
  }

  function notifyBackgroundFailed(task, reason) {
    const label = task?.uploadNumber || task?.folderName || task?.taskId || '当前上传批次'
    const text = reason || task?.error || task?.message || '上传暂未完成，请返回上传页继续处理'
    backgroundUploadNotice.value = {
      visible: true,
      status: 'failed',
      taskId: task?.taskId || '',
      uploadNumber: task?.uploadNumber || '',
      folderName: task?.folderName || label,
      totalCount: Number(task?.imageCount || 0),
      message: text
    }
    ElNotification.warning({
      title: '后台上传需要处理',
      message: `「${label}」上传未完成：${text}`,
      duration: 0
    })
  }

  accountSession.onReset(() => {
    uploadingToOss.value = false
    activeUploadTaskId.value = null
    draftCreationState.value = { status: 'idle', error: '' }
    dismissBackgroundUploadNotice()
    activeBatchPolicies.clear()
    activeDraftSessions.clear()
  })

  function hasInMemoryFiles(taskId) {
    const session = activeDraftSessions.get(taskId)
    return Boolean(session && Array.isArray(session.filesData) && session.filesData.length > 0)
  }

  function resetDraftCreationState() {
    draftCreationState.value = { status: 'idle', error: '' }
  }

  // ==================== 阶段 1：创建（或幂等复用）草稿 ====================
  async function createOrReuseDraft(filesData, captureInfo, metadata, onRegistered, account) {
    const taskStore = useTaskStore()
    draftCreationState.value = { status: 'creating', error: '' }

    const { collectionNumber, folderLabel: sourceLabel, ...capture } = captureInfo
    let createResponse
    try {
      createResponse = await request.post('/api/detection/tasks', {
        taskType: 'BATCH',
        deferPresign: true,
        collectionNumber,
        captureInfo: capture,
        metadata,
        files: filesData.map(item => ({
          fileName: item.fileName,
          contentType: item.contentType,
          relativePath: item.relativePath,
          fileSize: item.fileSize
        }))
      }, { _accountStamp: account })
    } catch (error) {
      if (!accountSession.current(account)) return null
      const msg = error.response?.data?.message || error.message || '创建上传草稿失败，请核对后重试'
      draftCreationState.value = { status: 'failed', error: msg }
      ElMessage.error(msg)
      return null
    }

    accountSession.assert(account)
    if (!createResponse.data || createResponse.data.code !== 200) {
      const msg = createResponse.data?.message || '创建上传草稿失败，请重试'
      draftCreationState.value = { status: 'failed', error: msg }
      ElMessage.error(msg)
      return null
    }

    draftCreationState.value = { status: 'created', error: '' }
    const taskData = createResponse.data.data
    activeUploadTaskId.value = taskData.taskId
    const uploadVersion = responseResourceVersion(createResponse) ?? taskData.version ?? '0'
    const folderLabel = taskData.uploadNumber || sourceLabel || `${captureInfo.region || '未知'} / ${captureInfo.imageFolderName || '未命名'}`

    let task = taskStore.taskList.find(item => item.taskId === taskData.taskId)
    if (!task) {
      task = taskStore.createTaskEntry(taskData.taskId, folderLabel, captureInfo.imageCount, captureInfo)
      taskStore.taskList.unshift(task)
    }
    Object.assign(task, {
      folderName: folderLabel,
      imageCount: captureInfo.imageCount,
      captureInfo,
      uploadNumber: taskData.uploadNumber,
      taskNumber: taskData.taskNumber,
      sourceOssPrefix: taskData.uploadPrefix,
      version: uploadVersion,
      mutationVersion: uploadVersion,
      batchNo: taskData.batchNo || task.batchNo || '',
      workOrderNo: taskData.workOrderNo || task.workOrderNo || '',
      flowStatus: taskData.flowStatus || 'UPLOADING',
      stage: 'uploading',
      uploadPipelineStage: 'DRAFT_CREATED',
      defectiveFiles: [],
      uploadConfirmation: null,
      pendingMetadata: metadata || null,
      progressPercent: 6,
      error: '',
      message: taskData.draftReused ? '已复用未封存草稿，正在申请预签名…' : '草稿已创建，正在申请预签名…'
    })
    taskStore.selectedTaskId = taskData.taskId
    onRegistered?.(taskData.taskId)

    const targetByPath = new Map()
    const targetByKey = new Map()
    const boundTargets = []
    for (let idx = 0; idx < filesData.length; idx++) {
      const f = filesData[idx]
      const u = taskData.uploadUrls?.[idx]
      if (!f || !u) continue
      const pathKey = f.relativePath || f.fileName
      const entry = {
        file: f.file,
        fileName: u.fileName || f.fileName,
        contentType: f.contentType,
        relativePath: pathKey,
        fileSize: f.fileSize,
        objectKey: u.objectKey,
        putUrl: u.putUrl || null
      }
      targetByPath.set(pathKey, entry)
      targetByKey.set(u.objectKey, entry)
      boundTargets.push(entry)
    }

    activeDraftSessions.set(taskData.taskId, {
      filesData,
      captureInfo,
      metadata: metadata || null,
      targetByPath,
      targetByKey,
      boundTargets
    })

    taskStore.saveFileState(taskData.taskId, {
      total: boundTargets.length,
      completed: [],
      failed: [],
      currentIndex: 0
    }, account)
    taskStore.pushTaskLog(
      taskData.taskId,
      taskData.draftReused
        ? `阶段 1/5：已幂等复用草稿 ${taskData.uploadNumber || taskData.taskId}（共 ${boundTargets.length} 张）。`
        : `阶段 1/5：已创建上传草稿 ${taskData.uploadNumber || taskData.taskId}（共 ${boundTargets.length} 张）。`
    )
    taskStore.saveTaskList(account, { immediate: true })
    return { taskId: taskData.taskId, boundTargets }
  }

  // ==================== 阶段 2：申请预签名（与草稿解耦，支持按需局部签名） ====================
  async function requestPresignStage(taskId, objectKeys, account, { silent = false } = {}) {
    accountSession.assert(account)
    const taskStore = useTaskStore()
    const task = taskStore.taskList.find(item => item.taskId === taskId)
    if (!task) return null

    if (!silent) {
      taskStore.updateTask(taskId, {
        uploadPipelineStage: 'PRESIGNING',
        error: '',
        progressPercent: Math.max(task.progressPercent || 0, 10),
        message: '正在核验权限并申请 OSS 预签名…'
      })
      taskStore.saveTaskList(account)
    }

    try {
      let currentVersion = resourceVersion(task)
      if (currentVersion === null) {
        const pipeRes = await request.get(`/api/detection/tasks/${taskId}/upload-pipeline`, { _accountStamp: account })
        accountSession.assert(account)
        currentVersion = resourceVersion(pipeRes?.data?.data) ?? '0'
        taskStore.updateTask(taskId, { version: currentVersion, mutationVersion: currentVersion })
      }

      const payload = Array.isArray(objectKeys) && objectKeys.length > 0 ? { objectKeys } : {}
      const response = await request.post(
        `/api/detection/tasks/${taskId}/presign`,
        payload,
        { _accountStamp: account, headers: mutationHeaders(currentVersion) }
      )
      accountSession.assert(account)
      if (!response.data || response.data.code !== 200) {
        throw new Error(response.data?.message || '申请预签名失败')
      }

      const presignData = response.data.data
      const nextVersion = responseResourceVersion(response) ?? presignData.version ?? currentVersion
      taskStore.updateTask(taskId, {
        version: nextVersion,
        mutationVersion: nextVersion,
        uploadPipelineStage: 'PRESIGNED',
        error: '',
        progressPercent: Math.max(task.progressPercent || 0, 12),
        message: '预签名已就绪，开始直传原图…'
      })

      const urlMap = new Map((presignData.uploadUrls || []).map(u => [u.objectKey, u]))
      const session = activeDraftSessions.get(taskId)
      if (session) {
        for (const [key, item] of urlMap.entries()) {
          const existing = session.targetByKey.get(key)
          if (existing && item.putUrl) existing.putUrl = item.putUrl
        }
      }
      if (presignData.postPolicy) {
        activeBatchPolicies.set(taskId, {
          postPolicy: presignData.postPolicy,
          urlMap
        })
      }

      if (!silent) {
        const proto = presignData.postPolicy ? 'PostObject 单次 Policy 签名' : '逐文件预签名 PUT'
        taskStore.pushTaskLog(taskId, `阶段 2/5：已签发 ${proto}（目标 ${presignData.uploadUrls?.length || 0} 张）。`)
      }
      taskStore.saveTaskList(account)
      return { postPolicy: presignData.postPolicy || null, urlMap }
    } catch (error) {
      if (!accountSession.current(account)) return null
      // 若因版本漂移 409，尝试同步一次最新版本号以便下次点击立即成功
      if (error?.response?.status === 409) {
        try {
          const syncRes = await request.get(`/api/detection/tasks/${taskId}/upload-pipeline`, { _accountStamp: account })
          const syncedVer = resourceVersion(syncRes?.data?.data)
          if (syncedVer !== null && accountSession.current(account)) {
            taskStore.updateTask(taskId, { version: syncedVer, mutationVersion: syncedVer })
          }
        } catch {
          // Ignore secondary sync error.
        }
      }
      const classified = classifyPresignFailure(error)
      taskStore.updateTask(taskId, {
        uploadPipelineStage: 'PRESIGN_FAILED',
        error: classified.message,
        message: '预签名申请未通过，请检查权限后重新申请'
      })
      taskStore.pushTaskLog(taskId, `预签名申请失败：${classified.message}`)
      taskStore.saveTaskList(account, { immediate: true })
      if (!silent) ElMessage.warning(classified.message)
      return null
    }
  }

  // ==================== 阶段 3：并发直传文件（含签名过期/局部失败自动重签补传） ====================
  async function transferStage(taskId, targetsToUpload, presignBundle, account) {
    const current = () => accountSession.current(account)
    const taskStore = useTaskStore()
    const task = taskStore.taskList.find(item => item.taskId === taskId)
    if (!task) return false

    const totalBatchCount = task.imageCount || targetsToUpload.length
    const uploadedByKey = new Map(
      (task.uploadedFiles || []).filter(f => f?.objectKey).map(f => [f.objectKey, f])
    )
    const completedSet = new Set(
      (task.uploadedFiles || []).map(f => f.relativePath || f.fileName).filter(Boolean)
    )

    if (!targetsToUpload.length) {
      taskStore.updateTask(taskId, {
        uploadPipelineStage: 'FILES_UPLOADED',
        progressPercent: 86,
        error: '',
        message: `全部 ${totalBatchCount} 张原图已上传，正在进入内容确认…`
      })
      return true
    }

    let activePolicy = presignBundle?.postPolicy || activeBatchPolicies.get(taskId)?.postPolicy || null
    let activeUrlMap = presignBundle?.urlMap || activeBatchPolicies.get(taskId)?.urlMap || new Map()

    const batchUploader = createOssBatchUploader({
      account,
      postPolicy: activePolicy,
      onFallback: () => {
        if (current()) {
          taskStore.pushTaskLog(taskId, 'OSS 直连不可用或未开放 CORS，已自动切换至代理通道 (/oss-upload/) 继续上传。')
        }
      }
    })

    const protoLabel = batchUploader.protocol === 'post_policy' ? 'PostObject 单次签名' : '预签名 PUT'
    taskStore.updateTask(taskId, {
      uploadPipelineStage: 'TRANSFERRING',
      error: '',
      message: `正在上传原图 (${completedSet.size}/${totalBatchCount})…`
    })
    taskStore.pushTaskLog(
      taskId,
      batchUploader.initialMode === 'direct'
        ? `阶段 3/5：开始 ${protoLabel}直传（并发 ${CONCURRENCY}，本次待传 ${targetsToUpload.length} 张）。`
        : `阶段 3/5：通过代理通道 (/oss-upload/) 上传（${protoLabel}，并发 ${CONCURRENCY}）。`
    )

    const runPool = async (items) => {
      let nextIdx = 0
      const failedItems = []
      let sawSignatureExpired = false

      const uploadOne = async (target) => {
        if (!current()) return
        const signedItem = activeUrlMap.get(target.objectKey)
        const putUrl = signedItem?.putUrl || target.putUrl || null
        try {
          await batchUploader.uploadObject({
            objectKey: target.objectKey,
            fileName: target.fileName,
            putUrl,
            file: target.file,
            contentType: target.contentType
          })
          if (!current()) return
          const pathLabel = target.relativePath || target.fileName
          uploadedByKey.set(target.objectKey, {
            fileName: target.fileName,
            objectKey: target.objectKey,
            relativePath: pathLabel
          })
          completedSet.add(pathLabel)
        } catch (err) {
          if (!current()) return
          if (err?.signatureExpired) sawSignatureExpired = true
          const status = err.response?.status || err.status || '无响应'
          console.error(`[上传失败] ${target.fileName}: HTTP ${status}`, err.message)
          failedItems.push(target)
        }

        if (!current()) return
        const completedArr = [...completedSet]
        const failedPaths = failedItems.map(f => f.relativePath || f.fileName)
        const progressPercent = Math.min(85, Math.round(12 + (completedArr.length / Math.max(1, totalBatchCount)) * 73))
        const failInfo = failedPaths.length > 0 ? `，${failedPaths.length} 张待补传` : ''
        taskStore.updateTask(taskId, {
          uploadedFiles: [...uploadedByKey.values()],
          progressPercent,
          message: `已上传 ${completedArr.length}/${totalBatchCount}${failInfo}`
        })
        taskStore.saveFileState(taskId, {
          total: totalBatchCount,
          completed: completedArr,
          failed: failedPaths,
          currentIndex: completedArr.length + failedPaths.length
        }, account)
        taskStore.saveTaskList(account)
      }

      const worker = async () => {
        while (current() && nextIdx < items.length) {
          const item = items[nextIdx++]
          await uploadOne(item)
        }
      }
      await Promise.all(Array.from({ length: Math.min(CONCURRENCY, items.length) }, () => worker()))
      return { failedItems, sawSignatureExpired }
    }

    let { failedItems, sawSignatureExpired } = await runPool(targetsToUpload)
    accountSession.assert(account)

    // 流程图分支：上传成功? -> 否 -> 重新申请预签名 -> 再次直传失败文件
    if (failedItems.length > 0 && current()) {
      taskStore.pushTaskLog(
        taskId,
        `检测到 ${failedItems.length} 张图片未传完${sawSignatureExpired ? '（预签名过期）' : ''}，正在自动重新申请预签名并补传…`
      )
      const refreshed = await requestPresignStage(
        taskId,
        failedItems.map(item => item.objectKey),
        account,
        { silent: true }
      )
      if (!current()) return false
      if (refreshed) {
        activePolicy = refreshed.postPolicy
        activeUrlMap = refreshed.urlMap
        if (activePolicy) batchUploader.updatePostPolicy(activePolicy)
        taskStore.updateTask(taskId, {
          uploadPipelineStage: 'TRANSFERRING',
          error: '',
          message: `已刷新预签名，正在补传剩余 ${failedItems.length} 张原图…`
        })
        const secondPass = await runPool(failedItems)
        failedItems = secondPass.failedItems
      }
    }

    accountSession.assert(account)
    const finalUploaded = [...uploadedByKey.values()]
    const finalCompleted = [...completedSet]
    const finalFailedPaths = failedItems.map(f => f.relativePath || f.fileName)

    taskStore.saveFileState(taskId, {
      total: totalBatchCount,
      completed: finalCompleted,
      failed: finalFailedPaths,
      currentIndex: finalCompleted.length + finalFailedPaths.length
    }, account)

    if (failedItems.length > 0) {
      const errText = `${failedItems.length} 张原图直传未成功`
      taskStore.updateTask(taskId, {
        uploadedFiles: finalUploaded,
        uploadPipelineStage: 'TRANSFER_FAILED',
        uploadConfirmation: null,
        error: errText,
        message: `已完成 ${finalCompleted.length}/${totalBatchCount} 张，请重新申请预签名并续传剩余 ${failedItems.length} 张`
      })
      taskStore.pushTaskLog(taskId, `${errText}，已保留成功上传的 ${finalCompleted.length} 张原图。`)
      taskStore.saveTaskList(account, { immediate: true })
      ElMessage.warning('部分原图上传失败，可一键重新申请预签名并续传剩余图片')
      return false
    }

    taskStore.updateTask(taskId, {
      uploadedFiles: finalUploaded,
      uploadPipelineStage: 'FILES_UPLOADED',
      progressPercent: 86,
      error: '',
      message: `已上传全部 ${finalUploaded.length} 张原图，正在核对文件完整性…`
    })
    taskStore.saveTaskList(account, { immediate: true })
    return true
  }

  // ==================== 阶段 4：内容确认（OSS 存在性与精确字节完整性校验） ====================
  async function verifyContentStage(taskId, account) {
    accountSession.assert(account)
    const taskStore = useTaskStore()
    const task = taskStore.taskList.find(item => item.taskId === taskId)
    if (!task) return false

    taskStore.updateTask(taskId, {
      uploadPipelineStage: 'VERIFYING',
      progressPercent: 90,
      error: '',
      message: '正在执行 OSS 原图内容确认与字节级完整性校验…'
    })
    taskStore.saveTaskList(account)

    try {
      const response = await request.post(
        `/api/detection/tasks/${taskId}/verify-content`,
        {},
        { _accountStamp: account, timeout: 70000 }
      )
      accountSession.assert(account)
      if (!response.data || response.data.code !== 200 || !response.data.data) {
        throw new Error(response.data?.message || '内容完整性校验请求未完成')
      }

      const check = response.data.data
      if (!check.verified) {
        const { intactFiles, formattedDefects } = reconcileDefectiveFiles(task.uploadedFiles || [], check.defectiveFiles || [])
        const intactPaths = intactFiles.map(f => f.relativePath || f.fileName)
        const brokenPaths = formattedDefects.map(d => d.relativePath || d.fileName)
        const total = check.expectedCount || task.imageCount || (intactPaths.length + brokenPaths.length)

        taskStore.saveFileState(taskId, {
          total,
          completed: intactPaths,
          failed: brokenPaths,
          currentIndex: intactPaths.length
        }, account)

        const errSummary = check.message || `发现 ${formattedDefects.length} 张图片缺失或字节不一致`
        taskStore.updateTask(taskId, {
          uploadedFiles: intactFiles,
          defectiveFiles: formattedDefects,
          uploadPipelineStage: 'INTEGRITY_FAILED',
          uploadConfirmation: null,
          progressPercent: Math.max(15, Math.round((intactPaths.length / Math.max(1, total)) * 85)),
          error: errSummary,
          message: '请检查文件完整性并修复异常图片后重新确认'
        })
        const sampleText = formattedDefects.slice(0, 3).map(d => d.summary).join('；')
        taskStore.pushTaskLog(taskId, `阶段 4/5 完整性未通过：${errSummary}${sampleText ? `（${sampleText}）` : ''}`)
        taskStore.saveTaskList(account, { immediate: true })
        ElMessage.warning(errSummary)
        return false
      }

      activeBatchPolicies.delete(taskId)
      const version = resourceVersion(task) ?? '0'
      const uploadConfirmation = { version, requestId: createUiRequestId() }
      taskStore.updateTask(taskId, {
        defectiveFiles: [],
        uploadPipelineStage: 'CONTENT_VERIFIED',
        uploadConfirmation,
        progressPercent: 95,
        error: '',
        message: `全部 ${check.verifiedCount} 张原图完整性校验通过，正在完善元数据…`
      })
      taskStore.pushTaskLog(taskId, `阶段 4/5：全部 ${check.verifiedCount} 张原图字节完整性校验通过。`)
      taskStore.saveTaskList(account, { immediate: true })
      return true
    } catch (error) {
      if (!accountSession.current(account)) return false
      const msg = error.response?.data?.message || error.message || '内容完整性校验暂未完成，请重试校验'
      taskStore.updateTask(taskId, {
        uploadPipelineStage: 'INTEGRITY_FAILED',
        error: msg,
        message: '内容确认暂未完成，可重新执行完整性校验'
      })
      taskStore.pushTaskLog(taskId, `内容确认异常：${msg}`)
      taskStore.saveTaskList(account, { immediate: true })
      ElMessage.warning(msg)
      return false
    }
  }

  // ==================== 阶段 5：完善元数据后置落盘 ====================
  async function finalizeMetadataStage(taskId, account, metadataOverride = undefined) {
    accountSession.assert(account)
    const taskStore = useTaskStore()
    const task = taskStore.taskList.find(item => item.taskId === taskId)
    if (!task) return false

    const effectiveMetadata = metadataOverride !== undefined ? metadataOverride : (task.pendingMetadata || undefined)
    if (metadataOverride !== undefined) {
      taskStore.updateTask(taskId, { pendingMetadata: metadataOverride })
    }

    let currentVersion = resourceVersion(task)
    if (currentVersion === null) {
      const pipeRes = await request.get(`/api/detection/tasks/${taskId}/upload-pipeline`, { _accountStamp: account })
      accountSession.assert(account)
      currentVersion = resourceVersion(pipeRes?.data?.data) ?? '0'
      taskStore.updateTask(taskId, { version: currentVersion, mutationVersion: currentVersion })
    }

    const command = task.uploadConfirmation && task.uploadConfirmation.version === currentVersion
      ? task.uploadConfirmation
      : { version: currentVersion, requestId: createUiRequestId() }
    taskStore.updateTask(taskId, {
      uploadConfirmation: command,
      uploadPipelineStage: 'FINALIZING',
      progressPercent: 98,
      error: '',
      message: '正在后置写入元数据并封存上传记录…'
    })
    taskStore.saveTaskList(account)

    try {
      const body = {}
      if (effectiveMetadata) body.metadata = effectiveMetadata
      if (task.uploadedFiles?.length) {
        body.uploadedFiles = task.uploadedFiles.map(({ fileName, objectKey }) => ({ fileName, objectKey }))
      }
      const response = await request.post(
        `/api/detection/tasks/${taskId}/finalize-upload`,
        body,
        {
          _accountStamp: account,
          timeout: 70000,
          headers: mutationHeaders(command.version, command.requestId)
        }
      )
      accountSession.assert(account)
      if (response.data?.code !== 200) {
        throw new Error(response.data?.message || '完善元数据尚未完成')
      }

      const nextVersion = responseResourceVersion(response) ?? resourceVersion(task)
      const totalCount = task.uploadedFiles?.length || task.imageCount || 0
      taskStore.updateTask(taskId, {
        version: nextVersion,
        mutationVersion: nextVersion,
        stage: 'uploaded',
        status: 'UPLOADED',
        uploadPipelineStage: 'COMPLETED',
        defectiveFiles: [],
        uploadConfirmation: null,
        pendingMetadata: null,
        progressPercent: 100,
        error: '',
        message: response.data?.data?.message || `已上传 ${totalCount} 张原图并完成元数据落盘`
      })
      taskStore.pushTaskLog(taskId, `阶段 5/5：元数据已落盘 OSS，上传记录正式可用（共 ${totalCount} 张）。`)
      taskStore.removeFileState(taskId, account)
      activeDraftSessions.delete(taskId)
      activeBatchPolicies.delete(taskId)
      taskStore.saveTaskList(account, { immediate: true })
      notifyBackgroundCompleted(task, totalCount)
      return true
    } catch (error) {
      if (!accountSession.current(account)) return false
      if (error?.response?.status === 409) {
        try {
          const syncRes = await request.get(`/api/detection/tasks/${taskId}/upload-pipeline`, { _accountStamp: account })
          const syncedVer = resourceVersion(syncRes?.data?.data)
          if (syncedVer !== null && accountSession.current(account)) {
            taskStore.updateTask(taskId, {
              version: syncedVer,
              mutationVersion: syncedVer,
              uploadConfirmation: { version: syncedVer, requestId: createUiRequestId() }
            })
          }
        } catch {
          // Ignore secondary sync error.
        }
      }
      const msg = error.response?.data?.message || error.message || '元数据后置落盘暂未完成'
      taskStore.updateTask(taskId, {
        uploadPipelineStage: 'METADATA_FAILED',
        error: msg,
        message: '原图完整性已确认，请重试完善元数据（无需重传原图）'
      })
      taskStore.pushTaskLog(taskId, `阶段 5/5 元数据落盘待重试：${msg}`)
      taskStore.saveTaskList(account, { immediate: true })
      ElMessage.warning('原图已校验通过，请重试完善元数据')
      return false
    }
  }

  // ==================== 主入口：五阶段完整上传流水线 ====================
  const uploadBatchToOss = async (filesData, captureInfo, onRegistered, metadata) => {
    const account = accountSession.stamp()
    const current = () => accountSession.current(account)
    accountSession.assert(account)

    if (!filesData.length) {
      ElMessage.error('请先选择图片文件夹')
      return
    }

    uploadingToOss.value = true
    activeUploadTaskId.value = null

    try {
      // 阶段 1：创建（或复用）草稿
      const draft = await createOrReuseDraft(filesData, captureInfo, metadata, onRegistered, account)
      if (!draft || !current()) return
      const taskStore = useTaskStore()
      notifyBackgroundStarted(taskStore.taskList.find(item => item.taskId === draft.taskId))

      // 阶段 2：申请预签名
      const presigned = await requestPresignStage(
        draft.taskId,
        draft.boundTargets.map(t => t.objectKey),
        account
      )
      if (!presigned || !current()) {
        if (current()) notifyBackgroundFailed(taskStore.taskList.find(item => item.taskId === draft.taskId))
        return
      }

      // 阶段 3：并发直传文件（含自动重签补传）
      const uploadedOk = await transferStage(draft.taskId, draft.boundTargets, presigned, account)
      if (!uploadedOk || !current()) {
        if (current()) notifyBackgroundFailed(taskStore.taskList.find(item => item.taskId === draft.taskId))
        return
      }

      // 阶段 4：内容确认与字节完整性校验
      const verifiedOk = await verifyContentStage(draft.taskId, account)
      if (!verifiedOk || !current()) {
        if (current()) notifyBackgroundFailed(taskStore.taskList.find(item => item.taskId === draft.taskId))
        return
      }

      // 阶段 5：完善元数据后置落盘
      const finalizedOk = await finalizeMetadataStage(draft.taskId, account, metadata)
      if (!finalizedOk && current()) {
        notifyBackgroundFailed(taskStore.taskList.find(item => item.taskId === draft.taskId))
      }
    } catch (error) {
      if (!current()) return
      console.error('五阶段上传流程异常:', error)
      ElMessage.error(error.response?.data?.message || error.message || '上传流程未完成')
    } finally {
      if (current()) {
        uploadingToOss.value = false
        activeUploadTaskId.value = null
      }
    }
  }

  // ==================== 按失败阶段精准恢复（无需从头重跑） ====================

  async function retryPresignAndContinue(taskId) {
    if (uploadingToOss.value) return
    const account = accountSession.stamp()
    const current = () => accountSession.current(account)
    accountSession.assert(account)
    const session = activeDraftSessions.get(taskId)
    const taskStore = useTaskStore()
    const task = taskStore.taskList.find(t => t.taskId === taskId)
    if (!task) return

    if (!session?.boundTargets?.length) {
      ElMessage.info('页面已刷新，请重新选择原图片文件夹以继续上传')
      return false
    }

    uploadingToOss.value = true
    activeUploadTaskId.value = taskId
    try {
      const doneKeys = new Set((task.uploadedFiles || []).map(f => f.objectKey).filter(Boolean))
      const remaining = session.boundTargets.filter(t => !doneKeys.has(t.objectKey))
      const presigned = await requestPresignStage(taskId, remaining.map(t => t.objectKey), account)
      if (!presigned || !current()) return false
      const transferOk = await transferStage(taskId, remaining, presigned, account)
      if (!transferOk || !current()) return false
      const verifiedOk = await verifyContentStage(taskId, account)
      if (!verifiedOk || !current()) return false
      return await finalizeMetadataStage(taskId, account)
    } finally {
      if (current()) { uploadingToOss.value = false; activeUploadTaskId.value = null }
    }
  }

  async function reverifyContentAndFinalize(taskId) {
    if (uploadingToOss.value) return
    const account = accountSession.stamp()
    const current = () => accountSession.current(account)
    accountSession.assert(account)

    uploadingToOss.value = true
    activeUploadTaskId.value = taskId
    try {
      const verifiedOk = await verifyContentStage(taskId, account)
      if (!verifiedOk || !current()) return false
      return await finalizeMetadataStage(taskId, account)
    } finally {
      if (current()) { uploadingToOss.value = false; activeUploadTaskId.value = null }
    }
  }

  async function retryUploadConfirmation(taskId, metadataOverride = undefined) {
    if (uploadingToOss.value) return
    const account = accountSession.stamp()
    accountSession.assert(account)
    const taskStore = useTaskStore()
    const task = taskStore.taskList.find(t => t.taskId === taskId)
    if (!task) return

    uploadingToOss.value = true
    activeUploadTaskId.value = taskId
    try {
      if (!['CONTENT_VERIFIED', 'METADATA_FAILED', 'FINALIZING'].includes(task.uploadPipelineStage)) {
        const verifiedOk = await verifyContentStage(taskId, account)
        if (!verifiedOk || !accountSession.current(account)) return
      }
      await finalizeMetadataStage(taskId, account, metadataOverride)
    } finally {
      if (accountSession.current(account)) {
        uploadingToOss.value = false
        activeUploadTaskId.value = null
      }
    }
  }

  // ==================== 断点续传与完整性异常文件修复 ====================
  const resumeUploadToOss = async (taskId, selectedFilesData = null) => {
    const account = accountSession.stamp()
    const current = () => accountSession.current(account)
    accountSession.assert(account)
    const taskStore = useTaskStore()
    const existingTask = taskStore.taskList.find(t => t.taskId === taskId)
    if (!existingTask) {
      ElMessage.error('任务不存在，无法续传')
      return
    }

    uploadingToOss.value = true
    activeUploadTaskId.value = taskId

    try {
      // 1. 与服务端 upload-pipeline 实时对账：即使浏览器曾崩溃未写入 localStorage，也不重复上传 OSS 中已完整存在的图片
      let serverVerifiedKeys = new Set((existingTask.uploadedFiles || []).map(f => f.objectKey).filter(Boolean))
      try {
        const pipeRes = await request.get(`/api/detection/tasks/${taskId}/upload-pipeline`, { _accountStamp: account })
        accountSession.assert(account)
        const pipeData = pipeRes.data?.data
        if (pipeData) {
          const syncedVer = resourceVersion(pipeData)
          if (syncedVer !== null) {
            taskStore.updateTask(taskId, { version: syncedVer, mutationVersion: syncedVer })
          }
          if (pipeData.status === 'UPLOADED' || pipeData.pipelineStage === 'COMPLETED') {
            taskStore.updateTask(taskId, {
              stage: 'uploaded',
              status: 'UPLOADED',
              uploadPipelineStage: 'COMPLETED',
              progressPercent: 100,
              defectiveFiles: [],
              uploadConfirmation: null,
              error: '',
              message: `上传记录已完成确认（共 ${pipeData.totalImages} 张）`
            })
            taskStore.removeFileState(taskId, account)
            taskStore.saveTaskList(account, { immediate: true })
            ElMessage.success('服务端已完成该上传记录确认')
            return
          }
          if (Array.isArray(pipeData.verifiedObjectKeys)) {
            serverVerifiedKeys = new Set(pipeData.verifiedObjectKeys)
          }
        }
      } catch {
        // 若流水线查询暂不可达，沿用本地缓存继续续传
      }

      // 2. 解析本次可用于补传/修复的本地文件集合（优先传入的新选文件，其次内存会话缓存）
      const session = activeDraftSessions.get(taskId)
      let candidateFiles = Array.isArray(selectedFilesData) && selectedFilesData.length > 0
        ? selectedFilesData
        : (session?.filesData || [])

      // 若 OSS 中全部文件其实都已完整就绪，直接跳入阶段 4 + 阶段 5，零重传！
      if (serverVerifiedKeys.size >= (existingTask.imageCount || 0) && (existingTask.imageCount || 0) > 0) {
        const verifiedReceipts = [...serverVerifiedKeys].map(objectKey => ({
          fileName: objectKey.slice(objectKey.lastIndexOf('/') + 1),
          objectKey,
          relativePath: session?.targetByKey?.get(objectKey)?.relativePath || objectKey.slice(objectKey.lastIndexOf('/') + 1)
        }))
        taskStore.updateTask(taskId, { uploadedFiles: verifiedReceipts })
        const verifiedOk = await verifyContentStage(taskId, account)
        if (!verifiedOk || !current()) return
        await finalizeMetadataStage(taskId, account)
        return
      }

      if (!candidateFiles.length) {
        throw new Error('请选择登记时的原图片文件夹以补传未完成或异常图片')
      }

      // 3. 若有内存映射则直接过滤未验证的 objectKey；否则通过服务端 presign(files) 解析精确 objectKey
      let remainingTargets = []
      let presignBundle = null

      if (session?.boundTargets?.length && !selectedFilesData) {
        remainingTargets = session.boundTargets.filter(t => !serverVerifiedKeys.has(t.objectKey))
        const cached = activeBatchPolicies.get(taskId)
        if (cached?.postPolicy && isPostPolicyValid(cached.postPolicy)) {
          presignBundle = cached
          taskStore.pushTaskLog(taskId, `复用有效单次 PostObject 签名，补传 ${remainingTargets.length} 张图片。`)
        } else {
          presignBundle = await requestPresignStage(taskId, remainingTargets.map(t => t.objectKey), account)
          if (!presignBundle || !current()) return
        }
      } else {
        // 跨页面重选文件夹续传：向 presign 传入候选文件描述，服务端返回精确 objectKey + 单次 PostObject Policy
        let currentVersion = resourceVersion(taskStore.taskList.find(t => t.taskId === taskId)) ?? '0'
        const presignRes = await request.post(
          `/api/detection/tasks/${taskId}/presign`,
          {
            files: candidateFiles.map(item => ({
              fileName: item.fileName,
              contentType: item.contentType,
              relativePath: item.relativePath,
              fileSize: item.fileSize
            }))
          },
          { _accountStamp: account, headers: mutationHeaders(currentVersion) }
        )
        accountSession.assert(account)
        if (!presignRes.data || presignRes.data.code !== 200) {
          throw new Error(presignRes.data?.message || '续传申请预签名失败')
        }
        const presignData = presignRes.data.data
        const nextVersion = responseResourceVersion(presignRes) ?? presignData.version ?? currentVersion
        taskStore.updateTask(taskId, {
          version: nextVersion,
          mutationVersion: nextVersion,
          uploadPipelineStage: 'PRESIGNED',
          error: ''
        })
        const urlList = presignData.uploadUrls || []
        const urlMap = new Map(urlList.map(u => [u.objectKey, u]))
        const allResolved = []
        const intactReceipts = new Map(
          (existingTask.uploadedFiles || []).filter(f => serverVerifiedKeys.has(f.objectKey)).map(f => [f.objectKey, f])
        )
        for (let i = 0; i < candidateFiles.length; i++) {
          const f = candidateFiles[i]
          const u = urlList[i]
          if (!f || !u) continue
          const entry = {
            file: f.file,
            fileName: u.fileName || f.fileName,
            contentType: f.contentType,
            relativePath: f.relativePath || f.fileName,
            fileSize: f.fileSize,
            objectKey: u.objectKey,
            putUrl: u.putUrl || null
          }
          if (serverVerifiedKeys.has(u.objectKey)) {
            intactReceipts.set(u.objectKey, {
              fileName: entry.fileName,
              objectKey: entry.objectKey,
              relativePath: entry.relativePath
            })
          } else {
            allResolved.push(entry)
          }
        }
        for (const key of serverVerifiedKeys) {
          if (!intactReceipts.has(key)) {
            intactReceipts.set(key, {
              fileName: key.slice(key.lastIndexOf('/') + 1),
              objectKey: key,
              relativePath: key.slice(key.lastIndexOf('/') + 1)
            })
          }
        }
        taskStore.updateTask(taskId, { uploadedFiles: [...intactReceipts.values()] })
        remainingTargets = allResolved
        presignBundle = { postPolicy: presignData.postPolicy || null, urlMap }
        if (presignData.postPolicy) {
          activeBatchPolicies.set(taskId, presignBundle)
        }
      }

      // 阶段 3 -> 阶段 4 -> 阶段 5
      const transferOk = await transferStage(taskId, remainingTargets, presignBundle, account)
      if (!transferOk || !current()) return
      const verifiedOk = await verifyContentStage(taskId, account)
      if (!verifiedOk || !current()) return
      await finalizeMetadataStage(taskId, account)
    } catch (error) {
      if (!current()) return
      console.error('续传/修复失败:', error)
      const classified = classifyPresignFailure(error)
      taskStore.updateTask(taskId, {
        uploadPipelineStage: error?.response?.status === 401 || error?.response?.status === 403 ? 'PRESIGN_FAILED' : 'TRANSFER_FAILED',
        error: classified.message
      })
      taskStore.saveTaskList(account, { immediate: true })
      ElMessage.error(`续传未完成: ${classified.message}`)
    } finally {
      if (current()) {
        uploadingToOss.value = false
        activeUploadTaskId.value = null
      }
    }
  }

  return {
    uploadingToOss,
    activeUploadTaskId,
    draftCreationState,
    backgroundUploadNotice,
    dismissBackgroundUploadNotice,
    hasInMemoryFiles,
    resetDraftCreationState,
    uploadBatchToOss,
    resumeUploadToOss,
    retryPresignAndContinue,
    reverifyContentAndFinalize,
    retryUploadConfirmation
  }
})
