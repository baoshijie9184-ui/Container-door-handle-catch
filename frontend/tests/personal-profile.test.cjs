const test=require('node:test'),assert=require('node:assert/strict')
test('personal information submissions only carry the permitted fields and current observed version',async()=>{
 const {profileApplyPayload}=await import('../src/utils/personalProfile.js')
 const result=profileApplyPayload({id:'1',version:3},{name:'张三',contact:'zhang@example.com',gender:'男',employeeId:'2',employeeType:'SUPERVISOR',password:'forbidden'},' 更新邮箱 ','r1')
 assert.deepEqual(result,{requestId:'r1',expectedEmployeeVersion:3,changes:{name:'张三',gender:'男',contact:'zhang@example.com'},reason:'更新邮箱'})
 for(const version of [null,undefined,-1,NaN,1.1])assert.throws(()=>profileApplyPayload({version},{},'','r1'))
})
test('personal information comparison handles unfilled fields and actual edits',async()=>{
 const {profileChanges,profileHasChanges}=await import('../src/utils/personalProfile.js')
 const current={name:'张三',contact:null,gender:null,employeeNumber:'DET-001'}
 assert.equal(profileHasChanges(current,profileChanges(current)),false)
 assert.equal(profileHasChanges(current,{...profileChanges(current),contact:'zhang@example.com'}),true)
})
