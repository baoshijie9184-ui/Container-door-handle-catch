// Labels and actions come from the same rule used in the backend's quality report.
export const MAINTENANCE_DISTRIBUTION_GROUPS = [
  { code: 'NONE', label: '正常', actionLabel: '正常（无需处理）', color: '#52749a', categories: ['正常'] },
  { code: 'REPAIR', label: '维修', actionLabel: '维修', color: '#d97706', categories: ['弯曲'] },
  { code: 'REPLACE', label: '替换', actionLabel: '替换', color: '#dc2626', categories: ['形变', '锈蚀', '缺失', '结构损伤'] }
]

export function maintenanceActionForCategory(category) {
  if (typeof category !== 'string') return '待核对'
  const normalized = category.trim()
  const match = MAINTENANCE_DISTRIBUTION_GROUPS.find(group => group.categories.includes(normalized))
  return match ? match.actionLabel : '待核对'
}

export function summarizeMaintenanceDistribution(resultMap) {
  if (!resultMap || typeof resultMap !== 'object') return []
  const groups = MAINTENANCE_DISTRIBUTION_GROUPS.map(group => {
    const count = group.categories.reduce((sum, category) => {
      const value = Number(resultMap[category])
      return sum + (Number.isFinite(value) && value > 0 ? value : 0)
    }, 0)
    return {
      ...group,
      categoriesText: group.categories.join('、'),
      count
    }
  })
  const total = groups.reduce((sum, group) => sum + group.count, 0)
  return groups.map(group => ({
    ...group,
    percentText: total > 0 ? `${((group.count / total) * 100).toFixed(1)}%` : '0.0%'
  }))
}

export function maintenanceFor(summary, category) {
  if (typeof category !== 'string') return null
  const code = category.trim().toLowerCase()
  for (const group of summary?.groups || []) {
    const match = group.categories.find(item => item.code.toLowerCase() === code || item.label === code)
    if (match) return { category:match.label, action:group.label }
  }
  return null
}

export function imageMaintenance(summary, evidence, pair) {
  if (!pair || !Array.isArray(evidence)) return []
  const result = new Map()
  for (const target of evidence) {
    if (!target?.defectType) continue
    const original = pair.original?.objectKey, annotation = pair.annotation?.objectKey
    const comparable = (original && target.sourceKey) || (annotation && target.previewKey)
    const matches = comparable
      ? (original && original === target.sourceKey) || (annotation && annotation === target.previewKey)
      : !pair.ambiguous && pair.name && target.imageName === pair.name
    if (!matches) continue
    const match = maintenanceFor(summary,target.defectType)
    const label = match?.category || target.defectType
    const row = result.get(label) || { label, action:match?.action || '待核对', count:0 }
    row.count++
    result.set(label,row)
  }
  return [...result.values()]
}
