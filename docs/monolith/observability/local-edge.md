# 本机入口与可选 AI 网关

```text
浏览器 → Nginx :8080 → Spring Boot                  页面、业务 API、SSE
Spring Boot → 内网 Higress → 模型 API / MCP 运行器  显式启用时
Spring Boot / Mem0 → OpenTelemetry Collector → Langfuse
Prometheus → 业务、Worker 和 Mem0 指标
```

Nginx 是本机唯一业务入口，绑定 `127.0.0.1:8080`，托管 Vue 和 `/agent-ui/` 下的 React。`/api/`、`/agui/` 直接转发 Spring Boot，流式响应关闭缓冲；模型和 MCP 的 `/llm/`、`/mcp/` 传输路径不对浏览器开放。当前模型保留直连，固定 Fetch 保留受控 Stdio；没有自动迁移已有安装、修改模型配置或重启数据服务。

`compose.local-edge.yml` 保留入口与 Collector，默认不包含 Higress。Collector 的应用 OTLP HTTP 入口和可选网关 OTLP gRPC 入口都留在容器网络；Langfuse 和 Prometheus 沿用原有数据及采集配置。移除浏览器入口上的 Higress 跨度后，业务 HTTP 跨度仍可按同一 `traceparent` 串联 Agent 执行。仅靠服务名通信不需要发布宿主机端口，见 [Docker Compose 网络说明](https://docs.docker.com/compose/how-tos/networking/)。

## 本机切换与恢复

沿用 `work/higress-otel/compose` 启动器（目录名是历史遗留）。`script/local/switch-nginx-entry.py prepare` 保存原入口配置、固定镜像和容器身份；使用 `deploy/nginx/Dockerfile.config` 从当前 Web 镜像构建配置更新，Vue/React 文件必须逐字节保持不变。全部代码整合、跳测试构建、固定提交后，运行 `verify-nginx-entry.py` 验证隔离 Nginx 的 API 请求头、错误响应、三个 SSE 路径、前端资源与可选 AI 叠加层。隔离容器不发布端口，也不连接业务库。

`switch-nginx-entry.py deploy` 消费本轮回执，只把 8080 从旧入口交给 Nginx，后端、数据和观测容器保持原身份。先等待运行中的 Agent/安装/上传结束，再停止旧入口并更新 Nginx。失败时恢复原 Web 镜像和无端口映射，通过原 Higress 容器重新接管同一后端；不回滚数据库。成功后用 `verify-nginx-entry-live.cjs` 核对主管/张三在两套页面的登录、业务读取、历史会话和权限边界，再用 `verify-nginx-observability.py` 读回 Langfuse HTTP 跨度及 Prometheus 采集状态，最后回收已停用的旧入口容器。本轮配置、回执与截图保存在 `work/nginx-entry-8080`。

## 按需启用内网 Higress

只有确实需要统一模型或 MCP 出口时，才叠加 [`compose.ai-gateway.yml`](../../../deploy/compose/compose.ai-gateway.yml)。按照 [固定 Fetch 网关协议](../../../deploy/mcp/README.md) 准备已核对的镜像、私有服务签名密钥、出口限制和安装迁移；不因改业务入口自动替用户迁移 Stdio 安装。

- 后端模型入口：`AGENT_MODEL_GATEWAY_BASE_URL=http://higress:8080`。
- 后端 MCP 入口：`AGENT_MCP_TRANSPORT=GATEWAY`、`AGENT_MCP_GATEWAY_URL=http://higress:8080/mcp/fetch`。
- `higress`、`mcp-runner`、`mcp-egress` 均不发布宿主机端口，Nginx 不依赖它们。
- `AI_GATEWAY_IMAGE` 可选固定内部网关镜像；`deploy/higress/Dockerfile` 不内置业务或控制台路由。配置生成器只生成 `/llm/` 和 `/mcp/fetch` 路由，并移除旧业务入口。
- 若需网关追踪，在本机网关私有环境中设置 `AI_GATEWAY_OTEL_HOST=doorhandle-traces.local`，由同一个 Collector 接收；未设置时不启用网关追踪。模型供应商凭据仍由后端管理，不写入网关路由文件。

不能只停止正在承担模型/MCP 请求的网关：应先停止相关调用并核对安装传输方式，按固定版本恢复后端直连/Stdio，再停用可选网关。业务登录与页面在两种配置下都继续经 Nginx → Spring Boot。
