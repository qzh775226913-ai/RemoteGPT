# 实际背景模糊玻璃（2026-11-03）

- 恢复基线：`ca1c6ee4b27b2f99d8b088fec0b87c5391f9f273`；在独立工作树和分支实施。
- 范围：R-32。顶部、接续和跳至最新的玻璃采样其后方本消息页，接续与跳转采用同一低透明度深色调；顶部收起仍完全透明。Android 12+ 硬件画布采用 RenderNode / RenderEffect 模糊，其他画布使用八倍降采样的双向盒式模糊，软件采样最多约每 80ms 更新；捕获异常时保留半透明色调，不能阻断交互。位图仅在窗口内存中暂存，销毁时释放。
- 测试：Android 8／35 的绘制回归用黑白边界检查采样、模糊及背景变化，实际滚动后确认采样位置随之变化；保留展开后快速甩动、接续可见及滚动动画回归。软件原生绘制截图能观察到消息文字模糊；这些结果不代表硬件 GPU 的真实画面或帧率。
- 完整入口 `tools/verify.py --offline`：Android 692 项，失败／错误／跳过均为 0；Python 67 项，结构、图标、数学字形、合成 SSH/SFTP 和 APK 构建通过；Lint 24 Warning、0 Error/Fatal，数量与基线相同。单 worker、1024 MiB Gradle 堆，开始前未检测到其他 APK 构建。
- 局限：没有连接目标手机，尚未验证 Android 12+ 的硬件 RenderEffect、厂商图形驱动、实际滚动帧率、输入法窗口和大字号；不能以 Robolectric 声称硬件玻璃效果已验收。旧设备遇到软件画布无法读取硬件位图等捕获错误会回退为半透明色调。没有使用真实 Codex 凭据、模型或生产任务。
- 平台能力依据：[Android Developers 的 RenderScript 迁移说明](https://developer.android.com/guide/topics/renderscript/migrate)和 [RenderEffect 文档](https://developer.android.com/reference/android/graphics/RenderEffect)。
