[简体中文](ai-plugin-development-skill.md) | English

# AI Plugin Development Skill

Skill source: [`skills/ble-peripheral-plugin`](../skills/ble-peripheral-plugin/SKILL.md).

## Inside this repository

No global installation is required in this checkout. Use:

```text
Use $ble-peripheral-plugin to build a complete BLE peripheral web plugin from
the GATT profile and interaction requirements below. Test and package it.
```

## Codex

Codex-compatible clients read Agent Skills from configured skill directories. Create one symlink in the directory your client actually uses; do not install duplicate copies under several names.

Shared skill directory:

```bash
REPO=/absolute/path/to/ble_peripheral_sim
mkdir -p "$HOME/.agents/skills"
ln -s "$REPO/skills/ble-peripheral-plugin" \
  "$HOME/.agents/skills/ble-peripheral-plugin"
```

`CODEX_HOME` layout:

```bash
REPO=/absolute/path/to/ble_peripheral_sim
mkdir -p "${CODEX_HOME:-$HOME/.codex}/skills"
ln -s "$REPO/skills/ble-peripheral-plugin" \
  "${CODEX_HOME:-$HOME/.codex}/skills/ble-peripheral-plugin"
```

Reload or restart the client, then invoke `$ble-peripheral-plugin` explicitly or describe the plugin task. Client versions may differ in discovery and reload behavior; use the active Skills settings as the source of truth.

## Claude Code

Claude Code can use Agent Skills at project or user scope.

Project scope:

```bash
REPO=/absolute/path/to/ble_peripheral_sim
mkdir -p .claude/skills
ln -s "$REPO/skills/ble-peripheral-plugin" \
  .claude/skills/ble-peripheral-plugin
```

User scope:

```bash
REPO=/absolute/path/to/ble_peripheral_sim
mkdir -p "$HOME/.claude/skills"
ln -s "$REPO/skills/ble-peripheral-plugin" \
  "$HOME/.claude/skills/ble-peripheral-plugin"
```

Use the same symlink inside each plugin repository if desired. Then describe the plugin task directly, or select `ble-peripheral-plugin` from the client's skill interface when available.

## Cursor

If the current Cursor release supports Agent Skills, place the full directory in the skill search path configured by that release. Different versions may use project directories such as `.cursor/skills/` or `.agents/skills/`; verify this in the active Agent Skills settings.

For a rule-based integration, create `.cursor/rules/ble-peripheral-plugin.mdc` in the target plugin repository and reference the skill by absolute or appropriate relative path:

```md
---
description: BLE peripheral web plugin development
globs: ["plugin.json", "profile.json", "**/plugin-entry.tsx"]
alwaysApply: false
---

Read and follow `/absolute/path/to/ble_peripheral_sim/skills/ble-peripheral-plugin/SKILL.md`.
When changing metadata, GATT, lifecycle, build, or packaging, also read its referenced files.
```

## GitHub Copilot

If the Copilot client supports Agent Skills, install `ble-peripheral-plugin` in its configured project or user skill directory.

Otherwise, use path-specific repository instructions. In the target plugin repository, create:

```text
.github/instructions/ble-peripheral-plugin.instructions.md
```

Example:

```md
---
applyTo: "**"
---

Read and follow `/absolute/path/to/ble_peripheral_sim/skills/ble-peripheral-plugin/SKILL.md`.
Read `references/plugin-contract.md` before editing plugin metadata, profile.json,
generated GATT, runtime APIs, lifecycle, build, or packaging.
Read `references/validation-checklist.md` before finishing.
```

The same guidance can be placed in `.github/copilot-instructions.md` or in an instruction file scoped to plugin paths.

## Generic AI tools and local models

If the tool supports file retrieval or attachments, choose one of these options:

1. Upload or mount the complete `skills/ble-peripheral-plugin/` directory.
2. Put `SKILL.md` in project/system instructions and make `references/` and `assets/` available in the workspace.
3. For chat tools without file retrieval, paste `SKILL.md`; paste `references/plugin-contract.md` and `references/validation-checklist.md` when generating a plugin.

Recommended prompt:

```text
Use $ble-peripheral-plugin at <path>/skills/ble-peripheral-plugin.
Build a complete plugin that satisfies the requirements below. Replace the starter
files and provide tests, build output, and a verified ZIP.
```

## Verify integration

Validate the skill structure locally:

```bash
python3 "$HOME/.codex/skills/.system/skill-creator/scripts/quick_validate.py" \
  skills/ble-peripheral-plugin
```

Then try a read-only request:

```text
Use $ble-peripheral-plugin to inspect the current plugin repository for contract
violations. Do not modify files; list findings and the references you used.
```

Confirm that the AI cites the compatibility, GATT, lifecycle, and ZIP rules from
`plugin-contract.md`, then run a small plugin task and verify tests, build,
packaging, and ZIP validation.
