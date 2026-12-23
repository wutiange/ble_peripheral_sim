[简体中文](control-protocol.zh-CN.md) | [English](control-protocol.md)

# Web 控制协议

Android 外设宿主提供自己的 Web UI 和 WebSocket 端点。

WebSocket 控制协议与已安装插件 Profile 定义的 BLE/GATT 流量相互独立。

## HTTP UI

Web UI 监听端口 `43023`。Android UI 在可用时显示局域网地址：

```text
http://192.168.1.20:43023/?token=xxxxxxxxxxxx
```

应用在手机本机打开 `http://127.0.0.1:43023/`。通过 USB 调试时，执行
`adb forward tcp:43023 tcp:43023` 并在电脑上打开同一地址。

提供的静态资源由 `android/webui/src/main/assets/web/dist` 中的 Ant Design/Vite
客户端构建：

```text
/
 /index.html
 /favicon.svg
 /assets/*
```

HTML 文档、插件文档和 WebSocket 的局域网连接需要启动 Token。使用 loopback HTTP
主机的回环连接可以省略 Token。如果请求带有 Origin 头，要省略 Token 时它必须与
本地 HTTP Origin 匹配。静态子资源不需要鉴权。

## WebSocket

回环和局域网访问端点分别为：

```text
/control
/control?token=xxxxxxxxxxxx
```

子协议：

```text
ble-peripheral.v1
```

帧类型：

- Text Frame — UTF-8 JSON
- Binary Frame — 当前插件包上传分片

### 消息信封

请求包含唯一的 `requestId`，响应会回显它：

```json
{
  "type": "response",
  "requestId": "UUID",
  "ok": true
}
```

状态变化和 BLE 活动使用：

```json
{
  "type": "event",
  "event": "state_changed",
  "state": {}
}
```

## 插件安装

Web UI 也接受 HTTP(S) ZIP URL，并在浏览器中下载后通过相同的
`plugin_begin` / 二进制帧 / `plugin_commit` 流程提交插件包。远端服务器必须允许
浏览器跨域访问；Android 控制协议不变。

### plugin_begin

```json
{
  "type": "plugin_begin",
  "requestId": "UUID",
  "uploadId": "UUID",
  "size": 9096,
  "fileName": "example_web_plugin.zip"
}
```

服务器要求文件名以 `.zip`（不区分大小写）结尾，并在缓存存储中创建临时 ZIP 文件。

### 二进制帧

浏览器按顺序发送插件包字节，通常每帧 64 KiB。每个 WebSocket 会话同时只能有一个
进行中的上传。

### plugin_commit

```json
{
  "type": "plugin_commit",
  "requestId": "UUID",
  "uploadId": "UUID",
  "size": 9096
}
```

Android 校验：

- `uploadId` 和声明大小与 `plugin_begin` 匹配
- 可选 SHA-256
- ZIP 条目白名单
- 每个负载文件的 `SHA256SUMS`
- `web/` 下安全的 `runtime.entry`

Profile 广播策略：

```json
"advertisingPolicy": { "preset": "idle" }
```

包内容：

```text
plugin.json
profile.json
README.md
README.en.md  # 可选
SHA256SUMS
web/
  plugin.js
  plugin.css
```

插件包会被解压到应用私有的 `filesDir/plugins/<pluginId>/`。默认 Web UI 会从
`/plugins/<pluginId>/` 动态导入 `runtime.entry`。

### 插件兼容性

`plugin.json.runtime.pluginCoreVersion` 记录构建插件时使用的 `plugin-core`
版本。WebUI 接受从 `minimumPluginCoreVersion` 到当前打包的 `pluginCoreVersion`
之间的版本。不兼容插件仍会保留并显示，但不能激活。插件列表暴露 `compatible` 和
`compatibilityError`；状态响应包含 `webUiVersion`、`pluginCoreVersion` 和
`minimumPluginCoreVersion`。

## 命令

### list_plugins

```json
{ "type": "list_plugins", "requestId": "UUID" }
```

返回已安装插件 manifest，不包含 BLE 数据。

### 插件页面

WebUI 启动已安装 Web 插件的运行时后，会将其加载到当前 Web UI 页面：

```text
/plugins/<pluginId>/<runtime.entry>
```

Web UI 使用与上传和控制消息相同的 `ble-peripheral.v1` 连接动态导入插件模块并
创建运行时。插件从 `/shared/*` 导入共享的 React 和 `plugin-core` 模块，不创建
自己的 WebSocket。可选的 `plugin.json.configFields` 元数据包含在插件列表中。
可选的 `plugin.json.icon` 引用插件 `web/` 目录下的安全相对资源，用于插件列表和
启动器 UI。每个插件渲染自己的设置。插件构建会根据 `profile.json` 生成
`gatt.<key>` API。可读特征声明初始 `valueHex`，插件可用 `gatt.<key>.setValue()`
更新它。

### activate_plugin

```json
{ "type": "activate_plugin", "requestId": "UUID", "pluginId": "com.example.plugin" }
```

激活插件 Profile：旧插件（包括 Central 连接和广播）会停止，新 GATT 表完成注册，
然后应用 Profile 的 `advertisingPolicy`。插件条目包含 `active: true|false`。
同一时间只能有一个激活插件。

未配置策略时，激活本身不会开始广播。`advertising.start()` 和
`advertising.stop()` 是独立的插件操作。`start_plugin` 和 `stop_plugin` 作为
`activate_plugin` 和 `deactivate_plugin` 的兼容别名也被接受。关闭插件页面时
WebUI 保留运行时；打开页面只挂载视图。如果 WebUI 在插件激活期间重载，会从
激活插件列表重新加载该插件运行时。

### deactivate_plugin

```json
{ "type": "deactivate_plugin", "requestId": "UUID", "pluginId": "com.example.plugin" }
```

停用插件、停止广播、断开 Central、清除激活插件，并返回刷新后的 `plugins`
状态。该请求成功后，WebUI 关闭该插件的运行时。

### get_active_profile

```json
{ "type": "get_active_profile", "requestId": "UUID" }
```

返回原生外设宿主当前应用的完整 Profile。插件应用动态 Profile 覆盖时用它作为来源。

```json
{
  "type": "response",
  "requestId": "UUID",
  "ok": true,
  "pluginId": "com.example.plugin",
  "profile": { "deviceName": "Example_3003" }
}
```

### reconfigure_peripheral

```json
{
  "type": "reconfigure_peripheral",
  "requestId": "UUID",
  "profile": { "deviceName": "Example_9999" }
}
```

原生宿主校验完整 Profile，停止旧外设并启动新外设。重启前会等待当前 Central
连接关闭并释放旧 GATT server，广播也会中断。如果新 Profile 启动失败，原生宿主
会尝试恢复旧 Profile 并返回错误。动态覆盖仅在当前插件激活期间有效；再次激活
插件时会从打包的 `profile.json` 开始。

目前尚未启用自动 GATT Service Changed/缓存失效。使用 nRF Connect/iOS 测试时，
如果 GATT 缓存过期，请忘记设备。

### delete_plugin

```json
{ "type": "delete_plugin", "requestId": "UUID", "pluginId": "com.example.plugin" }
```

删除 `filesDir/plugins/` 下的插件目录并返回刷新后的 `plugins` 列表。删除激活插件
还会停止 BLE 引擎并关闭其 WebUI 运行时。

### get_state

```json
{ "type": "get_state", "requestId": "UUID" }
```

返回 BLE 和插件状态。

### stop_peripheral

```json
{ "type": "stop_peripheral", "requestId": "UUID" }
```

停止 BLE 引擎并清除激活插件。响应包含刷新后的 `state` 和 `plugins` 列表。

### disconnect

```json
{ "type": "disconnect", "requestId": "UUID" }
```

外设当前最多接受一个 Central 连接。该命令断开当前 Central；若已有 Central 连接，
第二个 Central 的连接尝试会被 BLE 引擎拒绝。

### notify

```json
{
  "type": "notify",
  "requestId": "UUID",
  "characteristicUuid": "0000ff23-0000-1000-8000-00805f9b34fb",
  "packetsHex": ["01", "0203"],
  "confirm": false
}
```

### set_characteristic_value

```json
{
  "type": "set_characteristic_value",
  "requestId": "UUID",
  "characteristicUuid": "0000ff21-0000-1000-8000-00805f9b34fb",
  "valueHex": "68656C6C6F"
}
```

### heartbeat

```json
{ "type": "heartbeat", "timestamp": 1700000000000 }
```

### start_advertising

```json
{ "type": "start_advertising", "requestId": "UUID" }
```

为当前激活插件启动广播。没有激活插件或 GATT 表尚未就绪时无效。

### stop_advertising

```json
{ "type": "stop_advertising", "requestId": "UUID" }
```

停止广播，但不停止插件，也不断开 Central。

### apply_advertising_policy

```json
{
  "type": "apply_advertising_policy",
  "requestId": "UUID",
  "policy": { "preset": "idle" }
}
```

应用支持的广播预设。自定义策略保留到未来版本。

## BLE 事件

服务器广播：

- `connected`
- `disconnected`
- `mtu_changed`
- `read`
- `write`
- `descriptor_write`
- `subscription_changed`
- `notification_sent`
- `state_changed`
- `plugins_changed` — 安装/启动/停止/删除/停止外设后刷新 `plugins` 数组

## 安全

- 启动 Token 保护局域网对 HTML 入口和 WebSocket 的访问。
- 服务在所有 IPv4 接口上监听端口 `43023`；局域网客户端需要启动 Token，可信 loopback
  访问可以省略。
- 插件上传有大小限制，并按文件名白名单解压。
- Web 插件代码在浏览器中执行，只能从可信来源安装。URL 导入受浏览器 CORS 限制，
  应使用可信主机。
- 当前传输用于本地测试，采用 HTTP/WS；在可信网络之外使用前应改为 HTTPS/WSS 并
  增加更强的配对机制。
