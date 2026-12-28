[简体中文](README.md) | English

# BLE模拟

BLE模拟 is an Android BLE peripheral simulator with a built-in web control UI and web plugins.

## Layout

- `android/` — multi-module Android application
- `plugins/` — example web plugin and shared plugin build configuration
- `docs/` — control protocol and validation notes

Related repositories:

- [`wutiange/ble_peripheral_plugin_core`](https://github.com/wutiange/ble_peripheral_plugin_core) — public shared GATT API and plugin runtime

## AI plugin development

The repository includes the [`ble-peripheral-plugin` skill](skills/ble-peripheral-plugin/SKILL.md)
for AI-assisted Profile design, TypeScript/React implementation, testing, and ZIP
packaging against the plugin contract. See the
[AI plugin development skill guide](docs/ai-plugin-development-skill.en.md) for
Codex, Claude Code, Cursor, GitHub Copilot, and generic AI client integration.

## Modules

- `:app` — Compose UI, foreground Service and composition root
- `:ble-core` — BLE/GATT engine
- `:plugin-host` — `.zip` installation and validation
- `:webui` — embedded HTTP/WebSocket server and plugin runtime assets

The WebUI and example plugin consume `@ble-peripheral/plugin-core` from the
public GitHub repository at a pinned release tag.

## Flow

1. Open the Android app and grant Bluetooth/local-network permissions.
2. The app starts the foreground peripheral service and the embedded Web UI.
3. Select **打开** to display the Web UI in the in-app WebView, or copy the tokenized address to a browser on the same LAN.
4. Use the Web UI to manage plugins and inspect peripheral status.
5. Upload a `.zip` web-plugin package, or paste an HTTP(S) URL to download and install it.
6. Select the **激活** icon, then click the **打开** button to enter the plugin interface.
7. The WebUI owns the plugin runtime; closing the page does not stop it. Advertising
   is controlled by the profile policy or the plugin’s `advertising` API.

Turning off system Bluetooth deactivates the running plugin. Turning Bluetooth
back on clears the Bluetooth-off warning, but you must reactivate the plugin manually.

No desktop client is required.
