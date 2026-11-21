# 2026-11-21 原生 Provider 与 Wi-Fi／Tailscale 修复合并

- 合并前的当前分支提交为 `a68a08e`，包含合成 SSH 私钥隔离提交 `edd77e0`。合并的托管切换修复为 `4dd395a`。手工解决回退表格的新增行冲突，两条恢复记录均保留。
- 核对新对话选择、历史筛选、连接 generation、会话快照、托管基线与测试私钥生命周期。原生 Provider 字段与历史筛选参数与仓库适配所用的 0.169.1 Schema 一致。
- 合成联查以 Provider 字段创建会话，断开后在第二条连接的 PATH 中缺少 Codex 的情况下用绝对路径接入。原托管目录和服务器确认的 Provider 均随会话保留，接续由托管重放完成。
- 目标手机实际切网、Tailnet 策略与真实 Provider 账户仍待验证。

## 本地完整验收

- `.venv/bin/python tools/verify.py --offline` 完整通过。Android 668 项通过，失败、错误、跳过均为 0。Python 66 项通过，项目结构、图标、数学字形、合成回环 SSH 和 Debug APK 构建通过。
- Lint 0 Error／Fatal，26 条 Warning，与合并前的原生 Provider 提交一致。
