const test = require('node:test')
const assert = require('node:assert/strict')
const { importFrontendModule, readFrontendFile } = require('./helpers/project-source.cjs')

test('new personnel choices exclude supervisor and bind each prefix to a three-digit serial', async () => {
  const { creatableEmployeeTypeOptions, employeeIdentityOptions, validStaffEmployeeNumber } = await importFrontendModule('src','utils','employeeNumbers.js')
  assert.deepEqual(creatableEmployeeTypeOptions.map(item=>item.value),['DETECTION','COLLECTION','MAINTENANCE'])
  assert.deepEqual(employeeIdentityOptions(false,'SUPERVISOR'),creatableEmployeeTypeOptions)
  assert.deepEqual(employeeIdentityOptions(true,'DETECTION'),creatableEmployeeTypeOptions)
  assert.deepEqual(employeeIdentityOptions(true,'SUPERVISOR').map(item=>item.value),['SUPERVISOR'])
  for (const option of creatableEmployeeTypeOptions) {
    assert.equal(validStaffEmployeeNumber(option.value,option.prefix+'-001'),true)
    assert.equal(validStaffEmployeeNumber(option.value,option.prefix+'-999'),true)
    for(const suffix of ['000','01','0001','1000','202602','LAB-01','１２３','']) assert.equal(validStaffEmployeeNumber(option.value,option.prefix+'-'+suffix),false)
    assert.equal(validStaffEmployeeNumber(option.value,'SUP-001'),false)
    assert.equal(validStaffEmployeeNumber(option.value,'EMP-001'),false)
  }
  assert.equal(validStaffEmployeeNumber('DETECTION','COL-001'),false)
  assert.equal(validStaffEmployeeNumber('SUPERVISOR','SUP-001'),false)
})

test('personnel numbers shorten four-digit zero-padded serials when selecting or changing positions', async () => {
  const { employeeNumberFor, employeeNumberSuffix, employeeTypeOptions } =
    await importFrontendModule('src', 'utils', 'employeeNumbers.js')
  for (const [role, prefix] of Object.entries({
    SUPERVISOR: 'SUP', DETECTION: 'DET', COLLECTION: 'COL', MAINTENANCE: 'MNT'
  })) {
    assert(employeeTypeOptions.some(option => option.value === role))
    for (const prior of ['0001', 'EMP-0001', 'DET-0001', 'col-0001']) {
      assert.equal(employeeNumberFor(role, prior), prefix + '-001')
    }
    assert.equal(employeeNumberFor(role, ''), '')
  }
  assert.equal(employeeNumberFor('DETECTION', 'LAB-INSPECTOR-01'), 'DET-LAB-INSPECTOR-01')
  assert.equal(employeeNumberSuffix('DET-LAB-INSPECTOR-01'), 'LAB-INSPECTOR-01')
})


test('serial shortening preserves significant digits and longer personnel numbers', async () => {
  const { employeeNumberFor } = await importFrontendModule('src', 'utils', 'employeeNumbers.js')
  for (const [input, expected] of [['0010','DET-010'],['0100','DET-100'],['0999','DET-999'],['1000','DET-1000'],['202602','DET-202602'],['001','DET-001']]) {
    assert.equal(employeeNumberFor('DETECTION',input),expected)
  }
})

test('personnel directory uses the same current route in navigation and the router', () => {
  const router = readFrontendFile('src', 'router', 'index.js')
  const navigation = readFrontendFile('src', 'layout', 'index.vue')
  assert.match(router, /path:\s*['"]employees['"]/)
  assert.match(navigation, /path:\s*['"]\/employees['"]/)
  assert.doesNotMatch(router, /path:\s*['"]\/?personnel['"]/)
})
