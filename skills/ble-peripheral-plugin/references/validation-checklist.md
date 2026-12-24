# Plugin Validation Checklist

Use this checklist before saying a plugin is complete. Skip only checks that are clearly irrelevant, and explain any skipped hardware or integration checks.

## Requirements and contract

- [ ] Plugin goal, BLE behavior, UI scope, and expected deliverable are implemented as requested.
- [ ] No BLE UUID, property, permission, advertisement byte, protocol opcode, CRC rule, or compatibility version was invented.
- [ ] Unresolved interoperability assumptions are explicitly stated; local presentation defaults are documented.
- [ ] Product-specific details do not leak into unrelated public repositories.

## Metadata and profile

- [ ] `plugin.json.id` is safe and unique; `runtime.format` is `web`; `apiVersion` is positive.
- [ ] `runtime.entry` and optional `icon` are safe relative paths present under `dist/`.
- [ ] `package.json.version`, `plugin.json.version`, and the pinned `plugin-core` version are intentional and synchronized.
- [ ] `profile.json` is valid JSON and defines device name, advertisement, policy, services, characteristics, permissions, descriptors, and initial values correctly.
- [ ] Characteristic keys and UUIDs are unique; every fixed-length hex value has an even number of valid hex digits.
- [ ] `src/generated/gatt.ts` was regenerated after the final `profile.json` edit and was not hand-edited.

## Runtime behavior

- [ ] Runtime code uses plugin-core generated APIs or `getPluginConnection()`; there is no independent WebSocket or direct `/control` connection.
- [ ] Incoming payloads are validated before use; malformed data returns a clear error or is ignored according to the protocol.
- [ ] Async errors, disconnects, unsupported operations, and stale responses are handled explicitly.
- [ ] Listeners and subscriptions are removed in cleanup; `initialize` returns a cleanup when needed and `dispose` is safe to call.
- [ ] The page does not assume closing the view stops the plugin runtime.
- [ ] UI uses the active WebUI theme, renders accessible controls, and does not put credentials or secrets into local storage or logs.
- [ ] Shared dependencies are externalized in the Vite build so the host uses one React and plugin-core instance.

## Tests and builds

- [ ] Pure state transitions and protocol round-trips have focused tests, including invalid inputs.
- [ ] Metadata/profile consistency and lifecycle cleanup are covered where they are likely to regress.
- [ ] Type-checking passes using the project's actual command.
- [ ] The full test suite passes using the project's actual command.
- [ ] The production build passes and creates the configured runtime entry.

## Package verification

- [ ] Packaging runs through `@ble-peripheral/plugin-core package` and exits successfully.
- [ ] `unzip -t <artifact>.zip` passes.
- [ ] The ZIP contains only `plugin.json`, `profile.json`, `web/*`, and `SHA256SUMS`.
- [ ] No README, source, tests, `.map` files, signing material, credentials, or repository metadata are packaged.
- [ ] Every payload entry appears in `SHA256SUMS`, and the manifest inside the ZIP has the expected version and `pluginCoreVersion`.
- [ ] The final response reports the artifact path/checksum, exact commands run, results, and any unverified device or hardware behavior.
