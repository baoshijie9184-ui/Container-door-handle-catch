# Java 单体 Docker 部署

> 历史云端流程已退役，涉及远程控制器的步骤仅供查阅。当前操作以单机部署方案为准。

服务器上的完整运行拓扑、候选隔离及发布顺序见 [服务器单机 Docker 部署方案](服务器单机部署方案.md)。本页保留镜像、配置和历史部署细节。

## 容器与配置入口（2026-10-22 整理）

`deploy/backend/Dockerfile` 定义 Java 后端镜像的构建过程，不是整个系统的容器清单。中间件通过 Compose 使用各自镜像，拥有独立进程、健康检查和数据卷；Java 业务模块仍在同一个 Spring Boot 应用中运行。

从仓库根目录执行本文命令：第一个 `-f` 始终使用根目录的 `compose.monolith.yml`，其余配置从 [deploy/compose](../../deploy/compose/) 叠加。Compose 按首个配置确定相对路径基准，因此配置移入子目录后，镜像构建上下文、相对挂载及根目录的 `.dockerignore` 都不变。独立使用[双后端实验配置](nginx-compose-deployment.md)时，需显式传入 `--project-directory .`。旧发布包回滚沿用包内原路径，不迁移历史归档。

| 配置文件 | 定义的服务或配置 | 用途 |
| --- | --- | --- |
| [`compose.monolith.yml`](../../compose.monolith.yml) | `backend`、`nginx` | 应用基础编排；Nginx 同时托管 Vue 主站和 React Agent UI |
| [`deploy/compose/compose.cloud.yml`](../../deploy/compose/compose.cloud.yml) | `mysql`、`redis`、`kafka`、`mem0`、`qdrant` | 云端中间件及记忆、向量服务，合并到基础编排 |
| [`deploy/compose/compose.detection.yml`](../../deploy/compose/compose.detection.yml) | `detection-worker` | CPU PyTorch/PTH 检测，合并到前两份文件 |
| [`deploy/compose/compose.ai-gateway.yml`](../../deploy/compose/compose.ai-gateway.yml) | `higress`、`mcp-runner`、`mcp-egress` | 可选 AI 网关与固定 Fetch 执行边界，需预先配置并显式启用 |
| [`deploy/compose/compose.model-config.yml`](../../deploy/compose/compose.model-config.yml) | 现有 `backend`、`mem0` 的环境配置与 Secret 挂载 | 开发中的模型治理配置，不增加服务容器，须由部署策略校验后选择 |

`deploy/compose/compose.cloud.yml` 另有 `kafka-storage-init`、`kafka-init`、`qdrant-storage-init`，网关编排另有 `higress-seed`、`higress-config`。它们执行初始化后成功退出，不计入常驻服务数。基础、云端和检测编排合计八个常驻服务；启用网关后合计十一个。

```mermaid
flowchart LR
    Browser[浏览器] --> Nginx[Nginx · Vue / React]
    Nginx --> Backend[Spring Boot 模块化单体]
    Backend --> MySQL[MySQL]
    Backend --> Redis[Redis]
    Backend --> Kafka[Kafka]
    Backend --> Mem0[Mem0 长期记忆]
    Backend --> Qdrant[Qdrant 向量服务]
    Mem0 --> Qdrant
    Kafka --> Worker[CPU PTH worker]
    Worker --> OSS[OSS 图片与结果]
    Worker --> Kafka
    Backend --> Higress[可选 Higress]
    Higress --> Models[上游模型 API]
    Higress --> Runner[固定 Fetch 运行器]
```

`backend`、`mysql`、`redis`、`kafka` 等名称也是私网服务地址。基础编排默认仅将 Nginx 映射到宿主机 `127.0.0.1:8088`，上述中间件和网关没有发布宿主机端口；浏览器通过 SSH 隧道访问 Nginx。MySQL、Redis、Kafka、Mem0、Qdrant 分别使用持久卷，检测模型目录只读挂载到 worker。旧 Chroma 卷只保留供恢复，不挂载到当前栈。

现有 Jenkins 发布脚本 `deploy-remote.sh`（历史入口已移除） 合并基础、云端、检测三份 Compose 文件，再根据私有启用标记选择网关配置，并根据受保护的模型配置策略选择 Secret 配置。日常发布沿用该流程；在编辑器中只打开某份 Dockerfile 不会改变 Jenkins 编排。模型 Secret 的启用条件见 [密钥与发布接入](https://github.com/baoshijie9184-ui/Container-door-handle-catch/blob/d363b7dec2230a4a17f51877bf0bff1f74f1baeb/docs/%E6%A8%A1%E5%9E%8B%E4%B8%BB%E5%AF%86%E9%92%A5%E5%A4%87%E4%BB%BD%E4%B8%8E%E5%8F%91%E5%B8%83%E6%8E%A5%E5%85%A5.md)。

源码还新增 [分派数据格式与兼容回滚保护](分派数据格式与兼容回滚.md)，在停止后端之前核对实际镜像、身份数据和恢复基线，并记录分派写入是否暂停。该代码尚未运行，不能据此认定本轮镜像或中间件已经完成部署验收。

`--env-file` 提供 Compose 的变量替换，`backend.env_file` 将配置传入后端容器，两者用途不同。发布脚本显式指定现有私有配置的绝对路径，不把凭据写进镜像或上述示意图。查看已存在容器及日志可沿用 [服务器运行说明](服务器运行说明.md#服务检查)，不要为查看中间件重新执行初始化、迁移或发布。

本次只整理源码导航和部署说明，没有启动 Docker、构建镜像、执行配置检查、迁移或连接 ECS。下文带日期的验收结果属于对应历史版本。

## Python 组件与镜像上下文

[检测 Worker](../../python/worker/) 和 [语音识别](../../python/asr/) 的源码与各自依赖说明放在组件目录；[公共遥测模块](../../python/shared/runtime_telemetry.py) 由 Worker 和 Mem0 共用。Worker 和 Mem0 镜像分别使用 [Worker 运行依赖](../../deploy/worker/requirements.txt) 和 [Mem0 运行依赖](../../deploy/mem0/requirements.txt)，构建时仍将运行模块按文件名放入容器的 `/app/`。

## 实验室候选四子带下采样 v1

实验室候选选用 `lunwen1` 的 DEIMv2-S 四子带下采样 v1，输入固定 640×640。v5 划分中该权重来自第 40 轮，Box AP50:95 为验证集 64.23%、测试集 62.84%。[四子带清单](../../deploy/worker/manifest.fourband-v1.json) 固定 `best_stg1.pth` 及其推理配置摘要。打包脚本复用既有便携源码包内的 `HybridEncoderNonAttention` 实现，Worker 仍从 EMA 权重严格加载，使用相同的六类编号。

在构建机用已有的源码 ZIP、Linux amd64/Python 3.12 CPU wheel 和该权重准备新构建目录。

```bash
python3 script/shell/prepare-pth-worker.py \
  --source-zip "$source_zip" --wheels "$cpu_wheels" \
  --fourband-checkpoint "$checkpoint" --output "$new_worker_context"
```

将 `$new_worker_context` 指定为候选的 `DETECTION_BUILD_CONTEXT`。将已校验的 `best_stg1.pth` 与该目录 `deployment/manifest.json` 放在同一个候选私有模型目录，使用 `DETECTION_MODELS_DIR` 只读挂载。候选库实际登记并发布此模型后，将真实编号填入 `DETECTION_MODEL_ID`。容器启动时会核对配置、权重和源码摘要，并完成一次 640×640 推理后才连接 Kafka。完整验收还需实际执行检测上传、消费、结果与回执入库，正式部署仍受 29 表迁移门禁控制。 [服务器单机部署方案](服务器单机部署方案.md)

## 2026-10-15 CPU PTH 检测补充

2026-10-15 的部署使用检测叠加层，以 Python/PyTorch `2.5.1+cpu` 加载 `best_stg2.pth`。当时模型 105 已设为默认，正常图和 Missing 缺陷图各完成一条上传、推理、结果回传和入库任务，八项服务健康。此处保留历史背景，不作为当前模型编号或运行状态。新环境按实际登记和同轮验收决定模型，不复用旧编号。

在能连接官方 PyTorch 下载源的构建机，准备 Linux / Python 3.12 的 CPU wheel 和隔离上下文：

```powershell
python -m pip download torch==2.5.1+cpu torchvision==0.20.1+cpu --index-url https://download.pytorch.org/whl/cpu --platform linux_x86_64 --python-version 312 --implementation cp --abi cp312 --only-binary=:all: --no-deps --dest work/cloud/pth-cpu-wheels
python script/shell/prepare-pth-worker.py --source-zip work/model-inputs/wacga_shrinkage_seed42_60e_code_20261014.zip --wheels work/cloud/pth-cpu-wheels --archive work/cloud/pth-worker-build.tar.gz
```

归档仅包含运行器、匹配的训练源码、许可与 wheel，不包含 PTH、数据库或凭据。解压到服务器发布目录的 `work/cloud/pth-worker-build`；将上下文 `deployment/manifest.json` 以 640、原文件所有者复制到 `/srv/doorhandle/models/manifest.json`。清单只适用于已核验的这份 WACGA 权重，不适用于任意 PTH。许可文件来自项目内 `deploy/worker/licenses`，不依赖开发机其他工程路径。

服务器私有 `deploy/cloud.env` 已配置 `DETECTION_MODEL_ID=105`、`DETECTION_MODELS_DIR=/srv/doorhandle/models`、`DETECTION_MODEL_GID=1000`、`DETECTION_CPU_THREADS=2`。其他环境的模型编号须取该环境实际登记并发布的编号。权重与清单只读挂载；worker 以 UID 10001 运行，附加文件组 1000，不放宽模型目录为全员可写。

```bash
docker compose --env-file deploy/cloud.env -f compose.monolith.yml -f deploy/compose/compose.cloud.yml -f deploy/compose/compose.detection.yml build detection-worker
docker compose --env-file deploy/cloud.env -f compose.monolith.yml -f deploy/compose/compose.cloud.yml -f deploy/compose/compose.detection.yml up -d --no-build --pull never
```

仅在源码/镜像有变更时重新构建；普通恢复启动使用第二条命令。构建时 `docker.m.daocloud.io` 返回 HEAD 502，本轮改用显式代理前缀及官方核对的 Linux amd64 摘要：`m.daocloud.io/docker.io/library/python@sha256:2b4f19dae3a777dfc3b76730bda1e82e1f66ab2a2686fa93ca78edbfb4f04ffe`。需要复用时，将 `DETECTION_PYTHON_BASE_IMAGE` 设为该值；后续更新版本需重新核对官方摘要。

该 CPU 运行时不会因为安装 CUDA 依赖而获得 GPU 加速。未来更换 GPU 实例后，再单独配置驱动、容器 GPU 支持和 CUDA 版依赖；当前没有创建 GPU 资源。PyTorch 版本组合见 [官方版本安装说明](https://pytorch.org/get-started/previous-versions/#v251)。详细验证见 [六分类检测链路接入](https://github.com/baoshijie9184-ui/Container-door-handle-catch/blob/d363b7dec2230a4a17f51877bf0bff1f74f1baeb/docs/%E5%85%AD%E5%88%86%E7%B1%BB%E6%A3%80%E6%B5%8B%E9%93%BE%E8%B7%AF%E6%8E%A5%E5%85%A5.md)。


当前推荐入口是 `compose.monolith.yml`：一个 Java 模块化单体容器，加一个托管两套前端的 Nginx 容器。数据库、Redis、Kafka、Python 检测 worker、Mem0 和 Qdrant 按已有服务边界单独配置；本文件不会自动创建这些服务或迁移数据库。

## 镜像设计

| 文件 | 职责 |
| --- | --- |
| `deploy/backend/Dockerfile` | Maven/JDK 17 多阶段编译全部 12 个模块，只把可执行 JAR 和运行所需文件放进最终镜像 |
| `deploy/backend/entrypoint.sh` | 使用 exec 启动 JVM，转发停止信号，支持 JVM 参数和 Spring Boot 启动参数 |
| `deploy/nginx/Dockerfile` | Node 24 分别构建 Vue 主站和 React Agent UI，Nginx 1.30 托管静态资源 |
| `deploy/nginx/nginx.monolith.conf` | 单后端代理，支持 AG-UI/SSE、OSS 上传及前端路径 |
| `.dockerignore` | 排除凭据、私钥、用户工作区、运行数据、模型、依赖目录和本机构建产物 |

后端使用 Ubuntu Noble/glibc 的 Temurin JRE，包含 ONNX/OpenCV 所需的基础原生库，以及固定 Skill/MCP 安装脚本需要的 Python、venv、pip、Requests、PyYAML。Maven、Node 和前端开发依赖不进入后端运行镜像。后端 UID/GID 为 10001，默认非 root 运行。

镜像不包含业务模型文件、用户技能、已安装 MCP、个人记忆或密钥，也不会自动开启 Agent 写入能力。修改基础镜像版本后需重新验证；需要严格复现时在发布环境将基础镜像固定为已验收的 digest。

## 准备配置

在项目根目录执行：

```bash
cp deploy/docker.env.example deploy/docker.env
```

填写 `deploy/docker.env` 中的 MySQL、Redis、Kafka 地址、JWT 随机密钥、OSS 凭据及所需模型密钥。不要直接复制开发机 `.env`，其中可能有 Windows 路径和仅供本机使用的地址。

当前编排不添加 `host.docker.internal` 或 `host-gateway` 映射。使用项目中间件时配置容器 DNS 名称，如 `mysql`、`redis`；使用外部服务时填容器网络实际可达的地址，不用容器自己的 `127.0.0.1` 指代宿主机。

基础编排还要求 `QDRANT_PRIVATE_DIR` 和 `OBSERVABILITY_SECRETS_DIR` 指向服务器已创建的绝对目录，Compose 不代为创建。按受控配置准备 Qdrant 私有文件；关闭观测时，观测目录可为空。将两项填入传给 Compose 的私有环境文件。

29 表目标按[首迁移与部署协议](../database/compact-deployment.md)初始化或迁移，不按旧库 V 系列说明逐条导入。Agent 按已迁移并获准的功能范围开启配置。Kafka 检测还需要独立的 Python Worker。

使用外部 Mem0 时设置 `MEM0_ENABLED=true`、服务地址和双方一致的 `MEM0_BRIDGE_TOKEN`。需要同时部署中间件时，叠加 `deploy/compose/compose.cloud.yml`。

## 构建与启动

以下命令用于已批准的服务器隔离环境，不是正式发布入口；Windows 只编辑和打包。首次正式切换和更新按[单体发布流程](README.md#本机统一验收与发布)执行。

```bash
export DOORHANDLE_ENV_FILE="$(pwd)/deploy/docker.env"
docker compose --env-file deploy/docker.env -f compose.monolith.yml config --quiet
docker compose --env-file deploy/docker.env -f compose.monolith.yml build
docker compose --env-file deploy/docker.env -f compose.monolith.yml up -d
docker compose --env-file deploy/docker.env -f compose.monolith.yml ps
```

构建需要能访问 Maven、npm、基础镜像仓库和 Ubuntu 软件源。Docker CE 软件包已经安装，不代表 Docker Hub 必然可达。网络受限时可从有网络的可信构建机 `docker save`，传输后 `docker load`；应核对镜像摘要，不使用来源不明的公共代理镜像。

默认 Nginx 仅绑定服务器 `127.0.0.1:8088`。本地通过 SSH 转发查看：

```bash
# 将 SERVER_ALIAS 换成已核验的 SSH 配置别名。
ssh -N -L 127.0.0.1:18088:127.0.0.1:8088 SERVER_ALIAS
```

浏览器访问：

- 主站与登录：`http://127.0.0.1:18088/#/login`
- 独立 Agent UI：`http://127.0.0.1:18088/agent-ui/`
- Nginx 健康检查：`http://127.0.0.1:18088/nginx-health`

两个前端通过同源 HttpOnly Cookie 共用账号登录态。`/api/` 和 `/agui/` 转发到单体，流式接口关闭缓冲，Actuator 不经 Nginx 对公网代理。

OSS 上传还需将 Compose 变量 `OSS_UPLOAD_HOST` 设为与后端桶一致的完整域名，例如 `<bucket>.oss-cn-beijing.aliyuncs.com`。它是非秘密路由配置，应通过启动环境或独立的 Compose 参数文件传入；后端的 `env_file` 不会参与 Compose YAML 插值：

```bash
OSS_UPLOAD_HOST='replace-with-bucket.oss-cn-beijing.aliyuncs.com' docker compose --env-file deploy/docker.env -f compose.monolith.yml up -d
```

本轮通过 SSH 隧道访问，不把 8088 改绑到公网，也不向校园网发布业务中间件端口。

## 持久化与运维

上传图片、标注、结果与模型保存在 `doorhandle-uploads`；账号私有工作区、技能和本地 MCP 保存在 `doorhandle-agent-workspace`。新命名卷继承镜像目录的 10001 用户权限；恢复已有数据时应保持该所有权。已有 Windows MCP 虚拟环境不能直接搬到 Linux，需在 Linux 用户目录重新受控安装。

聊天、审计、权限和版本等数据库记录应备份 MySQL；长期记忆另按 Mem0 数据目录的备份方案处理。仅备份这两个应用卷不足以还原完整系统。

后端容器默认内存上限为 3 GiB，镜像默认 `-XX:MaxRAMPercentage=60`；覆盖 `JAVA_OPTS` 时要给原生库与子进程留空间。Compose 将容器日志按 10 MB、3 个文件轮换。

```bash
docker compose --env-file deploy/docker.env -f compose.monolith.yml logs --tail=100 backend nginx
docker compose --env-file deploy/docker.env -f compose.monolith.yml exec backend python3 -c 'import requests, yaml'
docker compose --env-file deploy/docker.env -f compose.monolith.yml exec backend curl -fsS http://127.0.0.1:8080/actuator/health
docker compose --env-file deploy/docker.env -f compose.monolith.yml down
```

`down` 保留命名卷。不要使用 `down -v` 删除业务数据。可以用 `APP_IMAGE_TAG` 标记每次构建，回退时选择上一个已保存的镜像标签并执行 `up -d --no-build`；涉及数据库升级时应另行核对向前/向后兼容性，不自动降级数据库。

## 原有双实例方案

`deploy/compose/compose.nginx.yml` 继续保留作实验入口，其两个后端仍属于同一个单体应用。它不等同于微服务，也不代表跨服务器高可用。当前单机论文演示优先使用这里的单后端方案。

## 服务器完整单机环境

`deploy/compose/compose.cloud.yml` 在同一私网加入 MySQL 8.4、Redis 7.4、Kafka 4.2.2、Mem0 和 Qdrant。只发布 Nginx 的端口，数据库、队列及记忆服务不映射到公网。Qdrant 使用验收回执中的固定镜像 ID 和服务器私有配置目录。

```bash
cp deploy/cloud.env.example deploy/cloud.env
chmod 600 deploy/cloud.env
# 编辑并填写凭据；MYSQL_PASSWORD 与 DB_PASSWORD 必须一致。
docker compose --env-file deploy/cloud.env -f compose.monolith.yml -f deploy/compose/compose.cloud.yml config --quiet
docker compose --env-file deploy/cloud.env -f compose.monolith.yml -f deploy/compose/compose.cloud.yml build backend nginx mem0
```

云部署构建使用阿里云 Maven/PyPI/Ubuntu 源和 npm 镜像，默认 Dockerfile 仍使用各官方源。这些源仅加速下载，不替换应用架构。首次 Kafka 启动前，`kafka-storage-init` 为数据卷设置官方镜像所需的 UID 1000；`kafka-init` 等待健康后幂等创建四个业务主题。日常进程保持非 root。

Docker Hub 直连失败时，可以在没有业务容器运行的准备阶段执行以下脚本。脚本合并 daemon 配置、校验并重启 Docker，重启可能影响已有容器：

```bash
sudo bash script/docker/configure-registry-mirror.sh
```

脚本采用 DaoCloud 开源镜像代理。此次 hello-world、应用基础镜像、MySQL 和 Redis 已拉取成功；Docker 29 拉取 Kafka 时另遇 referrers 502，使用该项目支持的显式前缀下载，再标记为 Compose 使用的名称：

```bash
docker pull --platform linux/amd64 m.daocloud.io/docker.io/apache/kafka:4.2.2
docker tag m.daocloud.io/docker.io/apache/kafka:4.2.2 apache/kafka:4.2.2
```

本次 Kafka 摘要为 `sha256:1213eb3943d551e5ed1fca7a4e109001cee35770b66a02a0c37a8964efe09b69`，已与 Docker Hub 官方清单核对。公共代理的可用性不作保证；其他发布版本同样应核对官方摘要。后续启动加 `--pull never` 使用已验证的本地镜像。

旧演示快照只恢复到已批准的空隔离库，不用这套脚本初始化或覆盖正式 29 表目标。先取得一致性快照及运行文件归档；文件归档使用 `uploads/` 与 `agent-workspace/` 两个顶层目录，不包含 Windows MCP 虚拟环境：

```bash
docker compose --env-file deploy/cloud.env -f compose.monolith.yml -f deploy/compose/compose.cloud.yml up -d --no-build --pull never mysql redis
sudo bash script/docker/restore-demo-snapshot.sh demo-database.sql.gz demo-runtime-files.tar.gz
docker compose --env-file deploy/cloud.env -f compose.monolith.yml -f deploy/compose/compose.cloud.yml up -d --no-build --pull never
docker compose --env-file deploy/cloud.env -f compose.monolith.yml -f deploy/compose/compose.cloud.yml ps
```

全新库仍需按 SQL 文档初始化业务表；`cloud.env.example` 默认关闭需额外迁移的 Agent 功能，填写真实 LLM/Embedding 配置后再启动 Mem0。已迁移的演示库可按功能范围启用。服务端配置文件、数据库快照和运行文件归档均包含敏感数据，不纳入 Git 或镜像构建上下文。

停止容器使用 `down`，保留命名卷；不要使用 `down -v`。Mem0 当前按单进程运行，桥接状态和 Qdrant 向量数据分别持久化。

## 本轮验证范围（2026-10-14）

北京服务器已通过完整 Maven 17 构建及 Node 24 的 Vue/React 镜像构建，Mem0 镜像构建通过。Docker Hub 代理拉取和 hello-world 运行成功；后端、Nginx、MySQL、Redis、Kafka、Mem0、Chroma 七项常驻服务均 healthy，初始化任务成功退出。容器内 `nginx -t`、Java Actuator UP 及 Python 安装器依赖导入通过。

复制后的 45 张表、340 条检测任务和 11 条模型记录与本地一致，上传文件与账号工作区已恢复。浏览器验证四个测试账号、两种角色、登录默认入口、检测历史、报告页及独立 Agent UI；32 项已登录只读接口请求返回 200，未登录 Agent 接口拒绝访问，无页面脚本异常。真实聊天 SSE 收到 done，回复“连接正常”入库，AgentScope 执行轨迹 COMPLETED。

真实聊天约 63 秒。北京服务器直连自定义默认模型供应商超时，触发了备用模型切换；这不能视为三个供应商均已正常直连。当前仍保留用户配置的默认模型与备用顺序，后续需单独改善默认供应商的服务器连通性。Mem0 已验证启动及本人记忆列表读取，尚未验收真实自动提炼质量，也未迁移开发机原有长期记忆库。

六分类 PyTorch 权重 `best_stg2.pth` 已单独上传并核对 SHA-256，但**尚未接入云端检测推理**。现有模型表路径对应的 ONNX 文件未在本地找到，云端检测 worker 保持关闭，运行状态接口明确返回 `WORKER_DISABLED`。Windows MCP 环境未复制到 Linux，云端本地 MCP 功能暂关闭。当前验收覆盖容器、账号、业务查询与 Agent 基础链路；真实图片检测闭环、MCP 重装和完整业务上线验收仍有待完成。实例与权重记录见 [服务器演示部署记录](https://github.com/baoshijie9184-ui/Container-door-handle-catch/blob/d363b7dec2230a4a17f51877bf0bff1f74f1baeb/docs/%E6%9C%8D%E5%8A%A1%E5%99%A8%E6%BC%94%E7%A4%BA%E9%83%A8%E7%BD%B2%E8%AE%B0%E5%BD%95.md)。

## 参考

- [Maven 官方镜像源码，Apache-2.0](https://github.com/carlossg/docker-maven)
- [Eclipse Temurin 官方容器](https://github.com/adoptium/containers)
- [Node 官方镜像](https://github.com/nodejs/docker-node)
- [Nginx 官方镜像](https://github.com/nginx/docker-nginx)
- [DaoCloud public-image-mirror，Apache-2.0](https://github.com/DaoCloud/public-image-mirror)
- [Kafka 官方 Docker 入门](https://kafka.apache.org/42/getting-started/docker/)

使用官方镜像及镜像内保留的许可声明，项目自身许可随 JAR 一并复制到运行镜像。
