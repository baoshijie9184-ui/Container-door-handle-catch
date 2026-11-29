export const employeeTypeOptions = [
  { value: 'SUPERVISOR', label: '主管', prefix: 'SUP' },
  { value: 'DETECTION', label: '门把手检测人员', prefix: 'DET' },
  { value: 'COLLECTION', label: '门把手图片采集人员', prefix: 'COL' },
  { value: 'MAINTENANCE', label: '设备维护人员', prefix: 'MNT' }
]

export const creatableEmployeeTypeOptions = employeeTypeOptions.filter(item => item.value !== 'SUPERVISOR')

export function validStaffEmployeeNumber(type, number) {
  const option = creatableEmployeeTypeOptions.find(item => item.value === type)
  return !!option && new RegExp('^' + option.prefix + '-(?!000)[0-9]{3}$').test(number || '')
}

export function employeeIdentityOptions(isEdit, originalType) {
  return isEdit && originalType === 'SUPERVISOR'
    ? employeeTypeOptions.filter(item => item.value === 'SUPERVISOR')
    : creatableEmployeeTypeOptions
}

export function employeeTypeLabel(type) {
  return employeeTypeOptions.find(item => item.value === type)?.label || type || '岗位未记录'
}

export function employeeNumberPrefix(type) {
  return employeeTypeOptions.find(item => item.value === type)?.prefix || ''
}

export function employeeNumberSuffix(number) {
  return (number || '').trim().replace(/^(EMP|SUP|DET|COL|MNT)-/i, '')
}

export function employeeNumberFor(type, number) {
  const prefix = employeeNumberPrefix(type)
  if (!prefix) return (number || '').trim()
  const serial = employeeNumberSuffix(number)
  const suffix = /^0[0-9]{3}$/.test(serial) ? serial.slice(1) : serial
  return suffix ? prefix + '-' + suffix : ''
}
