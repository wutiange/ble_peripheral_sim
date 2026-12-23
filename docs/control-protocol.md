[简体中文](control-protocol.zh-CN.md) | English

# Web Control Protocol

The Android peripheral hosts its own Web UI and WebSocket endpoint.

The WebSocket control protocol is separate from the BLE/GATT traffic defined by
the installed plugin profile.

## HTTP UI

The Web UI listens on port `43023`. The Android UI displays its LAN address when available:

```text
http://192.168.1.20:43023/?token=xxxxxxxxxxxx
```

The app opens `http://127.0.0.1:43023/` on the phone. Over USB, run
`adb forward tcp:43023 tcp:43023` and open the same address on the computer.

Served assets (produced by the Ant Design/Vite client in `android/webui/src/main/assets/web/dist`):

```text
/
 /index.html
 /favicon.svg
 /assets/*
```

The HTML document, plugin documents, and WebSocket require the startup token for LAN connections. Loopback connections using a loopback HTTP host can omit the token. If the request includes an Origin header, it must match the local HTTP origin to omit the token. Static subresources remain unauthenticated.

## WebSocket

Endpoints for loopback and LAN access, respectively:

```text
/control
/control?token=xxxxxxxxxxxx
```

Subprotocol:

```text
ble-peripheral.v1
```

Frame types:

- Text Frame — UTF-8 JSON
- Binary Frame — active plugin package upload chunks

### Message envelope

Requests contain a unique `requestId`. The response echoes it:

```json
{
  "type": "response",
  "requestId": "UUID",
  "ok": true
}
```

State changes and BLE activity use:

```json
{
  "type": "event",
  "event": "state_changed",
  "state": {}
}
```

## Plugin installation

The Web UI also accepts an HTTP(S) ZIP URL and downloads it in the browser
before submitting the package through the same `plugin_begin` / binary frame /
`plugin_commit` flow. Remote servers must allow cross-origin browser access;
the Android control protocol is unchanged.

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

The server requires a file name ending in `.zip` (case-insensitive) and creates a temporary ZIP file in cache storage.

### Binary frames

The browser sends package bytes in order, normally 64 KiB per frame. Only one upload may be active per WebSocket session.

### plugin_commit

```json
{
  "type": "plugin_commit",
  "requestId": "UUID",
  "uploadId": "UUID",
  "size": 9096
}
```

Android verifies:

- `uploadId` and declared package size match `plugin_begin`
- optional SHA-256
- ZIP entry allowlist
- `SHA256SUMS` for every payload file
- a safe `runtime.entry` under `web/`

Profile advertising policy:

```json
"advertisingPolicy": { "preset": "idle" }
```

Package contents:

```text
plugin.json
profile.json
README.md
README.en.md  # optional
SHA256SUMS
web/
  plugin.js
  plugin.css
```

The package is extracted to app-private `filesDir/plugins/<pluginId>/`.
The default Web UI dynamically imports `runtime.entry` from `/plugins/<pluginId>/`.

### Plugin compatibility

`plugin.json.runtime.pluginCoreVersion` records the `plugin-core` version used
to build the plugin. The WebUI accepts versions from
`minimumPluginCoreVersion` through its current bundled `pluginCoreVersion`.
Incompatible plugins remain installed and visible, but cannot be activated.
The plugin list exposes `compatible` and `compatibilityError`; the state response
includes `webUiVersion`, `pluginCoreVersion`, and `minimumPluginCoreVersion`.

## Commands

### list_plugins

```json
{ "type": "list_plugins", "requestId": "UUID" }
```

Returns installed plugin manifests without BLE data.

### Plugin pages

Installed web plugins are loaded into the current Web UI page after the WebUI
starts their runtime:

```text
/plugins/<pluginId>/<runtime.entry>
```

The Web UI dynamically imports the plugin module and creates its runtime using
the same `ble-peripheral.v1` connection used for uploads and control messages. Plugins
import shared React and `plugin-core` modules from `/shared/*`; they do not open
their own WebSocket. Optional `plugin.json.configFields` metadata is included in
the plugin list. An optional `plugin.json.icon` references a safe relative asset
under the plugin's `web/` directory for the plugin list and launcher UI. Each
plugin renders its own settings. Plugin builds generate
the `gatt.<key>` API from `profile.json`. Readable characteristics declare an
initial `valueHex`, which plugins can update with `gatt.<key>.setValue()`.

### activate_plugin

```json
{ "type": "activate_plugin", "requestId": "UUID", "pluginId": "com.example.plugin" }
```

Activates the plugin profile: the previous plugin, including any central
connection and advertising, is stopped; the new GATT table is registered; and
the profile's `advertisingPolicy` is applied. The plugin entry includes
`active: true|false`. Only one plugin is active at a time.

Activation itself does not imply advertising when no policy is configured.
`advertising.start()` and `advertising.stop()` are separate plugin operations.
`start_plugin` and `stop_plugin` are accepted as compatibility aliases for
`activate_plugin` and `deactivate_plugin`.
The WebUI keeps the runtime alive when the page is closed; opening the page only
mounts the view. If the WebUI reloads while a plugin is active, it reloads that
plugin runtime from the active plugin list.

### deactivate_plugin

```json
{ "type": "deactivate_plugin", "requestId": "UUID", "pluginId": "com.example.plugin" }
```

Deactivates the plugin, stops advertising, disconnects the central, clears the
active plugin, and returns the refreshed `plugins` state. The WebUI closes that
plugin's runtime after this request succeeds.

### get_active_profile

```json
{ "type": "get_active_profile", "requestId": "UUID" }
```

Returns the complete Profile currently applied by the native peripheral host.
Plugins use this as the source when applying dynamic Profile overrides.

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

The native host validates the complete Profile, stops the old peripheral, and
starts the new one. Before restarting, it waits for the active Central connection
to close and releases the old GATT server. Advertising is interrupted as well.
If the new Profile fails to start, the native host attempts to restore the
previous Profile and returns an error. Dynamic overrides apply to the current
plugin activation; activating the plugin again starts from its packaged
`profile.json`.

Automatic GATT Service Changed/cache invalidation is not enabled yet. For
nRF Connect/iOS testing, forget the device when the GATT cache is stale.

### delete_plugin

```json
{ "type": "delete_plugin", "requestId": "UUID", "pluginId": "com.example.plugin" }
```

Deletes the plugin directory under `filesDir/plugins/` and returns the refreshed
`plugins` list. Deleting the active plugin also stops the BLE engine and closes
its WebUI runtime.


### get_state

```json
{ "type": "get_state", "requestId": "UUID" }
```

Returns BLE and plugin state.

### stop_peripheral

```json
{ "type": "stop_peripheral", "requestId": "UUID" }
```

Stops the BLE engine and clears the active plugin. The response includes the
refreshed `state` and `plugins` lists.

### disconnect

```json
{ "type": "disconnect", "requestId": "UUID" }
```

The peripheral currently accepts at most one central connection. This command
disconnects that central; a second central attempting to connect while one is
already active is rejected by the BLE engine.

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

Starts advertising for the currently activated plugin. It has no effect if no
plugin is active or the GATT table is not ready yet.

### stop_advertising

```json
{ "type": "stop_advertising", "requestId": "UUID" }
```

Stops advertising without deactivating the plugin or disconnecting the central.

### apply_advertising_policy

```json
{
  "type": "apply_advertising_policy",
  "requestId": "UUID",
  "policy": { "preset": "idle" }
}
```

Applies a supported advertising preset. Custom policies are reserved for a later
version.

## BLE events

The server broadcasts:

- `connected`
- `disconnected`
- `mtu_changed`
- `read`
- `write`
- `descriptor_write`
- `subscription_changed`
- `notification_sent`
- `state_changed`
- `plugins_changed` — updated `plugins` array after install/start/stop/delete/stop_peripheral

## Security

- The startup token protects LAN access to the HTML entry point and WebSocket.
- The service listens on IPv4 interfaces on port `43023`; LAN clients require
  the startup token, while trusted loopback access may omit it.
- Plugin uploads are size-limited and extracted with a filename allowlist.
- Web plugin code executes in the browser and must only be installed from
  trusted sources. URL imports are subject to browser CORS and should use
  trusted hosts.
- Current transport is HTTP/WS for local testing; use HTTPS/WSS and stronger pairing before exposing outside a trusted network.
