# 单体开发

当前开发主线是 `java-cloud`，直接在此分支维护本机 8080 主站。主站使用经过 033 退役迁移的 27 表业务库与项目独立 Redis；后续变更继续按固定提交验收。微服务方案不进入本轮实现。通用约定见 [开发总规则](../开发规则.md)。

单图预览通过 `POST /api/image-detection/preview` 调用 Python Worker，批量任务通过 `/api/detection/tasks` 完成上传清单确认后由 Worker 消费检测任务。Java 仅校验 ONNX 模型文件，不执行推理。历史任务类型和来源标识保留供查询、报表和审计使用。运行 `script/local/real-detection/run.sh` 时同步检查制品和已退役的接口。

## 代码放在哪里

| 任务 | 修改入口 |
| --- | --- |
| HTTP、业务流程和存储 | Spring Boot 按领域放在 `doorhandle-module-*`，模块间通过 `doorhandle-contracts` 交互；启动与装配在 `doorhandle-server` |
| 主站和独立聊天 | `frontend`（Vue）与 `frontend-agent`（React）；涉及共同的会话、权限或消息协议时，两端一起检查 |
| 异步检测 | [Python Worker](../../python/worker/)，通过 Kafka 接收任务、读取 OSS 原图并返回结果；保留派发编号、回执与提交顺序，见 [检测执行回执](检测执行回执与事务消息.md) |
| MySQL 与 Redis | 业务事实以 MySQL 为准；Redis 是缓存和协调组件。写操作一起检查事务提交、缓存失效及旧数据的读取边界 |
| Agent | 按 [Agent 开发](../agent/README.md) 修改工具、会话和执行边界，业务事实与授权仍由各领域负责 |

业务范围见 [系统功能说明](系统功能说明.md)。人员、设备解绑等基础数据修改不得级联删除应保留的领用或业务历史；表结构、映射和迁移要一起查。

## 开发环境与构建

- Windows 本地仅编辑、编译和打包，可编译测试源码但不运行测试或启动业务。Java 从仓库根目录使用 `mvn -DskipTests=true clean package`。
- 本轮在用户自己的 Ubuntu 上直接使用 `java-cloud` 和服务器 Docker，按 [单机部署方案](服务器单机部署方案.md) 构建和部署。数据迁移用项目专属 MySQL，业务 Redis 也使用项目独立容器。
- 8080 是当前唯一业务主站，正式使用的数据库为 `doorhandle_compact_candidate_340e254220`。名称中的 `candidate` 是初次迁移时保留的命名；应以运行中后端和 Worker 的连接、实际数据库会话及发布回执识别业务库。其余 `restore`、`migration_verify` 库保留为历史恢复或验证资料，不同步日常业务修改。详见 [当前主站与数据目标](服务器单机部署方案.md#当前主站与数据目标)。
- 服务器拓扑、环境隔离和发布顺序见 [服务器单机 Docker 部署方案](服务器单机部署方案.md)。镜像构建和挂载见 [单体 Docker 部署](docker-monolith-deployment.md)，从项目根目录使用 `compose.monolith.yml` 并按需叠加 [Compose 配置](../../deploy/compose/)。
- 显式配置数据库地址、账号及密码，不回退本机 root 连接。宿主机的 `DOORHANDLE_ENV_FILE` 与容器内 Java 的 `DOORHANDLE_JAVA_ENV_FILE` 不是同一个入口。私有文件不写入 Git。

## 切表和恢复

确认新旧表映射及读写方，保留原始 SQL 和恢复点，在隔离环境完成整库迁移和双恢复。脚本、校对边界和正式门禁见 [29 表迁移与部署协议](../database/compact-deployment.md)；应用回滚不能只换镜像，应确认数据仍可由目标版本正确读取与写入。已有正式数据或切换可能产生新写入时，按协议决定同目标恢复或前向修复，不让旧库重新成为写者。

## 本机统一验收与发布

用户自己的 Ubuntu 使用 [个人服务器隔离迁移](../database/compact-migration-orchestration.md#个人-ubuntu-上的隔离迁移)。先核对固定提交、镜像、数据库 UUID、账号以及隔离库归属。禁止测试直接写业务库，保留备份和迁移读回回执。

按 [单机验收顺序](服务器单机部署方案.md#部署和验收顺序) 和 [验收清单](../../script/local/compact-acceptance.json) 执行。初始迁移的 29 表与 033 退役后的 27 表分阶段核对。报告审批约束见迁移 036。视觉服务切换前必须核对 [独立回执库迁移及恢复条件](检测执行回执与事务消息.md)。测试失败、证据不全或未获用户确认时不发布。

## 当前主站运维与业务变更

常用运维和数据检查见 [服务器运行说明](服务器运行说明.md) 与 [备份恢复](单体备份恢复与运维检查.md)。过程报告留存于各轮原件目录，本页不复制历史验收结果。

个人资料修改审核沿用 `workflow_instance` 和 `audit_event`，部署时先执行 [迁移 016](../../sql/mysql/compact/016-personal-profile-approval.sql)，再更新服务。当前 8080 的部署入口为 `script/local/deploy-cdhc-8080.py --profile-approval`；它消费同一固定提交的构建和 `script/local/check-personal-profile.py` 产生的隔离 MySQL 回执，并在执行前备份当前业务库。此迁移不新增业务表。

已获准使用临时记录时，可用 `script/local/verify-personnel-workflow.cjs` 在 8080 实走三类人员创建、登录、个人资料申请、退回重提和主管通过。`personnel-workflow-fixture.py` 保留新鲜备份、限定临时身份并核对原资料。人员通过主管接口删除，已发生绑定的账号按不可变审计约束解绑停用，审核与操作记录保留，禁止绕过数据库触发器抹除身份历史。此范围仅更新界面时使用 `deploy-cdhc-8080.py --profile-workflow`，不重复执行数据库迁移。

8080 由 Nginx 直接承接 Vue、React、业务 API 和 SSE，业务请求不经过 Higress。Nginx 保留客户端业务 `X-Request-ID`、账号上下文、CSRF 和 W3C 追踪头，覆盖不可信的转发来源头。后端仍严格比较命令编号并按当前身份鉴权。Higress 只在显式叠加 `compose.ai-gateway.yml` 时启用，模型和 MCP 路由不发布宿主机端口，不能成为登录与页面的依赖。配置、切换及验证见 [本机入口与观测](observability/local-edge.md)。

人员创建者写入 `employee.created_by_user_id`，同时保存创建时的登录名、姓名和工号快照。来源由后端受信会话和账号/人员锁确认，客户端不能填写或修改；后续编辑和个人资料审批保留这些字段，数据库触发器拒绝篡改。旧数据只从唯一的成功创建审计回填；旧版审计只记录账号 ID 时，不用今天的姓名或工号伪造历史快照。

此增量使用 [迁移 017](../../sql/mysql/compact/017-employee-creator.sql)，不新增业务表。先运行 `script/local/check-employee-creator.py --prepare` 生成独立构建输入，跳测试构建 `work/employee-creator-8080/Dockerfile.backend` 的 `runtime` 和 `compile-check`，固定提交后运行该脚本验证真实 MySQL 迁移、幂等、防篡改、创建身份及资料审批回归。`deploy-cdhc-8080.py --employee-creator` 消费该轮证据并备份/迁移本机主库，只更新本轮变动镜像。`verify-employee-creator.py` 从 8080 验证三类临时人员的创建者、防伪造及员工越权拒绝，最后删除所建人员并核对原数据；需要已获准使用临时人员资料。失败时保留本轮 `work/employee-creator-8080` 的恢复输入，在同一业务库前向修复，不以旧快照覆盖新写入。

上传、模型检测和人工校验使用同批同尾号的环节编号，规则与本机迁移验收见 [业务环节编号](上传检测校验编号.md)。

## 真实模型检测验收

检测业务变更必须使用本地真实权重、真实 Python Worker 和独立 MySQL 验收，单元测试不能替代此项。执行 `bash script/local/real-detection/run.sh`，需要本地 Docker、Python bcrypt 和已构建的制品。通过环境变量提供以下输入。

- `JAR`、`JAR_REV`、`JAR_SHA256` 分别指定服务包、对应提交与构建回执摘要。
- `WORKER_IMAGE` 使用从当前提交的 python/worker 和 python/shared 更新 /app 的本机 Worker 镜像，构建时添加 `--label "worker.tree=$(git rev-parse HEAD:python)"`。
- `MODELS` 目录含 106 的 manifest.json 和权重，comparison 子目录含 107 的清单和权重。extra_models_manifest.json 登记扩展模型。`LUNWEN1` 指向模型源目录，`SAMPLE` 选用有目标的真实 JPEG。

脚本仅共享本轮无外网的网络命名空间。临时对象存储只负责文件读写，不验收云端鉴权。核对输出目录中的 revision、artifacts、verified.json、单图和批量标注图。真实模型目录、全部模型（目前 106–118）的 GPU 单图预览、已派单文件夹的 GPU 检测派发、结果读回和两库回执都通过后才能报告通过。每次推理检查卷积权重和输出设备，记录 gpu.jsonl，禁止 CPU 回退。缺少模型、GPU 或服务时停止验收并报告缺口。
