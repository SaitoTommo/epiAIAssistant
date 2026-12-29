# alarm skill - 闹钟 / 倒计时

## 依赖
- 使用卡片前必须遵守 `skill://card/skill.md` 的通用卡片协议。
- 闹钟通过 Android 系统时钟 App（ACTION_SET_ALARM）创建，由系统时钟管理触发。
- 倒计时由 PhoneAI 使用 `AlarmManager` 本地触发，到期后通过系统通知提醒。
- 普通"提醒我..."不属于本 skill。普通提醒必须使用 `create_event` 创建系统日历事件；只有用户明确说"闹钟、起床叫我、响铃叫我、重复闹钟、倒计时"等强闹钟/计时需求时，才使用本 skill。

## 重要说明

- 闹钟通过系统时钟 App 创建，倒计时到期会有系统通知提醒。
- 创建闹钟：使用 `create_alarm`，会打开系统时钟 App 设置界面。仅限明确闹钟需求。
- 修改闹钟：使用 `update_alarm`，会打开系统时钟 App 供用户手动修改。必须告知用户：Android 系统限制，无法程序化修改闹钟。
- 删除闹钟：使用 `delete_alarm`，会打开系统时钟 App 并清除本地记录。必须告知用户手动删除。
- 查看闹钟列表：使用 `list_alarms` 或 `search_alarms` 查看本助手创建的闹钟记录。
- 倒计时：使用 `set_timer`，到期会有系统通知（声音+振动）。可用 `list_timers` / `delete_timer` 查看或删除。

## 工具

| 工具 | 参数 | 说明 |
|------|------|------|
| `create_alarm` | `time_iso8601`(必填), `label?`, `days_of_week?`, `workday_only?` | 在系统时钟 App 中创建闹钟。仅限明确闹钟/响铃需求；普通提醒请使用日历 `create_event` |
| `list_alarms` | 无 | 列出本助手创建的闹钟本地记录 |
| `search_alarms` | `time_iso8601`(必填), `window_minutes?`(默认=1) | 模糊搜索目标时间 ±N 分钟内的闹钟 |
| `update_alarm` | `alarm_id`(必填) | 打开系统时钟 App 供用户手动修改闹钟 |
| `delete_alarm` | `alarm_id`(必填) | 打开系统时钟 App 并清除本地记录，用户需手动删除 |
| `set_timer` | `seconds`(必填), `label?` | 创建倒计时，到期发送系统通知，不弹卡片 |
| `list_timers` | 无 | 列出当前倒计时 |
| `delete_timer` | `timer_id`(必填) | 取消并删除倒计时 |

## 时间格式

所有时间参数使用 ISO8601：`yyyy-MM-ddTHH:mm:ss`（如 `2026-07-01T08:30:00`）。
LLM 需将用户自然语言换算为绝对时间。

## day_of_week 约定

空数组 = 一次性闹钟。非空 = 重复闹钟，值对应 `java.util.Calendar`：
1=周日, 2=周一, 3=周二, 4=周三, 5=周四, 6=周五, 7=周六。
例如 `[2,3,4,5,6]` 表示工作日。

## workday_only 约定

`workday_only=true` 表示仅工作日响铃。Base 会读取系统日历中的节假日/补班事件：
- 日历当天有节假日、放假、休息等事件 → 跳过
- 日历当天有补班、调休上班、工作日等事件 → 视为工作日
- 没有节假日信息时，默认周一到周五是工作日

当用户说"工作日闹钟"、"只在工作日叫我"、"节假日不要响"时，应设置 `workday_only=true`。如果用户没有显式指定周几，推荐同时使用 `days_of_week=[2,3,4,5,6]`。

## 模糊搜索规则

当用户明确说"X分钟后的闹钟"、"下午3点的闹钟"等闹钟表述时：
1. LLM 计算目标绝对时间
2. 调用 `search_alarms(time_iso8601=目标时间, window_minutes=1)` 搜 ±1 分钟
3. 0 条 → 调用 `create_alarm` 创建新闹钟
4. 1 条 → 对该闹钟给出操作建议
5. ≥2 条 → 推送 `alarm/alarm_list` 卡片让用户选择

窗口大小可根据用户语气的精确度调整（"左右"、"大概"→2分钟；"准时"、"整点"→1分钟）。

如果用户只是说"X分钟后提醒我""下午3点提醒我某事"，不要进入本流程，应使用 `create_event(event_type="reminder")` 创建 1 分钟系统日历事件。

## 卡片推送规则

| 操作 | 条件 | 卡片动作 |
|------|------|----------|
| `create_alarm` | 成功 | `show_template_card(placement="top", template_id="alarm/alarm_card", fields={alarm_id, time, label, days_text})` |
| `delete_alarm` | 成功 | `show_template_card(placement="top", template_id="alarm/alarm_deleted_card", fields={time, label, hint})` |
| `search_alarms` | ≥2 条 | `show_template_card(placement="inline", template_id="alarm/alarm_list", fields={items_html})` |
| `list_alarms` | ≥2 条 | `show_template_card(placement="inline", template_id="alarm/alarm_list", fields={items_html})` |
| `set_timer` | 成功 | **不弹卡片**，直接在对话文本中告知用户 |
| 单条结果 | — | 直接在对话文本中告知，无需卡片 |

## 模板说明

| template_id | 用途 | fields |
|-------------|------|--------|
| `alarm/alarm_card` | 闹钟确认卡片 | `alarm_id`, `time`, `label`, `days_text` |
| `alarm/alarm_deleted_card` | 删除提示卡片 | `time`, `label`, `hint` |
| `alarm/alarm_list` | 多闹钟列表 | `items_html` |

## 卡片按钮行为

- **"知道了" / "关闭"** 按钮使用 `card-action://dismiss?ref=...`，本地关闭卡片，不走 LLM
- 闹钟列表中的选择按钮使用 `card-action://select_alarm?alarm_id=...`，会回流 LLM

## 倒计时 / 计时器

- 倒计时（如"倒计时5分钟"）→ 调用 `set_timer`，不弹卡片
- 多个倒计时可以同时存在，每个倒计时有自己的 `id`、`label`、开关和触发时间
- 倒计时到期后会有系统通知提醒（声音+振动）
- 用户要查看倒计时 → 调用 `list_timers`，或在侧边栏"倒计时列表"中查看
- 用户要删除倒计时 → 先用 `list_timers` 或上下文找到 `timer_id`，再调用 `delete_timer`
- 计时器 / 秒表（如"帮我计时"）→ LLM 直接告知用户使用系统时钟 App 的秒表功能
