# media skill - 媒体播放与音量控制

## 工具

| 工具 | 参数 | 说明 |
|------|------|------|
| `control_media` | `action`, `volume_percent?`, `steps?` | 控制媒体播放和音乐音量。 |

## action 取值

- `previous`: 上一首
- `next`: 下一首
- `pause`: 暂停
- `play` / `continue`: 继续播放
- `play_pause` / `toggle`: 播放/暂停切换
- `volume_up`: 音量增加，`steps` 默认 1
- `volume_down`: 音量降低，`steps` 默认 1
- `set_volume`: 设置音乐音量百分比，必须传 `volume_percent`，范围 0 到 100

## 行为说明

- 播放控制通过 Android `AudioManager.dispatchMediaKeyEvent` 模拟系统媒体键。
- 音量控制作用于 `STREAM_MUSIC`，系统通常会显示音量浮层。
- 没有活跃媒体会话时，上一首/下一首/暂停/继续可能被系统接受但没有可见变化；回复用户时要说明“已发送控制指令”。
