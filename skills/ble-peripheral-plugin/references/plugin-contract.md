# BLE Peripheral Web Plugin Contract

This reference summarizes the public contract used by the Android BLE peripheral simulator. When the host repository is available, its `version.json`, `docs/control-protocol*.md`, and `plugins/example_web_plugin/` are the local source of truth. Resolve the exact `plugin-core` tag from the host's `version.json`; this bundle was authored against `v0.5.1`.

## Project layout

```text
my-plugin/
  plugin.json                 # identity, runtime entry, configFields
  profile.json                # BLE advertisement, policy and GATT profile
  package.json                # scripts and pinned dependencies
  vite.config.mjs             # browser library build
  src/
    plugin-entry.tsx          # default component + optional lifecycle hooks
    App.tsx                   # plugin page
    model.ts                  # pure state transitions (recommended)
    protocol.ts               # framing/codecs when required (recommended)
    generated/gatt.ts         # generated, never hand-edited
  test/
    *.test.mjs                # Node test-runner tests
  README.md / README.en.md    # repository documentation, not packaged
```

Keep plugin code in the plugin project. Do not add product-specific behavior to the shared host or `plugin-core` packages.

## `plugin.json`

```json
{
  "schemaVersion": 1,
  "id": "com.example.bleplugin",
  "name": "Example BLE Plugin",
  "version": "0.1.0",
  "description": "What the plugin simulates",
  "icon": "icon.webp",
  "configFields": [],
  "runtime": {
    "format": "web",
    "apiVersion": 1,
    "pluginCoreVersion": "0.5.1",
    "entry": "plugin.js"
  }
}
```

Rules enforced by package installation:

- `id` is a non-empty safe directory name: `[A-Za-z0-9][A-Za-z0-9._-]*`.
- `runtime.format` must be `web`; `runtime.apiVersion` and optional `schemaVersion` are positive integers.
- `runtime.entry` and optional `icon` are safe relative paths using `/`; `entry` resolves inside the built `web/` directory.
- `pluginCoreVersion` records the actual package version. The host WebUI only activates a plugin whose version is in its supported range.
- `configFields` is optional. Each item is an object with at least a non-empty `key`; `type`, `label`, and `default` default to text values. The plugin still owns rendering and validation of its settings.
- `plugin.json.version` must match `package.json.version` unless packaging with `--use-repository-version` and a compatible ancestor `version.json`.

## `profile.json`

`profile.json` is the only source of truth for BLE behavior:

```json
{
  "deviceName": "Example_3003",
  "advertisingPolicy": {
    "preset": "idle",
    "restartDelayMs": 500
  },
  "advertisement": {
    "serviceUuids": ["0000ffe0-0000-1000-8000-00805f9b34fb"],
    "manufacturerId": 65535,
    "manufacturerDataHex": "000035343330303301"
  },
  "services": [
    {
      "uuid": "0000ffe0-0000-1000-8000-00805f9b34fb",
      "type": 0,
      "characteristics": [
        {
          "key": "command",
          "uuid": "0000ffe1-0000-1000-8000-00805f9b34fb",
          "properties": 12,
          "permissions": 16
        },
        {
          "key": "state",
          "uuid": "0000ffe2-0000-1000-8000-00805f9b34fb",
          "properties": 16,
          "permissions": 1,
          "valueHex": "",
          "descriptors": [
            {
              "uuid": "00002902-0000-1000-8000-00805f9b34fb",
              "permissions": 17,
              "valueHex": "0000"
            }
          ]
        }
      ]
    }
  ]
}
```

Important fields and constraints:

- `advertisement.serviceUuids` contains valid UUID strings.
- `manufacturerId` is an integer from `0` to `65535`.
- `manufacturerDataHex` and every characteristic/descriptor `valueHex` use even-length hexadecimal digits.
- Each `service.uuid`, characteristic `uuid`, and descriptor `uuid` must be valid UUIDs.
- Every characteristic needs a unique generator-safe `key` and a unique UUID. The key becomes a property on the generated `gatt` object, so use a stable JavaScript identifier.
- Characteristic property bits are: `READ = 0x02`, `WRITE_NO_RESPONSE = 0x04`, `WRITE = 0x08`, `NOTIFY = 0x10`, `INDICATE = 0x20`.
- Permissions are Android GATT permission bit masks. Common values are `1` for readable/CCCD-bearing characteristics and `16` for writable characteristics; verify unusual security combinations against the target host/protocol instead of inventing them.
- `remoteRead` is not supported. Provide an initial `valueHex` when the host must return data immediately.
- `advertisingPolicy` accepts only `preset: "idle" | "none"` and an optional non-negative integer `restartDelayMs`. `idle` starts after activation, stops for a connected central, and restarts after disconnect. Omit the policy to require explicit plugin control.

## Generated GATT API

After editing `profile.json`, run:

```bash
npx @ble-peripheral/plugin-core generate-gatt profile.json src/generated/gatt.ts
```

Do not hand-edit the generated file. It creates `gatt` plus a `disposeGatt()` helper and derives methods from `properties`:

| Property | Available generated API |
|---|---|
| `READ` | `getValue()`, `setValue(value)` |
| `WRITE` / `WRITE_NO_RESPONSE` | `onWrite(listener)` |
| `NOTIFY` | `notify(value)`, `notifyPackets(packets)`, subscription/notification-sent subscriptions |
| `INDICATE` | `indicate(value)`, `indicatePackets(packets)`, subscription/notification-sent subscriptions |

The runtime validates definitions when the client is created: capabilities must match the property bits, and duplicate keys or UUIDs are rejected with `INVALID_CONTRACT`. Unsupported operations throw `UNSUPPORTED_OPERATION`.

`notifyPackets` and `indicatePackets` submit an ordered list of frames to the Android notification queue. Framing headers and protocol-specific packet splits remain the plugin's responsibility.

## Runtime APIs from `@ble-peripheral/plugin-core`

- `getPluginConnection()` / `getPluginContext()` return the host-owned `ble-peripheral.v1` connection and runtime snapshot. Never open a new WebSocket.
- Snapshot fields include BLE/control connection state, `advertising`, negotiated `mtu` (or `null`), `theme`, and bounded plugin errors.
- `advertising.start()` and `advertising.stop()` control native advertising without deactivating the plugin.
- `advertising.apply(IDLE_ADVERTISING_POLICY)` applies the idle preset at runtime. Policy objects accept only `preset` and `restartDelayMs`; unknown fields and invalid values throw `INVALID_ARGUMENT`.
- `peripheral.getProfile()` reads the active complete Profile. `peripheral.reconfigure(nextProfile)` validates and atomically restarts it, with rollback when possible. Native identity/name/manifest version remain host-owned and overrides last for the current activation.
- `encodeCharacteristicValue` and `decodeCharacteristicValue` support `bytes`, `bool`, `utf8`, `json`, and fixed-width integer/float codecs. Fixed-width codecs require the exact byte count; invalid UTF-8/JSON/values throw `INVALID_CODEC`.

## Lifecycle

```ts
export default function PluginPage() {
  // render UI
}

export function initialize(): (() => void) | void {
  // register runtime subscriptions; return cleanup if needed
}

export function dispose(): void {
  // optional final cleanup; generated gatt.close() is idempotent
}
```

The WebUI creates and installs a `PluginContext` before importing the plugin. It calls `initialize` after the module loads, activates the event gate, and keeps the runtime alive while the plugin is active. Closing the plugin page does not stop the runtime. Deactivation or replacement calls cleanup and `dispose`, then unmounts the view. Make every listener/subscription reversible and do not rely on component unmount for runtime cleanup.

## Build and package

Vite should produce a browser library entry from `src/plugin-entry.tsx` with shared dependencies externalized:

```js
const sharedModules = /^(?:@ble-peripheral\/plugin-core(?:\/.*)?|react(?:-dom)?(?:\/.*)?)$/

export default {
  base: './',
  build: {
    outDir: 'dist',
    emptyOutDir: true,
    lib: {
      entry: 'src/plugin-entry.tsx',
      formats: ['es'],
      fileName: () => 'plugin.js',
      cssFileName: 'plugin',
    },
    rollupOptions: {
      external: (id) => sharedModules.test(id),
    },
  },
}
```

The host serves shared React and plugin-core modules from `/shared/*`; duplicate copies can break hooks and context identity.

Run the actual package scripts, then:

```bash
npx @ble-peripheral/plugin-core package --output <artifact>.zip
```

Packaging validates the manifest, profile object, build entry, versions, and `dist/plugin.js`. The resulting ZIP contains only:

```text
plugin.json
profile.json
SHA256SUMS
web/
  plugin.js
  plugin.css
  ...other built assets
```

README files in the source tree are repository documentation and are excluded from the ZIP. Keep the package version, manifest version, and `pluginCoreVersion` consistent.
