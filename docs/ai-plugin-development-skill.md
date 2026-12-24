[简体中文](ai-plugin-development-skill.md) | [English](ai-plugin-development-skill.en.md)

# AI 插件开发 Skill

Skill 源目录：[`skills/ble-peripheral-plugin`](../skills/ble-peripheral-plugin/SKILL.md)。

## 当前仓库

在本仓库内无需全局安装，直接使用：

```text
使用 $ble-peripheral-plugin，根据下面的 GATT Profile 和交互要求创建完整插件，并完成测试和打包。
...
```

## 接入 Codex

Codex 兼容 Agent Skill 目录。选择一个客户端实际读取的全局 Skill 目录建立符号链接，不要同时在多个目录创建同名副本。

共享目录方式：

```bash
REPO=/absolute/path/to/ble_peripheral_sim
mkdir -p "$HOME/.agents/skills"
ln -s "$REPO/skills/ble-peripheral-plugin" \
  "$HOME/.agents/skills/ble-peripheral-plugin"
```

使用 `CODEX_HOME` 的方式：

```bash
REPO=/absolute/path/to/ble_peripheral_sim
mkdir -p "${CODEX_HOME:-$HOME/.codex}/skills"
ln -s "$REPO/skills/ble-peripheral-plugin" \
  "${CODEX_HOME:-$HOME/.codex}/skills/ble-peripheral-plugin"
```

重启或刷新客户端后，用 `$ble-peripheral-plugin` 显式调用，或直接描述插件开发任务。不同 Codex 版本的入口和刷新方式可能不同，以其当前 Skills 设置为准。

## 接入 Claude Code

Claude Code 可以按项目或按用户使用 Agent Skill。

项目级：

```bash
REPO=/absolute/path/to/ble_peripheral_sim
mkdir -p .claude/skills
ln -s "$REPO/skills/ble-peripheral-plugin" \
  .claude/skills/ble-peripheral-plugin
```

用户级：

```bash
REPO=/absolute/path/to/ble_peripheral_sim
mkdir -p "$HOME/.claude/skills"
ln -s "$REPO/skills/ble-peripheral-plugin" \
  "$HOME/.claude/skills/ble-peripheral-plugin"
```

在目标插件仓库中也可以使用同一个符号链接。之后直接提出插件需求，或在客户端支持时通过 Skill 列表/命令选择 `ble-peripheral-plugin`。

## 接入 Cursor

如果当前 Cursor 版本已启用 Agent Skills，将完整目录放入该版本配置的 Skill 搜索目录。不同版本可能读取项目级 `.cursor/skills/` 或 `.agents/skills/`，请以当前版本的 Agent Skills 设置页为准。

如果使用规则文件，可在目标插件仓库创建 `.cursor/rules/ble-peripheral-plugin.mdc`，并使用绝对路径或相对路径指向 Skill：

```md
---
description: BLE peripheral web plugin development
globs: ["plugin.json", "profile.json", "**/plugin-entry.tsx"]
alwaysApply: false
---

Read and follow `/absolute/path/to/ble_peripheral_sim/skills/ble-peripheral-plugin/SKILL.md`.
When changing metadata, GATT, lifecycle, build, or packaging, also read its referenced files.
```

## 接入 GitHub Copilot

如果 Copilot 客户端支持 Agent Skills，可按其设置把 `ble-peripheral-plugin` 目录放入项目或用户级 Skill 目录。

不支持时，使用路径级指令作为稳定接入方式。在目标插件仓库创建：

```text
.github/instructions/ble-peripheral-plugin.instructions.md
```

内容示例：

```md
---
applyTo: "**"
---

Read and follow `/absolute/path/to/ble_peripheral_sim/skills/ble-peripheral-plugin/SKILL.md`.
Read `references/plugin-contract.md` before editing plugin metadata, profile.json,
generated GATT, runtime APIs, lifecycle, build, or packaging.
Read `references/validation-checklist.md` before finishing.
```

也可以把这段说明放入仓库的 `.github/copilot-instructions.md`，或仅在插件目录适用的指令文件中配置。

## 接入通用 AI 或本地模型

支持文件检索或附件上传的工具，可以选择以下任一方式：

1. 上传或挂载整个 `skills/ble-peripheral-plugin/` 目录。
2. 将 `SKILL.md` 设置为项目指令/系统指令，并在同一工作区提供 `references/` 和 `assets/`。
3. 对不支持文件读取的聊天工具，先粘贴 `SKILL.md`；需要生成插件时再粘贴 `references/plugin-contract.md` 和 `references/validation-checklist.md`。

推荐请求：

```text
Use $ble-peripheral-plugin at <path>/skills/ble-peripheral-plugin.
Build a complete plugin that satisfies the requirements below. Replace the starter
files and provide tests, build output, and a verified ZIP.
```

## 验证接入

仓库内可直接验证 Skill 结构：

```bash
python3 "$HOME/.codex/skills/.system/skill-creator/scripts/quick_validate.py" \
  skills/ble-peripheral-plugin
```

然后让 AI 执行一个只读检查：

```text
使用 $ble-peripheral-plugin，检查当前插件仓库是否满足插件契约，不修改代码，只列出问题和需要读取的文件。
```

确认 AI 引用了 `plugin-contract.md` 中的版本、GATT、生命周期和 ZIP 规则后，再执行一个小型插件任务，并检查测试、构建、打包和 ZIP 校验结果。
