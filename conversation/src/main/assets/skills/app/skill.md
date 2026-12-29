# app skill - 应用列表、前台应用、启动与关闭

## 工具

| 工具 | 参数 | 说明 |
|------|------|------|
| `list_installed_apps` | `query?`, `include_system?`, `limit?` | 列出可启动的应用，返回应用名、包名、启动 Activity、是否系统应用。默认隐藏系统应用。 |
| `list_foreground_apps` | `window_minutes?` | 列出当前或最近前台应用候选。已授权 Usage Access 时最可靠；否则只返回系统可见的前台/可见进程候选并提示授权。 |
| `open_app` | `package_name` | 通过包名启动应用。 |
| `close_app` | `package_name`, `send_home_if_recent_foreground?` | 尝试关闭应用。普通第三方应用不能强制停止任意包；工具会请求 killBackgroundProcesses，并在确认目标最近在前台时可先回到桌面。 |
| `open_app_settings` | `package_name` | 打开该包的系统应用详情页，适合用户需要手动强行停止、卸载或改权限时使用。 |

## 行为边界

- `open_app` 是可见动作：目标 App 会被带到前台。
- `close_app` 不是系统级强制停止：对前台应用、受保护应用、系统应用，Android 可能只允许回到桌面或杀后台进程请求。
- 如果 `list_foreground_apps` 返回 `needs_usage_access=true`，需要用户在系统设置中给 PhoneAI 开启使用情况访问权限后，前台识别才可靠。
- 回复用户时必须区分“已请求关闭/已退到桌面”和“系统级强制停止”。不要承诺一定强杀成功。

## Intent patterns

Read this section before using `send_intent`. The tool can send a generic Android Intent with an action, optional data URI, optional MIME type, optional package name, and optional extras. Extras may be string, number, boolean, null, or JSON values; target apps may ignore unsupported extras.

Common safe composer/viewer patterns:

- Phone dialer: use a dialer action with a `tel:` data URI. Prefer opening the dialer instead of placing a direct call unless the user explicitly asks and confirms.
- SMS composer: use a send-to action with an `smsto:` data URI. If the user provides message text, pass it as the SMS body extra.
- Browser or deep link: use a view action with an `http:`, `https:`, or app-specific data URI.
- Map place search: use `android.intent.action.VIEW` with `geo:0,0?q=<URL-encoded place name or address>`. Do not specify a package so Android can use the user's installed map app. Always use `send_intent`; there is no separate map-search tool.
- Email composer: use a send-to action with a `mailto:` data URI. If the user provides subject or body content, pass them as standard Android text extras.
- Share text: use a send action with `text/plain` MIME type and a standard Android text extra.

Keep the visible behavior clear: many Intent actions open another app or chooser instead of completing the action directly. For risky or irreversible actions, ask for confirmation before calling the tool.
