import React from 'react';
import {FileCheck,TriangleAlert} from 'lucide-react';
import {tokenDisplay} from '../../frontend/src/utils/agentWorkbench';
import {traceDuration} from '../../frontend/src/utils/agentTrace';
import {workbenchUsagePurpose} from '../../frontend/src/utils/workbenchPresentation';
export default function AgentUsageSummary({data}){
 return <section className="wb-usage" aria-label="模型用量与上下文估算">
  <p className="wb-usage-purpose">{workbenchUsagePurpose(data.purpose)}</p><p className="wb-usage-model">{data.modelId||'模型未记录'}</p>
  <div className="wb-token-pair"><div><span>输入 Token</span><strong>{tokenDisplay(data.inputTokens)}</strong></div><div><span>输出 Token</span><strong>{tokenDisplay(data.outputTokens)}</strong></div></div>
  <dl className="wb-usage-timing"><dt>已记录模型耗时</dt><dd>{traceDuration(data.durationMs)}</dd><dt>首段内容耗时</dt><dd>{traceDuration(data.firstContentMs)}</dd></dl>
  <details className="wb-context-estimates"><summary>上下文构成估算</summary><dl><dt>系统提示</dt><dd>{tokenDisplay(data.systemTokens)}</dd><dt>工具定义</dt><dd>{tokenDisplay(data.toolsTokens)}</dd><dt>历史消息</dt><dd>{tokenDisplay(data.messageTokens)}</dd></dl></details>
 </section>
}
