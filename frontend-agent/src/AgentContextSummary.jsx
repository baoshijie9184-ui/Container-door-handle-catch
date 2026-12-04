import React from 'react';
import {Files,FileText,TriangleAlert} from 'lucide-react';
import {contextPresentation} from '../../frontend/src/utils/contextPresentation';
import '../../frontend/src/assets/agent-context-summary.css';
export default function AgentContextSummary({item,files=[],filesEnabled=false,onOpenFiles}){
 const view=contextPresentation(item),canOpenFile=filesEnabled && !!view.fileId && files.some(file=>file?.id===view.fileId);
 const Icon=view.invalidated?TriangleAlert:view.offloaded?Files:FileText;
 return <section className="wb-context-summary" aria-label="上下文记录与覆盖范围" data-invalid={view.invalidated}>
  <p className="wb-context-explanation"><Icon size={16} aria-hidden="true"/><span>{view.explanation}</span></p>
  <dl className="wb-context-scope"><dt>记录所属范围</dt><dd>{view.scope}</dd>{!view.offloaded&&<><dt>{view.cutoffLabel}</dt><dd>{view.cutoff}</dd></>}</dl>
  {!view.offloaded?<><div className="wb-context-counts"><div><span>压缩前字符数</span><strong>{view.before}</strong></div><div><span>压缩后字符数</span><strong>{view.after}</strong></div></div><p className="wb-context-change">{view.change}</p><p className="wb-note">按本条记录的字符数比较，不换算 Token、账单或可用上下文容量。</p></>:<>
   <p className="wb-context-size"><span>已记录内容大小</span><strong>{view.bytes} 字节</strong></p>
   {canOpenFile&&<button type="button" className="wb-context-files" onClick={onOpenFiles}><Files size={15} aria-hidden="true"/>查看文件</button>}
   <details className="wb-context-identifiers"><summary>核对记录编号与内容摘要</summary><dl><dt>记录编号</dt><dd><code>{view.fileId||'编号未记录或格式未知'}</code></dd><dt>SHA-256</dt><dd><code>{view.sha256||'摘要未记录或格式未知'}</code></dd></dl></details>
  </>}
 </section>;
}
