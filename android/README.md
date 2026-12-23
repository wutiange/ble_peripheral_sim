[简体中文](README.md) | [English](README.en.md)

# BLE模拟（Android）

Android 手机作为通用 BLE 外设执行器，内置 Web UI 和 Web 插件运行时。手机内可通过 WebView 打开，电脑或平板可通过浏览器访问手机显示的地址。

## 模块

- `:app` — Android 应用、Compose 页面、前台 Service 与组合根
- `:ble-core` — 通用 BLE/GATT 引擎、广播、连接、通知队列和 Profile 模型
- `:plugin-host` — `.zip` Web 插件包校验与安装
- `:webui` — HTTP 静态页面、WebSocket `ble-peripheral.v1`、插件页面路由和共享运行时
- [`wutiange/ble_peripheral_plugin_core`](https://github.com/wutiange/ble_peripheral_plugin_core) — 通过 GitHub npm 依赖引入的插件契约、注解和运行时
- `../plugins/` — Web 插件源码与 `.zip` 包

## 使用流程

1. 手机授权蓝牙和本地网络权限。
2. App 启动前台 Service 和内置 Web 服务。
3. 点击手机上的 **打开** 在应用内 WebView 中显示 Web UI，或在电脑浏览器打开手机页面显示的带 token 地址。
   应用内 WebView 默认避开状态栏、导航栏、刘海和软键盘；只有明确声明全屏安全区的页面才会绘制到状态栏后面。
4. 上传 `.zip` Web 插件包，或在“安装插件”区域粘贴 HTTP(S) URL。
5. 安装成功后，在插件旁点击激活图标；Android 激活插件 Profile，并按 `advertisingPolicy` 决定是否开始广播。
6. 插件可单独调用 `advertising.start()` / `advertising.stop()` 控制广播；激活不等于一定广播。
7. 点击停用图标或激活另一个插件时，旧插件会停止广播、断开 central，并关闭运行时。

## 插件包

```text
plugin.json
profile.json
SHA256SUMS
web/
  plugin.js
  plugin.css
```

`plugin.json` 使用：

```json
{
  "runtime": {
    "format": "web",
    "apiVersion": 1,
    "pluginCoreVersion": "0.5.1",
    "entry": "plugin.js"
  }
}
```

安装包保存在应用私有目录 `filesDir/plugins/<pluginId>/`，不会写入 APK assets，也不再加载 DEX。插件入口由 WebUI 动态导入，并在同一页面环境内运行。

## 版本兼容

仓库根目录的 `version.json` 统一提供 App/WebUI 版本以及当前和最低支持的
`plugin-core` 版本。插件通过 GitHub 标签依赖 `plugin-core`，打包 CLI 会把实际
版本写入 `plugin.json.runtime.pluginCoreVersion`；WebUI 会标记并禁止激活不兼容插件。

## 构建

```bash
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
  ./gradlew :app:assembleDebug
```

发布签名配置保存在本地且被 Git 忽略的 `android/keystore.properties`：

```properties
storeFile=/absolute/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

该文件不要提交到 Git。确认本地文件存在且权限为 `600` 后构建签名 Release APK：

```bash
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
  ./gradlew :app:assembleRelease
```

产物位于 `android/app/build/outputs/apk/release/app-release.apk`，发布前使用
`apksigner verify --verbose --print-certs` 验证签名。

运行模块测试：

```bash
./gradlew \
  :app:testDebugUnitTest \
  :ble-core:testDebugUnitTest \
  :plugin-host:testDebugUnitTest \
  :webui:testDebugUnitTest
```

## 安全

Web UI 对 LAN 请求使用启动时生成的 Token 校验 HTTP 文档和 WebSocket；可信
loopback 连接且 Origin 匹配时可免 Token。插件代码是可执行 Web 代码，只应安装
可信来源的插件包，不要把控制端口暴露到公网。应用内 WebView 只接受带 token 的
`127.0.0.1:43023` 本地地址，不加载任意外部 URL。
