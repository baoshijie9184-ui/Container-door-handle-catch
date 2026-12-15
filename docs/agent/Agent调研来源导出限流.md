# Agent 调研来源导出限流

调研来源导出增加可选的账号限额。启用后，同一账号的所有运行、会话和后端实例共用一个数据库计数，默认在一个 60 秒固定窗口内允许生成 5 份文件。其他账号独立计数，读取来源不计入额度。

## 行为与边界

首次成功导出开启时间窗，到期后的下一次成功导出重新开启。达到上限返回 HTTP 429、`Retry-After` 整数秒及 `Cache-Control: no-store`，不返回附件或导出编号。前端显示经过校验的等待秒数，保留重新确认流程，不定时重试、不自动下载，也不展示服务端异常原文。

这是固定窗口计数，窗口边界附近可能连续完成两批请求，不承诺任意滚动 60 秒最多 5 次。它限制成功生成并提交审计的文件数量，不替代网关对恶意请求、失败请求及连接数的限制。

服务端先核对本人运行，再通过账号主键行锁串行分配额度；在取得锁后读取数据库时间，并重新授权读取来源，过滤等待期间已过期的内容。计数、文件生成及 V33 摘要审计使用同一事务。编码、大小检查或审计失败均回滚计数，不交付文件；数据库故障不会自动降级为不限流。事务超时沿用导出服务的 15 秒设置。

服务器成功提交后若浏览器断网，额度和审计仍保留，因为文件已生成；重新确认会使用新额度及导出编号。审计不证明用户已保存文件，哈希不证明来源结论真实。

## 迁移与启用

已有 V16、V31、V33 的 MySQL 8 环境，在备份并核对目标库后执行：

```sql
SOURCE /path/to/sql/mysql/migration-V35-agent-research-export-limit.sql;
```

V35 只新增 `agent_research_export_limit`，每个导出账号一行，含账号主键、窗口到期时间和成功次数。无正文、地址或历史明细，不扫描审计表；读写以账号主键定位。AI 模块的 classpath 副本与归档 SQL 保持一致，不自动执行迁移。

```dotenv
AGENT_RUN_JOURNAL_ENABLED=true
AGENT_RESEARCH_EVIDENCE_ENABLED=true
AGENT_RESEARCH_EXPORT_ENABLED=true
AGENT_RESEARCH_EXPORT_RATE_LIMIT_ENABLED=true
AGENT_RESEARCH_EXPORT_MAX_PER_WINDOW=5
AGENT_RESEARCH_EXPORT_WINDOW_SECONDS=60
```

限流开关默认 false，旧部署关闭时不读取 V35 表。来源、导出、限流三个开关同时开启才装配限流服务；缺表或参数越界会阻止启用。次数范围 1—100，窗口范围 1—3600 秒。多实例必须共用主库并保持相同参数；修改参数重启后，已有窗口的截止时间保留，新的次数上限立即生效，下一窗口使用新的时长。应用重启保留当前计数。

跨域部署默认暴露 `Retry-After`；如自行覆盖 CORS 响应头列表，需保留此头及 `X-Export-Id,X-Content-SHA256`。旧前端收到 429 仍会进入原有失败提示，新前端读取不到合法等待秒数时显示稍后重试，不解析任意服务端正文。

回退将限流开关设为 false 并重启，恢复原导出行为，保留计数表和审计。如果需要停止导出，应关闭 `AGENT_RESEARCH_EXPORT_ENABLED`。不删除旧表、不清理已下载文件。

## 开源参考

实现前检索 [Bucket4j](https://github.com/bucket4j/bucket4j)，核对其 [Apache-2.0 许可证](https://github.com/bucket4j/bucket4j/blob/master/LICENSE.txt)、Java 17 构件与 JDBC 后端；2026-10-17 读取[仓库元数据](https://api.github.com/repos/bucket4j/bucket4j)，未归档，最近推送为 2026-10-04。Bucket4j 适合通用令牌桶限流；本功能需要与已有文件审计同事务提交，采用项目现有 Spring JDBC/MySQL 账号锁方式自行实现固定窗口，不复制开源代码或增加依赖。

## 验证与待办

隔离 H2 测试覆盖账号跨运行/实例共享、双服务并发争抢最后额度及首次插入、其他账号独立、确认和私有运行权限、窗口到期、等待秒数向上取整、新增与已有计数的审计失败回滚、数据库失败、事务约束、重新过滤来源、开关装配及配置范围。

API 验证 429 等待头与无附件响应；Node 验证提示边界及忽略异常正文；隔离浏览器验证等待提示、无自动重试/下载，并回归原导出校验、取消、迟到响应和手机流程。检查记录见 [开发进展](https://github.com/baoshijie9184-ui/Container-door-handle-catch/blob/d363b7dec2230a4a17f51877bf0bff1f74f1baeb/docs/%E5%BC%80%E5%8F%91%E8%BF%9B%E5%B1%95.md) 与 `work/research-limit-*.log`，截图为 `work/agent-trace/research-export-rate-limit-desktop.png`。

真实 MySQL 的 V35 执行、并发与执行计划验收及云端发布尚未完成。账号计数元数据的账号注销清理、审计保留期、下载幂等和网关整体限流仍待完善，P15 保持部分完成。

2026-10-17 验证结果：

| 检查 | 结果 |
| --- | --- |
| 完整 Maven `clean verify` | 658 项：635 通过、23 个可选联调跳过、0 失败/错误；13 个模块成功 |
| 新增 Java 场景 | 19 项在完整验证中通过：13 项限额/事务测试、5 项装配测试、1 项 API 测试 |
| 主站 / 独立聊天 Node | 92 / 5 项通过 |
| 追溯浏览器回归 | 83 项通过，JavaScript 错误为 0，超限截图已复核 |
| 主站生产构建 | 通过 |
| V35 两份 SQL SHA-256 | 均为 `80F69B6A2125FE5426D5CD6179D94607B36AB141147CB381389B1DE199B93293` |
| `git diff --check` | 通过 |

本轮未提交、推送、执行真实库 DDL 或发布 本机 Ubuntu。临时预览已关闭，原服务器访问隧道保留。
