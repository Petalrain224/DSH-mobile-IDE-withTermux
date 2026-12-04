# DSH Pocket 开发交接文档（第 4 轮）

> 更新时间：本轮对话结束  
> 工作目录：`/data/data/com.termux/files/home/dsh/temp/DSH-mobile-IDE-withTermux`  
> 本轮功能提交：`45141f1 feat: attachments, grouped steps, markdown tables, agent/plugin UI`  
> 远端：`origin/main` 已推送  
> **重要状态：本轮未在本地构建或运行测试。GitHub Actions 是否通过尚未确认；不要把这个提交当成已验证发布版。**

## 0. 下一轮先做

1. 先看 GitHub Actions 的 `CI` 最近一次运行结果（commit `45141f1`）：
   - `npm test`（bridge/plugin Node 测试）
   - `./gradlew --no-daemon :app:assembleRelease :app:testDebugUnitTest`
2. 若 Android job 失败，优先修 Kotlin 编译错误；本轮新增 UI 较多，尚未经过编译器校验。
3. 修完后再做真机验证，尤其附件、命令分组样式、环境页和插件安装。
4. 保留 `HANDOVER-1.md`～`HANDOVER-4.md`。

## 1. 本轮实际完成的修改

### 1.1 附件与多文件上传

- `MainActivity.kt`
  - `OpenDocument()` 改为 `OpenMultipleDocuments()`。
  - 多选结果调用 `model.attachBatch(context, uris)`。
- `PocketModel.kt`
  - `Attachment` 增加稳定 `id`。
  - 新增串行处理的多附件 `attachBatch`，单个失败不丢弃其它成功文件。
  - 图片压缩为 JPEG 后，同时持久化到工作区 `.dsh-attachments/` 并保留 base64。
  - 普通文件持久化后保留工作区路径。
  - `submitPrompt()` 发送完整附件数组（name/mimeType/path/data）。
  - `openAttachment(path,name)` 复用普通文件查看器；图片、PDF、二进制会缓存后预览。
- `bridge/dsh.mjs`
  - 用户消息持久化安全的附件元数据（name/mimeType/path，最多 12 个）。
  - 引擎 prompt 追加可读取的附件路径；图片仍作为 image content block 发送。
- `bridge/server.mjs`
  - `/v1/attach` 同名文件自动加序号，不覆盖。
  - 请求体上限提升到 32MB。
- 历史消息气泡：
  - `ChatTimeline.kt` 中 `Timeline.Bubble` 增加 `attachments`。
  - 附件卡片显示在气泡正文上方，点击调用 `model.openAttachment`。

### 1.2 Markdown 扩展

`MarkdownText.kt` 新增管道表格：

- 支持 `| a | b |`、表头分隔行 `|---|---|`。
- 支持左/中/右对齐（`:---`、`:---:`、`---:`）。
- 表头和单元格有背景/边框，横向滚动，避免撑破聊天界面。
- 无分隔行时不会误判成表格。
- 新增 `app/src/test/java/dev/dsh/pocket/MarkdownTest.kt`。

### 1.3 连续思考/命令分组、退出码与提权标记

`ChatTimeline.kt`：

- `ToolCall` 增加 `exitCode: Int?`。
- `buildTimeline()` 从 tool/result 的 `exitCode` 字段读取退出码；退出码非零自动视作失败。
- 新增纯函数 `groupTimeline(items)`：
  - 连续 `Thinking`/`Tool` 合并为 `TimelineGroup.Steps`；
  - user/assistant Bubble 会断开分组；
  - 组默认收起；
  - 组内失败会标记 `failed` 并汇总非零 `exitCodes`；
  - 命令包含 `su -c` 或 `sudo` 时 `privileged=true`。
- 新分组卡片：
  - 失败浅红，优先于提权色；
  - `su/sudo` 浅橙；
  - 右侧显示退出码 / `su/sudo`；
  - 展开后按原顺序渲染思考/工具子卡片。
- 修复输出遮挡：
  - `Fold` 展开内容由 `Box` 改为 `Column`。
  - 相关 Surface 增加 `clipToBounds()`，代码输出不会叠到输入命令上。
- `TimelineTest.kt` 增加分组边界、失败退出码、提权识别测试。

### 1.4 最近对话高亮与命名

`MainActivity.kt`：

- Sidebar 最近对话根据 `state.chat.id` 显示浅蓝背景、左侧强调条和蓝色标题。
- 对话三点菜单增加“重命名对话”。
- 弹出输入框，调用 `model.renameChat`。
- `bridge` 已有 `POST /v1/chats/:id/title` 和 `titleEdited`，首条 prompt 不会覆盖手动命名。

### 1.5 环境页

`MainActivity.kt` / `FeaturesPane.kt`：

- “功能与插件”卡改名为 **“Agent 与插件设置”**。
- Agent 设置区：
  - 展示内置/自定义 prompt-level 预设；
  - 可切换；
  - 可新建/删除自定义预设。
  - **明确标注这是 Prompt 级行为预设，不是官方工具组合 preset registry。**
- 插件区：
  - 展示当前 DSH profile 已安装插件、版本、官方/第三方来源；
  - 安装按钮与 npm 包规格输入框；
  - 展示异步安装 job 状态和日志；
  - 有第三方兼容性免责声明。
  - 保留原官方能力开关，作为“内置能力”。
- DSH 引擎卡：
  - 显示引擎路径、当前 profile、运行中会话数、活跃引擎进程数、保存会话数、平台/架构、Node/Python。
  - 加入 `sdk-minimal` / `sdk` 模式切换，运行中禁用。
  - 提示切换会重启空闲引擎但不丢聊天记录。
- 连接与权限卡：
  - 已连接时显示 bridge 版本、监听地址、PID、平台/架构、Node、Python、工作区/会话数。
  - 不显示 token / API key。

### 1.6 桥接与版本

- 新增 `bridge/plugins.mjs`：插件 inventory / 异步安装 / job 查询。
- `bridge/server.mjs` 新增：
  - `GET/POST /v1/engine/mode`
  - `GET /v1/plugins`
  - `POST /v1/plugins/install`
  - `GET /v1/plugins/install/:id`
  - 扩展 health 状态字段。
- `bridge/dsh.mjs` 增加引擎模式持久化、切换时结束空闲进程、附件消息元数据、退出码采集、Agent prompt 注入。
- App `BRIDGE_VERSION` 升到 `0.7.0`。
- `app/build.gradle.kts` 升到 `versionCode 27` / `versionName 0.7.0-dev`。
- README 的附件数量和 Markdown/Agent 插件说明有少量同步。

## 2. 已推送但尚未确认的高风险点

1. **Android 编译尚未验证。** 本轮新增/改写大量 Compose UI，最可能失败的是：
   - 新图标导入是否存在（尤其 `Icons.Outlined.Image`、`InsertDriveFile`）；
   - `SelectionContainer(modifier)`、`Text` 参数、`TextStyle.copy(textAlign=...)` 的 API 兼容性；
   - `MainActivity` 中重构后的 Sidebar 参数和重命名弹窗；
   - `ChatTimeline.kt` 的 sealed interface、局部 data class、`buildList` 和字符串拼接类型。
2. **Node 测试未本地运行。** 新测试包括附件持久化、重命名、engine mode、插件 inventory/job、exitCode。插件测试通过 `pluginCommand` 注入假命令，理论上不依赖真实 DSH；但 CI 未确认。
3. **插件 CLI 参数顺序未真机验证。** 当前为：
   `dsh plugin --profile <mode> add <spec>`
   若实际 DSH CLI 参数不同，需要按真实 CLI 修正 `bridge/plugins.mjs`。
4. **Agent 预设只是 Prompt 级。** `DSH_SYSTEM_PROMPT` 是否被真实 `sdk`/`sdk-minimal` 运行时稳定读取仍需运行验证；不要宣称已支持官方 Web UI 的完整 Agent preset。
5. **附件上限和 32MB 请求体只做了代码层调整。** 多张压缩图片 + base64 在真机上的内存/延迟需要实测。
6. **历史 transcript 索引迁移风险。** 聊天列表从 `timeline` 改成 `groups` 后，旧版本保存的 `firstVisibleItemIndex` 可能对应旧行数；目前只影响恢复滚动位置，不影响数据。若仍有问题，可按 chatId 重置分组后的位置。
7. **分组样式取决于真实 tool result 字段。** 退出码优先读 `exitCode`，再回退解析 `Command finished with exit code N`；不同 SDK 版本字段若有变化，需要继续补充映射。

## 3. 下一轮建议顺序

1. 查看 `45141f1` 的 GitHub Actions 日志。
2. 修复 Android 编译错误，重新推送并等 CI 全绿。
3. 真机验证：
   - 一次选择 3+ 个图片/文件；
   - 发送后气泡上方可点开附件；
   - 连续思考/命令默认折叠；
   - 失败命令浅红 + 退出码；
   - `sudo` / `su -c` 浅橙 + 标注；
   - 长输出展开不再遮挡命令；
   - 最近对话高亮、重命名后历史仍保留；
   - 环境页引擎模式切换、Agent/插件卡片显示。
4. 用真实 DSH CLI 核对插件安装命令并修正。
5. CI 通过后再决定是否升版本/打 release APK。

## 4. Git 状态说明

本轮功能提交已推送：`45141f1`。  
`HANDOVER-1.md`、`HANDOVER-2.md`、`HANDOVER-3.md` 此前一直没有提交，仍可能是 untracked；不要删除。  
本文件是第 4 轮交接文档，开发已按用户要求停止。
