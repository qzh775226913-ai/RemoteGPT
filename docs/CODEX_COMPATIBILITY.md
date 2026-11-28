# Codex App Server 适配清单

2026-11-18 核对。基线为本机与核对当天上游正式版一致的 `codex-cli 0.169.1` 的默认及实验协议 Schema 和同标签的上游说明。应用的连接协议仍是 SSH stdio，持久模式在其上增加本仓库的 `remote/*` 消息。Schema 证明字段与方法存在。功能是否启用、远端账户及任务表现需要单独验收。

## 优先处理现有功能的协议变化

| 优先级 | 现状与差异 | 后续修改与验收 |
| --- | --- | --- |
| P0 历史分页 | 客户端仍用 `thread/read(includeTurns=true)` 和完整 `thread/resume`。新版对分页会话弃用一次性填充历史，提供 `thread/turns/list`、`thread/items/list` 和 `excludeTurns`。实验能力还可用 `initialTurnsPage`。当前“更早的消息”只展开已读入的快照。 | 先在只读历史实现按服务端游标读取，验证排序、重复边界、条目明细和旧版方法不支持时的回退。再迁移接续与托管基线，验证分页中到达的实时事件、32 MiB 帧上限、滚动锚点和跨会话。 |
| P0 权限与交互 | 已处理命令审批、文件审批和结构化提问。新版还定义 `item/permissions/requestApproval` 与 `mcpServer/elicitation/request`，当前会明确返回不支持。默认 Schema 有 `permissionProfile/list`。交互选用命名权限的请求字段 `permissions` 和响应字段 `activePermissionProfile` 只在实验 Schema 中。既有 `sandbox`／`sandboxPolicy` 仍保留。 | 先为新权限和 MCP 请求分别实现显式确认及响应范围，核对取消、断线重放、请求去重和凭证字段。命名权限与旧沙盒字段互斥，需显示实际生效来源。未经明确需求，不把新类型纳入现有强制允许。 |
| P1 模型、速度与额度 | 模型目录已动态分页，支持新版 `serviceTiers` 和旧 `additionalSpeedTiers`。新版还提供 `defaultServiceTier`、`inputModalities`、`upgradeInfo`；`serviceTierForTurn` 仅覆盖新启动的这一轮，当前应用发送的是线程级 `serviceTier`。服务器可用 `supportsIndependentSpeedModes` 把 Fast 和 Ultra Fast 纳入独立的托管政策。额度响应还含 `ordinaryUsageAllowed` 等状态。 | 从现有共享 Fast 门控迁移到按能力分别判断两档，并兼容旧版本。用目录声明完善附件可用性和默认档呈现。保留“沿用远端”语义，确认单轮速度是否要做成独立操作。核对额度状态与账户切换后的刷新，沿用窗口与上下文分离的约束。 |
| P1 事件覆盖 | 本轮同步 `thread/name/updated.threadName`，识别已支持的消息增量，关闭会话清除托管审批。新版还定义 `thread/settings/updated`、`turn/plan/updated`、审查通知及 `deprecationNotice`。 | 用版本化夹具覆盖字段、空值和事件顺序。评估设置同步、计划步骤和自动审查状态的呈现。把支持的事件按领域路由，避免未来事件借由方法名后缀混入现有条目。 |
| P1 账户与工作区状态 | 连接时查询公开账户状态，现有额度更新依赖定向通知或主动查询。上游使用 `account/updated` 通知账户及工作区路由变化。 | 收到通知后重新读取 `account/read`、`configRequirements/read` 和用量数据。用请求代次隔离旧账户返回，测试登出、外部切换及旧服务缺项。 |

## 需要独立产品决策的能力

- **Goals 与服务端队列**。默认 Schema 提供 `thread/goal/*`，实验 Schema 增加 `thread/queue/*`。当前一条待发消息由手机管理，仅实时成功完成时发送。若接入服务器队列，先决定队列所有权、多个控制端的修改冲突和断线恢复，避免一次输入同时提交两套队列。
- **项目与会话管理**。默认 Schema 提供 `threadSection/*`、归档和分叉，实验 Schema 增加 `project/*`、`thread/search`／`thread/searchOccurrences`。当前项目以 SSH 路径组织，置顶存在本机，搜索以 `thread/list.searchTerm` 查标题。需要先定义权限、分页及现有项目映射。
- **插件、应用、实时语音与配对**。默认 Schema 包含插件与应用目录，实验 Schema 包含 `thread/realtime/*` 和 `remoteControl/*`。各自涉及额外交互和连接生命周期。当前支持范围见 [需求](REQUIREMENTS.md)。旧 Provider 集成按 R-33 取消，新版原生目录范围见 R-34。

## Provider 切换

R-34 实现原生目录、配置管理、新对话选择与历史筛选。分叉仍为后续方案。旧集成按 R-33 取消。0.169.1 已提供原生 Provider RPC。按最小范围选择已配置的 Provider，可继续用同一条 SSH 和同一个 App Server。旧分支的独立服务池、远端配置文件写入通道及凭据迁移对这个范围没有必要。

| 操作 | 0.169.1 的行为及客户端调整 |
| --- | --- |
| 查看可选 Provider | `modelProvider/list` 返回安全摘要、`defaultProviderId` 和 `canChangeDefault`。`model/list` 带 `modelProvider` 可查指定目录。按连接 generation 和 Provider ID 分开目录、游标和刷新结果，同名模型按 Provider 区分。查询失败时保留上次成功目录并显示远端原因。 |
| 新对话选 Provider | `thread/start` 同时提交 `modelProvider` 和选定 `model`，回填服务器确认的值。未指定则沿用远端。扩展 `ModelCatalog`、`ModelPicker`、`TurnController`、`ConversationState.capture/apply`，新增聚焦的目录控制器管理 UI 和异步切换。旧版本对 Provider RPC 返回方法不支持时保留现有单目录流程。 |
| 已有对话换模型 | 协议支持在同一 Provider 内用 `turn/start.model`。应用对网关模型变更请求确认并新建对话，使新模型使用对应目录。已保存的 Provider 随会话固定，`turn/start` 没有切换 Provider 的字段。显式指定不同 Provider 的 `thread/resume` 也无法改写现有会话。 |
| 从旧对话跨 Provider 继续 | `thread/fork` 接受 `modelProvider` 和 `model`，上游实现将它们传入新会话配置。由用户明确选择分叉，产生新 ID。确认前说明从源会话复制的历史会由目标 Provider 处理。旧会话继续使用旧 Provider。客户端需为 `thread/fork` 接入快照、加载订阅与托管重放基线，保留源会话的待发消息、审批和通知身份。目标权限或认证失败后仍可浏览原历史。 |
| 多 Provider 历史 | 普通 `thread/list` 省略 `modelProviders` 时仅查启动默认 Provider。需要跨 Provider 浏览时传空数组，或显式筛选目标 ID。重连读取 `thread.modelProvider`，还原目录与偏好。用上游的 `modelProviderNotConfigured`／`modelProviderPolicyConflict` 说明无法发送的原因，允许只读。应保留继承、未知和服务端确认三类状态。 |
| 新建或编辑 Provider | 原生 `modelProvider/config/write` 按类型局部保存，未填写的字段沿用旧值，允许的空值移除覆盖。管理页按 `canEdit` 展示支持的字段。保存、模型目录查询与实际认证各有独立结果。改远端默认和 OAuth 属于独立操作。凭据值由远端启动环境提供。 |

2026-11-23 补充核对 Codex CLI `0.171.0`。在隔离目录和合成回环端点上，新增网关后，带该 Provider 的 `model/list` 仍可能收到 `modelProviderNotConfigured`，显式提交 Provider 和模型的 `thread/start` 与后续首轮请求已经可以使用新定义。省略模型会继承远端通用默认值，模型列表也可能回退到内置目录。在同一进程中，编辑前已启动的对话继续使用当时加载的端点。

2026-11-28 用 Codex CLI `0.172.0`、隔离目录和合成回环端点核对了 `thread/start` 与冷 `thread/resume` 的 `config.model_catalog_json`。目录缺失时，上游可以接受路由并生成元数据回退警告。传入包含模型的 Codex 目录后，实际请求使用目录提供的上下文窗口、推理档位与工具格式。R-34 因此在发送用户内容前核对目录及路由。DeepSeek 预设支持内置目录，自定义网关可使用服务器目录或指定已有文件。依据见 [Codex 配置文档](https://learn.chatgpt.com/docs/config-file/config-reference#model_catalog_json)、[0.172.0 配置加载](https://github.com/openai/codex/blob/rust-v0.172.0/codex-rs/core/src/config/mod.rs) 和 [DeepSeek 的 Codex 接入文档](https://api-docs.deepseek.com/quick_start/agent_integrations/codex/)。

**工程量预估**。一位熟悉项目的维护者，含合成协议回归，实机与真实账户验收另计。

| 交付范围 | 估计 |
| --- | --- |
| Provider 目录、新增／编辑、选用及历史筛选 | 已实现。配置写入交给同一 App Server 的原生接口。 |
| 从现有历史跨 Provider 分叉、接续和重连 | 追加 2–4 个工作日。涉及线程身份、快照和 Python 托管基线，需验证双会话并行与失败恢复。 |
| 设默认与认证引导 | 需单独核对各原生设置和登录接口，以及对应账户的实际服务。 |

R-35 核对 0.172.0 的网关命令认证。`account/login/start` 的 `apiKey` 分支处理主账户。网关安全补丁只提供 `envKey`。App 密钥管理因此通过带 `expectedVersion` 的原生用户层事务切换目标网关的 `auth` 和 `env_key`。事务参数只包含读取路径和原有环境变量名，具体密钥值经 SFTP 写入。认证命令配置短刷新间隔，已加载该命令的会话可在后续请求使用更新值。原有会话继续使用其加载时的认证方式。参见 [Codex 认证配置](https://learn.chatgpt.com/docs/config-file/config-reference#model_providersid-auth) 和 [App Server 0.172.0](https://github.com/openai/codex/blob/rust-v0.172.0/codex-rs/app-server/README.md)。

验收矩阵至少覆盖重名模型、A/B 会话不同 Provider、目录迟到响应、配置删除／政策拒绝、旧版方法不支持和分叉后断线恢复。上游依据见 [目录查询](https://github.com/openai/codex/blob/rust-v0.169.1/codex-rs/app-server/README.md#model-catalog-provider-requirements)、[已有会话的 Provider 约束](https://github.com/openai/codex/blob/rust-v0.169.1/codex-rs/app-server/README.md#model-provider-admission)、[配置 RPC](https://github.com/openai/codex/blob/rust-v0.169.1/codex-rs/app-server/README.md#model-provider-configuration) 和 [会话分叉、列表实现](https://github.com/openai/codex/blob/rust-v0.169.1/codex-rs/app-server/src/request_processors/thread_processor.rs)。

## 子智能体

当前 `ChatItem` 对 `collabAgentToolCall` 和 `subAgentActivity` 使用通用回退。项目目录按普通会话查询，`RemoteApp` 不消费 `thread/started` 来建立父子关系，托管则主要从显式创建或接续请求建立独立恢复基线。因此，识别两类条目之后还要单独处理子会话查看和持续恢复。

1. **父会话中展示活动，约 3–5 个工作日。** 用 `item/started`／`item/completed` 和历史条目解析两种协议。旧条目读取 `senderThreadId`、`receiverThreadIds`、`agentsStates`；新条目读取 `agentThreadId`、`agentPath`、`kind`、模型与推理强度。按真实条目和子会话 ID 更新，区分“工具调用完成”和“子智能体任务完成”。复用现有工具卡片，先提供状态和只读入口。
2. **子会话树、实时状态与断线恢复，追加 5–8 个工作日。** 以连接和父会话为作用域，用 `thread/list.parentThreadId` 查直属子会话，`ancestorThreadId` 查后代，并核对子智能体来源筛选。结合 `thread/started`、`thread/status/changed` 以及只读 `thread/read`／分页接口。用 `ConversationStore` 维护父子关联和权限，晚到事件按目标 ID 路由。真实事件流确认哪些子会话会随父连接推送，再决定补查或订阅，以及 Python journal 是否要保存父子关系和恢复索引。保存会话与短命子会话分别处理。
3. **启动行为与控制另行选择。** 用户可通过父会话请求 Codex 委派。0.169.1 Schema 将旧 `multiAgentMode` 标记为忽略，并指向目录支持的 `effort: "ultra"` 用于主动多智能体行为。原有选择器已能显示 Ultra 和传递服务端列出的 `ultra`，应先验证所用模型公开该档位。条目中的 `spawnAgent`、`sendMessage`、`interruptAgent` 是工具事件枚举。若要在 Android 加直接控制，必须先找到上游可调用接口并验证服务端权限。V2 生成的子会话拒绝直接轮次输入，UI 应尊重 `canAcceptDirectInput` 和来源，优先提供只读。不能把暂停子智能体等同于停止父会话。

验收至少覆盖同一父会话的多个并行子智能体、嵌套委派、父子终态先后、审批归属、缺少历史／未知状态、恢复与旧版本。查看可先独立交付，含大量历史的实时追踪依赖安全分页。依据见 [该版本协议源码](https://github.com/openai/codex/tree/rust-v0.169.1/codex-rs/app-server-protocol)、[子会话监听实现](https://github.com/openai/codex/blob/rust-v0.169.1/codex-rs/app-server/src/request_processors/thread_lifecycle.rs) 和 [直接输入约束](https://github.com/openai/codex/blob/rust-v0.169.1/codex-rs/app-server/src/request_processors/thread_input.rs)。

## 复核方法

对每个计划支持的 CLI 版本，从该二进制静态导出 Schema。记录版本，分别核对稳定版与 `--experimental` 输出。新增调用要定义服务端能力未知、拒绝和字段缺失时的行为，并用旧版与新版合成数据验证直连及托管重放。

```sh
codex --version
codex app-server generate-json-schema --out /path/to/schema-default
codex app-server generate-json-schema --experimental --out /path/to/schema-experimental
```

上游依据见 [0.169.1 发布记录](https://github.com/openai/codex/releases/tag/rust-v0.169.1)、[Codex 0.169.1 App Server 源码与说明](https://github.com/openai/codex/tree/rust-v0.169.1/codex-rs/app-server) 和 [该版本协议源码](https://github.com/openai/codex/tree/rust-v0.169.1/codex-rs/app-server-protocol)。真实服务与设备验收见 [验收标准](ACCEPTANCE.md)。
