# Epi AI Assistant

> **v1.0.0** — A Material You Android personal AI assistant powered by an on-device **MCP (Model Context Protocol)** engine, multi-protocol LLM routing, floating screen-aware overlay, and an evidence-backed memory system.
>
> **Epi AI Assistant** 是一款基于 Android 端侧 **MCP（Model Context Protocol）** 引擎的个人系统级 AI 助手，将手机系统能力、多协议大模型接入、悬浮窗屏幕交互与可追溯记忆系统整合进单个轻量 APK。

---

## Highlights / 核心特性

- **On-Device Single-APK MCP Server**  
  Built-in Ktor Streamable HTTP MCP host (`http://127.0.0.1:8765/mcp`) plus dynamic discovery for external MCP servers (Bearer, Custom Headers, OAuth 2.0).  
  单 APK 内置本地 MCP 服务，并支持外接 Streamable HTTP MCP 服务与 OAuth 鉴权。

- **Real Android System Capabilities**  
  Calendar CRUD, alarms & local timers, app launch/foreground inspection, media playback control, generic Android `Intent` execution, and agent self-scheduled recurring tasks (`AlarmManager`).  
  内置日历、闹钟与倒计时、应用与媒体控制、通用 Intent 调用，以及支持周期规则的 Agent 自定时任务。

- **Floating Screen-Aware Overlay**  
  Invoke Epi AI over any app as a system Digital Assistant, floating ball, or quick tile — capture full screen or draw a region/lasso selection, attach photos/camera/files (PDF, Office, OCR), and interact via Material 3 cards.  
  支持作为默认数字助理、悬浮球或快捷磁贴跨应用呼出，支持全屏/框选/自由圈选截屏、多模态附件与可操作 Material 3 卡片。

- **Multi-Protocol LLM & Compatibility Plugins**  
  Supports OpenAI Chat Completions, Responses API, Anthropic Messages, Gemini API, saved model profiles, and usage statistics. For providers with custom endpoint paths, request headers, or session requirements, you can import standalone JSON compatibility plugins (see [docs/configuration-api.md](docs/configuration-api.md)).  
  支持多协议模型接入、多套配置预设与 Token 用量统计；当特定供应商需要自定义请求头、路径或特殊协议适配时，可通过导入独立 JSON 兼容插件处理。

- **Layered Memory & Auto-Accumulation**  
  Hybrid/keyword/vector short-term conversation history search (local on-device EmbeddingGemma or cloud embeddings), Active Memory working context, evidence-backed long-term memory, recent context summaries, and background auto-distillation (`WorkManager`) that skips idle runs when there are no new conversations.  
  支持混合/关键词/向量历史检索（本地 EmbeddingGemma 或云端接口）、Active Memory 工作记忆、带证据链的长期记忆与自动后台记忆沉淀。

- **Modern Material You UI & Bilingual Support**  
  Android 12+ Dynamic Color (`dynamicLightColorScheme` / `dynamicDarkColorScheme`), Edge-to-Edge layout, adaptive + monochrome themed launcher icon, floating pill composer, fast cached conversation drawer, and live **English / Simplified Chinese** switching (auto-matches device locale pack, defaults to English).  
  全面适配 Android 12+ Material You 动态取色、Edge-to-Edge 沉浸式界面、自适应与单色主题桌面图标，以及实时生效的中英双语切换。

---

## Architecture / 项目结构

```text
conversation/
├── src/main/kotlin/com/phoneai/
│   ├── base/          # On-device MCP host service & Android system skills
│   └── convo/
│       ├── agent/     # LLM agent loop, SharedAgent, tool/card orchestration
│       ├── assist/    # VoiceInteractionService, floating ball & overlay panel
│       ├── accumulation/ # Background auto memory distillation (WorkManager)
│       ├── config/    # Assistant-managed configuration & compatibility plugins
│       ├── llm/       # Multi-protocol codec, HTTP client, settings & usage store
│       ├── mcp/       # MCP client bridge & OAuth coordinator
│       ├── scheduler/ # Agent self-scheduled tasks (AlarmManager)
│       ├── store/     # Conversation store (2-tier meta cache), vector & memory stores
│       └── ui/        # Material You theme, composer, drawer, settings & i18n
└── src/main/assets/skills/  # Built-in MCP skill docs & Material 3 card templates
```

---

## Build & Run / 构建与运行

### Requirements
- Android Studio / JDK 17
- Android SDK `compileSdk = 36`, `minSdk = 26`, `targetSdk = 34`

### Build Debug APK

```bash
./gradlew :conversation:assembleDebug
```

The generated APK is located at:
`conversation/build/outputs/apk/debug/conversation-debug.apk`

### Run Unit Tests

```bash
./gradlew :conversation:testDebugUnitTest
```

---

## Documentation / 相关文档

- [Configuration API & Compatibility Plugins](docs/configuration-api.md)
- [Memory Automation Design](docs/memory-automation.md)

---

## Privacy & Permissions / 权限与隐私说明

- Local system tools (Calendar, Alarms, Apps, Accessibility foreground tracker, Overlay) run strictly on-device inside the APK's local MCP host.
- Conversations, memories, attachments, and API keys are stored locally on your device; data is only sent to the LLM / embedding / external MCP endpoints that you explicitly configure.
