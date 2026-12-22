# BLE模拟

BLE模拟 is an Android BLE peripheral simulator with a built-in browser control UI and web plugins.

## Layout

- `android/` — multi-module Android application
- `plugins/` — example web plugin and shared plugin build configuration
- `docs/` — control protocol and validation notes
- `protocol/` — shared protocol notes and future schema location

Related repositories:

- [`wutiange/ble_peripheral_plugin_core`](https://github.com/wutiange/ble_peripheral_plugin_core) — public shared GATT API and plugin runtime
- `wutiange/smart_wheelchair_web_plugin` — private SmartChair V1.0 simulator plugin

## Modules

- `:app` — Compose UI, foreground Service and composition root
- `:ble-core` — BLE/GATT engine
- `:plugin-host` — `.zip` installation and validation
- `:webui` — embedded HTTP/WebSocket server and plugin runtime assets

The WebUI, example plugin, and Smart wheelchair plugin consume
`@ble-peripheral/plugin-core` from the public GitHub repository at a pinned
release tag.

## Flow

1. Open the Android app and grant Bluetooth/local-network permissions.
2. The app starts the foreground peripheral service and the embedded Web UI.
3. Copy the address with its token to a browser on the same LAN, or open the Web UI directly on the phone.
4. Use the Web UI to manage plugins and inspect peripheral status.
5. Upload a `.zip` web-plugin package, or paste an HTTP(S) URL to download and install it.
6. Select the **激活** icon, then select the plugin row to enter its interface.
7. The WebUI owns the plugin runtime; closing the page does not stop it. Advertising
   is controlled by the profile policy or the plugin’s `advertising` API.

No desktop client is required.
