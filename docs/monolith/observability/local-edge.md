# 本机入口与可选 AI 网关

```text
浏览器 → Nginx :8080 → Spring Boot                  页面、业务 API、SSE
Spring Boot → 内网 Higress → 模型 API / MCP 运行器  显式启用时
Spring Boot / Mem0 → OpenTelemetry Collector → Langfuse
Prometheus → 业务、Worker 和 Mem0 指标
```

Nginx 是本机唯一业务入口，绑定 `127.0.0.1:8080`，托管 Vue 和 `/agent-ui/` 下的 React。`/api/`、`/agui/` 直接转发 Spring Boot，流式响应关闭缓冲；模型和 MCP 的 `/llm/`、`/mcp/` 传输路径不对浏览器开放。未启用内网网关时，模型直连、固定 Fetch 使用受控 Stdio；启用后，后端通过 Higress 调用模型和 MCP 运行器，个人旧安装须按下方流程迁移。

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

## 本机启用操作

`script/local/enable-private-ai-gateway.py` 使用 `work/private-ai-gateway-8080` 的本轮固定镜像与私有凭据。先构建 `deploy/mcp/Dockerfile`、`Dockerfile.egress` 和 `deploy/higress/Dockerfile`，分别保存 `runner.iid`、`egress.iid`、`gateway.iid`。`prepare` 保存原部署身份，生成仅内网网关的启动器；不启动服务。固定提交及 MCP 回归通过后，`infrastructure` 启动网关、运行器和出口代理，`verify-private-ai-infrastructure.py` 验证签名、实际 Fetch、取消、网络限制和模型上游连通性。

基础设施通过后，`activate` 新鲜备份业务库，确认无活动 Agent/安装/上传，只重启原镜像的 Spring Boot 以切换传输方式，重新加载原 Nginx 的后端地址。8080、Vue/React 文件、Nginx 容器和数据目标保持不变。启用时一并打开已有 MCP 版本生命周期与安装退出核对，使新网关安装具有不可变版本和可追溯退出回执。未启用自动镜像删除。

启用成功后，统一启动器 `work/single-local-8080/main` 指向本轮可选网关编排；后续业务发布必须沿用它，保留当前模型/MCP 传输设置，不绕回仅入口层的旧启动器。

本机现有模型出口通过 `AI_GATEWAY_MODEL_PROXY_URL` 传入 Higress，限制为不带凭据的固定 HTTP CONNECT 代理 IP。三个模型集群先建立并验证供应商的 TLS，再通过仅监听容器回环地址的 TCP 隧道发送 CONNECT；MCP、业务和遥测流量不走该模型代理。实现依据 [Envoy TCP over HTTP CONNECT](https://www.envoyproxy.io/docs/envoy/latest/intro/arch_overview/http/upgrades#tunneling-tcp-over-http)。当前 Higress 内 Envoy 为 1.36.12，但未编入 `http_11_proxy` transport 扩展，因此使用内置的 TCP proxy 隧道。

本机出口代理只接收应用桥接子网的连接，所以 local overlay 将 Squid 接入该网段。Fetch 执行容器仍只连接 `internal=true` 的 `mcp-exec` 网络，不能直接出网；Squid 在交给上级代理前拒绝私网、云元数据和本机地址。模型隧道只监听容器内 `127.0.0.1:28443–28445`，避开 Higress 自带控制服务的端口。

本机每账号 MCP 安装存储配额为 512 MiB。启用生命周期检查时，主管账号已保留两份旧 Stdio 安装，共 273,809,039 字节，超过旧默认值 256 MiB；提高配额用于保留迁移前文件及版本依据。网关安装只写账号自己的清单，执行镜像由运行器共享，仍保留配额检查和独立执行限制。

本机公网连接需要现有网络代理时，`MCP_EGRESS_PARENT_PROXY_URL` 为 Squid 配置固定父代理，客户端仍须经过 Squid 的公开地址、端口及本机地址限制，工具容器不能直连父代理或公网。禁止目标还包含本机 IPv4 地址与观测到的公网出口地址。

`verify-private-ai-gateway.cjs` 从 8080 登录 SUP-001 和 DET-001，使用真实账号接口安装或迁移、核验并启用 Fetch；主管通过 Vue、张三通过 React 各完成实际模型与 MCP 调用，核对跨账号拒绝，随后归档本轮对话，保留安装与审计。`readback-private-ai-gateway.py` 关联数据库执行回执、网关成功路由、Langfuse 和 Prometheus。已有其他账号安装不批量迁移。

切换后端健康失败且尚未迁移账号时，脚本在同一业务库恢复原直连/Stdio 配置。账号迁移开始后的失败保留回执并前向修复，不用旧库快照覆盖新写入。人工停用网关时必须先核对已迁移的安装，不能仅停止 Higress 容器。
