const test = require('node:test')
const assert = require('node:assert/strict')
const { importFrontendModule } = require('./helpers/project-source.cjs')

const files = [{relativePath:'批次/门左/a.jpg'}, {relativePath:'批次/门右/a.jpg'}]

test('imports capture fields and attaches notes to full folder-relative paths', async () => {
  const { folderRoot, parseUploadMetadata } = await importFrontendModule('src', 'utils', 'uploadMetadata.js')
  const root = folderRoot(files)
  assert.equal(root, '批次')
  const input = {
    schemaVersion:1,
    captureInfo:{captureDate:'2026-11-21',collector:'EMP-01'},
    notes:'批次登记',
    images:[{path:'门右/a.jpg',notes:'右侧',attributes:{位置:'右门'}}]
  }
  assert.deepEqual(parseUploadMetadata('\uFEFF'+JSON.stringify(input),files,root), {
    captureInfo:input.captureInfo,notes:input.notes,images:input.images
  })
})

test('rejects invalid dates, unknown keys and image references outside the chosen batch', async () => {
  const { parseUploadMetadata } = await importFrontendModule('src', 'utils', 'uploadMetadata.js')
  const parse = data => parseUploadMetadata(JSON.stringify(data),files,'批次')
  assert.throws(()=>parse({captureInfo:{captureDate:'2026-02-31'}}), /有效/)
  assert.throws(()=>parse({captureInfo:{city:'武汉市'}}), /未识别/)
  assert.throws(()=>parse({images:[{path:'a.jpg'}]}), /相对路径/)
  assert.throws(()=>parse({images:[{path:'../a.jpg'}]}), /相对路径/)
  assert.throws(()=>parse({images:[{path:'门左/a.jpg'},{path:'门左/a.jpg'}]}), /重复/)
  assert.throws(()=>parse({images:[{path:'门左/a.jpg',attributes:{位置:{latitude:10}}}]}), /文本/)
})

test('links the collection order to the actual upload batch in metadata', async () => {
  const {parseUploadMetadata} = await importFrontendModule('src', 'utils', 'uploadMetadata.js')
  const parse = (collectionNumber, uploadNumber) => parseUploadMetadata(JSON.stringify({collectionNumber, uploadNumber}),files,'批次')
  assert.equal(parse('cj-161', 'SC-161').collectionNumber, 'CJ-161')
  assert.throws(() => parse('CJ-161', 'SC-296'), /不对应/)
  assert.throws(() => parse('JC-161', 'SC-161'), /格式无效/)
})

test('generates and reimports a full folder manifest with disk provenance and counted photos', async () => {
  const { createFolderMetadata, parseUploadMetadata } = await importFrontendModule('src', 'utils', 'uploadMetadata.js')
  const captureInfo = {captureDate:'2026-05-20', captureTime:'2026-05-20T07:38:09', region:'上海市', captureLocation:'装配线',
    collector:'COL-002', collectorName:'李明', imageCount:2, storageDevice:'采集硬盘 B', storageFolder:'E:\\原图\\批次'}
  const annotated = {path:'门右/a.jpg',notes:'右门'}
  const manifest = createFolderMetadata(captureInfo, files, 'CJ-015', {notes:'交接',images:[annotated]})
  assert.deepEqual(manifest.images, [{path:'门左/a.jpg'}, annotated])
  assert.equal(manifest.rootDirectory, '批次')
  const imported = parseUploadMetadata(JSON.stringify({...manifest,taskId:'opaque',stage:'SC',operator:{},sourcePrefix:'CDHC/员工/'}),files,'批次')
  assert.deepEqual(imported.captureInfo,captureInfo)
  assert.equal(imported.collectionNumber,'CJ-015')
  assert.deepEqual(imported.images,manifest.images)
  for (const change of [{captureTime:'2026-05-20T24:00:00'},{captureDate:'2026-05-19'},{imageCount:-1}])
    assert.throws(() => parseUploadMetadata(JSON.stringify({...manifest, captureInfo:{...captureInfo,...change}}),files,'批次'))
})

test('counts supported picture files regardless of browser MIME and resumes separate same-named photos', async () => {
  const {imageContentType,remainingFolderImages} = await importFrontendModule('src','utils','uploadMetadata.js')
  const folder = files.map(item => ({name:'a.jpg',webkitRelativePath:item.relativePath}))
  assert.deepEqual(['A.JPEG','B.PNG','C.BMP','D.WebP','E.GIF','F.TIF','G.TIFF','H.JFIF','metadata.json','jpg'].map(name => imageContentType({name})),
    ['image/jpeg','image/png','image/bmp','image/webp','image/gif','image/tiff','image/tiff','image/jpeg','',''])
  assert.deepEqual(remainingFolderImages(folder,[{fileName:'a.jpg',relativePath:folder[0].webkitRelativePath}]),[folder[1]])
  assert.deepEqual(remainingFolderImages(folder,[{fileName:'a.jpg'}]),folder)
})

test('derives Beijing default capture time from supervisor submission timestamps while remaining editable', async () => {
  const { handoffDefaultCaptureTime } = await importFrontendModule('src', 'utils', 'uploadMetadata.js')
  assert.equal(
    handoffDefaultCaptureTime({
      completedAt: '2026-12-07T15:41:55.454903942Z',
      createdAt: '2026-12-07T15:34:06.643621557Z'
    }),
    '2026-12-07T23:41:55'
  )
  assert.equal(
    handoffDefaultCaptureTime({ createdAt: '2026-11-26T01:55:00Z' }),
    '2026-11-26T09:55:00'
  )
  assert.equal(handoffDefaultCaptureTime(null), '')
  assert.equal(handoffDefaultCaptureTime({}), '')
})
