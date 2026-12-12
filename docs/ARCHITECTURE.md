# 架构、职责与状态归属

当前链路：原生 Android Java 界面 → 应用协调层 → SSH 上的 JSON-RPC → 可选 Python 持久托管 → 远端 Codex App Server。

本文件说明修改应放在哪里及必须保留的约束。具体界面尺寸、限额和产品行为以 [REQUIREMENTS.md](REQUIREMENTS.md) 为准；逐次修改与执行结果在 `docs/verification/`，不构成新需求。

`HistoryProtocol` 在 RPC 读取链路中把元数据、原子首屏和分页转换为现有快照；`ConversationHistory` 管理逐会话游标、重试、去重和只读刷新保留。`ConversationRuntime` 保存逐会话已完成轮次身份；两者经 `ConversationState` 捕获／恢复，不在 worker 修改 UI 或临时选中会话。

`ServerInteraction` 定义支持的请求和授权边界。`ServerRequestDialog` 组合 `PermissionGrantForm` 与 `ElicitationForm`，`PermissionProfilesDialog` 读取命名权限，`McpLoginDialog` 按登录 ID 匹配授权完成通知。窗口关闭释放监听，RPC 回答仍按原始请求身份发送。

`UsageController` 将默认账户与已加载会话的用量分开。`ThreadActivity` 维护轮次进度和实际设置，`ActivityDetails` 呈现公开状态，`RelatedThreads` 只读显示子代理。新增对话窗口经 `ConversationWindow` 绑定原对话和连接代次，子线程查询在恢复选中会话后再更新界面。

`ThreadGoalDialog` 只在用户操作时提交目标变更。`ThreadActions` 处理分叉、归档和恢复，分叉后通过 ConversationStore 选中新会话。托管保留独立的分叉首屏和设置快照。

`PluginDirectory` 仅查询目录与详情。`InputMentions` 按已选标记生成结构化输入。`ServerQueue` 捕获转交时的内容和客户端 ID，`ServerQueueDialog` 处理分页及用户操作，独立于 TurnController 本地待发队列。托管脚本用有界的会话与轮次 ID 记录识别已完成任务，忽略迟到的启动回执对运行状态的影响。

`OlderTurns` 在 RPC 读取链路按轮次依次取回较早条目，每次请求最多 32 条。校验轮次身份及游标后才发布整页，兼容不支持分项读取的服务端。`ConversationHistory.detail` 核对会话、历史状态、轮次、条目身份和类型后才展示完整输出。

## 模块边界

全部主 Java 文件的唯一模块归属及规模上限见 [模块登记](../tools/project_structure.json)。MainActivity 和 RemoteApp 接近上限时应提取职责，不提高预算。

| 职责 | 所有者与协作关系 |
| --- | --- |
| 页面与系统回调 | `MainActivity` 组合页面、消息组件和系统选择器；`BubbleActivity` 管理绑定会话的气泡页面 |
| 应用协调 | `RemoteApp` 负责连接、初始化、恢复、事件路由，以及供现有 UI／通知读取的选中会话字段；发送、附件和独立窗口交给对应模块 |
| 会话状态 | `ConversationStore` 唯一管理缓存与临时背景分发；`ConversationState.capture/apply` 对选中字段做显式快照；`QuestionUiState` 保存非秘密表单草稿 |
| 轮次与附件 | `TurnController` 管理创建、发送、引导及每会话一条待发消息；`AttachmentController` 管理上传和有界媒体读取；`MediaFiles`／`FileAttachment` 定义格式、路径与限额 |
| 目录与偏好 | `DirectoryController` 负责 SSH 目录 I/O；`ThreadDirectory` 负责标题搜索、分页、重命名、名称通知和本机置顶；`ConversationPreferences` 负责既有权限／速度／问答存储键及快照 |
| 协议传输 | `SshTransport` 管理 SSH、SFTP 和辅助通道。`HostedSessionLaunch` 安装托管资产、核对两条路由的托管标识，并在确认同一来源后交回原对话及草稿。`RpcClient` 负责 framing、请求匹配和事件分发，不操作 View |
| 连接诊断 | `ConnectionPreflight` 生成有界无凭据探测、检查公开账户状态；`ConnectionFailure` 根据 SSH 状态、退出码和传输异常分类流关闭。JSch 实例的日志回调只保留分类，不保留原始异常文本；`DiagnosticText` 保留客户端诊断的显示来源；应用级 `ConnectionRecovery` 根据页面与前台服务生命周期调度同一连接的有界重试，并按托管目录和实时基线确认能否接回原来已接续的选中对话。确认后经已有请求入口重放，沿用远端写入者已加载的模型目录；`ConnectionSetupUi` 拥有关闭持久模式的确认窗口 |
| 模型与权限 | `ModelCatalog` 原子合并完整分页；`ModelOptions`、`ModelSettings`、`ServiceTierOptions` 解析远端能力；连接级 `ProviderCatalog` 持有原生摘要、局部写入、分目录和配置验证状态；`ProviderModels` 识别目录来源并从同一 DeepSeek 资产提供能力与内置目录。`ProviderThreadCatalog` 在 worker 上准备目标会话的目录覆盖，复用 `RemoteApp.request` 的回调和连接代次检查。`ProviderSettingsDialog` 拥有添加、编辑和选用窗口，由 `ProviderCatalog` 保存每连接、每网关的非凭据偏好；`TurnController` 核对创建结果再发送，同配置的首轮与恢复数据随会话快照隔离；`ModelRefreshScheduler` 定时刷新；`ForcedApprovalController` 调度已明确授权的权限审批 |
| 独立窗口 | `ProfileEditor` 拥有连接草稿和私钥导入。`ModelPicker`／`PermissionPicker` 拥有各自窗口与监听器。`DialogUi` 提供统一窗口、点击反馈和有界说明区。活动的明暗主题为各层原生 `AlertDialog` 提供统一底板。`DialogUi.sheet` 复用同一底板的无额外内边距版本。Android 12 及以上由系统绘制圆角内的背景模糊，窗口主题负责圆角、半透明底色和遮罩。 |
| 网关凭据 | `GatewayKeyDialog` 拥有遮挡的只写编辑窗。`GatewayKeyManager` 在连接代次内协调 SFTP 与原生 RPC，`GatewayKeyConfig` 管理选中网关有限的认证字段和版本校验，`GatewayKeyFiles` 通过独立 SFTP 通道原子保存及移除私有文件。`ProviderCatalog` 刷新认证状态并隔离旧轮次确认。 |
| 导航与上下文 | `RemoteBrowser`／`DirectoryPicker`／`RemoteScreens` 组合导航。`ProviderHistoryFilter` 负责项目标题行上的筛选状态和选项窗口。`ConversationHub`、`CapabilityDirectoryDialog`、`McpServerDetail` 拥有详情与只读能力查询。`ContextUsage` 经会话快照隔离，`ContextCompactionController` 管理待发压缩，`ContextMenuPanel` 拥有确认窗口 |
| 输入区与滚动 | `ConversationChromeController` 协调顶部与输入区目标。HeaderMotion／FooterMotion 负责动画与留白，HeaderOverlay／ConversationOverlayLayout 管理覆盖层及接续入口。`ConversationBackdrop` 管理消息背景的坐标和复用，`ConversationGlass` 负责圆角裁剪和覆色，`ComposerButtonGlass` 管理放大按钮的局部背景。`GlassRenderNode` 负责 GPU 录制和模糊，`GlassBlur` 提供 CPU 兼容滤镜，`ComposerSurface` 提供无采样时的底板。ConversationScrollView／EmbeddedHorizontalScrollView 协调跟随与手势，ComposerRenderCache 复用不变的控件。 |
| 结构化问题 | `QuestionForm` 显示表单并过滤秘密快照；`QuestionBubbleController` 拥有窗口、作用域校验和输入框定位；`QuestionBubbleMotion` 拥有有界动画快照并释放 |
| 正文、公式与表格 | `MessageBodyView` 拆分代码／正文；`Markdown`、`MathMarkup`、`TableMarkup` 解析；`MathRenderer` 在有界独立 worker 排版，`MathContentView` 管理异步 generation；`TableContentView` 复用单元格与整表横向滚动；`MathDrawable`／`MathGlyphs` 隔离引擎绘制与字体兼容 |
| 图片 | `MessageImageTile` 管理可见加载、重试和作用域；`ThumbnailLoader`／`ThumbnailCache` 提供有界共享缩略图；`ImageDialog` 拥有冻结的画廊列表、任务和原图缓存；`ZoomImageView` 管理缩放／边缘翻页；`ImageSourceReader`／`ImageDiskCache` 提供精确作用域的缺失文件回退 |
| 后台通知 | `ConnectionService` 维持前台服务、唤醒锁和会话快捷入口，向 `ConnectionRecovery` 报告启动和销毁。服务在主线程通过 `ConnectionNetwork` 监听 Android 默认网络的访问状态，销毁时注销。自动重连复用正在运行的服务，在 Android 报告网络受限或断开时等待恢复。已可访问的默认网络改变、链路地址改变或 VPN 底层传输方式改变可立即唤起待执行的重试。健康连接回到前台时可单独恢复已停止的服务。手动断开或断线后结束重试时关闭服务。`LiveStatusNotifications`／`LiveActionReceiver` 管理会话通知与请求身份路由 |
| 语言与图标 | `AppLanguage` 管理显示偏好和 Activity 刷新；`UiText`／`UiPresentation` 负责明确来源的 UI 显示；图标由 `tools/icon_spec.json` 生成。`PressFeedback` 负责原生按压反馈，依据有圆角的背景轮廓绘制遮罩。无背景的图标使用居中圆形，复制图标由 `IconView` 按 32dp 的可见位置绘制。 |
| 远端资产 | `remote_session.py` 托管进程、SQLite 事件和重放。`remote_session_route.py` 在连接 Unix socket 前选择托管目录。`remote_session_writer.py` 按 Codex 数据目录建立随机来源标识，并在 Linux 读取存活的托管写入者。`conversation_state.py` 有界读取问答元数据。`remote_maintenance.py` 检查、更新和明确重启 |

## 状态生命周期与线程

| 生命周期 | 内容 | 约束 |
| --- | --- | --- |
| 连接级 | SSH/RPC、generation、初始化、恢复队列、模型目录和刷新定时器 | 换连接使旧任务无效，不属于某条会话 |
| 会话级 | threadId/turnId、消息、草稿／附件、运行状态、审批、权限／速度、问答、上下文用量和错误诊断来源 | 经 ConversationStore 和 ConversationState 隔离；后台结果按目标 threadId 分发 |
| 界面级 | View/Dialog、滚动位置、选择器待处理标识、画廊列表和临时原图 | 窗口／Activity 拥有并释放；旋转不重启 SSH；不把 View 存入会话 |

会话容器的读写及作用域切换均须在主线程。`ConversationStore.dispatch` 保存选中会话、应用目标、执行动作，再在 finally 中保存目标并恢复选择、项目和最后会话；最外层恢复后才发布合并变化。嵌套与异常不能暴露临时选择。

新增会话字段必须同时更新 ConversationState 声明、capture/apply，验证 A/B 隔离、异常恢复、重放和重连。兼容字段与快照并存是已知技术债，不另建第二套会话缓存。附件批次属于连接上的串行操作，现有上传／创建／恢复切换限制不可直接移除。

SSH 和文件 I/O 在 worker；回到主线程后核对 generation，必要时再核对传输实例、配置 revision、服务器和会话身份。worker 不读取临时选中状态、不更新 View。`RemoteApp.request` 捕获发起会话并通过 `inConversation` 分发回调；控制器复用此入口。

窗口拥有监听器、Handler 回调和异步任务，关闭／宿主销毁时释放。连接级模型刷新器由 RemoteApp 在握手成功后启动、断开时停止；每 30 秒复用已有读取入口，loading 标记防止重叠，旧 generation 和旧定时器无效。

## 协议与恢复约束

- 浏览使用 `thread/read`，接续使用 `thread/resume`；恢复活动会话与只读历史分开处理。选中对话的首次只读请求由 `ConversationResume` 标记。用户显式接续时撤销该标记，`RemoteApp.request` 在提交与应用回调时核对连接 generation 和标记，过期的读取不会应用快照、显示错误或退订。提前接续优先使用当前对话的目录摘要，必要时仅请求元数据，再经已有服务商目录校验发出接续。重放是同步屏障，不授权队列发送或审批。ThreadStart 的沙盒是配置枚举，TurnStart 是 tagged policy。
- 显式重连接续的意图归当前连接，托管恢复队列仅对首个目标应用一次。重连草稿经 `ConversationStore` 存入对应会话。自动重连沿用同一选中会话的已有消息、标题和草稿，收到远端接续快照前只显示缓存内容。`ConnectionFailure` 识别接续的写入占用，`RemoteApp.request` 在目标作用域切换只读，`ConversationResume` 处理历史回退和同源写入者的重连接续。
- 待发消息按连接配置 ID 和 threadId 隔离。断开清除自动发送许可、保留进程内待发内容；不保证手机进程被杀后的恢复。
- 强制允许的状态、审批频率窗口和 revision 经现有会话快照隔离，不持久化。只计实时唯一权限请求；下一轮成功只能结束它提交时捕获的权限选择和授权 revision，不能清除后来的授权。
- `InteractionHistory` 只按明确调用／工具 ID、轮次和完整问题合并；在原调用附近放置卡片，不修改服务器原文。缺来源时保留进程内已观察位置，冷恢复只回退到原轮次，不挂到最新任务。秘密答案不存档，不从普通问句猜请求。
- `item/fileChange/patchUpdated` 按会话、轮次和条目更新原始 diff，空 started 不覆盖先到补丁；已完成条目或错误轮次的迟到补丁无效。无法归属的整轮 diff 只用于最终汇总。完成快照保留 turnId，缺轮次的晚到事件优先沿用原条目归属。
- SFTP 通道未打开时释放失败通道，在同一有效连接上间隔 500ms 最多重试一次。取消／断开终止重试，只重试建立通道，不重放已经开始的文件操作。
- 默认托管以已认证账号的有效 Codex 数据目录（`CODEX_HOME` 或 `~/.codex`）为来源，并用同一目录及启动锁防止默认启动别名产生第二个进程。自定义启动器和带选项的命令沿用原命令键。Linux 核对旧托管进程的账号、启动命令、父子关系与实际数据目录，再将目标对话的独占写入锁映射到持有它的进程；已存在多个进程时，按对话接回写入者并保留默认路由。无法核实锁归属时沿用正常路由和只读回退。
- `remote/attached` 报告托管目录标识和数据来源标识。手机核对来源后才转移选中对话和草稿。前台手动接续遇到占用时，用当前 SSH 的辅助通道核实写入者；证实同源且属于另一个托管进程才对目标对话重连接续一次。回调核对连接 generation，其他恢复失败继续走只读流程。
- Python 托管保留基线并重放有序事件；新增客户端字段同时核对透传、基线和旧托管兼容。安装新脚本不会自动替换运行中的旧进程；主机／进程崩溃不保证任务继续。

## 绘制、媒体与语言边界

正文先拆出代码，再解析显式公式和表格；无公式正文沿用原路径。TeX 使用固定版本 `ru.noties:jlatexmath-android:0.2.0` 和本地 Canvas／字体，无 WebView 或外部资源。View 自有 generation 丢弃迟到排版；`MathDrawable` 隔离文字／线框 Paint，`MathGlyphs` 由生成器提取原字体 U+00AD 轮廓。正文代码块、展开工具代码和表格复用 `EmbeddedHorizontalScrollView`；父消息页在拦截前按屏幕坐标确定主方向，纵滑及时取消内层触摸与旧横向惯性。触摸期间抑制整块文字的焦点纵向位移，结束／取消／detach 释放；随后视口尺寸变化也不重新对齐正在阅读的已聚焦卡片，显式定位仍可用。表格单个容器滚动整表；行统一绘制边线，避免交点和共享边重复叠加。

顶部和输入区收放基于用户滚动与当前位置。`ConversationScrollView` 区分轻点、拖动和刹停惯性。`TapGesture` 检查屏幕坐标和同一批次中的轨迹，阻止掠过悬浮按钮的拖动触发点击。普通可选文字的触摸焦点和视口变化沿用阅读位置。将布局补偿与手势／惯性区分，动画结束再校准留白和阅读位置。FooterMotion 按输入区当前高度定位跳转按钮，并根据 ScrollView 的滚动范围延后可能挤动阅读位置的底部留白缩减。深色模式由 ConversationHeaderOverlay 在布局后、绘制前更新 ConversationBackdrop。消息区的视口和周边余量按内容坐标对齐采样，所有玻璃控件和放大按钮共用该帧。采样从 2 个原生像素起步，每帧最多采样 262144 个像素。Android 12 及以上的硬件窗口将背景录入有界 `RenderNode`，由 `RenderEffect` 在 Android 渲染器中完成模糊。放大按钮录制局部输入文字与玻璃背景，通过渐变遮罩绘制到图标下面。CPU 兼容路径由 `GlassBlur` 用可分离的三角权重滤镜生成不可变位图。控件本身只负责裁剪、坐标变换和材质绘制；输入区伸缩或消息小幅平移不触发重新采样。消息内容或子视图变化设置脏标记，覆盖仍足够时合并至每 100ms 最多一次采样。视口移出采样范围时最多每 48ms 采样一次，期间逐帧重投影已有背景。硬件录制失败时先保留同页有效背景，没有有效硬件帧时可尝试软件采样。连续失败期间最多安排一次自动重试，后续绘制仍可恢复。切换会话或连接时丢弃消息背景与放大按钮的显示列表，清除已有采样，操作绑定随会话切换更新。销毁时清理监听和缓冲区。

图片来源规则由 MediaFiles 统一：显式结构化图片独立保留，正文链接先屏蔽代码／转义示例，工具摘要与思考不提取。画廊在主线程冻结当前会话已加载图片顺序和作用域；后台读取不依赖临时会话选择。原图缺失时只在同条目无部分输出且 SFTP 明确报告不存在后使用内嵌数据或私有副本；网络／权限失败不回退，重复路径不猜来源。缩略图为借用对象，不回收共享位图。缓存预算与重试次数见 R-15；任务取消、关闭和换作用域都释放窗口原图与临时文件。

英文 strings.xml 是 UI 基准，另有九套本地化资源；Bundle 禁用语言拆分。`AppLanguage` 不改 JVM 默认 Locale 或会话，`UiText` 不持有 Activity。仅翻译应用来源的 UI，服务器文字、命令、错误与复制原文保留；`UiPresentation` 只适配已有内部状态，不能扩成任意文本词典。切换语言只刷新呈现，不触发业务授权；通知复用频道／快捷入口 ID，不重置用户设置。

DiagnosticText 随会话错误快照保存构造来源，最近错误来源随全局 lastError 保留；仅原始字符串引用匹配时重新本地化，不误翻译同内容服务器字符串。来源只保留显示所需的 threadId／path 和错误 data 文本；持久模式判断沿用原诊断。

## 持久化、资产与发布

保留 Vault 加密格式、SharedPreferences 名称／键、包名和签名。可能含私人值的启动身份只用于哈希键，不直接记录命令或凭据。数据格式变化需另行授权迁移和恢复方案。独立的 `gateway_models` 偏好只保存连接与网关对应的模型 ID 和目录路径。`RemoteAsset` 复用 SFTP 临时文件和原子重命名，将托管脚本及内置模型目录按内容哈希安装到 `~/.remote-gpt`，目录 0700、文件 0600。

许可证与第三方字体声明是分发必需资产，不能按未使用资源删除。图标／数学字形由生成器维护，生成检查属于完整验证。Python 开发检查不应向资产目录写入字节码缓存。

网关密钥的目录为 `~/.remote-gpt/gateway-keys`。文件路径按远端用户配置文件、服务商 ID 和接口地址哈希。密钥仅在输入窗口和 SFTP 写入期间经过 Android 内存；原生认证命令通过管道读取远端文件，缺文件时查找原有的环境变量。首次注册与恢复用 App Server 的版本化事务提交目标网关的 `auth` 和 `env_key`。这项事务由密钥管理使用；其余服务商设置沿用原生服务商补丁。轮次请求、配置 RPC、日志、Vault、SharedPreferences 和会话历史均不保存密钥值。

常规 Verify 只用合成回环 SSH。构建、制品签名和显式发布见 [开发手册](DEVELOPMENT.md)。
