const test = require('node:test'), assert = require('node:assert/strict')
const {importFrontendModule}=require('./helpers/project-source.cjs')
const modulePromise=importFrontendModule('src','utils','modelMaintenance.js')
test('image advice matches the actual source even when two images share a file name',async()=>{
  const {imageMaintenance}=await modulePromise
  const summary={groups:[{label:'维修',categories:[{code:'Bent',label:'弯曲'}]},
    {label:'替换',categories:[{code:'Missing',label:'缺失'}]}]}
  const pair={name:'a.jpg',ambiguous:true,original:{objectKey:'detection/a/a.jpg'}}
  const targets=[{imageName:'a.jpg',sourceKey:pair.original.objectKey,defectType:'Bent'},
    {imageName:'a.jpg',sourceKey:'detection/b/a.jpg',defectType:'Missing'},
    {imageName:'a.jpg',defectType:'Bent'}]
  assert.deepEqual(imageMaintenance(summary,targets,pair),[{label:'弯曲',action:'维修',count:1}])
  assert.deepEqual(imageMaintenance(summary,[],pair),[])
})

test('summarizeMaintenanceDistribution maps the 6 detection targets into the 3 maintenance categories', async () => {
  const { summarizeMaintenanceDistribution, maintenanceActionForCategory } = await modulePromise
  assert.equal(maintenanceActionForCategory('正常'), '正常（无需处理）')
  assert.equal(maintenanceActionForCategory('弯曲'), '维修')
  for (const label of ['形变', '锈蚀', '缺失', '结构损伤']) {
    assert.equal(maintenanceActionForCategory(label), '替换')
  }
  const summary = summarizeMaintenanceDistribution({ 正常: 50, 弯曲: 10, 形变: 12, 锈蚀: 8, 缺失: 15, 结构损伤: 5 })
  assert.equal(summary.length, 3)
  assert.deepEqual(
    summary.map(g => ({ code: g.code, label: g.label, count: g.count, percentText: g.percentText })),
    [
      { code: 'NONE', label: '正常', count: 50, percentText: '50.0%' },
      { code: 'REPAIR', label: '维修', count: 10, percentText: '10.0%' },
      { code: 'REPLACE', label: '替换', count: 40, percentText: '40.0%' }
    ]
  )
})
