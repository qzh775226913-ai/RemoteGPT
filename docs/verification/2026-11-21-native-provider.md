# 2026-11-21 原生 Provider 基础适配

- 回退基线为 `86ed9f4`。范围对应 R-34。原生目录经同一条 SSH 和同一个 App Server 读取，首次发送才交给 `thread/start`。已有会话读服务器返回的 Provider，历史筛选使用 `thread/list.modelProviders`。Python 托管沿用已有透传。
- 回归覆盖重名模型、服务商目录和历史游标、迟到的列表响应、旧服务的“不支持”响应、新对话的 Provider 参数、模型面板确认交互，以及异常和后台重放中的会话快照隔离。
- 首次完整验收在并行工作树改写共享合成密钥时出现一项 SSH 公钥认证失败。独立临时密钥修复提交为 `edd77e0`。重跑 `.venv/bin/python tools/verify.py --offline` 完整通过。Android 668 项，失败、错误、跳过均为 0。Python 64 项，结构、图标、数学字形、回环 SSH 与 Debug APK 构建通过。Lint 0 Error／Fatal，26 条 Warning（基线 25 条，新增模型面板服务商一行的 SetTextI18n）。
- 合成回环 SSH 与 Robolectric 覆盖客户端交互及协议边界。真实 Provider 账户、目标手机和实际 Tailnet 仍需实证。本阶段为源码实现，使用现有构建版本，交付范围见 [需求](../REQUIREMENTS.md) 和 [兼容性说明](../CODEX_COMPATIBILITY.md)。
