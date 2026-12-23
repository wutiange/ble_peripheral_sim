[简体中文](README.md) | [English](https://github.com/wutiange/ble_peripheral_sim/blob/main/plugins/example_web_plugin/README.en.md)

# Example1 Web 插件

Example1 演示如何接收 BLE 写入，并使用生成的 GATT API 发送通知。

## 阅读代码

- `src/domain/device_repository.ts` 定义设备属性、校验规则和仓库接口。
- `src/data/device_repository_impl.ts` 使用插件上下文和生成的 GATT API 实现该接口。
- `src/presentation/App.tsx` 读取状态并通过仓库接口提交变更。

`src/plugin-entry.tsx` 创建仓库并传给页面。WebUI 在激活时调用 `initialize`，
在停用时执行返回的清理函数。关闭插件页面时，写入处理器仍保持注册。构建时会
根据 `profile.json` 生成 `src/generated/gatt.ts`。

使用包名限定的 CLI 生成类型化 GATT API：

```bash
npx @ble-peripheral/plugin-core generate-gatt profile.json src/generated/gatt.ts
```

## 通过 BLE 试用

连接 `Example1`，订阅 `state`（FFE2），并向 `command`（FFE1）写入 UTF-8 JSON：

```json
{ "battery": 42, "mode": "auto", "gear": 3 }
```

缺失或无效的字段会保留当前值。提交插件页面表单会将完整状态作为一条 UTF-8
JSON 通知发送，请确保 ATT MTU 足以容纳该负载。

## 构建和打包

该包从公开 GitHub 仓库的固定发布标签安装 `@ble-peripheral/plugin-core`。
`build.sh` 将 ZIP 打包交给 `plugin-core package` CLI。

```bash
cd plugins/example_web_plugin
npm install
npm test
./build.sh
```

执行 `npm run build` 后，也可以直接打包：

```bash
npx @ble-peripheral/plugin-core package --use-repository-version
```

在 WebUI 中上传 `example_web_plugin.zip`。
