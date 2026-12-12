# RemoteGPT

[English](README.md) · 简体中文

在 Android 手机上通过图形界面操作远端 Codex。Codex 运行和账户登录保留在服务器，手机通过 SSH 连接。

**[下载 APK · 1.1.2](https://github.com/qzh775226913-ai/RemoteGPT/releases/download/v1.1.2/RemoteGPT-1.1.2-Android-universal-debug.apk)** · [更新记录](CHANGELOG.md) · [问题反馈](https://github.com/qzh775226913-ai/RemoteGPT/issues)

稳定发布版本：**1.1.2 / versionCode 92**。支持 Android 8+。

当前源码版本为 **2.0.0 / versionCode 105**。[查看 2.0.0 更新内容](docs/releases/2.0.0.md)


## 界面

<img src="docs/screenshots/device-home-en.jpg" alt="英文首页实机截图" width="250"> <img src="docs/screenshots/device-remote-control-en.jpg" alt="英文远程控制实机截图" width="250"> <img src="docs/screenshots/device-connection-en.jpg" alt="英文 SSH 连接设置实机截图" width="250">

用户提供的英文实机界面：首页、远程控制、SSH 连接设置。

<img src="docs/screenshots/table-conversation.png" alt="公式与表格合成示例" width="250"> <img src="docs/screenshots/device-multi-task.jpg" alt="实机多任务通知示例" width="250">

左：公式与表格合成示例。右：实机多任务通知，展示形式随设备而异。

## 功能

- 浏览项目与历史，多会话保留独立草稿、附件和状态。
- 执行中补充输入或排队，处理审批与结构化提问。
- 选择远端模型、推理强度、速度和权限。
- 上传下载文件，图片缩放、连续翻页及相邻预加载。
- 显示公式与 Markdown 表格，复制保留原文。
- 持久模式支持断线后的远端任务保留与重连恢复。

## 界面语言

English · 简体中文 · 繁體中文 · 日本語 · 한국어 · Español · Português (Brasil) · Deutsch · Français · Русский

默认跟随手机系统语言，也可在“设置 → 语言”中选择；不支持的系统语言回退英文。推理强度档位保持英文名称，服务器消息和报错保留原文。

## 使用

1. 远端主机准备 SSH/SFTP 和可用的 Codex CLI；持久模式需要 Python 3.8+。
2. 安装 APK，添加 SSH 连接。
3. 选择项目，新建或接续对话。

[连接与使用说明](docs/USAGE.md)

## 许可

[源码可用许可](LICENSE)：允许使用、修改与公开协作；非商业分发须保留来源和许可，商业再利用需书面授权。独立客户端，与 OpenAI 无隶属关系。

[贡献](CONTRIBUTING.md) · [第三方许可](docs/THIRD_PARTY.md)
