import { defineStore } from 'pinia'
import { ref } from 'vue'
import request from '../api/request'
import { accountSession } from '../utils/accountContext'
import { resourceVersion, mutationHeaders, responseResourceVersion } from '../utils/mutationVersion'
import { createUiRequestId } from '../utils/requestIdentity'
import { createOssBatchUploader, isPostPolicyValid } from '../utils/ossDirectUpload'
import { ElMessage } from 'element-plus'
import { useTaskStore } from './taskStore'

export const useUploadStore = defineStore('upload', () => {
  const uploadingToOss = ref(false)
  const activeUploadTaskId = ref(null)
  const activeBatchPolicies = new Map()

  accountSession.onReset(() => {
    uploadingToOss.value = false
    activeUploadTaskId.value = null
    activeBatchPolicies.clear()
  })

  async function confirmUpload(taskId, account) {
    accountSession.assert(account)
    const taskStore = useTaskStore()
    const task = taskStore.taskList.find(item => item.taskId===taskId)
    const command = task?.uploadConfirmation
    if (!command || !task.uploadedFiles?.length) return
    taskStore.updateTask(taskId,{message:'正在保存批次资料并确认上传'})
    try {
      const response = await request.post(`/api/detection/tasks/${taskId}/mark-uploaded`, {
        uploadedFiles:task.uploadedFiles.map(({fileName,objectKey})=>({fileName,objectKey}))
      },{_accountStamp:account,timeout:70000,headers:mutationHeaders(command.version,command.requestId)})
      accountSession.assert(account)
      if (response.data?.code!==200) throw new Error(response.data?.message || '上传确认尚未完成')
      const version = responseResourceVersion(response) ?? resourceVersion(task)
      taskStore.updateTask(taskId,{version,mutationVersion:version,stage:'uploaded',status:'UPLOADED',progressPercent:100,
        message:`已上传 ${task.uploadedFiles.length} 张原图，请查看批次可用状态`})
      taskStore.updateTask(taskId,{uploadConfirmation:null})
      taskStore.removeFileState(taskId,account)
      taskStore.saveTaskList(account,{immediate:true})
      ElMessage.success(`上传已确认，共 ${task.uploadedFiles.length} 张原图`)
    } catch (error) {
      if (!accountSession.current(account)) return
      taskStore.updateTask(taskId,{message:error.response?.data?.message || error.message || '上传确认尚未完成'})
      taskStore.saveTaskList(account,{immediate:true})
      ElMessage.warning('原图已上传，请从此批次重试上传确认')
    }
  }

  async function finishTransfer(taskId, uploadedFiles, failedCount, version, account) {
    const taskStore = useTaskStore()
    const error = failedCount ? `${failedCount} 张原图上传失败` : ''
    if (!uploadedFiles.length) {
      taskStore.updateTask(taskId,{error,message:'尚无成功上传的原图，请续传'})
      taskStore.saveTaskList(account,{immediate:true})
      ElMessage.warning('尚无成功上传的原图，请续传')
      return
    }
    if (failedCount) {
      taskStore.updateTask(taskId,{uploadedFiles,uploadConfirmation:null,error,message:'原图尚未上传完整，请续传后确认'})
      taskStore.saveTaskList(account,{immediate:true})
      ElMessage.warning('部分原图上传失败，请选择同一文件夹续传')
      return
    }
    activeBatchPolicies.delete(taskId)
    const uploadConfirmation={version,requestId:createUiRequestId()}
    taskStore.updateTask(taskId,{uploadedFiles,uploadConfirmation,error})
    taskStore.pushTaskLog(taskId,`已上传 ${uploadedFiles.length} 张原图${failedCount ? `，${failedCount} 张失败` : ''}。`)
    taskStore.saveTaskList(account,{immediate:true})
    await confirmUpload(taskId,account)
  }

  async function retryUploadConfirmation(taskId) {
    if (uploadingToOss.value) return
    const account=accountSession.stamp()
    accountSession.assert(account)
    uploadingToOss.value=true
    activeUploadTaskId.value=taskId
    try {
      await confirmUpload(taskId,account)
    } finally {
      if(accountSession.current(account)) { uploadingToOss.value=false; activeUploadTaskId.value=null }
    }
  }

  // ==================== OSS 上传（可跨页面继续执行） ====================

  const uploadBatchToOss = async (filesData, captureInfo, onRegistered, metadata) => {
    const account=accountSession.stamp(),current=()=>accountSession.current(account)
    accountSession.assert(account)
    // 立即提取所有数据（函数入口处），避免后续引用外部 reactive 对象
    // filesData: [{ file: File, fileName, contentType, relativePath }]

    const taskStore = useTaskStore()

    if (!filesData.length) {
      ElMessage.error('请先选择图片文件夹')
      return
    }

    uploadingToOss.value = true
    activeUploadTaskId.value = null

    try {
      const { collectionNumber, folderLabel: sourceLabel, ...capture } = captureInfo
      const createResponse = await request.post('/api/detection/tasks', {
        taskType: 'BATCH', collectionNumber, captureInfo: capture,
        metadata,
        files: filesData.map(item => ({
          fileName: item.fileName,
          contentType: item.contentType,
          relativePath: item.relativePath,
          fileSize: item.fileSize
        }))
      },{_accountStamp:account})

      accountSession.assert(account)
      if (!createResponse.data || createResponse.data.code !== 200) {
        throw new Error(createResponse.data?.message || '创建上传批次失败')
      }

      const taskData = createResponse.data.data
      activeUploadTaskId.value = taskData.taskId
      const uploadVersion=responseResourceVersion(createResponse)
      const folderLabel = taskData.uploadNumber || sourceLabel || `${captureInfo.region || '未知'} / ${captureInfo.imageFolderName || '未命名'}`
      const task = taskStore.createTaskEntry(taskData.taskId, folderLabel, captureInfo.imageCount, captureInfo)
      Object.assign(task, { uploadNumber: taskData.uploadNumber, taskNumber: taskData.taskNumber, sourceOssPrefix: taskData.uploadPrefix })
      task.version = uploadVersion
      task.batchNo = taskData.batchNo || ''
      task.workOrderNo = taskData.workOrderNo || ''
      task.flowStatus = taskData.flowStatus || 'UPLOADING'
      taskStore.taskList.unshift(task)
      taskStore.selectedTaskId = taskData.taskId
      onRegistered?.(taskData.taskId)
      taskStore.saveTaskList(account)
      taskStore.pushTaskLog(taskData.taskId, `开始上传 ${captureInfo.imageCount} 张原图到 OSS。`)

      const uploadedFiles = []
      const totalCount = taskData.uploadUrls.length
      const completedFileNames = []
      const failedFileNameList = []

      // 初始化文件级状态
      taskStore.saveFileState(taskData.taskId, {
        total: totalCount,
        completed: [],
        failed: [],
        currentIndex: 0
      },account)

      // 并发上传池：优先阿里云 OSS PostObject 单次 Policy 签名直传，不可用时自动回退至同源 /oss-upload/ 代理
      const CONCURRENCY = 8
      let nextIndex = 0
      if (taskData.postPolicy) {
        const targetByPath = new Map()
        for (let idx = 0; idx < filesData.length; idx++) {
          const f = filesData[idx]
          const u = taskData.uploadUrls[idx]
          if (f && u) targetByPath.set(f.relativePath || f.fileName, u)
        }
        activeBatchPolicies.set(taskData.taskId, { postPolicy: taskData.postPolicy, targetByPath })
      }
      const batchUploader = createOssBatchUploader({
        account,
        postPolicy: taskData.postPolicy || null,
        onFallback: () => {
          if (current()) taskStore.pushTaskLog(taskData.taskId, 'OSS 直连不可用或未开放 CORS，已自动切换至代理通道 (/oss-upload/) 继续上传。')
        }
      })
      const protoLabel = batchUploader.protocol === 'post_policy' ? 'PostObject 单次签名' : '预签名 PUT'
      taskStore.pushTaskLog(
        taskData.taskId,
        batchUploader.initialMode === 'direct'
          ? `已启用阿里云 OSS ${protoLabel}直连模式（并发 ${CONCURRENCY}，失败自动回退代理）。`
          : `已按配置使用代理通道 (/oss-upload/) 上传（${protoLabel}，并发 ${CONCURRENCY}）。`
      )

      const uploadOne = async (i) => {
        if(!current())return
        const uploadItem = taskData.uploadUrls[i]
        const item = filesData[i]
        if (!item) {
          failedFileNameList.push(uploadItem?.fileName || `索引${i}`)
          return
        }

        try {
          await batchUploader.uploadObject({
            objectKey: uploadItem.objectKey,
            fileName: uploadItem.fileName,
            putUrl: uploadItem.putUrl,
            file: item.file,
            contentType: item.contentType
          })
          if(!current())return
          uploadedFiles.push({ fileName: uploadItem.fileName, objectKey: uploadItem.objectKey, relativePath: item.relativePath })
          completedFileNames.push(item.relativePath)
        } catch (err) {
          if(!current())return
          const status = err.response?.status || err.status || '无响应'
          console.error(`[上传失败] ${uploadItem.fileName}: HTTP ${status}`, err.message)
          failedFileNameList.push(item.relativePath)
        }

        if(!current())return
        const totalDone = completedFileNames.length + failedFileNameList.length
        const progressPercent = Math.round(2 + (totalDone / totalCount) * 31)
        const failInfo = failedFileNameList.length > 0 ? `，${failedFileNameList.length} 张失败` : ''
        taskStore.updateTask(taskData.taskId, {
          progressPercent,
          message: `已上传 ${completedFileNames.length}/${totalCount}${failInfo}`
        })
        taskStore.saveFileState(taskData.taskId, {
          total: totalCount,
          completed: completedFileNames,
          failed: failedFileNameList,
          currentIndex: totalDone
        },account)
        taskStore.saveTaskList(account)
      }

      const worker = async () => {
        while (current() && nextIndex < totalCount) {
          const i = nextIndex++
          await uploadOne(i)
        }
      }

      const workers = Array.from({ length: Math.min(CONCURRENCY, totalCount) }, () => worker())
      await Promise.all(workers)
      accountSession.assert(account)

      await finishTransfer(taskData.taskId,uploadedFiles,failedFileNameList.length,uploadVersion,account)
    } catch (error) {
      if(!current())return
      console.error('上传 OSS 失败:', error)
      ElMessage.error(error.response?.data?.message || error.message || '上传未完成')
    } finally {
      if(current()) { uploadingToOss.value = false; activeUploadTaskId.value = null }
    }
  }

  // ==================== 断点续传 ====================

  const resumeUploadToOss = async (taskId, remainingFilesData) => {
    const account=accountSession.stamp(),current=()=>accountSession.current(account)
    accountSession.assert(account)
    // remainingFilesData: [{ file: File, fileName, contentType, relativePath }]
    const taskStore = useTaskStore()

    const existingTask = taskStore.taskList.find(t => t.taskId === taskId)
    if (!existingTask) {
      ElMessage.error('任务不存在，无法续传')
      return
    }

    uploadingToOss.value = true
    activeUploadTaskId.value = taskId

    try {
      if (!remainingFilesData.length) {
        if (existingTask.uploadedFiles?.length !== existingTask.imageCount) throw new Error('请重新选择完整的原文件夹')
        await finishTransfer(taskId, existingTask.uploadedFiles, 0, resourceVersion(existingTask), account)
        return
      }
      // 若内存中的单次 PostObject Policy 仍未过期，直接复用（零后端重新签名请求）；否则请求后端重新签发 1 次 Policy
      const cached = activeBatchPolicies.get(taskId)
      const reusableTargets = cached && isPostPolicyValid(cached.postPolicy)
        ? remainingFilesData.map(item => cached.targetByPath.get(item.relativePath || item.fileName))
        : null
      let resumePostPolicy = null
      let resumeUploadUrls = null
      let uploadVersion = resourceVersion(existingTask)

      if (reusableTargets && reusableTargets.every(Boolean)) {
        resumePostPolicy = cached.postPolicy
        resumeUploadUrls = reusableTargets
        taskStore.pushTaskLog(taskId, `复用未过期的单次 PostObject Policy，续传剩余 ${resumeUploadUrls.length} 张图片。`)
      } else {
        const resumeResponse = await request.post(`/api/detection/tasks/${taskId}/upload-urls/resume`, {
          files: remainingFilesData.map(item => ({
            fileName: item.fileName,
            contentType: item.contentType,
            relativePath: item.relativePath,
            fileSize: item.fileSize
          }))
        },{_accountStamp:account,headers:mutationHeaders(resourceVersion(existingTask))})

        accountSession.assert(account)
        if (!resumeResponse.data || resumeResponse.data.code !== 200) {
          throw new Error(resumeResponse.data?.message || '续传请求失败')
        }

        const resumeData = resumeResponse.data.data
        uploadVersion = responseResourceVersion(resumeResponse)
        taskStore.updateTask(taskId,{version:uploadVersion,mutationVersion:uploadVersion})
        resumePostPolicy = resumeData.postPolicy || null
        resumeUploadUrls = resumeData.uploadUrls
        if (resumePostPolicy) {
          const targetByPath = cached?.targetByPath || new Map()
          for (let idx = 0; idx < remainingFilesData.length; idx++) {
            const f = remainingFilesData[idx]
            const u = resumeUploadUrls[idx]
            if (f && u) targetByPath.set(f.relativePath || f.fileName, u)
          }
          activeBatchPolicies.set(taskId, { postPolicy: resumePostPolicy, targetByPath })
        }
        taskStore.pushTaskLog(taskId, `续传开始，剩余 ${resumeUploadUrls.length} 张待上传。`)
      }

      const totalCount = resumeUploadUrls.length
      const prevUploaded = existingTask.uploadedFiles || []
      const prevCompleted = prevUploaded.map(f => f.relativePath || f.fileName)

      const uploadedFiles = new Map(prevUploaded.map(item => [item.objectKey, item]))
      const completedFileNames = [...prevCompleted]
      const failedFileNameList = []

      taskStore.saveFileState(taskId, {
        total: existingTask.imageCount,
        completed: completedFileNames,
        failed: failedFileNameList,
        currentIndex: existingTask.imageCount - totalCount
      },account)

      // 并发上传池：优先 OSS PostObject 单次签名直连，自动回退代理
      const CONCURRENCY = 8
      let nextIndex = 0
      const batchUploader = createOssBatchUploader({
        account,
        postPolicy: resumePostPolicy,
        onFallback: () => {
          if (current()) taskStore.pushTaskLog(taskId, '续传时 OSS 直连不可用，已自动回退至代理通道 (/oss-upload/)。')
        }
      })

      const uploadOne = async (i) => {
        if(!current())return
        const uploadItem = resumeUploadUrls[i]
        const item = remainingFilesData[i]
        if (!item) {
          failedFileNameList.push(uploadItem?.fileName || `索引${i}`)
          return
        }

        try {
          await batchUploader.uploadObject({
            objectKey: uploadItem.objectKey,
            fileName: uploadItem.fileName,
            putUrl: uploadItem.putUrl,
            file: item.file,
            contentType: item.contentType
          })
          if(!current())return
          uploadedFiles.set(uploadItem.objectKey, { fileName: uploadItem.fileName, objectKey: uploadItem.objectKey, relativePath: item.relativePath })
          completedFileNames.push(item.relativePath)
        } catch (err) {
          if(!current())return
          console.error(`[续传失败] ${uploadItem.fileName}:`, err.message)
          failedFileNameList.push(item.relativePath)
        }

        if(!current())return
        const totalDone = completedFileNames.length + failedFileNameList.length
        const overallProgress = Math.round((totalDone / existingTask.imageCount) * 34)
        const failInfo = failedFileNameList.length > 0 ? `，${failedFileNameList.length} 张失败` : ''
        taskStore.updateTask(taskId, {
          progressPercent: overallProgress,
          message: `已上传 ${completedFileNames.length}/${existingTask.imageCount}${failInfo}`
        })
        taskStore.saveFileState(taskId, {
          total: existingTask.imageCount,
          completed: completedFileNames,
          failed: failedFileNameList,
          currentIndex: totalDone
        },account)
        taskStore.saveTaskList(account)
      }

      const worker = async () => {
        while (current() && nextIndex < totalCount) {
          const i = nextIndex++
          await uploadOne(i)
        }
      }

      await Promise.all(Array.from({ length: Math.min(CONCURRENCY, totalCount) }, () => worker()))
      accountSession.assert(account)

      await finishTransfer(taskId,[...uploadedFiles.values()],failedFileNameList.length,uploadVersion,account)
    } catch (error) {
      if(!current())return
      console.error('续传失败:', error)
      ElMessage.error(`续传失败: ${error.message || '未知错误'}`)
    } finally {
      if(current()) { uploadingToOss.value = false; activeUploadTaskId.value = null }
    }
  }

  return {
    uploadingToOss,
    activeUploadTaskId,
    uploadBatchToOss,
    resumeUploadToOss,
    retryUploadConfirmation
  }
})
