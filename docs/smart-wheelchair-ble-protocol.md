# SmartChair BLE 协议

模拟器以[《蓝牙通信协议》](https://quectel.feishu.cn/wiki/KI3Rwie6OiLrh2ktkd3cZkVdndd)修订版 121 为准，线上字段 `protocol` 仍为 `V1.0`。本文只描述手机 App 与模拟外设之间的 BLE 数据，不涉及 WebSocket 控制协议。

## 广播与 GATT

- 设备名：`SmartChair_<SN 末 4 位>`，默认 `SmartChair_3003`；广播包含主服务 `FF20`。
- 厂商 ID 为 `0xFFFF`。厂商负载（不含 ID）是 9 字节：设备类型 `00`、配网状态 `00`、SN 末 6 位的 ASCII 字节、版本 `01`。

| 特征 | 属性 | 数据 |
|---|---|---|
| `FF21` | Read | 读取 `profile.json` 中预置的 UTF-8 JSON，字段顺序为 `sn / protocol / timestamp / crc`。App 校验字段格式与 CRC，接受固定的时间戳。 |
| `FF22` | Write、Write Without Response | App 下发遥控命令；App 使用无响应写入。 |
| `FF23` | Notify，CCCD 为 `2902` | 外设返回回执及状态，Central 需先订阅。 |

FF22/FF23 的分包头是 5 字节：`01 | frameId (LE16) | 分片序号 | 分片总数`。分片序号从 1 开始，每片应用数据最多 `MTU - 3 - 5` 字节。先重组完整 JSON，再校验；分包头不参与 CRC。

## JSON 与 CRC

遥控信封字段顺序为 `cmd / seq / timestamp / protocol / data / crc`。时间戳使用 Unix 毫秒，CRC 使用 **IEEE 802.3 CRC32**：对不含末尾 `crc` 字段的 JSON 文本按 UTF-8 计算，输出 8 位大写十六进制。模拟器发送紧凑 JSON；接收时移除末尾 `crc` 字段及其前导逗号，保留正文原始文本，不通过重新序列化计算 CRC。正文空格、转义或数字写法不同都可能改变结果。

下面是可复算的进入遥控回执。设备回执的 `seq` 与原命令一致；`data.payload` 无额外数据时为 `{}`。

```json
{"cmd":"command_status","seq":42,"timestamp":1730000000000,"protocol":"V1.0","data":{"cmd_type":"remote_control_mode","status":0,"msg":"","payload":{}},"crc":"9DE1CF7F"}
```

## 遥控命令与上报

| 命令 | `data` | 回执 |
|---|---|---|
| `remote_control_mode` | `mode`：0 进入、1 退出 | 均发送；App 退出时不等待 |
| `gear` | `g`：1–4 档 | 有 |
| `mode` | `mode`：1 自动、2 手动 | 有 |
| `lighting` | `lighting`：布尔值 | 有 |
| `standby` | `standby`：布尔值 | 有 |
| `loudspeaker` | 空对象 | 无 |
| `joystick` | `linear` 和 `angular`：-1000 到 1000 的整数 | 无；自动驾驶时不应用摇杆输入 |

回执状态：`0` 成功、`1` 参数非法、`2` 不支持、`3` 超时丢弃、`4` 当前状态禁止。模拟器拒绝 CRC 缺失、格式错误或不匹配的下发；对需回执且可识别命令名和序号的坏包返回 `status: 1`，不更新状态。App 忽略 CRC 校验失败或缺失的 `command_status`。

设备主动上报 `speed.data.s`（整数 km/h）、`gear.data.g`、`mode.data.mode`。协议未强制这些上报附带 CRC；模拟器发送时一律附上。插件页面显示的速度仍为 m/s，发送前换算为 km/h 并四舍五入。

云端下发 `device.bind / issueTicket` 后，设备通过 FF23 向 Central 上报一次
`bind_ticket`。该设备上报不使用 `seq`，`data` 仅包含 `bind_ticket` 和 `sn`，字段顺序为
`cmd / timestamp / protocol / data / crc`：

```json
{"cmd":"bind_ticket","timestamp":1640995200000,"protocol":"V1.0","data":{"bind_ticket":"EXAMPLE_ONLY","sn":"EXAMPLE000001"},"crc":"C0EFE11D"}
```

模拟插件不实现额外的密钥协商流程。
