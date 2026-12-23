[简体中文](README.md) | English

# BLE Simulator (Android)

The Android phone acts as a generic BLE peripheral executor with a built-in Web UI and web-plugin runtime. Open the UI in the in-app WebView on the phone, or use a browser on a computer or tablet with the address shown by the phone.

## Modules

- `:app` — Android app, Compose UI, foreground Service and composition root
- `:ble-core` — generic BLE/GATT engine, advertising, connections, notification queue and Profile model
- `:plugin-host` — `.zip` web-plugin validation and installation
- `:webui` — HTTP assets, WebSocket `ble-peripheral.v1`, plugin routes and shared runtime
- [`wutiange/ble_peripheral_plugin_core`](https://github.com/wutiange/ble_peripheral_plugin_core) — plugin contract, annotations and runtime installed through a GitHub npm dependency
- `../plugins/` — web-plugin source and `.zip` packages

## Usage

1. Grant Bluetooth and local-network permissions on the phone.
2. The app starts the foreground Service and built-in Web server.
3. Select **打开** to display the Web UI in the in-app WebView, or open the tokenized address shown by the app in a desktop browser.
   The in-app WebView stays clear of system bars, display cutouts, and the keyboard by default; only pages that explicitly handle safe areas draw behind the status bar.
4. Upload a `.zip` web-plugin package, or paste an HTTP(S) URL in the **Install plugin** area.
5. After installation, click the activation icon. Android activates the plugin Profile and decides whether to advertise according to `advertisingPolicy`.
6. Plugins can use `advertising.start()` / `advertising.stop()` to control advertising; activation does not necessarily mean advertising.
7. Clicking deactivate, or activating another plugin, stops advertising, disconnects the central and closes the old runtime.

## Plugin package

```text
plugin.json
profile.json
SHA256SUMS
web/
  plugin.js
  plugin.css
```

`plugin.json` example:

```json
{
  "runtime": {
    "format": "web",
    "apiVersion": 1,
    "pluginCoreVersion": "0.5.1",
    "entry": "plugin.js"
  }
}
```

Installed packages live under app-private `filesDir/plugins/<pluginId>/`. They are not copied into APK assets and no DEX plugin code is loaded. The WebUI imports plugin entries dynamically in the same browser context.

## Version compatibility

`version.json` at the repository root provides the app/WebUI versions and the current and minimum supported `plugin-core` versions. Plugins depend on `plugin-core` through GitHub tags, and the packaging CLI records the actual version in `plugin.json.runtime.pluginCoreVersion`. The WebUI marks incompatible plugins and prevents activation.

## Build

```bash
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
  ./gradlew :app:assembleDebug
```

Release signing is stored in the local, Git-ignored `android/keystore.properties`:

```properties
storeFile=/absolute/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Do not commit this file. After creating it locally with mode `600`, build the signed Release APK:

```bash
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
  ./gradlew :app:assembleRelease
```

The output is `android/app/build/outputs/apk/release/app-release.apk`. Verify it with `apksigner verify --verbose --print-certs` before publishing.

Run module tests:

```bash
./gradlew \
  :app:testDebugUnitTest \
  :ble-core:testDebugUnitTest \
  :plugin-host:testDebugUnitTest \
  :webui:testDebugUnitTest
```

## Security

The Web UI protects LAN HTTP documents and WebSocket connections with the startup Token. Trusted loopback connections with a matching Origin may omit Token. The in-app WebView accepts only tokenized `127.0.0.1:43023` local URLs and does not load arbitrary external URLs. Plugin code is executable web code; install only trusted plugin packages and do not expose the control port publicly.
