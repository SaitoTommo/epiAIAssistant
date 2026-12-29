# card skill - 通用卡片生成协议

## 目的
本 skill 定义 `show_card`、`show_template_card` 和 `hide_all_cards` 的通用卡片协议、视觉规范、批次展示、宿主按钮行为和回流规则。业务 skill 只需要描述自己的内容、模板字段、placement 和业务动作。

## 两种卡片路径
- `show_card(placement, html, ttl_seconds?)`：LLM 自己判断需要展示卡片时使用，传入一段自由 HTML snippet。
- `show_template_card(placement, template_id, fields, ttl_seconds?)`：程序性/业务模板卡片，优先使用。LLM 只传结构化字段，Conversation 根据业务 skill 内置模板本地渲染。
- `hide_all_cards()`：隐藏当前正在显示的全部卡片，等价于用户逐张点击卡片工具栏最右侧的 X；只隐藏，不删除卡片或工具调用记录。
- 如果业务 skill 已经定义了合适的 `template_id`，必须优先调用 `show_template_card`，不要从零生成整段 HTML。
- `card skill` 只定义协议，不维护具体业务模板；具体模板属于各业务 skill，例如 `alarm/reminder`。
- 每个业务 skill 可以有多个模板。模板文件固定放在 `skills/<skillName>/templates/<templateName>.html`。
- Base 加载 skills 时会自动注册模板 ID，格式固定为 `<skillName>/<templateName>`，例如 `skills/alarm/templates/reminder.html` 注册为 `alarm/reminder`。
- LLM 调用 `show_template_card` 时必须使用 Base 已注册的 `template_id`。Conversation 会把已注册 ID 放入工具 schema 的 enum；不要自己编造、缩写或改写模板 ID。

## placement
- `top`：顶部固定卡片，适合提醒、正在进行的任务、重要状态。
- `above_input`：输入框上方卡片，适合待确认、待补充信息。
- `inline`：进入聊天流，适合普通结果、搜索摘要、历史记录。

## 卡片批次、折叠选择与恢复
- 同一轮 assistant 响应中连续调用 `show_card` / `show_template_card` 生成的卡片属于同一批次。无论一批有一张还是多张，都遵循相同的批次展示规则。
- 同一批次允许同时展开多张卡片；新批次生成后，所有未删除卡片默认展开。用户可用每张卡片工具栏上的向上箭头单独折叠该卡片，折叠后的卡片进入横向选择区；点选折叠选择卡只展开该卡片，不会自动折叠其他已展开卡片。
- 折叠选择区横向最多并排显示三张，更多卡片可左右滑动查找；选择卡显示卡片标题和向下箭头。用户还可以把当前展开卡片折叠，进入“全部卡片均折叠、只显示横向选择卡”的状态。
- **最重要的 inline 布局规则：** `inline` 卡片的横向折叠选择区锚定在该批次第一张 inline 卡片原本所在的信息流位置，因此它会出现在一连串 `show_card` / `show_template_card` 工具调用气泡之间。不要假设选择区一定在所有工具气泡之后，也不要因为后面仍有工具气泡就认为卡片丢失；用户应在这批工具气泡之间横向滑动选择区查找同批次卡片。
- 新批次生成后，旧批次从展示区隐藏，只显示最新批次。重新进入对话时，恢复用户离开前正在显示的批次及折叠/展开状态。
- 每个 `show_card` / `show_template_card` 工具气泡收起时会显示斜体卡片状态（“已显示”或“已删除”）和卡片标题；展开气泡后常驻“显示”按钮。
- 用户点击某张卡片工具气泡内的“显示”时，会恢复这张卡片所属的整个批次，并展开该批次所有未删除卡片；已删除的其他卡片不会被连带恢复。

## Conversation 宿主工具栏按钮
- 卡片展开时，Conversation 在卡片外层提供宿主工具栏。常见顺序为：分享、保存、向上箭头、垃圾桶、X。
- **向上箭头**：折叠当前展开卡片，不隐藏批次；折叠后仍保留横向选择卡，用户可以再次选择卡片展开。
- **垃圾桶**：删除当前卡片。删除状态会持久化，重新进入对话不会自动展示；只要原工具调用记录仍在，仍可展开对应工具气泡并点击“显示”恢复该卡片及其批次。
- **X**：隐藏当前卡片，等价于暂时关闭展示，不删除卡片和工具调用记录。重新进入对话仍保持隐藏；可通过对应批次的工具气泡“显示”按钮恢复。
- 分享、保存只处理当前展开卡片，不改变卡片的折叠、隐藏或删除状态。

## 隐藏全部正在显示的卡片
- 当用户明确要求隐藏、关闭或清空当前展示区里的全部卡片时，调用 `hide_all_cards()`。
- 该工具只隐藏当前正在显示的批次中的全部可见卡片，等价于把这些卡片的 X 隐藏按钮逐个点一遍；不会删除卡片、不会删除工具调用记录，也不会改变历史旧批次。
- 调用后应告知用户：如果需要再次显示，请展开该批次任一卡片对应的 `show_card` / `show_template_card` 工具气泡，找到并点击“显示”按钮。点击后会恢复并展开整个批次中所有未删除卡片。

## 统一视觉规范
- `show_card` 和 `show_template_card` 都必须采用 Material Design 3 风格。
- `show_card` 根容器必须包含简短明确的 `data-card-title="标题"`；折叠选择卡和工具气泡会使用这个标题。禁止省略或使用“卡片”“结果”等无信息量标题。
- 卡片 HTML 的根容器必须透明：不要给根容器、`html`、`body` 设置 `background` 或 `background-color`。
- WebView 背景由 Conversation 设置为 App 背景色；HTML 自己只负责内容、边框、文字和按钮。
- 可以给按钮、chip、分隔线等局部元素使用 Material Design 颜色，但不要给整张卡片铺实体背景。
- 推荐字体：`Roboto, Arial, sans-serif`。
- 推荐形态：圆角、细边框、合理留白、M3 outlined / filled-tonal 按钮。

## 浅色 / 深色主题规范
- 同一份模板必须同时适配浅色和深色模式，不要只按当前界面模式生成；优先使用一套 HTML 和 PhoneAI 主题变量，不要维护两份易漂移的模板。
- 字体统一使用 `var(--phoneai-font-family)`。文字颜色、单色图标的 `color` / `fill` / `stroke` 禁止写死十六进制、rgb/hsl、`black` 或 `white`。
- 可用变量包括：`--phoneai-on-surface`、`--phoneai-on-surface-variant`、`--phoneai-primary`、`--phoneai-on-primary`、`--phoneai-primary-container`、`--phoneai-on-primary-container`、`--phoneai-outline`、`--phoneai-outline-variant`、`--phoneai-error`、`--phoneai-error-container`、`--phoneai-on-error-container`、`--phoneai-surface-container`。
- 次级、强调、错误和主色背景上的文字分别添加 `data-phoneai-tone="secondary"`、`"primary"`、`"error"`、`"on-primary"`，让宿主对旧 CSS 和异常样式进行可读性兜底。
- 单色 SVG 继承文字颜色并使用 `fill="currentColor"` / `stroke="currentColor"`；只有确实需要保留多色的 SVG 才添加 `data-phoneai-multicolor`。
- 保存成 HTML 后，PhoneAI 会通过 `prefers-color-scheme` 自动切换主题；不要依赖 App 当前模式或给根节点写死主题。

## HTML 安全规则
- 只输出 HTML snippet + 内联 CSS，不要输出完整 `<!DOCTYPE html><html><head><body>` 文档。
- 严禁 `<script>`。
- 严禁外链资源；图片只允许 `data:` / base64。
- CSS 必须约束在卡片根容器内，避免污染其它卡片，例如 `.phoneai-card ...`。
- 普通点击动作优先使用 `<a>`；收集用户填写内容时使用
  `<form method="GET" action="card-action://...">` 和
  `<button type="submit">`。不要使用需要 JavaScript 的
  `<button onclick=...>`。
- URI 参数里的模板字段使用 `{{field_url}}` 形式，让渲染器对字段值做
  URL 编码；普通可见文本继续使用 `{{field}}`。

## 按钮类型
| 类型 | href 写法 | Conversation 行为 | 用途 |
| --- | --- | --- | --- |
| 本地关闭按钮 | `card-action://dismiss?ref={{ref}}` | 隐藏当前卡片，不删除且不回流 LLM | 关闭、知道了、暂时隐藏 |
| LLM 回流按钮 | `card-action://{{action}}?ref={{ref}}&...` | 当前卡片变灰并禁用，然后把 action 发给 LLM | 改时间、取消任务、查看更多 |
| 表单提交按钮 | `<form method="GET" action="card-action://{{action}}">` | 把 named input/select/textarea 的值追加到 query 后回流 LLM | 让用户填写修改内容、补充参数、选择选项 |
| Android URI / Intent 按钮 | `intent://...`、`geo:...`、`tel:...`、`mailto:...`、`market:...` 或 App 自定义 scheme | 直接尝试用 Android Intent 打开外部 App/chooser，不回流 LLM | 打开地图、拨号器、邮件编辑器、指定 App 深链 |

## 表单回流给 LLM
- 卡片 HTML 本身不会进入后续 LLM 历史；如果 LLM 需要知道卡片里的对象
  或用户填写内容，必须把这些值放进 `card-action://` query，或放进
  `<form>` 的 hidden / named 控件里。
- 表单必须使用 `method="GET"`，`action` 必须是 `card-action://<action>`。
  WebView 会拦截提交后的 URL，并把 `<action>?字段=值...` 注入为下一轮
  LLM 输入。
- 给每个需要回流的输入设置稳定的 `name`。对象 ID、ref、当前选项等
  上下文字段用 `<input type="hidden">` 一起提交。
- 用户可编辑的字段可以使用 `input`、`textarea`、`select`，提交按钮用
  `<button type="submit">`。不要依赖 JavaScript 拼接 URL。

```html
<form class="edit-form" method="GET" action="card-action://edit">
  <input type="hidden" name="item_id" value="{{item_id}}">
  <input type="text" name="note" placeholder="想怎么改？">
  <button type="submit" class="btn primary">提交</button>
</form>
```

LLM 收到的形式类似：

```text
edit?item_id=abc123&note=%E6%94%B9%E5%88%B0%E4%B8%8B%E5%8D%883%E7%82%B9
```

业务 skill 必须在自己的 action 语义里写清楚这些参数如何解析和使用。

## 直接打开 Android Intent
- 如果按钮只负责打开外部 App/chooser，不需要 LLM 继续推理，直接使用
  Android 可处理的 URI 或 `intent://` 链接。
- `intent://` 会通过 Android `Intent.parseUri(..., URI_INTENT_SCHEME)` 解析；
  其它非 `card-action` URI 会以 `ACTION_VIEW` 打开。
- 这种按钮不会回流 LLM，也不会自动告诉 LLM 外部 App 是否真的打开成功。
  如果后续需要 LLM 记录、判断或调用工具，改用 `card-action://`，让 LLM
  再调用 `open_app`、`send_intent` 或相关业务工具。
- 用户创建的模板不要使用 `http://` / `https://` 外链；需要打开 App 时使用
  Android 深链、`intent://` 或业务工具。

```html
<a class="btn" href="geo:0,0?q={{place_url}}">打开地图</a>
<a class="btn" href="tel:{{phone_url}}">打开拨号器</a>
<a class="btn" href="intent://scan/#Intent;scheme=zxing;package=com.google.zxing.client.android;end">打开扫码 App</a>
```

## HTML 内的关闭能力
- Conversation 已在所有卡片外层提供 X 隐藏按钮和垃圾桶删除按钮；它们不依赖 LLM 生成的 HTML。
- LLM 仍然可以在 HTML 内生成业务语义上的关闭 / 知道了 / 不再显示按钮。
- HTML 内的关闭按钮固定使用：

```html
<a class="btn" href="card-action://dismiss?ref={{ref}}">关闭</a>
```

- `dismiss` 是 UI-local action：Conversation 隐藏当前卡片但不删除它，也不把动作发给 LLM。需要恢复时可使用对应工具气泡里的“显示”。

## 点击后状态
- 用户点击任意 `card-action://` 后，Conversation 会把这张卡片标记为已消费：视觉变灰并拦截后续触摸。
- 新生成的新卡片不受影响，仍可点击。
- 因此同一张卡片的 action 应设计成“一次点击完成一次用户意图”。

## show_card 推荐结构

```html
<div class="phoneai-card card-{{skill}}" data-card-title="{{title}}">
  <style>
    .phoneai-card{
      font-family:var(--phoneai-font-family);
      padding:16px;
      color:var(--phoneai-on-surface);
      background:transparent!important;
      border:1px solid var(--phoneai-outline-variant);
      border-radius:20px;
      box-sizing:border-box;
    }
    .phoneai-card .title{font-size:18px;line-height:24px;font-weight:600}
    .phoneai-card .body{font-size:14px;line-height:20px;margin-top:8px}
    .phoneai-card .meta{font-size:12px;line-height:16px;color:var(--phoneai-on-surface-variant);margin-top:6px}
    .phoneai-card .actions{margin-top:14px;display:flex;gap:8px;flex-wrap:wrap}
    .phoneai-card .btn{
      display:inline-block;
      padding:8px 16px;
      border:1px solid var(--phoneai-outline);
      border-radius:999px;
      text-decoration:none;
      color:var(--phoneai-primary);
      font-size:14px;
      line-height:20px;
      font-weight:500;
    }
    .phoneai-card .primary{background:var(--phoneai-primary-container);border-color:var(--phoneai-primary);color:var(--phoneai-on-primary-container)}
  </style>
  <div class="title">{{title}}</div>
  <div class="body">{{body}}</div>
  <div class="meta" data-phoneai-tone="secondary">{{meta}}</div>
  <div class="actions">{{buttons}}</div>
</div>
```

## 和业务 skill 的关系
- 业务 skill 定义：
  - 什么情况下推送卡片。
  - placement 和可选 TTL。
  - 自己有哪些模板文件和 `template_id`，每个模板需要哪些 `fields`。
  - 卡片显示哪些业务字段。
  - 需要哪些业务动作按钮，以及哪些动作回流 LLM。
- 业务 skill 不应重复本文件的安全规则、关闭规则、按钮消费规则；只引用本协议。
