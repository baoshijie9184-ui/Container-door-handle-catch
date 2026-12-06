<template><span class="task-number" :title="taskId || undefined">{{ label || '未记录' }}</span></template>
<script setup>
import {ref,watch,onBeforeUnmount} from 'vue'
import {taskNumbers,normalizedTaskNumber} from '@/utils/taskNumberClient'
const props=defineProps({taskId:String,number:String,stage:String,resolve:{type:Boolean,default:true}})
const label=ref('');let revision=0
watch(()=>[props.taskId,props.number,props.stage,props.resolve],async()=>{
 const current=++revision
 label.value=normalizedTaskNumber(props.number)||normalizedTaskNumber(props.taskId)||props.taskId||''
 if(!props.resolve||normalizedTaskNumber(props.number)||normalizedTaskNumber(props.taskId)||!props.taskId)return
 const row=await taskNumbers.lookup(props.taskId)
 const resolved=((props.stage==='FJ'||props.stage==='JY')?row.verificationNumber:props.stage==='SC'?row.uploadNumber:props.stage==='JC'?row.detectionNumber:null)||row.taskNumber
 if(current===revision&&row)label.value=normalizedTaskNumber(resolved)||resolved
},{immediate:true})
onBeforeUnmount(()=>revision++)
</script>
