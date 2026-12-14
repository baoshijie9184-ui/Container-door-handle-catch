# Shell 脚本

当前单体使用本机 Docker。启动、迁移和验收见[单体开发](../../docs/monolith/README.md)。

`native-fetch-install.py`：Linux 固定 Fetch 安装监督与持久回执，命令仅接受固定目录及 pool 身份，不执行市场安装命令。供默认关闭的 V58 能力调用，尚未执行或测试，不是通用脚本沙箱。详见 [原生安装进程树回执](https://github.com/baoshijie9184-ui/Container-door-handle-catch/blob/d363b7dec2230a4a17f51877bf0bff1f74f1baeb/docs/%E5%9B%BA%E5%AE%9AFetch%E5%8E%9F%E7%94%9F%E5%AE%89%E8%A3%85%E8%BF%9B%E7%A8%8B%E6%A0%91%E5%9B%9E%E6%89%A7.md)。

- `run-agent-eval.ps1`：运行固定 Agent 规则数据集、生成 JSON/Markdown 报告，并可与指定基线逐例比较；不调用付费模型。见 [Eval 使用说明](../../docs/agent/agentscope-eval.md)。
