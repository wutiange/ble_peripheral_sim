[简体中文](README.md) | English

# BLE Simulator Web Console

The local browser console for BLE Simulator, built with React, TypeScript, Vite and Ant Design.

## Features

- Displays BLE peripheral status, advertising and Central connection state; expand diagnostics for MTU, subscription count and GATT state
- Refreshes state through the `ble-peripheral.v1` WebSocket control channel
- Supports drag-and-drop `.zip` plugin upload and HTTP(S) URL download/install with progress
- Activates, deactivates, opens and deletes installed plugins
- After activation, the WebUI owns the plugin runtime; opening or closing the plugin view does not create or dispose the runtime
- Advertising is controlled by the Profile's `advertisingPolicy` or the plugin's `advertising.start()` / `stop()` API
- Disconnects the current Central
- Android service logs are available through Logcat tag `BleSimulator`; Web control logs are written to the browser console

## Local development

```bash
npm install
npm run dev
```

For a USB-connected Android device, run `adb forward tcp:43023 tcp:43023` and open `http://127.0.0.1:5173/`. Vite proxies `/control` to `http://127.0.0.1:43023` by default.

For LAN access, specify the phone's LAN address:

```bash
BLE_PERIPHERAL_TARGET=http://192.168.1.20:43023 npm run dev
```

Include the token shown by the Android app:

```text
http://127.0.0.1:5173/?token=xxxxxxxxxxxx
```

## Build

```bash
npm run build
```

The build output is written to `dist/` and committed with the source so Android builds do not need Node.js dependencies. The Android `:webui` module packages only that directory and does not include source or `node_modules` in the APK.

`@ble-peripheral/plugin-core` is installed from the public GitHub repository at a pinned tag; this project no longer contains its source.

You can also run the build task from the Android project root:

```bash
./gradlew :webui:buildWebUi
```

This task requires `npm install` or `npm ci` to have been run in this directory.

## Web plugins

The WebUI provides an **Open** button in the installed-plugin list. Plugin entries are loaded dynamically from:

```text
/plugins/<pluginId>/<runtime.entry>
```

Files are served by Android from `filesDir/plugins/<pluginId>/web/`. The WebUI and plugins share the same browser environment and WebSocket; plugins do not create their own connection.

The upload area shows the current and minimum supported `plugin-core` version. Compatibility is determined by `plugin.json.runtime.pluginCoreVersion` against the WebUI's plugin-core version range. Incompatible plugins remain in the list but cannot be activated.

Plugin pages use shared runtime modules through the import map. The WebUI installs `PluginContext` when a plugin starts, and generated GATT singletons reuse the existing connection through it:

```text
/shared/plugin-core.js
/shared/react.js
/shared/react-dom.js
/shared/react-dom-client.js
/shared/jsx-runtime.js
```

These entries share `vendor-react.js` with the host WebUI, so plugins and the host use the same React instance. This is API-level isolation, not a security sandbox: plugins in the same page can still access browser globals, so install only trusted plugins.

## Shared dependency chunks

Production builds group application code and third-party dependencies:

```text
assets/index-[hash].js         Application code; filename changes with content
assets/index-[hash].css        Application CSS; filename changes with content
assets/vendor-react.js         React, React DOM and Scheduler
assets/vendor-antd.js          Ant Design, icons and their runtime dependencies
assets/vendor-antd.css         Ant Design base styles
assets/vendor-misc.js          Other third-party runtime dependencies (when needed)
assets/rolldown-runtime.js     Bundler runtime
```

Third-party chunk names stay stable so plugins can reuse them; application entries and CSS use content hashes to avoid stale code. Future plugin Web UIs should reuse `SHARED_DEPENDENCY_GROUPS` from `vite.shared.ts` to avoid bundling React and Ant Design again.

## Checks

```bash
npm run lint
npm run build
```
