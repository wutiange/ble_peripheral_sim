[简体中文](README.md) | [English](README.en.md)

# BLE模拟 Web 控制台

BLE模拟的本地浏览器控制台，使用 React、TypeScript、Vite 与 Ant Design 构建。

## 功能

- 展示 BLE 外设运行、广播和 Central 连接状态，展开调试信息可查看 MTU、订阅数和 GATT 状态
- 通过 `ble-peripheral.v1` WebSocket 控制通道刷新状态
- 支持拖拽上传 `.zip` 插件包，或粘贴 HTTP(S) URL 下载并安装插件，并显示进度
- 在已安装插件列表中激活、停用、打开和删除插件
- 插件激活后由 WebUI 持有 runtime；打开/关闭页面不会创建或销毁 runtime
- 广播由 Profile 的 `advertisingPolicy` 或插件的 `advertising.start()/stop()` 控制
- 断开当前 Central 连接
- Android 服务日志可通过 Logcat 的 `BleSimulator` 标签查看，Web 控制日志输出到浏览器 Console

## 本地开发

```bash
npm install
npm run dev
```

通过 USB 调试连接 Android 时，运行 `adb forward tcp:43023 tcp:43023`。Vite 默认将 `/control` 代理到 `http://127.0.0.1:43023`，打开 `http://127.0.0.1:5173/` 即可。

通过局域网连接 Android 时，指定手机的局域网地址：

```bash
BLE_PERIPHERAL_TARGET=http://192.168.1.20:43023 npm run dev
```

打开 Vite 页面时带上 Android 应用显示的 `token`：

```text
http://127.0.0.1:5173/?token=xxxxxxxxxxxx
```

## 构建

```bash
npm run build
```

构建产物输出到 `dist/`。该目录会随源码提交，使 Android 构建无需安装 Node.js 依赖。Android `:webui` 模块只将该目录作为打包资源，不会把源码和 `node_modules` 放进 APK。

`@ble-peripheral/plugin-core` 通过公开的
`https://github.com/wutiange/ble_peripheral_plugin_core` 仓库固定标签安装，
本地项目不再包含它的源码。

也可以从 Android 工程根目录执行：

```bash
./gradlew :webui:buildWebUi
```

该任务要求已经在该目录执行过 `npm install` 或 `npm ci`。


## Web 插件

WebUI 在已安装插件的列表中提供“打开”按钮。插件入口从：

```text
/plugins/<pluginId>/<runtime.entry>
```

动态加载到当前页面；文件由 Android 从 `filesDir/plugins/<pluginId>/web/` 提供。WebUI 与插件共用同一个浏览器环境和同一个 WebSocket，插件不会自行创建连接。

上传区会显示当前 `plugin-core` 版本和最低支持版本。插件是否兼容由
`plugin.json.runtime.pluginCoreVersion` 与当前 WebUI 的 `plugin-core`
版本范围决定；不兼容插件会保留在列表中，但不能激活。

插件页面通过 import map 使用共享运行时；WebUI 在插件启动时安装 `PluginContext`，生成的 GATT 单例通过它复用已有连接：

```text
/shared/plugin-core.js
/shared/react.js
/shared/react-dom.js
/shared/react-dom-client.js
/shared/jsx-runtime.js
```

这些入口和主 WebUI 共用 `vendor-react.js`，因此插件与宿主使用同一个 React 实例。需要注意，这属于 API 层面的隔离，不是安全沙箱；同一页面中的插件仍可访问浏览器全局对象，只应安装可信插件。

## 共享依赖分包

生产构建将业务代码与第三方依赖分组：

```text
assets/index-[hash].js        应用业务代码，内容变化时文件名变化
assets/index-[hash].css       应用样式，内容变化时文件名变化
assets/vendor-react.js        React、React DOM、Scheduler
assets/vendor-antd.js         Ant Design、图标及其运行时依赖
assets/vendor-antd.css        Ant Design 基础样式
assets/vendor-misc.js         其余第三方运行时依赖（按需产生）
assets/rolldown-runtime.js    打包器运行时
```

第三方依赖文件保持稳定名称，方便插件复用；业务入口和业务 CSS 使用内容 hash，避免浏览器使用旧代码。后续插件 Web UI 应复用 `vite.shared.ts` 中的 `SHARED_DEPENDENCY_GROUPS`，避免重复打包 React 和 Ant Design。

## 检查

```bash
npm run lint
npm run build
```
