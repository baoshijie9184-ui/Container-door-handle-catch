# 单体通用中间件：运行追踪、指标与故障隔离

> 历史云端流程已退役，涉及远程控制器的步骤仅供查阅。当前操作以单机部署方案为准。

本轮按《第三个工作—技术方案》5.4/5.5调整现有模块化单体，不照搬微服务拓扑。保留 Java 17、Spring Boot 3.2.4、AgentScope Java 2.0.4；MySQL、Redis、Kafka、OSS 继续承担原业务职责。Qdrant/Mem0/经验召回由对应实现接入。业务表仍是已确认的 **29张目标表**；Langfuse 自身 PostgreSQL/ClickHouse 表是独立中间件内部结构，不回填业务库，也不算业务表精简成果。

## 默认路径与可选组件

- Java、检测 Worker、Mem0 直接通过 OTel HTTP/protobuf 向 Langfuse 发出安全追踪；不默认增加 OTel Collector、Jaeger 或 VictoriaLogs。
- Prometheus 从业务容器的私有端点采集指标，在 Alerts 页面显示规则状态。
- Langfuse 完整自建栈是单独 `langfuse` profile：Web、Worker、PostgreSQL、ClickHouse、专用 Redis、现有 OSS 的隔离前缀。不能用 MySQL 代替 PostgreSQL，不能省略 ClickHouse，也不能让业务 Redis 的淘汰策略承担 Langfuse 队列。
- 单体不引入 Seata、Nacos、Dubbo、额外业务网关或 Langfuse AI Gateway。保留的分布式历史设计和原数据不因本轮配置调整而删除。

观测入口为 `deploy/compose/compose.observability.monolith.yml`。`observability` profile 启动 Prometheus，`langfuse` profile 启动完整 Langfuse 栈。本机网关与实时追踪见 [单机 Higress 和 OpenTelemetry](local-edge.md)。

### 8080 本机共用 Redis

在本机观测配置之后叠加 [共享 Redis 配置](../../../deploy/compose/compose.langfuse-shared-redis.local.yml)。业务使用项目 Redis 的 DB 0，Langfuse Web 和 Worker 通过同一条私有连接串使用 DB 1。Redis 使用 AOF 和 `noeviction`，两者共享实例的内存和故障范围。本机 MinIO 继续保存原始追踪对象。

首次切换使用 [本机迁移入口](../../../script/local/share-langfuse-redis.py)。`prepare` 检查镜像和存储设置、保存原启动器，在受保护的文件里准备连接串。固定提交后执行 `rehearse` 检查隔离迁移，再执行 `activate`。迁移先停止 Langfuse 写入方，保留队列键、值与绝对过期时间。切换后执行 `verify-and-retire`，从 Langfuse 读回一条经过 Collector 的 8080 请求追踪，再移除原 Redis 容器。回执和 RDB 备份在 `work/langfuse-shared-redis-8080`，原数据卷保留。

若已选用共享实例后启动失败，使用同一连接配置修复，再执行 `start-target` 和 `verify-and-retire`。此时 DB 1 可能已有新任务，恢复工作以 DB 1 为准。

本轮验收必要组件 Qdrant、Resilience4j、OTel 和 Prometheus；完整 Langfuse 暂留配置，待资源审定后再部署。OTel 使用真实 SDK 向本轮自有假 HTTP 接收端导出，验证关联、协议、脱敏和失败隔离；该结果不代替后续 Langfuse 存储查询验收。

## 追踪只保留有用且有界的技术事实

`RoleAgentFactory` 为主 Agent、直接专业 Agent、工具委派创建的专业 Agent 安装 AgentScope 原生 `OtelTracingMiddleware`。Reactor 上下文传播运行编号、选定模型路由、模型配置版本、角色、工具策略版本和显式选用的 SOP 版本。实际请求模型与供应商用量由每次物理模型请求记录。同一次模型与工具调用共享 TraceID。异步 Kafka 工作使用独立 trace，通过业务分派编号和来源 TraceID 关联。

Langfuse 的 `GENERATION` 和 token 统计只来自实际供应商调用，每次尝试独立记录。AgentScope 的模型包装和原生 Agent、工具跨度继续展示在同一条调用链，向量检索和嵌入保持独立分类。Langfuse 中已经写入的观察记录按其原始类型保留，新规则适用于更新后的跨度。[Langfuse OTLP 属性映射](https://langfuse.com/integrations/native/opentelemetry)

导出白名单不包含账号、会话原值、问题、回复、图像、工具参数/结果、OSS key/预签名 URL、异常正文/堆栈、外部 baggage/tracestate。Java 在进入队列前生成独立安全快照，不间接持有原 span；再在出口做一次白名单。Python 的 owner/session/user 仅在提供 HMAC 私钥时导出伪名，缺少私钥则省略。

复用官方 `BatchSpanProcessor`，额外的非等待 admission 同时限制排队和正在导出的条目。Java 默认最多1024条、每批128条、导出超时3秒；SDK 属性最多48项、每项128字符、不保留事件和链接。队列满直接丢弃技术遥测并增加指标，导出失败不阻塞业务、不触发 Agent/工具重试。SDK 原始网络错误日志关闭，失败通过固定 reason 指标查看。

追踪默认关闭。Java 配置在 `doorhandle.observability`：

| 配置项 | 默认值/用途 |
| --- | --- |
| `tracing-enabled` | false |
| `endpoint` | 无默认；必须是完整 `/api/public/otel/v1/traces` HTTP(S) 地址 |
| `public-key-file`, `secret-key-file` | 私有挂载文件，不接受示例账号口令 |
| `service-name` | doorhandle-monolith |
| `sample-ratio` | 0.1；按 TraceID 比例决定，不信任外部 sampled flag 强制全采样 |
| `queue-size`, `batch-size`, `timeout-millis` | 1024、128、3000；启用时校验上下限 |
| `metrics-token-file` | 空则 `/actuator/prometheus` 一律401 |

单一 SDK 同时供 Micrometer 和 AgentScope 使用；不要再安装并行 Java agent/global SDK。Langfuse 接收 HTTP JSON/protobuf，不接受 OTLP gRPC，`localhost:4317` 不是有效的 Langfuse 接入地址。请求带 Basic 项目密钥及 `x-langfuse-ingestion-version: 4`。Python 的生命周期接口、私有指标端口和精确环境名见 [Python运行遥测](python-runtime.md)。

## 指标和权限保持原入口契约

后端继续在私有 Docker 网络 `backend:8080` 提供 `/actuator/health`，不为指标迁移原健康入口。只有精确 `/actuator/prometheus` 使用高优先级机器 Bearer 链；令牌从私有文件读取、常量时间比较，只接受 GET，不接收 query token，不授予业务权限。其他 Actuator 保留原业务认证；Nginx 拒绝对外代理 Actuator。Worker/Mem0 分别用容器私有9464/9465端口，不发布公网。

Prometheus 配置使用只读 token 文件和有界 scrape sample/label 数；不以 run/task/trace/session/user/动态模型编号做 label。指标包括 JVM、HTTP、业务 readiness、有限操作耗时、遥测积压、丢弃和导出失败。规则覆盖应用不可达、worker未就绪、遥测失败/丢弃、JVM堆压力和所在文件系统余量。

运行凭据目录只读挂载到`/run/observability-secrets`，文件为`metrics-token`、`langfuse-public-key`、`langfuse-secret-key`、可选`identity-hmac-key`。本机 Ubuntu上由Jenkins私有凭据准备步骤设置共享只读组（`OBSERVABILITY_SECRET_GID`默认10001）、目录0550和文件0440；Prometheus通过附加组读取，不改变上游默认运行UID。不要将真实凭据、展开后的Compose或带短期URL的夹具加入制品归档。

Prometheus 保存7天并设512MB TSDB保留目标；WAL、head和压缩过程仍需额外空间，512MB**不是整个目录硬限额**。新指标栈建议另留至少3GiB，实际以镜像、WAL和磁盘余量回读为准。

## Resilience4j 复用原治理门面

- 本地 `ModelCircuit` 使用 Resilience4j 2.4.0 CircuitBreaker 作为实际计数/许可引擎；门面保留连续失败、AUTH/QUOTA立即开路及长冷却、一个真实请求半开探测、代次栅栏和取消票据。没有额外付费探测调用。
- 版本化配置仍使用原 `RedisModelCircuit` Lua 原子协调；Redis不可用时保留失败，不回退进程内“假健康”，不削弱跨实例单探测或额度账本。
- Agent 模型服务在同一进程内让各路由和历史配置版本共用一个非等待 Resilience4j Bulkhead。`agentscope.models.max-concurrent-calls` 默认 32，满额在发出供应商请求前拒绝，取消后释放。
- 保留原首字/总超时、仅在尚未输出且原策略允许时选择备用、未知付费结果结算、工具确认/幂等和业务审计。没有包装整段 Agent 的 Retry，也不将配额或审计改为“遥测尽力写入”。

## Langfuse 完整自建需要先过资源门

官方v4列出的各组件生产最低资源合计 **9 vCPU / 21.5GiB内存**，不含对象存储和本项目业务。此处逐项生产容器限制沿用该内存下限，额外预留操作系统、业务和突发余量。当前16GiB 本机 Ubuntu不能默认同时承载完整生产栈。

新增 `deploy/observability/resource_preflight.py` 在 **任何新镜像拉取之前**由 Jenkins 在 本机执行，只读取内存和目标文件系统，不购买、扩容或清理资源：

| 门 | 整机内存 | 当前可用内存 | 额外自由磁盘 |
| --- | --- | --- | --- |
| production | ≥32GiB | ≥24GiB | ≥30GiB + 原业务/恢复保留预算 |
| isolated-smoke | ≥8GiB | ≥6GiB | ≥12GiB + 原业务/恢复保留预算 |

磁盘是本项目保守启动预算，不是厂商容量保证，包含镜像、各数据目录初期增长和压缩瞬时余量；运行后仍需持续监测。调用必须显式提供业务保留预算和输出回执，并设置匹配的审核值 `LANGFUSE_RESOURCE_APPROVED=production-reviewed` 或 `isolated-smoke-reviewed`。Compose 内第二道 gate 再检查内存/磁盘、私有配置和初始化信息；它不能替代拉镜像前的原生预检。

隔离 smoke 另叠加 `deploy/compose/compose.observability.smoke.yml`，使用完整相同版本组件，只降低资源限制并限制为少量合成事件。它只用于验证接入、异常和恢复，不代表高可用、生产吞吐或性能SLO，更不能暗中取代生产配置。即便设置了 profile，没有独立审核和足够资源也不启动；本轮未授权新增本机 Ubuntu/磁盘/EE/SaaS。

免费自建核心的自动 Data Retention 不可假定存在：官方将自建自动保留策略列为 Enterprise Edition，免费核心默认永久保存。长期启用前须审定可恢复的独立保留/删除流程及增长预算；本实现不填一个7天参数冒充已获得付费能力，也不自动删除既有业务资料。

## OSS 兼容性必须实测完整路径

Langfuse 将 OSS 归为社区支持的 S3-compatible 选项。模板隔离 `langfuse/events/`、`langfuse/media/` 前缀，禁用批量导出；RAM 凭据只授予对应前缀必要权限，不复用业务全桶权限。Bucket/region/签名风格/CORS由实际服务器和浏览器行为决定，不能仅用endpoint可连认定兼容。

已提供可重复使用的验收夹具：

1. `deploy/observability/oss-compatibility.mjs prepare <私有manifest> <回执>`：在选定的 Langfuse Worker 镜像内复用它随附的 AWS SDK，对随机自有前缀验证服务端写入/读回、签名PUT/GET，生成5分钟的私有浏览器夹具。
2. 本机 Ubuntu既有浏览器工具执行 `oss-browser-compatibility.py`，从真实 Langfuse origin 用原生浏览器 fetch 验证预签名PUT/GET和CORS。不开`disable-web-security`，不拦截替换请求。私有manifest不得归档或打印。
3. `finally`执行同一mjs的`cleanup`，只删除manifest里该UUID的三个固定对象，抹掉短期URL，保留安全回执；准备失败也使用预先写下的归属manifest收尾。
4. 通过真实OTLP摄入，再从Langfuse项目查询同一TraceID和运行/模型版本，确认Web→Redis→Worker→OSS→ClickHouse路径，而不是只检查Web健康页。

任何步骤未通过，OSS/Langfuse正式接入仍未验收。用户文件、模型数据和已有OSS引用不属于这些夹具的清理范围。

## 构建后统一在 本机验收

新代码完成整合后再由固定提交的本地Jenkins执行：

- Java：脱敏、安全快照、异步导出故障/容量释放、Agent原生关联、机器采集鉴权、原ModelCircuit/Redis/额度/路由回归及新增Bulkhead取消/拒绝；Python：真实SDK假HTTP摄入、无敏感内容、队列满、停机、metrics授权、Worker golden/commit顺序、资源门边界。
- 本机 Ubuntu 有限合成验收包括真实 Prometheus 抓取、401/405 拒绝，以及告警规则实际触发和解除。
- 全Langfuse需先独立资源审核和预检，随后完整栈健康、项目初始化、跨运行追踪查询、OSS上述完整链路、exporter故障不影响业务、组件重启后历史可读。未满足资源不拉镜像、不删业务缓存凑数。
- 收集脱敏回执、清理本轮自有夹具；按2026-11-14用户更新，本机 Ubuntu保持开启并由用户自行关闭，助手及流水线不执行启停。Jenkins继续运行，正式并发/容量压测仍按用户决定后置。

固定提交`7cef30943e928e2fac57001bad2275c23c8faa5a`的#312已在本机 Ubuntu通过指标抓取和下述告警闭环；Windows长路径收证错误已修复，#315完整补收原265份报告，未重跑项目测试，原#312仍为FAILURE。实际OSS兼容性、外部告警送达和真实Langfuse查询仍按上述独立条件验收。

### 用真实 Prometheus 验收 Java 和 Python 指标

源码验收由 `旧版脚本目录/observability-fixture.py` 创建专属 Prometheus 3.16.0，复用受管 OCI 镜像准备接口。容器仅绑定随机的本机回环端口，使用 UID 1000、只读根文件系统和固定 CPU、内存限额。

镜像准备前及容器启动前要求实际可用内存至少 **9 GiB**、自由磁盘至少 **3 GiB**。内存包括串行工具 6 GiB、Qdrant 512 MiB、单个验收 MySQL 1 GiB、Prometheus 512 MiB 和主机保留 1 GiB。运行中保留 2.25 GiB 磁盘。

- Java `PrometheusScrapeIntegrationTest.realPrometheusScrapesAuthenticatedActuatorCountersAndHistogram` 启动最小 Spring/Actuator 应用，不扫描业务模块或连接数据库。真实计数器和直方图经原 `/actuator/prometheus` 机器认证端点被 Prometheus 抓取。
- Python `tests_python.test_observability_scrape.test_real_prometheus_scrapes_authenticated_python_counter_and_histogram` 使用共享 `RuntimeTelemetry` 的真实 HTTP 服务和指标注册表，不创建模型客户端。
- 两端都必须实测缺失/错误令牌401、正确令牌200，经 file-SD 登记随机端点，并从真实 Prometheus API 读到 `up`、计数器及直方图。最终收尾再次独立查询历史样本。
- 告警验收使用同一轮的两条合成规则。在 Prometheus API 读取两条规则的 firing 状态，再重载规则并核对两条规则恢复 inactive 且告警实例清空。每阶段保留实际 HTTP 响应和对应规则。

`prepare()` 返回四项 `DOORHANDLE_` 环境变量，包括 `TEST_PROMETHEUS_URL`、`TEST_OBSERVABILITY_TARGETS`、`TEST_OBSERVABILITY_TOKEN_FILE` 和 `REQUIRE_OBSERVABILITY_TESTS=true`。采集令牌通过私有文件读取。

`stop()` 即使指标验收失败也逐个停止自己的容器，保全实际 inspect、stdout/stderr、查询和告警原件后再移除容器；仅清理本轮令牌及合成 TSDB 数据。安全回执区分 `metricsAcceptance` 与 `cleanupConfirmed`，清理成功不能冒充指标通过；镜像导入终态未知时保留原件并拒绝确认完成。查询原件留在本轮 `work/observability-fixture/evidence`，通用归档仅收录安全 `observability-fixture.json` 引用。

### 候选运行验收抓取实际三项应用

`compact-runtime-acceptance.py` 在既有单体候选栈合并观测 overlay，只保留 Prometheus；同构建源码验收已经导入的固定镜像通过原始 image/resource 回执和 Docker 实际身份重新准入，不再拉取镜像。Langfuse 服务、卷及凭据不会进入候选，运行追踪仍明确关闭。

后端、检测 Worker、Mem0 与 Prometheus 只读挂载本轮随机采集令牌。配置、令牌和 TSDB 使用三个专属卷。应用启动、后端重启、业务卷恢复和业务场景完成后，分别读取三个目标的最新抓取状态、`up=1`、JVM 堆字节和两个 Python 服务的就绪指标，并核对六条既有规则的求值状态。

Prometheus 使用 512 MiB 内存限额；原四个运行阶段各保留576MiB观测可写增长包络，原磁盘2.25GiB/内存1GiB底线不变。候选将TSDB保留目标缩为2小时/64MB，但该目标不是WAL/head/压缩峰值，也不是实际目录硬限额。资源监视器继续观察真实cgroup和文件系统余量，触底即失败。

业务恢复期间观测卷保持连续运行，不伪称已克隆或恢复TSDB历史；恢复后核对相同卷与新一轮实际抓取。统一收尾只停止本轮owned容器，按原恢复保全合同保留卷，不停止业务服务或本机 Ubuntu。四阶段API原件和镜像准入证据归档到`artifacts/runtime-observability`，新运行回执与资源回执均要求`observabilityRequired=true`；历史回执仍按原合同读取。

当前这项候选接入为**代码已整合、尚待本机 Ubuntu统一验证**。独立源码指标/告警通过不代替该结果；完整运行仍须先取得同构建整库迁移、双恢复和真实旧档候选回执，并满足实际资源门。

### 本机 Ubuntu统一Python工具镜像包含完整运行依赖

`script/local/python-test-requirements.txt`现为9个CI包加13个Mem0运行包，共22个固定版本。既有`prepare-本机 Ubuntu-tools.py`从固定源码额外保全`deploy/mem0/requirements.txt`，在创建pip容器前核对13包集合与每个精确版本均包含于22包；真正安装、`pip check`和installed-versions回执覆盖全部22包。sourceFiles与completion原件列表包含第三份`requirements.txt`，read-prepared再次核对；不是给旧工具镜像贴一个新SDK标签。

原9包缓存只有原版本和原生产recipe、完整安装证据匹配时才可复用。请求新13包闭包的准备不能走该缓存路径，仍使用原2GiB增长上限、真实磁盘保留、容器身份、断线只读观察和最终原件验证；空间不足则拒绝，不扩大预算或启动模型下载。

产物`pythonImageId`仍是既有CI工具配置（执行用户UID:GID、WORKDIR `/`、惰性`python --version`），不直接冒充Mem0运行镜像。受管BuildKit候选消费该已安装依赖层，再写入当前13包`/app/requirements.txt`并验证app10001与`/data`，以极小适配层恢复原运行契约；不再pip一套相同依赖。Qdrant服务器镜像使用独立的受管fixture准入，不混入Python安装回执。

## 版本、来源与许可

Java仅引入OTel小BOM 1.61.0和Reactor instrumentation 2.27.0-alpha，与AgentScope2.0.4对齐，不导入其Boot4/Spring7依赖BOM。Micrometer沿用Boot3.2.4管理版本。固定镜像候选：Langfuse Web/Worker4.79.0、ClickHouse26.3.62.3、PostgreSQL17.12-alpine3.24、Redis7.4.12-alpine3.22、Prometheus3.16.0、Alertmanager0.35.0；本机 Ubuntu实际使用前须核定该版本镜像digest及架构，不改成latest。

- [AgentScope 2.0.5 原生 OTel 中间件](https://github.com/agentscope-ai/agentscope-java/blob/v2.0.5/agentscope-core/src/main/java/io/agentscope/core/tracing/OtelTracingMiddleware.java)、[该版本依赖BOM](https://github.com/agentscope-ai/agentscope-java/blob/v2.0.5/agentscope-dependencies-bom/pom.xml)：Apache-2.0。
- [OpenTelemetry1.61.0](https://github.com/open-telemetry/opentelemetry-java/releases/tag/v1.61.0)、[Resilience4j2.4.0](https://github.com/resilience4j/resilience4j/releases/tag/v2.4.0)：Apache-2.0；使用公开SDK API，不复制内部队列实现。
- [Langfuse4.79.0](https://github.com/langfuse/langfuse/releases/tag/v4.79.0)、[官方Compose](https://github.com/langfuse/langfuse/blob/v4.79.0/docker-compose.yml)、[核心/EE许可证边界](https://github.com/langfuse/langfuse/blob/v4.79.0/LICENSE)：核心MIT，EE目录另有许可；本轮不依赖EE。
- [Langfuse资源下限](https://langfuse.com/self-hosting/configuration/scaling)、[OTel接入](https://langfuse.com/docs/opentelemetry/get-started)、[S3兼容Blob配置](https://langfuse.com/self-hosting/deployment/infrastructure/blobstorage)、[自建保留策略许可](https://langfuse.com/docs/administration/data-retention)。
- [Prometheus3.16.0](https://github.com/prometheus/prometheus/releases/tag/v3.16.0)、[TSDB保留与空间](https://prometheus.io/docs/prometheus/latest/storage/)：Apache-2.0。
- PostgreSQL为PostgreSQL License；ClickHouse为Apache-2.0；Redis7.4为RSALv2/SSPLv1双许可，限本企业内部部署而非再销售托管Redis服务。镜像保留上游许可证；Redis许可与Langfuse的Redis/Valkey兼容性可在后续替换评估中单独审定，本轮不顺带升级业务Redis。
