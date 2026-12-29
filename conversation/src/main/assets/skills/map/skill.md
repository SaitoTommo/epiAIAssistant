# map skill - 使用 Android Intent 打开地图

## Tool

地图相关请求只使用通用的 `send_intent` 工具，不使用地图专用工具。

调用参数：

- `action`: `android.intent.action.VIEW`
- `data_uri`: `geo:0,0?q=<URL 编码后的地点名或地址>`

例如，搜索“深圳湾公园”时调用：

```json
{
  "action": "android.intent.action.VIEW",
  "data_uri": "geo:0,0?q=%E6%B7%B1%E5%9C%B3%E6%B9%BE%E5%85%AC%E5%9B%AD"
}
```

## Behavior

- 用户说“导航到”“带我去”“打开地图”“查找”或“搜索”某个地点时，直接用地点名构造上述 `geo:` URI；除非地点无法识别，否则不要先要求经纬度。
- 调用前给用户一句很短的反馈，例如“好的，我帮你打开地图搜索深圳湾公园。”
- 不指定 `package_name`，让 Android 使用用户已安装并选择的地图应用。
- `send_intent` 成功只代表 Android 已接收打开请求，不代表地图 App 已找到地点或开始导航。
- 如果 `send_intent` 返回失败，简洁说明设备无法打开该地图 URI。
- 地点名必须进行 URL 编码，不能把空格、`#`、`&` 等字符原样拼进 URI。
