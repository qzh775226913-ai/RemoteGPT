# 2026-11-28 网关 API 密钥管理

恢复基线 `91d4bc43140f99c8e37969abe88cc0dcf95ac710`。

## 交付范围

- “远程控制 → 编辑服务商 → API 密钥”可保存、替换和确认移除可编辑自定义网关的密钥。界面使用遮挡输入和安全窗口，只显示状态。密钥写入 SSH 主机的私有目录，App 的已有存储和会话快照沿用原格式。
- 通过原生配置版本校验，仅切换选中网关的 `auth` 和 `env_key`。原生事务不含密钥值。替换使用 SFTP 原子重命名，旧进程继续运行。移除后恢复先前的环境变量认证或无认证设置。遇到分步失败时可在同一窗口重读状态并继续应用或恢复。
- 密钥绑定远端用户层配置、服务商及接口地址。改动已注册网关的接口地址前先移除 App 密钥。外部认证、OpenAI 主账户和只读配置沿用现有方式。

## 协议验证

- 使用 Codex CLI 0.172.0、临时配置、隔离网络和合成 HTTP 回环端点。原生事务首次启用、同一会话读取替换值、删除后恢复原环境变量或新对话的免密认证、原有会话保留认证、其他网关保持独立均通过。核对了实际 `config/read` 的认证字段位置和数组来源元数据，以及密钥值未写入 `config.toml`。依据见 [Codex 认证配置](https://learn.chatgpt.com/docs/config-file/config-reference) 和 [App Server 0.172.0](https://github.com/openai/codex/blob/rust-v0.172.0/codex-rs/app-server/README.md)。
- Android 测试使用合成 RPC 和回环 SFTP，覆盖私有权限、配置冲突后继续应用、热替换、移除及原环境变量恢复、换连接后的迟到回调、受管端点修改限制、原外部认证保留和密码窗口截图保护。

## 完整本地验收

- `.venv/bin/python tools/verify.py --offline` 完整通过。Python 68 项，Android 710 项，失败、错误、跳过均为 0。项目结构、图标、数学字形、合成回环 SSH 和 Debug APK 构建通过。
- Lint 无 Error／Fatal，27 条 Warning。较基线新增 1 条巴西葡语字符串词典提示，涉及密钥说明中的 `leem`。
- `app/build/screenshots/provider-settings-narrow.png` 的 240dp、大字号预览核对了服务商卡片的紧凑密钥入口。

真实目标 SSH 主机的文件权限与认证工具、真实服务商密钥、真实模型请求和目标手机交互待验收。
