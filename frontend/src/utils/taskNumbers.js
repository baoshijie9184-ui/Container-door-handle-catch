export function normalizedTaskNumber(value) {
  if (typeof value !== 'string') return ''
  const match = /^(SC|JC|FJ|JY)(?:-R([1-9][0-9]{0,5}))?-([0-9]{1,19})$/i.exec(value.trim())
  if (!match) return ''
  const rawStage = match[1].toUpperCase(), round = match[2]
  const stage = rawStage === 'JY' ? 'FJ' : rawStage
  if (round && (stage === 'SC' || round === '1')) return ''
  const id = BigInt(match[3])
  if (id <= 0n || id > 9223372036854775807n) return ''
  return stage + (round ? '-R' + round : '') + '-' + String(id).padStart(3,'0')
}

// One batch per render pass, bounded and scoped to the authenticated account.
export function createTaskNumberLookup({session,fetcher}) {
  const cache=new Map(),pending=new Map();let queued=new Set(),scheduled=false,generation=0
  const clear=()=>{generation++;cache.clear();for(const p of pending.values())p.resolve(null);pending.clear();queued.clear()}
  session.onReset(clear)
  async function flush(){
    scheduled=false;const ids=[...queued].slice(0,100);ids.forEach(id=>queued.delete(id))
    if(!ids.length)return
    const stamp=session.stamp(),epoch=generation,waiters=ids.map(id=>[id,pending.get(id)])
    try {
      const response=await fetcher('/api/detection/task-references?'+new URLSearchParams({ids:ids.join(',')}),{cache:'no-store'},stamp)
      if(!response.ok)throw Error('Task reference unavailable')
      const rows=await response.json();session.assert(stamp)
      if(!Array.isArray(rows)||epoch!==generation)throw Error('Stale task references')
      for(const [id,p] of waiters){
        const row=rows.find(r=>r&&typeof r.taskId==='string'&&/^[A-Za-z0-9_-]{1,128}$/.test(r.taskId)&&normalizedTaskNumber(r.taskNumber)===r.taskNumber&&(r.taskId===id||r.taskNumber===normalizedTaskNumber(id)))
        const value=row?{taskId:row.taskId,taskNumber:row.taskNumber,uploadNumber:normalizedTaskNumber(row.uploadNumber)||null,detectionNumber:normalizedTaskNumber(row.detectionNumber)||null,verificationNumber:normalizedTaskNumber(row.verificationNumber)||null}:null
        if(value&&normalizedTaskNumber(id)){if(cache.size>=1000)cache.delete(cache.keys().next().value);cache.set(id,value)}
        p?.resolve(value)
      }
    }catch{for(const [,p] of waiters)p?.resolve(null)}
    finally{for(const [id,p] of waiters)if(pending.get(id)===p)pending.delete(id);if(queued.size)schedule()}
  }
  function schedule(){if(!scheduled){scheduled=true;queueMicrotask(flush)}}
  return {
    clear,
    lookup(id){
      if(typeof id!=='string'||!id.match(/^[A-Za-z0-9_-]{1,128}$/)||!session.state.authenticated)return Promise.resolve(null)
      if(cache.has(id))return Promise.resolve(cache.get(id))
      if(pending.has(id))return pending.get(id).promise
      let resolve;const promise=new Promise(r=>resolve=r);pending.set(id,{promise,resolve});queued.add(id);schedule();return promise
    }
  }
}
