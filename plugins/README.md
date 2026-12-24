[简体中文](README.md) | [English](README.en.md)

# 插件

Web 插件是使用
[`@ble-peripheral/plugin-core`](https://github.com/wutiange/ble_peripheral_plugin_core)
构建的 TypeScript/React 页面，并以标准 `.zip` 包分发。

让 AI 按契约直接编写、测试和打包插件时，使用仓库内置的
[`ble-peripheral-plugin` Skill](../skills/ble-peripheral-plugin/SKILL.md)。
各 AI 工具的接入方式见 [AI 插件开发 Skill 教程](../docs/ai-plugin-development-skill.md)。

插件作者维护的文件：

- `plugin.json` — 插件标识、Web 运行时入口和 `configFields`
- `profile.json` — GATT 定义及可选的 `advertisingPolicy`
- `src/` — TypeScript 插件逻辑和页面
- `src/generated/gatt.ts` — 根据 `profile.json` 生成，不要手动修改

包内容：

```text
plugin.json
profile.json
SHA256SUMS
web/
  plugin.js
  plugin.css
```

安装包保存到应用私有的 `filesDir/plugins/<pluginId>/`；Android 从不执行 DEX 插件代码。

## 版本管理

`version.json` 提供 Android 应用和 WebUI 的发布版本，以及当前和最低支持的
`plugin-core` 版本。示例插件使用 WebUI 版本。

`plugin-core package` CLI 会把实际 `plugin-core` 包版本写入
`plugin.json.runtime.pluginCoreVersion`。插件兼容范围是
`version.json` 中的 `minimumPluginCoreVersion` 到当前 `pluginCoreVersion`。
超出范围时应重新打包。使用装饰器的插件应迁移到生成的 GATT API。

## 示例 Web 插件

- `example_web_plugin/` — 按 domain、data 和 presentation 分层的 GATT 写入/通知示例

每当 `profile.json` 变化时生成类型化特征 API：

```bash
npx @ble-peripheral/plugin-core generate-gatt profile.json src/generated/gatt.ts
# 或使用包脚本：
npm run generate:gatt
```

安装固定的公开 `plugin-core`，测试并打包示例：

```bash
cd plugins/example_web_plugin
npm install
npm test
./build.sh
```

生成的上传文件是 `example_web_plugin/example_web_plugin.zip`。

构建完成后也可以直接执行打包命令：

```bash
npx @ble-peripheral/plugin-core package
```

使用 `--use-repository-version` 读取最近祖先目录的 `version.json`，或使用
`--output custom-name.zip` 覆盖产物名称。
