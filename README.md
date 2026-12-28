[简体中文](README.md) | [English](README.en.md)

# BLE模拟

BLE模拟是一个 Android BLE 外设模拟器，内置 Web 控制台和 Web 插件运行时。

## 目录结构

- `android/` — Android 多模块工程
- `plugins/` — 示例 Web 插件及共享插件构建配置
- `docs/` — 控制协议和校验说明

相关仓库：

- [`wutiange/ble_peripheral_plugin_core`](https://github.com/wutiange/ble_peripheral_plugin_core) — 公开的共享 GATT API 和插件运行时

## AI 插件开发

仓库内置 [`ble-peripheral-plugin` Skill](skills/ble-peripheral-plugin/SKILL.md)，
用于让 AI 按插件契约完成 Profile 定义、TypeScript/React 实现、测试和 ZIP 打包。
Codex、Claude Code、Cursor、GitHub Copilot 及通用 AI 工具的接入方法见
[AI 插件开发 Skill 教程](docs/ai-plugin-development-skill.md)。

## 模块

- `:app` — Compose UI、前台 Service 和组合根
- `:ble-core` — BLE/GATT 引擎
- `:plugin-host` — `.zip` 插件包校验与安装
- `:webui` — 内置 HTTP/WebSocket 服务器和插件运行时资源

WebUI 和示例插件通过 GitHub 固定标签依赖
`@ble-peripheral/plugin-core`。

## 使用流程

1. 打开 Android 应用并授予蓝牙和本地网络权限。
2. 应用启动前台外设 Service 和内置 Web UI。
3. 点击 **打开** 在应用内 WebView 中显示 Web UI；也可以复制带 token 的地址到同一局域网浏览器。
4. 使用 Web UI 管理插件并查看外设状态。
5. 上传 `.zip` Web 插件包，或粘贴 HTTP(S) URL 下载并安装插件。
6. 点击 **激活** 图标，再点击 **打开** 按钮进入插件页面。
7. 插件运行时由 WebUI 持有；关闭插件视图不会停止运行时。广播由 Profile 策略或插件的 `advertising` API 控制。

关闭系统蓝牙会停用正在运行的插件。重新开启蓝牙会自动清除蓝牙关闭提示，但需手动重新激活插件。

无需桌面客户端。
