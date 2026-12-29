# PhoneAI DEV：配置接口、模型协议与兼容插件

本次开发基于 `auto-memory-accumulation` 的 `11744b6`，工作分支为 `DEV`。
协议选择属于通用客户端功能；特定模型供应商所需的自定义端点预设与专用请求头，可通过独立导入的 JSON 兼容插件处理。

## 使用方式

### 设置页

在「设置 → 模型」中选择 API 协议，填写该协议的 Base URL、模型和 Key。
Base URL 不包含最终方法后缀：

| 协议 | 应用追加的路径 | 原生认证 |
| --- | --- | --- |
| `CHAT_COMPLETIONS` | `/chat/completions` | Bearer |
| `RESPONSES` | `/responses` | Bearer |
| `ANTHROPIC` | `/messages` | `x-api-key`、`anthropic-version` |
| `GEMINI` | `/models/<model>:generateContent` | `x-goog-api-key` |

界面显示最终请求地址。新增协议的输出上限默认为 4096；Chat Completions 的 `0`
保持旧请求行为，不追加输出上限。所有协议保持非流式交互。

「导入插件 JSON」通过系统文件选择器安装插件。安装和选择插件不自动填改 URL，
点击「填入该协议的插件地址预设」才应用预设。保存模型配置会包含协议、插件和输出上限。
卸载插件前，需要解除当前配置和保存配置对它的引用。

当部分模型供应商有特殊的端点路径、鉴权方式、User-Agent 或会话头需求时，可编写并导入独立的 JSON 兼容插件（不默认安装或启用，也不随本仓库分发具体第三方订阅插件）。

### 助手内配置

助手使用本地工具，不通过任意偏好键、文件路径或远端 MCP 修改配置。

| 工具 | 功能 |
| --- | --- |
| `config_describe` | 获取领域、字段范围、操作及插件格式 |
| `config_read` | 读取脱敏配置；`active` 查看当前模型，`history` 查看变更记录 |
| `config_change` | 保存接入点、插件、MCP、用户设置或恢复历史配置 |
| `config_test` | 测试模型生成、Embedding 或 MCP 发现 |
| `config_activate` | 将已测试配置设为后续轮次使用的模型或 Embedding |
| `config_request_credential` | 展示应用生成的本地凭据卡片 |

配置领域为 `llm_profiles`、`embedding_profiles`、`plugins`、`mcp`、`llm`、
`embedding`、`memory`、`schedule`、`general`、`tasks`、`history`。
可写标量字段及取值范围以 `config_describe` 为准。运行水位、索引内部状态和任务执行结果
不作为任意可写设置开放。任务操作委托原有 `AgentTaskManager`，不另建任务数据库。

创建接入点示例（先读取实际 revision）：

```json
{
  "domain": "llm_profiles",
  "action": "create",
  "operationId": "user-add-model-unique-id",
  "expectedRevision": 12,
  "data": {
    "name": "我的 Responses 模型",
    "baseUrl": "https://example.test/v1",
    "model": "my-model",
    "apiProtocol": "RESPONSES",
    "compatibilityPluginId": "",
    "maxOutputTokens": 4096
  }
}
```

保存和激活分开：新增/编辑只保存。用户要求切换时，助手先测试候选配置，再读取最新 revision
调用 `config_activate`。测试绑定配置内容和所选插件版本，后续修改会使旧测试失效。
现有 Agent 保持其完整工具循环使用原客户端，后续轮次重新解析配置。
模型列表查询只证明发现接口可访问，不能代替真实生成验证。

`config_change` 使用全局 revision 检查和操作 ID 去重，保留最近 100 个操作结果。
配置历史保留最近 20 次写入；`history/restore` 恢复用户配置，不撤销已执行任务或外部副作用。
操作结果记录与偏好写入在同一个提交中保存。任务调度属于现有领域服务，不能跨它的数据库
与配置偏好实现分布式原子事务；崩溃边界上的外部副作用仍以任务记录为准。

## API Key 卡片

`config_request_credential` 的 `target` 支持：

- `llm_profile:<id>`、`embedding_profile:<id>`：指定已保存接入点。
- `active`、`embedding`：当前模型或当前云端 Embedding。
- `mcp:<id>`：指定 MCP；`field` 支持 `apiKey`、`clientSecret`、`header:<名称>`、`extraConfigJson`。

卡片使用现有 `ChatItem.Card`、HTML 展示宿主和主题；只增加受控的
`card-credential://` 本地动作。表单提交在普通动作日志、Intent 路由和 LLM 输入之前拦截。
因此不能把密码放在普通 `card-action://` 表单中。

请求绑定一次性引用、所属对话和目标地址，十分钟后失效；重启后需重新获取卡片。
提交成功后输入内容被清空，持久化卡片替换为状态回执。助手只收到保存状态及配置目标。
聊天历史、工具结果、分享和导出不包含用户输入的 Key。

凭据由 Android Keystore AES-GCM 加密保存，模型配置只持有不透明引用。
已有偏好中的凭据在首次读取前迁移：加密写入和读回成功后才替换原字段。
历史快照保留引用而不保存明文。若系统备份恢复了偏好而未恢复 Keystore 密钥，凭据显示为
未配置，用户需重新填写。主界面可填写凭据；现有悬浮面板仅显示卡片摘要，需要打开主界面。

## 插件格式

插件是纯数据，没有脚本执行、请求体任意变换或响应改写能力。
第一版最多 256 KiB，字段定义见 `CompatibilityPlugin` 和示例 JSON。

- `schemaVersion` 固定为 `1`，`id` 稳定，`version` 为显示版本。
- `allowedOrigins` 精确匹配协议、主机与端口；`pathPrefixes` 限制路径范围。
- `headers` 支持固定文本与 `${appVersion}`、`${installationId}`、`${conversationId}`、`${sessionId}`。
- `authMode` 可为 `protocol`、`bearer`、`api-key`、`google-api-key` 或 `none`。
- `presets` 以协议枚举为键，包含 `baseUrl` 和可选的 `modelsUrl`。
- 凭据和传输层请求头不能写进 `headers`；Key 由认证层注入。
- 未知字段、格式版本、变量、非法头和越界地址在安装或发送前报错。

Session 使用 `installationId:conversationId`，不另建每对话 UUID 表。
普通请求及工具续轮显式传入所属对话，独立记忆整理使用运行 ID；发现请求使用独立诊断作用域。
原生推理块和签名还绑定端点、协议、模型及凭据身份，不能随模型切换发送到另一个服务。
助手修改接入点地址时清除该接入点原凭据，要求重新填写；HTTP 客户端不自动跟随重定向。

## 维护入口与验证

- `config/ConfigFields`：用户可写字段注册表。
- `config/ConfigPreferences`：兼容旧 `AppSettings` 的事务、加密、历史及状态通知入口。
- `config/ConfigurationService`：UI 和助手的领域操作。
- `llm/ProtocolCodec`：纯协议转换；原生载荷按协议和模型隔离。
- `llm/HistoryReplay`：完整回放工具调用组；中断的结果标为未知，不声称已执行。

测试命令（PowerShell）：

```powershell
$env:JAVA_HOME = 'D:/software/Android_Studio/jbr'
./gradlew.bat :conversation:testDebugUnitTest :conversation:assembleDebug `
  '-Pkotlin.compiler.execution.strategy=in-process' `
  -I scripts/ascii-test-classpath.gradle --console=plain
```

进程内编译避免受限 Kotlin 守护进程的目录问题；ASCII 类路径脚本仅复制构建产物到独立临时目录，
解决当前 Windows/中文路径下测试类加载失败，不复制源码、配置或凭据。

自动测试覆盖协议请求、原生推理块与签名、图片、工具续轮、中断历史修复、请求头、会话隔离、
取消请求、插件地址范围与输入校验。Android Keystore、WebView 表单、系统权限和后台调度
还需设备端验收；真实模型调用需要实际凭据。

MCP 新配置连接失败时保留原工具连接，并通过 `config_read` 的 `runtimeWarning` 返回状态。
本地配置工具仍可用。用户可以继续修改 MCP 配置或恢复历史，避免因远端服务错误失去配置入口。

## 设备验收清单

以下项目必须在设备上验证，不能用 JVM 测试替代：

- 从旧版本升级：Key、MCP 认证和模型配置可读；退出重启后仍可用。
- 在浅色和深色主题下输入卡片 Key，提交后只显示保存回执。
- 检查聊天导出、卡片分享和应用日志，不出现填写的 Key。
- 卡片取消、重复提交、过期、切换对话和地址变更均返回正确状态。
- 用真实服务各完成一轮文本、图片和工具调用，随后重启并继续同一对话。
- 助手添加接入点只保存；明确要求切换后验证并生效；失败保留原连接。
- 保存模型、MCP 和记忆设置后，界面与后台使用同一配置。
- Embedding 变化实际重建索引；整理时间和周期变化实际重新调度。
- 悬浮球、精确闹钟、OAuth 的系统授权仍由用户在 Android 界面完成。
