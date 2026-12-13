# 单体开发

当前开发主线是 `java-cloud`，直接在此分支维护本机 8080 主站。主站已经使用 29 表业务库与项目独立 Redis；后续变更继续按固定提交验收。微服务方案不进入本轮实现。通用约定见 [开发总规则](../开发规则.md)。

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

## ECS 统一验收与发布

仅在明确启用历史 ECS Jenkins 流程后执行本节。旧 `Jenkinsfile` 的 Windows 本地测试流程及 ECS 常驻 agent 方案已替换。重新启用前核对 SCM、流水线和实际回执。用户自己的 Ubuntu 使用 [个人服务器隔离迁移](../database/compact-migration-orchestration.md#个人-ubuntu-上的隔离迁移)。

- 本地专用节点调度已启动的 ECS（私网地址 `172.29.146.74`），不新增常驻 ECS Jenkins agent 或额外 JRE。未经准入不得把 ECS 验收脚本改指实验室主机。流水线检查连通性、实例和执行身份，未就绪时明确失败并告知用户。
- 使用 ECS 时，北京时间 09:00 至 24:00 保持开启。开关机由用户决定，云端启停不属于 CI/CD。禁止安排验收后关机任务，不查询 ECS 账单或卡券。

1. 整合代码、前后端接线、迁移、夹具、取消和恢复后，再做跳测试构建。提交推送前核对 SCM 触发；同一固定提交只安排一轮完整验收。
2. ECS 路径复用本地 Jenkins `http://127.0.0.1:8080/` 和 `doorhandle-local-ci`，只使用 [Jenkinsfile.ecs-monolith](../../Jenkinsfile.ecs-monolith)。核对远端 `java-cloud` 与 `TRUSTED_COMMIT` 一致。流水线通过 SSH/SCP 调度既有 ECS；[验证脚本](../../script/jenkins/verify-ecs.py) 用 `DOORHANDLE_ECS_INSTANCE_ID`、`DOORHANDLE_ECS_MACHINE_ID` 核验实例和机器身份。目标为 `Status=Stopped`、`StoppedMode=StopCharging` 或身份不匹配时停止，不启动实例、不转为 Windows 测试。
3. 使用本轮专属目录、凭据与隔离数据库。真实 MySQL、Redis、Worker 及业务运行必须按 [固定验收清单](../../script/jenkins/compact-acceptance.json) 和 [29 表协议](../database/compact-deployment.md) 消费实际服务与证据，不用源码检查替代运行结果。
4. 验收通过并确认同一候选后才能发布。生产与旧库演练门禁默认关闭；没有对应结果不得打开 `DOORHANDLE_COMPACT_RELEASE_READY` 或 `DOORHANDLE_COMPACT_REHEARSAL_READY`。测试结束回收本轮临时资源，不关闭 ECS 或停业务。若测试已结束且原报告已保全，只缺本地收证时使用 `ACTION=collect-existing-evidence`，用 `EXISTING_EVIDENCE_BUILD` 指定原构建号，不重跑同一轮测试。

## 当前主站运维与业务变更

常用运维和数据检查见 [服务器运行说明](服务器运行说明.md) 与 [备份恢复](单体备份恢复与运维检查.md)。过程报告留存于各轮原件目录，本页不复制历史验收结果。

个人资料修改审核沿用 `workflow_instance` 和 `audit_event`，部署时先执行 [迁移 016](../../sql/mysql/compact/016-personal-profile-approval.sql)，再更新服务。当前 8080 的部署入口为 `script/local/deploy-cdhc-8080.py --profile-approval`；它消费同一固定提交的构建和 `script/local/check-personal-profile.py` 产生的隔离 MySQL 回执，并在执行前备份当前业务库。此迁移不新增业务表。

已获准使用临时记录时，可用 `script/local/verify-personnel-workflow.cjs` 在 8080 实走三类人员创建、登录、个人资料申请、退回重提和主管通过。`personnel-workflow-fixture.py` 保留新鲜备份、限定临时身份并核对原资料。人员通过主管接口删除，已发生绑定的账号按不可变审计约束解绑停用，审核与操作记录保留，禁止绕过数据库触发器抹除身份历史。此范围仅更新界面时使用 `deploy-cdhc-8080.py --profile-workflow`，不重复执行数据库迁移。

8080 由 Nginx 直接承接 Vue、React、业务 API 和 SSE，业务请求不经过 Higress。Nginx 保留客户端业务 `X-Request-ID`、账号上下文、CSRF 和 W3C 追踪头，覆盖不可信的转发来源头。后端仍严格比较命令编号并按当前身份鉴权。Higress 只在显式叠加 `compose.ai-gateway.yml` 时启用，模型和 MCP 路由不发布宿主机端口，不能成为登录与页面的依赖。配置、切换及验证见 [本机入口与观测](observability/local-edge.md)。

人员创建者写入 `employee.created_by_user_id`，同时保存创建时的登录名、姓名和工号快照。来源由后端受信会话和账号/人员锁确认，客户端不能填写或修改；后续编辑和个人资料审批保留这些字段，数据库触发器拒绝篡改。旧数据只从唯一的成功创建审计回填；旧版审计只记录账号 ID 时，不用今天的姓名或工号伪造历史快照。

此增量使用 [迁移 017](../../sql/mysql/compact/017-employee-creator.sql)，不新增业务表。先运行 `script/local/check-employee-creator.py --prepare` 生成独立构建输入，跳测试构建 `work/employee-creator-8080/Dockerfile.backend` 的 `runtime` 和 `compile-check`，固定提交后运行该脚本验证真实 MySQL 迁移、幂等、防篡改、创建身份及资料审批回归。`deploy-cdhc-8080.py --employee-creator` 消费该轮证据并备份/迁移本机主库，只更新本轮变动镜像。`verify-employee-creator.py` 从 8080 验证三类临时人员的创建者、防伪造及员工越权拒绝，最后删除所建人员并核对原数据；需要已获准使用临时人员资料。失败时保留本轮 `work/employee-creator-8080` 的恢复输入，在同一业务库前向修复，不以旧快照覆盖新写入。

上传、模型检测和人工校验使用同批同尾号的环节编号，规则与本机迁移验收见 [业务环节编号](上传检测校验编号.md)。
