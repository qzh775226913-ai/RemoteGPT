# 2026-12-06 一级菜单毛玻璃

恢复基线为 `6d0482e697d42f5e45a4b173b3572bc8d12b81f4`。

- 右上角「对话」、顶部「对话信息」、远程控制与项目菜单、长按对话菜单及历史服务商筛选共用菜单底板。深浅主题各有半透明渐层和细边，Android 12 及以上通过系统窗口主题申请圆角内背景模糊。详情和确认仍通过普通窗口主题打开。
- 定向回归通过 8 项。Android 8／35 的绘制测试核对圆角、内边距和渐层透明度，并验证两种主题在高反差背景上正文对比度至少为 4.5∶1。菜单选项、进入详情与只读会话的压缩确认均通过回归。
- 使用 `.venv/bin/python tools/verify.py --offline` 完整验收。Android 718 项、Python 68 项通过。Android 失败、错误、跳过均为 0。结构、图标、数学字形、回环 SSH 和 APK 构建通过。Lint 0 Error／Fatal，27 条 Warning，与恢复基线相同。
- 本地调试包为 `app.remotessh` 1.1.3 build 104，签名证书与之前验收的 build 104 一致。文件大小为 5,012,606 字节，SHA-256 为 `78f7f1d7af94c6fd4c9beccca4a4e0d3d1b8fc871939f72db2d90f7b3c72dcc8`。
- `app/build/screenshots/frosted-conversation-menu-dark.png` 和 `frosted-conversation-menu-light.png` 为合成预览。目标手机实际合成的系统模糊、关闭模糊时的效果和覆盖安装仍待验证。
