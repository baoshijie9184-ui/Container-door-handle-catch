import request from './request'

export function getWorkUnitSummary() {
  return request.get('/api/dashboard/work-unit-summary')
}

export function getDuplicateSummary() {
  return request.get('/api/dashboard/duplicate-summary')
}
