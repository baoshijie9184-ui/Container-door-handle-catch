# Java 单体 Docker 部署

运行拓扑、环境隔离和发布顺序见 [单机部署方案](服务器单机部署方案.md)。

## 容器与配置入口

`deploy/backend/Dockerfile` 定义 Java 后端镜像的构建过程，不是整个系统的容器清单。中间件通过 Compose 使用各自镜像，拥有独立进程、健康检查和数据卷；Java 业务模块仍在同一个 Spring Boot 应用中运行。

从仓库根目录执行本文命令：第一个 `-f` 始终使用根目录的 `compose.monolith.yml`，其余配置从 [deploy/compose](../../deploy/compose/) 叠加。Compose 按首个配置确定相对路径基准，因此配置移入子目录后，镜像构建上下文、相对挂载及根目录的 `.dockerignore` 都不变。独立使用[双后端实验配置](nginx-compose-deployment.md)时，需显式传入 `--project-directory .`。旧发布包回滚沿用包内原路径，不迁移历史归档。

| 配置文件 | 定义的服务或配置 | 用途 |
| --- | --- | --- |
| [`compose.monolith.yml`](../../compose.monolith.yml) | `backend`、`nginx` | 应用基础编排；Nginx 同时托管 Vue 主站和 React Agent UI |
| [`deploy/compose/compose.cloud.yml`](../../deploy/compose/compose.cloud.yml) | `mysql`、`redis`、`kafka`、`mem0`、`qdrant` | 单机中间件及记忆、向量服务，合并到基础编排 |
| [`deploy/compose/compose.detection.yml`](../../deploy/compose/compose.detection.yml) | `detection-worker` | Python Worker 推理，合并到前两份文件 |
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
    Kafka --> Worker[Python Worker]
    Worker --> OSS[OSS 图片与结果]
    Worker --> Kafka
    Backend --> Higress[可选 Higress]
    Higress --> Models[上游模型 API]
    Higress --> Runner[固定 Fetch 运行器]
```

`backend`、`mysql`、`redis`、`kafka` 等名称也是私网服务地址。基础编排默认仅将 Nginx 映射到宿主机 `127.0.0.1:8088`，上述中间件和网关没有发布宿主机端口；浏览器通过 SSH 隧道访问 Nginx。MySQL、Redis、Kafka、Mem0、Qdrant 分别使用持久卷，检测模型目录只读挂载到 worker。旧 Chroma 卷只保留供恢复，不挂载到当前栈。

本机按实际服务组合叠加 Compose 配置。检测验收需单独确认 Worker 镜像支持 CUDA、容器可见 GPU、模型目录已挂载，并检查 [逐模型 GPU 记录](README.md#真实模型检测验收)。基础编排本身不保证启用 GPU。

源码还新增 [分派数据格式与兼容回滚保护](分派数据格式与兼容回滚.md)，在停止后端之前核对实际镜像、身份数据和恢复基线，并记录分派写入是否暂停。该代码尚未运行，不能据此认定本轮镜像或中间件已经完成部署验收。

`--env-file` 提供 Compose 的变量替换，`backend.env_file` 将配置传入后端容器，两者用途不同。发布脚本显式指定现有私有配置的绝对路径，不把凭据写进镜像或上述示意图。查看已存在容器及日志可沿用 [服务器运行说明](服务器运行说明.md#服务检查)，不要为查看中间件重新执行初始化、迁移或发布。

## Python 组件与镜像上下文

[检测 Worker](../../python/worker/) 和 [语音识别](../../python/asr/) 的源码与各自依赖说明放在组件目录；[公共遥测模块](../../python/shared/runtime_telemetry.py) 由 Worker 和 Mem0 共用。Worker 和 Mem0 镜像分别使用 [Worker 运行依赖](../../deploy/worker/requirements.txt) 和 [Mem0 运行依赖](../../deploy/mem0/requirements.txt)，构建时仍将运行模块按文件名放入容器的 `/app/`。

## 镜像设计

| 文件 | 职责 |
| --- | --- |
| `deploy/backend/Dockerfile` | Maven/JDK 17 多阶段编译全部 12 个模块，只把可执行 JAR 和运行所需文件放进最终镜像 |
| `deploy/backend/entrypoint.sh` | 使用 exec 启动 JVM，转发停止信号，支持 JVM 参数和 Spring Boot 启动参数 |
| `deploy/nginx/Dockerfile` | Node 24 分别构建 Vue 主站和 React Agent UI，Nginx 1.30 托管静态资源 |
| `deploy/nginx/nginx.monolith.conf` | 单后端代理，支持 AG-UI/SSE、OSS 上传及前端路径 |
| `.dockerignore` | 排除凭据、私钥、用户工作区、运行数据、模型、依赖目录和本机构建产物 |

Java 镜像负责业务、模型文件校验和受控工具接入。检测推理由独立 Python Worker 执行。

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

基础编排的默认 Nginx 端口是 8088。本机主站配置为 8080，访问 [登录页](http://127.0.0.1:8080/#/login)、[独立 Agent](http://127.0.0.1:8080/agent-ui/) 或 [Nginx 健康检查](http://127.0.0.1:8080/nginx-health)。隔离测试须使用独立端口。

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

## 服务器完整单机环境

`deploy/compose/compose.cloud.yml` 在同一私网加入 MySQL、Redis、Kafka、Mem0 和 Qdrant。实际服务组合和环境文件按 [单机部署方案](服务器单机部署方案.md) 选择。保留原始数据、备份和恢复回执。

停止容器使用 `down`，保留命名卷；不要使用 `down -v`。Mem0 当前按单进程运行，桥接状态和 Qdrant 向量数据分别持久化。

## 参考

- [Maven 官方镜像源码，Apache-2.0](https://github.com/carlossg/docker-maven)
- [Eclipse Temurin 官方容器](https://github.com/adoptium/containers)
- [Node 官方镜像](https://github.com/nodejs/docker-node)
- [Nginx 官方镜像](https://github.com/nginx/docker-nginx)
- [DaoCloud public-image-mirror，Apache-2.0](https://github.com/DaoCloud/public-image-mirror)
- [Kafka 官方 Docker 入门](https://kafka.apache.org/42/getting-started/docker/)

使用官方镜像及镜像内保留的许可声明，项目自身许可随 JAR 一并复制到运行镜像。
