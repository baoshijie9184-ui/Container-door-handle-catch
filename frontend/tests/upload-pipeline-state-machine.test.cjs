const test = require('node:test')
const assert = require('node:assert/strict')
const { importFrontendModule } = require('./helpers/project-source.cjs')

test('resolves five-stage upload stepper across normal progression and stage-specific error loops', async () => {
  const { resolveUploadStepper, pipelineActionKind } = await importFrontendModule('src', 'utils', 'uploadPipelineStateMachine.js')

  const draftErr = resolveUploadStepper('DRAFT_FAILED')
  assert.deepEqual(draftErr.map(s => s.status), ['error', 'pending', 'pending', 'pending', 'pending'])
  assert.equal(pipelineActionKind('DRAFT_FAILED'), 'RETRY_DRAFT')

  const presignErr = resolveUploadStepper('PRESIGN_FAILED')
  assert.deepEqual(presignErr.map(s => s.status), ['done', 'error', 'pending', 'pending', 'pending'])
  assert.equal(pipelineActionKind('PRESIGN_FAILED'), 'RETRY_PRESIGN')

  const transferActive = resolveUploadStepper('TRANSFERRING')
  assert.deepEqual(transferActive.map(s => s.status), ['done', 'done', 'active', 'pending', 'pending'])

  const integrityErr = resolveUploadStepper('INTEGRITY_FAILED')
  assert.deepEqual(integrityErr.map(s => s.status), ['done', 'done', 'done', 'error', 'pending'])
  assert.equal(pipelineActionKind('INTEGRITY_FAILED'), 'REPAIR_INTEGRITY')

  const metadataErr = resolveUploadStepper('METADATA_FAILED')
  assert.deepEqual(metadataErr.map(s => s.status), ['done', 'done', 'done', 'done', 'error'])
  assert.equal(pipelineActionKind('METADATA_FAILED'), 'RETRY_FINALIZE')

  const completed = resolveUploadStepper('DRAFT_CREATED', 'uploaded')
  assert.deepEqual(completed.map(s => s.status), ['done', 'done', 'done', 'done', 'done'])
})

test('classifies presign permission errors, OSS policy expiry text, and pinpoints defective files without losing intact ones', async () => {
  const {
    classifyPresignFailure,
    isOssSignatureExpiredText,
    reconcileDefectiveFiles
  } = await importFrontendModule('src', 'utils', 'uploadPipelineStateMachine.js')

  assert.equal(classifyPresignFailure({ response: { status: 403 } }).code, 'PERMISSION_DENIED')
  assert.equal(classifyPresignFailure({ response: { status: 409, data: { message: '已封存' } } }).code, 'STATE_CONFLICT')
  assert.equal(classifyPresignFailure({ message: 'Network Error' }).code, 'PRESIGN_RETRYABLE')

  assert.equal(isOssSignatureExpiredText('<Error><Code>AccessDenied</Code><Message>Request has expired.</Message></Error>'), true)
  assert.equal(isOssSignatureExpiredText('InvalidPolicyDocument'), true)
  assert.equal(isOssSignatureExpiredText('Connection reset by peer'), false)

  const uploaded = [
    { fileName: 'a.jpg', objectKey: 'CDHC/SC-1/images/a.jpg', relativePath: 'batch/a.jpg' },
    { fileName: 'b.jpg', objectKey: 'CDHC/SC-1/images/b.jpg', relativePath: 'batch/b.jpg' },
    { fileName: 'c.jpg', objectKey: 'CDHC/SC-1/images/c.jpg', relativePath: 'batch/c.jpg' }
  ]
  const defective = [
    { objectKey: 'CDHC/SC-1/images/b.jpg', fileName: 'b.jpg', relativePath: 'batch/b.jpg', reason: 'SIZE_MISMATCH', expectedBytes: 1024, actualBytes: 120 },
    { objectKey: 'CDHC/SC-1/images/c.jpg', fileName: 'c.jpg', relativePath: 'batch/c.jpg', reason: 'MISSING', expectedBytes: 2048, actualBytes: null }
  ]
  const reconciled = reconcileDefectiveFiles(uploaded, defective)
  assert.deepEqual(reconciled.intactFiles, [uploaded[0]])
  assert.match(reconciled.formattedDefects[0].summary, /字节不一致.*1024.*120/)
  assert.match(reconciled.formattedDefects[1].summary, /缺失/)
})
