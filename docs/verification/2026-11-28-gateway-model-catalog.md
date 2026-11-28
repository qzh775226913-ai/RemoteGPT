# 2026-11-28 网关模型目录与服务商界面

恢复基线 `2132783544cd339e82c29069295cad760ad1fee5`。

## 模型与认证

- DeepSeek 的 `deepseek-flash` 和 `deepseek-v4-pro` 都是官方 Responses API 模型 ID。缺少可用元数据时，客户端在应用私有目录安装随包目录，并用原生 `config.model_catalog_json` 将其应用于当前会话。内置目录依据厂商公布的模型能力，并提供简短的本项目编码说明。参见 [DeepSeek 接入 Codex](https://api-docs.deepseek.com/quick_start/agent_integrations/codex/) 和 [模型列表](https://api-docs.deepseek.com/api/list-models/)。
- 其他自定义网关可沿用可确认的服务器目录，或填写远端已有的 Codex 模型目录文件。模型 ID 和目录路径按连接与服务商保存。错误路径和缺少模型元数据会在发出 `thread/start` 前保留草稿与附件。已识别的冷接续携带目录设置，活动会话继续复用已加载目录。
- 用隔离网络、临时配置和本地安装的 Codex CLI 0.172.0 对接合成 HTTP 回环端点。复现缺元数据时的回退警告，核对随包目录、两款 DeepSeek 模型、另一个自定义网关，以及提供目录的冷接续。传入随包目录时，上报有效窗口为 996147 token，使用配置的推理档位和工具格式。合成密钥环境变量缺失时，在发出 HTTP 请求前收到轮次错误。

## 界面与回归

- `ModelRefreshTest` 定向 23 项通过。回环 SFTP 覆盖内置目录安装、指定路径、文件缺失、模型缺失、已有服务器目录、跨会话目录隔离和活动会话恢复。测试核对路由确认前保留内容，首轮失败的草稿与附件恢复，以及局部保存对远端认证的保留。
- `app/build/screenshots/provider-settings-narrow.png` 为 240dp、简体中文、1.3 倍字体的 Robolectric 预览。详情与缺密钥说明占用卡片宽度，底部按钮等高、有间距，点击高度至少 48dp。

## 完整本地验收

- `.venv/bin/python tools/verify.py --offline` 完整通过。Python 68 项，Android 708 项，失败、错误、跳过均为 0。项目结构、图标、数学字形检查、合成回环 SSH 和 Debug APK 构建通过。
- Lint 无 Error／Fatal，26 条 Warning，与恢复基线数量相同。已核对 Debug APK 内打包的 DeepSeek 模型目录与源码一致。

目标手机上的表单与安装，以及实际服务商认证、网络与真实模型响应，留待目标环境验收。
