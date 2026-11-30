import React,{useEffect,useState} from 'react';
import {taskNumbers,normalizedTaskNumber} from '../../frontend/src/utils/taskNumberClient';
export default function TaskNumber({taskId,number,resolve=true}){
 const fallback=normalizedTaskNumber(number)||normalizedTaskNumber(taskId)||taskId||'未记录';
 const [resolved,setResolved]=useState(null);
 useEffect(()=>{let current=true;setResolved(null);if(resolve&&!normalizedTaskNumber(number)&&!normalizedTaskNumber(taskId)&&taskId)taskNumbers.lookup(taskId).then(row=>{if(current&&row)setResolved({id:taskId,number:row.taskNumber})});return()=>{current=false}},[taskId,number,resolve]);
 return <span className="task-number" title={taskId||undefined}>{resolved?.id===taskId?resolved.number:fallback}</span>;
}
