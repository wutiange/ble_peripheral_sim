[简体中文](README.md) | English

# Example1 Web Plugin

Example1 demonstrates receiving a BLE write and sending a notification with the
generated GATT API.

## Follow the code

- `src/domain/device_repository.ts` defines device properties, validation rules, and the repository interface.
- `src/data/device_repository_impl.ts` implements the interface using the plugin context and generated GATT API.
- `src/presentation/App.tsx` reads state and submits changes through the repository interface.

`src/plugin-entry.tsx` creates the repository and passes it to the page. The
WebUI calls `initialize` on activation and runs the returned cleanup on
deactivation. The write handler stays registered while the plugin page is
closed. The build generates `src/generated/gatt.ts` from `profile.json`.

Generate the typed GATT API with the package-qualified CLI:

```bash
npx @ble-peripheral/plugin-core generate-gatt profile.json src/generated/gatt.ts
```

## Try it over BLE

Connect to `Example1`, subscribe to `state` (FFE2), and write UTF-8 JSON to
`command` (FFE1):

```json
{ "battery": 42, "mode": "auto", "gear": 3 }
```

Missing or invalid fields leave their current values in place. Submit the
plugin page form to send the full state as one UTF-8 JSON notification. Use an
ATT MTU large enough for the JSON payload.

## Build and package

The package installs `@ble-peripheral/plugin-core` from the public GitHub
repository at its pinned release tag. `build.sh` delegates ZIP packaging to
the `plugin-core package` CLI.

```bash
cd plugins/example_web_plugin
npm install
npm test
./build.sh
```

After `npm run build`, the same packaging step can be run directly:

```bash
npx @ble-peripheral/plugin-core package --use-repository-version
```

Upload `example_web_plugin.zip` in the WebUI.
