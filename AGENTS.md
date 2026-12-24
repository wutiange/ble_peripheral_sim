# Repository Guidelines

## Documentation Language / 文档语言

- Git commit messages use a Conventional Commit prefix and a Chinese description. / Git 提交说明使用 Conventional Commit 前缀加中文描述。
- README files are bilingual: `README.md` is Chinese and `README.en.md` is English. Keep both versions synchronized when behavior or commands change. / README 使用中英文双版本：`README.md` 为中文，`README.en.md` 为英文；行为或命令变化时需同步更新。
- User-facing documentation and packaging instructions should be available in both languages. / 面向用户的文档和打包说明应提供中英文两种版本。

## Project Structure & Module Organization

- `android/` — Gradle root.
- `android/app/` — Compose UI, foreground service, permissions, and composition root.
- `android/ble-core/` — BLE/GATT engine, profiles, write buffering, and notification queues.
- `android/plugin-host/` — `.zip` web-plugin installation, validation, and manifest storage.
- `android/webui/` — token-protected HTTP/WebSocket server; browser assets in `src/main/assets/web/`.
- `plugins/example_web_plugin/` — React web-plugin example and packaged `.zip` artifact.
- `docs/` — protocol documentation and validation notes.
- `skills/ble-peripheral-plugin/` — portable AI skill for developing web plugins.

External repositories:

- `https://github.com/wutiange/ble_peripheral_plugin_core` — public shared TypeScript GATT API and plugin runtime, consumed as a pinned GitHub npm dependency.

The `app` module depends on `ble-core`, `plugin-host`, and `webui`; `webui`
depends on `plugin-host` for the shared plugin package contract. Lower-level
modules must not depend on `app`. See `android/AGENTS.md` for Android-specific
rules.

## AI Plugin Development

For any request to create, modify, debug, validate, or package a web plugin,
read `skills/ble-peripheral-plugin/SKILL.md` and follow its referenced contract
and validation resources. Keep that skill as the single maintained instruction
source instead of duplicating its rules in this file.
- When plugin-core, `profile.json`, lifecycle, or package contents change,
  update the skill references, starter, and integration tutorial together.
- Run `skill-creator` validation and smoke-test the starter's test, build, and
  package commands after changing the skill.
- Never put private repository names, credentials, device SNs, signing
  material, or non-public business protocols into the skill.

## Build, Test, and Development Commands

Run these from `android/`. Use Android Studio's JBR when a compatible JDK is unavailable:

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :app:assembleDebug       # Build the debug APK
./gradlew :app:installDebug        # Install on a connected device
./gradlew :app:lintDebug           # Run Android lint
./gradlew :app:testDebugUnitTest :ble-core:testDebugUnitTest :plugin-host:testDebugUnitTest :webui:testDebugUnitTest
```

Plugin build and test commands:

```bash
(cd plugins/example_web_plugin && npm test && ./build.sh)  # Test and package the example plugin
```

## Coding Style & Naming Conventions

Follow official Kotlin and TypeScript style: four-space indentation, trailing commas, and formatter defaults. Use `PascalCase` for types/classes, `camelCase` for functions/properties, and `UPPER_SNAKE_CASE` for constants. Keep protocol identifiers in English and preserve Chinese UI/log text unless behavior changes. Keep BLE definitions in `profile.json`, not `plugin.json`.

Apply Clean Code principles: use intention-revealing names, keep functions small
with one responsibility, separate policy from transport details, remove
duplication, make error handling explicit, and express important behavior with
focused tests.

## Testing Guidelines

Tests use JUnit 4 for Android and Node's test runner for TypeScript packages. Tests belong to the owning module under `src/test`; name classes `<Class>Test`. No coverage threshold is enforced, but all tests must pass. Cover profile/GATT validation, web-package validation, framing, manifests, and plugin contracts. Update `docs/control-protocol.md` and related tests for wire changes. Validate BLE behavior on physical Android hardware.

## Commit & Pull Request Guidelines

Use concise imperative Conventional Commit subjects, such as `feat: add web plugin launcher` or `fix: reject invalid package entry`. PRs should include affected modules, protocol compatibility, test commands/results, and physical-device BLE checks. Link issues and add screenshots for Compose or Web UI changes.

## Security & Configuration

The Web UI installs and serves executable web-plugin code. Preserve token checks
and the loopback/LAN access policy. Do not commit `local.properties`, signing
material, logs, or Gradle build directories, and do not expose the control
server outside a trusted network.
