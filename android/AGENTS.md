# Repository Guidelines

## Android Module Boundaries

Dependency direction:

```text
app -> ble-core
app -> plugin-host
app -> webui
webui -> plugin-host
```

Keep the responsibilities described in the root guidelines. Never make
`ble-core`, `plugin-host` or `webui` depend back on `app`.

## Source Layout

- `app/src/main/java/com/bleperipheral/sim/` — activity, service, runtime state and coordinator
- `ble-core/src/main/java/com/bleperipheral/sim/core/` — generic BLE host
  - `gatt/` — GATT table registration and callback handling
  - `advertising/` — advertising data/settings construction
  - `notification/` — notification queue scheduling and ACK handling
- `plugin-host/src/main/java/com/bleperipheral/sim/plugin/` — web package installation and validation
- `webui/src/main/java/com/bleperipheral/sim/webui/` — HTTP/WebSocket server and plugin asset routes
- `webui/src/main/assets/web/` — React/Vite Web UI, including `/shared/*` plugin runtime entries
- `../plugins/` — web-plugin source packages and built `.zip` artifacts

## Plugin Contract

Web plugins are identified by `plugin.json` and contain:

- schema version, plugin identity and description
- `runtime: { format: "web", apiVersion, entry }`
- optional `configFields` metadata included in the plugin list
- a `web/` directory with the built page and assets
- a separate author-maintained `profile.json`

Packages also contain every payload file in `SHA256SUMS`. Installed plugins live
under app-private `filesDir/plugins/<pluginId>/`; they are never written into APK
assets. Android no longer loads DEX plugin code.

## Protocol

- HTTP UI and WebSocket are served by `:webui`.
- WebSocket subprotocol: `ble-peripheral.v1`.
- Text Frames: UTF-8 JSON.
- Binary Frames: plugin package chunks.

## In-app Web UI

- The open action launches `WebUiActivity`; it must load the tokenized loopback
  URL on `127.0.0.1:43023`, not an arbitrary URL or external browser.
- `WebUiWebView` keeps Web content inside the status bar, navigation bar,
  display cutout, and IME safe area by default. Only a page that explicitly
  handles those insets may opt in with `EXTRA_DRAW_BEHIND_SYSTEM_BARS`.
- The WebView may enable JavaScript and DOM storage for the bundled UI. Plugin
  file chooser support is required for local `.zip` installation.
- Cleartext HTTP is enabled only because the bundled local control server uses
  loopback/LAN HTTP; keep the server token checks and LAN-only binding unchanged.
- HTTP and WebSocket require the per-session token displayed in Android UI.
- Plugin pages are served at `/plugins/<pluginId>/`; shared modules at `/shared/*`.
