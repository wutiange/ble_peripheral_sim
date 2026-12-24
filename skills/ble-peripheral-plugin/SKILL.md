---
name: ble-peripheral-plugin
description: Create, modify, debug, test, and package TypeScript/React web plugins for the Android BLE peripheral simulator. Use for plugin.json manifests, profile.json GATT contracts, generated gatt APIs, plugin-core integration, plugin UI, compatibility checks, and installable plugin ZIPs.
metadata:
  short-description: Develop BLE peripheral web plugins
---

# BLE Peripheral Web Plugin

Deliver a complete plugin project that can be type-checked, tested, built, and packaged with `@ble-peripheral/plugin-core`. Do not stop at disconnected snippets unless the user explicitly asks for a design or partial example.

## Boundaries and non-negotiables

- Follow the target repository's `AGENTS.md`. Keep public host repositories free of private product names, private endpoints, credentials, signing material, and tokens.
- Do not invent BLE UUIDs, characteristic properties, security permissions, advertisement bytes, wire framing, CRCs, command semantics, cloud credentials, or compatibility versions. Use the user's protocol or authoritative document. If a missing protocol detail affects interoperability, ask before guessing; if it affects only local simulator presentation, choose a clear default and state it.
- Keep responsibilities separate:
  - `profile.json` owns the BLE device name, advertisement, advertising policy, services, characteristics, permissions, descriptors, and initial values.
  - `plugin.json` owns plugin identity, version, icon, runtime entry, and optional `configFields`.
  - TypeScript owns runtime behavior, protocol encoding, state transitions, and UI.
- Use the host-provided plugin runtime. Never open an independent WebSocket, connect directly to `/control`, or bypass `@ble-peripheral/plugin-core` with raw control protocol requests.
- Pin `@ble-peripheral/plugin-core` to a GitHub release tag. When the host repository is available, use the `pluginCoreVersion` in its `version.json`; otherwise use the compatibility version already established by the plugin repository. Do not use a floating branch.
- The installable ZIP contains only `plugin.json`, `profile.json`, built `web/` assets, and `SHA256SUMS`. Repository README files, source code, tests, signing material, and credentials must never be packaged.
- Never claim physical BLE, mobile-app, or device-firmware verification unless it was actually performed. Automated tests and builds are the limit unless hardware evidence exists.

Read [references/plugin-contract.md](references/plugin-contract.md) before changing metadata, GATT definitions, runtime APIs, lifecycle hooks, build wiring, or packaging. Read [references/validation-checklist.md](references/validation-checklist.md) before declaring the work complete.

## Establish the contract

Before writing code, identify from the request or repository:

1. Plugin identity: id, display name, version, description, icon, entry file, and configuration fields.
2. BLE contract: device name, advertisement data, advertising policy, services, characteristic UUIDs/keys/properties/permissions/descriptors, initial values, commands, notifications/indications, and reports.
3. Behavioral contract: state model, validation rules, ACK/error behavior, framing/CRC/codec rules, async requests, disconnect/reconnect behavior, and unsupported operations.
4. UI contract: screens, forms, status display, theme behavior, and user-visible errors.
5. Compatibility and delivery: pinned plugin-core version, expected build/test commands, ZIP location, and whether the user wants publication or only a local artifact.

State concise assumptions for unresolved non-protocol details. Do not stall on questions that can be answered safely from the existing repository or example.

## Implement the plugin

1. **Inspect and scaffold**
   - In this host repository, use `plugins/example_web_plugin/` as the reference consumer and place a new plugin in its own `plugins/<plugin-name>/` directory unless the user specifies another workspace.
   - For a standalone plugin project, copy [assets/plugin-starter](assets/plugin-starter/) and replace every sample identity and profile value.
   - Keep `package.json.version` and `plugin.json.version` synchronized unless packaging with `--use-repository-version`.

2. **Define data before behavior**
   - Author `profile.json` first. Give every characteristic a stable JavaScript-safe `key`, unique UUID, valid properties, permissions, and exact even-length hex values.
   - Run the generated GATT command, normally:
     ```bash
     npx @ble-peripheral/plugin-core generate-gatt profile.json src/generated/gatt.ts
     ```
   - Never hand-edit `src/generated/gatt.ts`. Re-run the generator whenever the profile changes. Generated `capabilities` must match the characteristic `properties` bits.

3. **Use plugin-core APIs**
   - Import `gatt` from the generated file and call its capability-scoped methods.
   - Use `getPluginConnection()` or `getPluginContext()` only for shared host capabilities documented in the contract reference.
   - Use `advertising` for start/stop/apply policy and `peripheral` only for dynamic profile read/reconfigure.
   - Use `encodeCharacteristicValue` and `decodeCharacteristicValue` where fixed-width or strict UTF-8/JSON handling is useful. Do not use Node `Buffer` in browser plugin code; use `Uint8Array`, `TextEncoder`, and `TextDecoder`.

4. **Structure behavior for change**
   - Keep protocol parsing/encoding and state transitions in pure TypeScript modules with focused tests. Keep WebView/plugin-core adapters thin.
   - Keep React components responsible for display and input; they must not contain framing, CRC, or hidden transport logic.
   - Scale the structure to the task. Do not create folders and indirection that do not carry distinct responsibilities.
   - Handle malformed payloads, unsupported operations, async failures, cleanup, and disconnect state explicitly. Avoid `any` at data boundaries; validate `unknown` input before narrowing.
   - Make listeners and subscriptions reversible. Use lifecycle cleanup so deactivation does not leave stale work behind.
   - Respect the active WebUI theme through `getPluginContext().getSnapshot().theme` and provide accessible, responsive controls.

5. **Build and verify**
   - Add or update tests for profile/manifest consistency, pure state transitions, protocol round-trips and invalid inputs, lifecycle cleanup, and important UI-independent behavior.
   - Run type-checking, tests, the production build, and packaging using the plugin's actual scripts. At minimum verify the commands that exist in `package.json`.
   - Inspect the ZIP with `unzip -t` and list its entries. Confirm it contains only the contract files and that every payload file is covered by `SHA256SUMS`.
   - Report changed files, exact verification commands/results, generated artifact path and checksum, compatibility version, and any unverified hardware assumptions.

Do not modify the host's `plugin-core`, Android modules, or another repository unless the user's request requires and explicitly includes that scope. A plugin request normally belongs in the plugin project or the dedicated `plugins/<name>/` directory.
