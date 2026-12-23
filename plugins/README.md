# Plugins

Web plugins are TypeScript/React pages built with
[`@ble-peripheral/plugin-core`](https://github.com/wutiange/ble_peripheral_plugin_core)
and distributed as standard ZIP archives with the `.zip` extension.

Author-maintained files:

- `plugin.json` — identity, web runtime entry and `configFields`
- `profile.json` — GATT definition and optional `advertisingPolicy`
- `src/` — TypeScript plugin logic and page
- `src/generated/gatt.ts` — generated from `profile.json`; do not edit manually

Package contents:

```text
plugin.json
profile.json
README.md
SHA256SUMS
web/
  plugin.js
  plugin.css
```

Installed packages are stored under app-private
`filesDir/plugins/<pluginId>/`; Android never executes DEX plugin code.

## Versioning

`version.json` supplies the Android app and WebUI release versions, plus the
`plugin-core` version they require. The example plugin uses the WebUI version.
The Smart Wheelchair plugin now lives in the separate private repository
`wutiange/smart_wheelchair_web_plugin` and manages its own `plugin.json` and
`package.json` versions.

The `plugin-core package` CLI records the actual `plugin-core` package version
in `plugin.json.runtime.pluginCoreVersion`. A plugin is compatible while its
`pluginCoreVersion` is between
`minimumPluginCoreVersion` and the WebUI's current `pluginCoreVersion`.
WebUI now requires SDK `0.3.0`. Rebuild and repackage plugins built with an
older SDK. Migrate plugins that use decorators to the generated GATT API first.

## Example Web Plugin

- `example_web_plugin/` — minimal GATT write/notify example organized into domain, data, and presentation

Generate the typed characteristic API whenever `profile.json` changes:

```bash
npx @ble-peripheral/plugin-core generate-gatt profile.json src/generated/gatt.ts
# or through the package script:
npm run generate:gatt
```

Install the pinned public `plugin-core`, test and package the example:

```bash
cd plugins/example_web_plugin
npm install
npm test
./build.sh
```

The resulting upload file is `example_web_plugin/example_web_plugin.zip`.

The packaging command can also be run directly from a plugin directory after
`npm run build`:

```bash
npx @ble-peripheral/plugin-core package
```

Use `--use-repository-version` to read the nearest ancestor `version.json`, or
`--output custom-name.zip` to override the artifact name.
