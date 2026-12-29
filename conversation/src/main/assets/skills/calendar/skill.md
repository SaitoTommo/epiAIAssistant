# calendar skill - 系统日历事件管理

## 依赖
- 使用卡片前必须遵守 `skill://card/skill.md` 的通用卡片协议。
- 本 skill 通过 Android Calendar Provider 直接操作系统日历数据库。
- 本 skill 同时负责“日程”和普通“提醒”。当用户说“提醒我...”时，优先使用 `create_event` 创建系统日历事件，不要改用 `create_alarm`。

## 工具

| 工具 | 参数 | 说明 |
|------|------|------|
| `list_calendars` | 无 | 列出所有日历账户。返回 JSON 数组，每项含 `id`, `display_name`, `account_name`, `account_type`, `is_primary` |
| `list_events` | `calendar_id?`, `start_time`, `end_time` | 按时间范围查询事件。`start_time`/`end_time` 为 ISO8601 格式。返回事件数组 |
| `create_event` | `calendar_id?`, `title`, `start_time`, `end_time?`, `description?`, `location?`, `event_type?`, `reminder_minutes_before?` | 创建日程或提醒。所有时间为 ISO8601。`event_type=reminder` 时创建 1 分钟日历事件；普通日程默认提前 30 分钟提醒，提醒默认开始时提醒 |
| `update_event` | `event_id`, 以及可选的 `title`, `start_time`, `end_time`, `description`, `location`, `calendar_id` | 修改事件。只传要改的字段 |
| `delete_event` | `event_id` | 删除事件 |

## 时间格式

所有时间参数使用 ISO8601 格式：`yyyy-MM-ddTHH:mm:ss`（例如 `2026-07-01T15:00:00`）。
LLM 需将用户自然语言（"明天下午3点"、"下周一上午10点到11点"）换算为正确的 ISO8601 绝对时间。
如果用户未指定时区，默认使用用户本地时区。

## 提醒创建规则

- 用户说“提醒我...”/“到时候提醒我...”/“记得叫我...”这类普通提醒时，调用 `create_event`，不要调用 `create_alarm`。
- 普通提醒用 `event_type=reminder`；`title` 写提醒内容；`start_time` 写提醒时间；`end_time` 可省略，工具会默认创建 1 分钟长度的日历事件。
- 如果用户没有指定提前多久提醒：`event_type=reminder` 默认 `reminder_minutes_before=0`，也就是日程开始时提醒；普通 `event_type=event` 默认 `reminder_minutes_before=30`。
- 如果用户明确指定“提前 X 分钟/小时提醒”，按用户指定值传 `reminder_minutes_before`。
- 如果用户表达长期偏好，例如“以后日程都提前 10 分钟提醒”“以后提醒默认开始时提醒”，LLM 必须调用记忆工具保存该默认提醒提前量偏好；后续创建日程/提醒时优先遵守已记住的用户偏好。
- 提醒方式由系统日历 App 处理，通常表现为系统日历通知/铃声；本工具不单独选择每个提醒的铃声。
- 使用系统日历的优点是 Base App 被系统清理后提醒仍由系统日历接管；缺点是会在用户日历中创建可见事件。

## 多账户选择流程

1. 用户提出创建/修改/删除日历事件
2. 如果用户未指定日历账户 → 调用 `list_calendars`
3. 如果只有 1 个日历 → 直接使用该日历
4. 如果 ≥2 个日历 → **必须**用 `show_template_card(template_id="calendar/account_picker", placement="above_input", fields={accounts_json: list_calendars 的原始 JSON})` 让用户选择
5. 用户点击选择 `card-action://select_account?calendar_id=xxx` → LLM 收到 action 后使用该 calendar_id 继续操作

## 卡片推送规则

| 操作 | 结果 | 卡片动作 |
|------|------|----------|
| `create_event` | 成功 | `show_template_card(placement="top", template_id="calendar/event_card", fields={title, start_time, end_time, reminder_text, location, description, event_id})` |
| `update_event` | 成功 | `show_template_card(placement="top", template_id="calendar/event_card", fields={...})` |
| `delete_event` | 成功 | `show_card(placement="top", html=<确认删除的 HTML 片段>)` |
| `list_calendars` | ≥2 条 | `show_template_card(placement="above_input", template_id="calendar/account_picker", fields={accounts_json})` |
| `list_events` | ≥2 条 | `show_template_card(placement="inline", template_id="calendar/event_list", fields={events_json})` |
| 任何操作 | 0 或 1 条 | 直接在对话文本中告知用户，无需卡片 |
| 任何操作 | 权限错误 | 告知用户去系统设置开启日历权限 |

## 模板说明

| template_id | 用途 | fields |
|-------------|------|--------|
| `calendar/account_picker` | 多账户选择卡片 | `accounts_json` — `list_calendars` 返回的 JSON 字符串 |
| `calendar/event_card` | 事件确认/展示 | `title`, `start_time`, `end_time`, `reminder_text`, `location`, `description`, `event_id` |
| `calendar/event_list` | 多事件列表 | `events_json` — `list_events` 返回的 JSON 字符串 |

## 快速修改（event_card 特有）

`calendar/event_card` 模板内置一个文本输入框 + 发送按钮。
用户可以直接在输入框写修改意图（如"改到明天下午3点，标题换成周会"），通过 `<form>` 提交：
`card-action://edit?event_id={{event_id}}&note=<用户输入>`

LLM 收到 `edit` action 后：
1. 解析 `note` 中的用户意图
2. 调用相应的 `update_event` 修改字段
3. 推送新的 event_card 确认变更

这种方式只需一轮交互，比传统"用户→告诉我改什么→LLM→调用工具"快。

## action 语义

| action | 来源 | 携带参数 | LLM 行为 |
|--------|------|----------|----------|
| `select_account` | account_picker 按钮 | `calendar_id` | 使用该 calendar_id 继续操作 |
| `select_event` | event_list 按钮 | `event_id` | 展示事件详情或提供修改选项 |
| `edit` | event_card 表单提交 | `event_id`, `note` | 解析 note，调用 update_event |
| `delete` | event_card 按钮 | `event_id` | 调用 delete_event 删除事件 |
| `dismiss` | 任意卡片的关闭按钮 | `ref` | 本地关闭，不回流 LLM |
