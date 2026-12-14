import request from './request'

export const assignDetectionQualityTask = (taskId, payload) => request.post(`/api/detection/tasks/${taskId}/assignment`, payload)

export const reviewDetectionTask = (taskId, payload) => request.post(`/api/detection/tasks/${taskId}/review`, payload)

export const disposeDetectionTask = (taskId, payload) => request.post(`/api/detection/tasks/${taskId}/disposition`, payload)

export const submitDetectionReworkResult = (taskId, payload) => request.post(`/api/detection/tasks/${taskId}/rework-result`, payload)

export const fetchQualityReport = (taskId) => request.get(`/api/detection/tasks/${taskId}/quality-report`)

export const fetchDetectionTaskTrace = (taskId, config = {}) => request.get(`/api/detection/tasks/${encodeURIComponent(taskId)}/trace`, config)
