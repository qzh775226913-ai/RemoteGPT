# 2026-12-07 多层半透明弹窗与玻璃采样

恢复基线为 `a3e19a67c8726ba78694b4b5161baf1df892ce53`。

- 各层常规弹窗和底部弹层共用中性材质。深色底色约 65% 不透明，浅色约 77%，窗外遮罩为 14%。系统窗口模糊半径由 26dp 收至 14dp。
- 对话背景与放大按钮的模糊半径分别收至 8dp 和 5dp。对话背景采样预算由 524288 降至 262144 个像素。覆盖仍足够时合并连续的内容变化，采样间隔至少 100ms。覆盖不足时采样间隔至少 48ms。期间将已有背景逐帧对齐到实际滚动位置。
- 71 项定向回归通过。在 Android API 26 和 35 的明暗主题下，首层菜单、二级详情和底部弹层的实绘窗口通过黑白背景合成检查。远程控制的设置及字号选择、附件选择、编辑、快速惯性与代码块手势通过对应回归。另行核对两代 Android 的采样失败回退与窗口裁剪轮廓。
- 以 1080×2400 的视口、屏幕密度 3 计算样本尺寸，在宿主 JDK 交错计时 60 轮。滤镜 p95 随采样尺寸从 400×992 降到 304×752，由 9.70ms 降至 5.31ms。计时只覆盖 CPU 滤镜。
- `.venv/bin/python tools/verify.py --offline` 完整通过。Android 720 项和 Python 68 项通过，Android 失败、错误和跳过均为 0。结构、图标、数学字形、合成回环 SSH 和 APK 构建通过。Lint 0 Error／Fatal，27 条 Warning，与恢复基线相同。
- 调试包为 `app.remotessh` 1.1.3 build 104。签名证书与上一份 build 104 一致。APK 大小为 5,013,668 字节，SHA-256 为 `46ac2c9a9a4d8ea8ed03e33fd22ce19720bdef5ec4e38c17fb000a95c135e4f6`。
- `app/build/screenshots/glass-conversation-menu-dark.png`、`app/build/screenshots/glass-conversation-details-dark.png` 及相应浅色图是弹层的半透明合成预览。目标手机的系统窗口模糊、触摸延迟、帧率和覆盖安装仍待实测。
