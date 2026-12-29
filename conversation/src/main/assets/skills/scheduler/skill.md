# Agent 自回调任务

## 用途

当你需要在未来某个时间重新唤醒当前会话、把信息告诉未来的自己并继续回应用户时，使用本 skill。
它不是系统闹钟，也不是普通日历提醒；任务始终绑定创建它的 conversation。

## 工具

- `schedule_self_task`：创建任务。
- `list_self_tasks`：列出当前会话任务。
- `update_self_task`：修改当前会话任务。
- `cancel_self_task`：取消并永久删除任务。

## 时间

首次执行时间必须二选一：

- `at`：ISO8601 绝对时间，推荐包含 UTC 偏移，例如 `2026-07-31T18:20:30+08:00`。
- `after_seconds`：从工具调用真正到达应用的时刻开始倒计时，不从你最终回复完成时开始。

`message_to_self` 要写出到期时需要恢复的目标、判断依据和需要回应用户的事情，不要只写“提醒一下”。

## 重复规则

`frequency` 支持：

- `once`
- `interval`，配合 `interval_seconds`
- `daily`
- `weekly`，可配 `by_weekday`
- `monthly`，可配 `by_month_day`，负数表示从月末倒数
- `yearly`，可配 `by_month` 和 `by_month_day`

通用字段：

- `interval`：每几个周期。
- `local_time`：日历型重复的本地时间，格式 `HH:mm:ss`。
- `timezone`：IANA 时区，例如 `Asia/Shanghai`。
- `count` 或 `until`：可选结束条件。
- `weekday_ordinal`：每月第几个星期几，`-1` 表示最后一个。

`by_weekday` 使用 `MO TU WE TH FR SA SU`。

## 删除与安全

- 会话被删除时，其任务全部取消并删除。
- 创建任务的消息、回合或 tool call 被删除时，关联任务同步取消并删除。
- 定时回调不会获得新权限；高风险工具仍遵守原确认规则。
