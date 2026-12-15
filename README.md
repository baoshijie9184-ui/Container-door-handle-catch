# 企业级集装箱门把手盖多智能体协同缺陷检测平台

当前主线为 `java-cloud`。个人 Ubuntu 上用 Docker 运行 Java 模块化单体、Python Worker 和配套服务。用户通过 PC 浏览器访问 [本机主站](http://127.0.0.1:8080/#/login)。

## 当前功能

| 工作 | 入口与结果 |
| --- | --- |
| 单图检测 | 在图片检测工作台选择单个模型或双模型对比，预览结果不创建批量任务 |
| 批量检测 | 采集派单、图片上传、清单核验、审批与派发、模型检测、人工校验和历史查询 |
| 质检报告 | 保存草稿、提交、主管审批、修订和导出，保留审批意见和检测依据 |
| 人员与设备 | 人员目录、组织、个人资料审批、设备领用、采集和维修派单 |
| Agent | 主站和独立聊天共用账号和会话，提供工具确认、执行追溯、技能、记忆与知识检索 |
| 模型管理 | 检测模型登记与 Agent 模型配置分开管理。检测人员查看本人总用量，主管查看团队总用量 |

[系统功能说明](docs/monolith/系统功能说明.md) 给出页面入口、权限、数据边界和源码位置。已部署版本以本机发布回执为准。

## 本地编辑与构建

Windows 工作站仅用于编辑、编译和打包。前端开发服务器和测试在本机 Ubuntu 隔离环境运行，显式指定测试 API 地址，不连接业务库。

先读 [项目约定](AGENTS.md) 和 [开发总规则](docs/开发规则.md)。业务代码按 [单体开发](docs/monolith/README.md) 与 [Agent 开发](docs/agent/README.md) 维护。[微服务设计](docs/microservices/README.md) 仅供规划。

- 后端使用 JDK 17 和 Maven。完成整合后从项目根目录执行 `mvn -DskipTests=true clean package`。
- 主站使用 Vue，独立 Agent 使用 React。在 `frontend` 和 `frontend-agent` 分别用 Node.js 24 执行 `npm ci --ignore-scripts` 和 `npm run build`。
- 固定提交后按 [本机统一验收](docs/monolith/README.md#本机统一验收与发布) 验证。检测推理由真实 Python Worker 执行，按 [真实模型检测验收](docs/monolith/README.md#真实模型检测验收) 核对全部登记模型的 CUDA 记录。
- 部署与恢复见 [单机部署方案](docs/monolith/服务器单机部署方案.md) 和 [备份恢复](docs/monolith/单体备份恢复与运维检查.md)。初始迁移的 29 表与迁移 033 后的 27 表分别核验。测试使用独立数据库。

## 许可证

Apache-2.0，见 [LICENSE](LICENSE)。
