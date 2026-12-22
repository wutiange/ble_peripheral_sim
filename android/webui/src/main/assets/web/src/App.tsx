import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import {
  Alert,
  App as AntApp,
  Button,
  ConfigProvider,
  Flex,
  Input,
  Layout,
  Progress,
  Tooltip,
  Typography,
  Upload,
} from 'antd'
import type { UploadProps } from 'antd'
import {
  ApiOutlined,
  ArrowLeftOutlined,
  DisconnectOutlined,
  DownloadOutlined,
  LinkOutlined,
  MoonOutlined,
  SafetyCertificateOutlined,
  SunOutlined,
  UploadOutlined,
} from '@ant-design/icons'
import type { PluginTheme } from '@ble-peripheral/plugin-core'
import zhCN from 'antd/locale/zh_CN'
import './App.css'
import { PluginListItem } from './PluginListItem'
import { errorMessage, formatBytes, MAX_PLUGIN_BYTES } from './lib/controlClient'
import { downloadPluginPackageFromUrl } from './lib/pluginUrlImport'
import { useControlClient } from './lib/useControlClient'
import {
  activatePluginRuntime,
  loadPluginRuntime,
  pluginStyleUrl,
  type LoadedPluginRuntime,
} from './lib/pluginRuntime'
import { applyThemeMode, createAppTheme, persistThemeMode, readThemeMode } from './lib/theme'
import type { ConnectionStatus, InstalledPlugin } from './types'

const { Content } = Layout
const { Dragger } = Upload
const { Text } = Typography

type InstallStatus =
  | { type: 'idle'; message: string }
  | { type: 'downloading'; message: string; percent: number | null }
  | { type: 'uploading'; message: string }
  | { type: 'error'; message: string }

const CONNECTION_LABELS: Record<ConnectionStatus, string> = {
  connected: '控制端已连接',
  connecting: '正在连接',
  disconnected: '控制端已断开',
  reconnecting: '正在重连',
}

const INITIAL_THEME = readThemeMode()
applyThemeMode(INITIAL_THEME)

function ThemeToggleButton({
  themeMode,
  onToggleTheme,
}: {
  themeMode: PluginTheme
  onToggleTheme: () => void
}) {
  const label = themeMode === 'dark' ? '切换到白天模式' : '切换到黑暗模式'
  return (
    <Tooltip title={label}>
      <Button
        className="theme-toggle-button"
        type="text"
        shape="circle"
        icon={themeMode === 'dark' ? <SunOutlined /> : <MoonOutlined />}
        aria-label={label}
        onClick={onToggleTheme}
      />
    </Tooltip>
  )
}

function PluginView({
  loaded,
  onBack,
  themeMode,
  onToggleTheme,
}: {
  loaded: LoadedPluginRuntime
  onBack: () => void
  themeMode: PluginTheme
  onToggleTheme: () => void
}) {
  const { plugin, component: PluginComponent } = loaded

  useEffect(() => {
    const style = document.createElement('link')
    style.rel = 'stylesheet'
    style.href = pluginStyleUrl(plugin)
    document.head.appendChild(style)
    return () => style.remove()
  }, [plugin])

  return (
    <Layout className="plugin-page-shell">
      <div className="plugin-page-toolbar">
        <Button icon={<ArrowLeftOutlined />} onClick={onBack}>
          返回控制台
        </Button>
        <Text strong className="plugin-page-toolbar-title">
          {plugin.name}
        </Text>
        <ThemeToggleButton themeMode={themeMode} onToggleTheme={onToggleTheme} />
      </div>
      <div className="plugin-page-content">
        <PluginComponent />
      </div>
    </Layout>
  )
}

function ControlDashboard({
  themeMode,
  onToggleTheme,
}: {
  themeMode: PluginTheme
  onToggleTheme: () => void
}) {
  const { message } = AntApp.useApp()
  const token = new URLSearchParams(window.location.search).get('token') ?? ''
  const {
    status,
    state,
    plugins,
    refresh,
    disconnectCentral,
    activatePlugin,
    deactivatePlugin,
    deletePlugin,
    uploadPlugin,
    pluginConnection,
  } = useControlClient(token, themeMode)

  // PluginView only renders this runtime. Lifecycle is owned by the WebUI dashboard.
  const [loadedPlugin, setLoadedPlugin] = useState<LoadedPluginRuntime | null>(null)
  const [showPluginPage, setShowPluginPage] = useState(false)
  const [loadingPluginId, setLoadingPluginId] = useState<string | null>(null)
  const [runtimeError, setRuntimeError] = useState<{
    pluginId: string
    message: string
  } | null>(null)
  const [disconnecting, setDisconnecting] = useState(false)
  const [startingPluginId, setStartingPluginId] = useState<string | null>(null)
  const [stoppingPluginId, setStoppingPluginId] = useState<string | null>(null)
  const [deletingPluginId, setDeletingPluginId] = useState<string | null>(null)
  const [uploading, setUploading] = useState(false)
  const [importingFromUrl, setImportingFromUrl] = useState(false)
  const [pluginUrl, setPluginUrl] = useState('')
  const [uploadProgress, setUploadProgress] = useState(0)
  const [uploadStatus, setUploadStatus] = useState<InstallStatus>({ type: 'idle', message: '' })
  const loadedPluginRef = useRef<LoadedPluginRuntime | null>(null)
  const startingPluginIdRef = useRef<string | null>(null)
  const mountedRef = useRef(true)

  const connected = status === 'connected'
  const installBusy = uploading || importingFromUrl
  const hasSingleWebSession = state?.webUiSessionCount === 1
  const canChangeActivation =
    connected && hasSingleWebSession && startingPluginId === null && stoppingPluginId === null
  const activePlugin = plugins.find((plugin) => plugin.active) ?? null
  const inactivePlugins = activePlugin === null
    ? plugins
    : plugins.filter((plugin) => plugin.id !== activePlugin.id)

  const closeLoadedPlugin = useCallback(() => {
    const current = loadedPluginRef.current
    loadedPluginRef.current = null
    setLoadedPlugin(null)
    setShowPluginPage(false)
    if (current !== null) current.dispose()
  }, [])

  const replaceLoadedPlugin = useCallback((next: LoadedPluginRuntime) => {
    const previous = loadedPluginRef.current
    loadedPluginRef.current = next
    setLoadedPlugin(next)
    if (previous !== null && previous !== next) previous.dispose()
  }, [])

  useEffect(() => {
    mountedRef.current = true
    return () => {
      mountedRef.current = false
      const current = loadedPluginRef.current
      loadedPluginRef.current = null
      if (current !== null) current.dispose()
    }
  }, [])

  useEffect(() => {
    if (status !== 'connected') return
    if (activePlugin === null) {
      if (loadedPluginRef.current !== null) closeLoadedPlugin()
      return
    }
    if (startingPluginId !== null) return
    if (runtimeError?.pluginId === activePlugin.id) return
    if (activePlugin.compatible === false) {
      // oxlint-disable-next-line react/set-state-in-effect
      closeLoadedPlugin()
      return
    }
    const current = loadedPluginRef.current
    if (
      current?.plugin.id === activePlugin.id &&
      current.plugin.version === activePlugin.version &&
      current.plugin.runtime.entry === activePlugin.runtime.entry
    ) {
      return
    }

    if (current !== null) closeLoadedPlugin()
    let cancelled = false
    // The plugin module is loaded asynchronously; this drives the list status.
    // oxlint-disable-next-line react/set-state-in-effect
    setLoadingPluginId(activePlugin.id)
    void loadPluginRuntime(activePlugin, pluginConnection)
      .then((candidate) => {
        if (cancelled || !mountedRef.current) {
          candidate.dispose()
          return
        }
        activatePluginRuntime(candidate)
        replaceLoadedPlugin({ ...candidate, plugin: activePlugin })
        setRuntimeError(null)
      })
      .catch((error) => {
        if (cancelled) return
        setRuntimeError({
          pluginId: activePlugin.id,
          message: errorMessage(error),
        })
      })
      .finally(() => {
        setLoadingPluginId((currentId) => (currentId === activePlugin.id ? null : currentId))
      })

    return () => {
      cancelled = true
    }
  }, [
    activePlugin,
    closeLoadedPlugin,
    pluginConnection,
    replaceLoadedPlugin,
    runtimeError,
    startingPluginId,
    status,
  ])

  const handleDisconnect = async () => {
    setDisconnecting(true)
    try {
      await disconnectCentral()
      message.success('已请求断开 Central')
    } catch (error) {
      message.error(`断开失败：${errorMessage(error)}`)
    } finally {
      setDisconnecting(false)
    }
  }

  const handleActivatePlugin = async (plugin: InstalledPlugin) => {
    if (!connected || plugin.active || startingPluginIdRef.current !== null) return
    if (!hasSingleWebSession) {
      message.error(
        `检测到 ${state?.webUiSessionCount ?? 0} 个 Web 控制会话。请关闭其他 WebUI 标签页，只保留当前页面后再激活插件`,
      )
      return
    }
    if (plugin.compatible === false) {
      message.error(plugin.compatibilityError || '插件与当前 WebUI 不兼容')
      return
    }
    startingPluginIdRef.current = plugin.id
    setStartingPluginId(plugin.id)
    setRuntimeError(null)
    let candidate: LoadedPluginRuntime | null = null
    const previous = loadedPluginRef.current
    if (previous !== null) closeLoadedPlugin()
    try {
      const nextPlugins = await activatePlugin(plugin.id)
      const active = nextPlugins.find((item) => item.id === plugin.id)
      if (active?.active !== true) {
        throw new Error('外设激活后插件未进入 active 状态')
      }
      candidate = await loadPluginRuntime({ ...plugin, ...active }, pluginConnection)
      if (!mountedRef.current) {
        candidate.dispose()
        return
      }
      activatePluginRuntime(candidate)
      replaceLoadedPlugin({ ...candidate, plugin: active })
      setShowPluginPage(false)
      message.success(`插件已激活：${plugin.name}`)
    } catch (error) {
      if (candidate !== null) candidate.dispose()
      await deactivatePlugin(plugin.id).catch(() => undefined)
      await refresh()
      message.error(`激活失败：${errorMessage(error)}`)
    } finally {
      startingPluginIdRef.current = null
      setStartingPluginId(null)
    }
  }

  const handleDeactivatePlugin = async (plugin: InstalledPlugin) => {
    if (!connected || !plugin.active || stoppingPluginId !== null || startingPluginId !== null) return
    setStoppingPluginId(plugin.id)
    try {
      await deactivatePlugin(plugin.id)
      if (loadedPluginRef.current?.plugin.id === plugin.id) {
        closeLoadedPlugin()
      }
      setRuntimeError(null)
      message.success(`插件已停用：${plugin.name}`)
    } catch (error) {
      await refresh()
      message.error(`停用失败：${errorMessage(error)}`)
    } finally {
      setStoppingPluginId(null)
    }
  }

  const handleDeletePlugin = async (plugin: InstalledPlugin) => {
    if (
      !connected ||
      deletingPluginId !== null ||
      startingPluginId !== null ||
      stoppingPluginId !== null
    ) {
      return
    }
    setDeletingPluginId(plugin.id)
    try {
      await deletePlugin(plugin.id)
      if (loadedPluginRef.current?.plugin.id === plugin.id) {
        closeLoadedPlugin()
      }
      setRuntimeError(null)
      message.success(`插件已删除：${plugin.name}`)
    } catch (error) {
      message.error(`删除失败：${errorMessage(error)}`)
    } finally {
      setDeletingPluginId(null)
    }
  }

  const handleOpenPlugin = (plugin: InstalledPlugin) => {
    const current = loadedPluginRef.current
    if (!plugin.active || plugin.compatible === false || current?.plugin.id !== plugin.id) return
    setShowPluginPage(true)
  }

  const beforeUpload: UploadProps['beforeUpload'] = (file) => {
    const lowerName = file.name.toLowerCase()
    if (!lowerName.endsWith('.zip')) {
      message.error('请选择 .zip 插件包')
      return Upload.LIST_IGNORE
    }
    if (file.size > MAX_PLUGIN_BYTES) {
      message.error('插件包不能超过 32 MB')
      return Upload.LIST_IGNORE
    }
    return true
  }

  const installPluginFile = useCallback(
    async (file: File) => {
      setUploading(true)
      setUploadProgress(0)
      setUploadStatus({
        type: 'uploading',
        message: `准备上传 ${file.name}（${formatBytes(file.size)}）`,
      })

      try {
        const result = await uploadPlugin(file, (percent) => {
          setUploadProgress(percent)
          setUploadStatus({
            type: 'uploading',
            message:
              percent >= 100
                ? '上传完成，正在校验并安装插件…'
                : `正在上传 ${file.name}（${percent}%）`,
          })
        })
        setUploadProgress(100)
        setUploadStatus({ type: 'idle', message: '' })
        return result
      } catch (error) {
        const text = errorMessage(error)
        setUploadStatus({ type: 'error', message: `上传失败：${text}` })
        throw new Error(text)
      } finally {
        setUploading(false)
      }
    },
    [uploadPlugin],
  )

  const announceInstallResult = useCallback(
    (result: Awaited<ReturnType<typeof uploadPlugin>>, fallbackName: string) => {
      if (result.plugin?.compatible === false) {
        message.warning(
          `${result.plugin.name} 已安装，但与当前 WebUI 不兼容：${
            result.plugin.compatibilityError || `需要 plugin-core ${result.plugin.runtime.pluginCoreVersion || '—'}`
          }`,
        )
      } else {
        message.success(`插件安装成功：${result.plugin?.name ?? fallbackName}`)
      }
    },
    [message],
  )

  const customUploadRequest: UploadProps['customRequest'] = async ({
    file,
    onError,
    onSuccess,
  }) => {
    if (!(file instanceof File)) {
      const error = new Error('无法读取插件文件')
      setUploadStatus({ type: 'error', message: error.message })
      onError?.(error)
      return
    }

    try {
      const result = await installPluginFile(file)
      announceInstallResult(result, file.name)
      onSuccess?.(result)
    } catch (error) {
      const text = errorMessage(error)
      message.error(`上传失败：${text}`)
      onError?.(new Error(text))
    }
  }

  const handleInstallFromUrl = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (!connected || installBusy) return

    const value = pluginUrl.trim()
    if (value.length === 0) {
      message.warning('请输入插件 URL')
      return
    }

    const sourceHost = (() => {
      try {
        return new URL(value).host
      } catch {
        return '远程地址'
      }
    })()

    setImportingFromUrl(true)
    setUploadStatus({
      type: 'downloading',
      message: `正在下载 ${sourceHost} 的插件包…`,
      percent: null,
    })

    try {
      const file = await downloadPluginPackageFromUrl(value, (receivedBytes, totalBytes) => {
        const percent =
          totalBytes !== null && totalBytes > 0
            ? Math.min(100, Math.floor((receivedBytes / totalBytes) * 100))
            : null
        setUploadStatus({
          type: 'downloading',
          message:
            percent === null
              ? `正在下载 ${sourceHost}（${formatBytes(receivedBytes)}）`
              : `正在下载 ${sourceHost}（${percent}%）`,
          percent,
        })
      })
      const result = await installPluginFile(file)
      announceInstallResult(result, file.name)
      setPluginUrl('')
    } catch (error) {
      const text = errorMessage(error)
      setUploadStatus({ type: 'error', message: `从 URL 安装失败：${text}` })
      message.error(`从 URL 安装失败：${text}`)
    } finally {
      setImportingFromUrl(false)
    }
  }

  const renderPlugin = (plugin: InstalledPlugin) => (
    <PluginListItem
      key={plugin.id}
      plugin={plugin}
      canOpen={plugin.active && plugin.compatible !== false && loadedPlugin?.plugin.id === plugin.id}
      loading={loadingPluginId === plugin.id || startingPluginId === plugin.id}
      canChangeActivation={canChangeActivation}
      activationPending={startingPluginId === plugin.id || stoppingPluginId === plugin.id}
      canDelete={canChangeActivation && deletingPluginId === null}
      deleting={deletingPluginId === plugin.id}
      onOpen={() => handleOpenPlugin(plugin)}
      onToggleActivation={() => void (plugin.active ? handleDeactivatePlugin(plugin) : handleActivatePlugin(plugin))}
      onDelete={() => void handleDeletePlugin(plugin)}
    />
  )

  const peripheral = connected ? state : null
  const diagnostics = peripheral && [
    { label: '外设名称', value: peripheral.peripheralName || '—' },
    { label: '外设 ID', value: peripheral.peripheralId || '—' },
    { label: '外设版本', value: peripheral.peripheralVersion || '—' },
    { label: 'GATT', value: peripheral.gattTableReady ? '已就绪' : '未就绪' },
    { label: '已配对', value: peripheral.connectedBonded ? '是' : '否' },
    { label: 'MTU', value: peripheral.mtu },
    {
      label: 'Web 会话唯一性',
      value: peripheral.webUiSessionCount === 1
        ? '正常 · 1 个会话'
        : `异常 · ${peripheral.webUiSessionCount} 个会话`,
    },
    { label: '订阅特征数', value: peripheral.subscribedCharacteristics },
    { label: '通知 / 写入帧数', value: `${peripheral.framesSent} / ${peripheral.framesReceived}` },
  ]

  if (showPluginPage && loadedPlugin !== null) {
    return (
      <PluginView
        loaded={loadedPlugin}
        onBack={() => setShowPluginPage(false)}
        themeMode={themeMode}
        onToggleTheme={onToggleTheme}
      />
    )
  }

  return (
    <Layout className="app-shell">
      <header className="app-header">
        <div className="app-header-content">
          <div className="app-brand">
            <img src="./favicon.svg" alt="" width={40} height={40} />
            <span>BLE模拟</span>
          </div>
          <div className="app-header-actions">
            <div className={`control-connection control-connection--${status}`} role="status">
              <span className="status-dot" aria-hidden="true" />
              {CONNECTION_LABELS[status]}
            </div>
            <ThemeToggleButton themeMode={themeMode} onToggleTheme={onToggleTheme} />
          </div>
        </div>
      </header>

      <Content className="app-content">
        <div className="dashboard-grid">
          <section className="dashboard-panel plugin-panel" aria-labelledby="plugins-title">
            <div className="panel-heading">
              <h2 id="plugins-title">已安装插件</h2>
              {(state !== null || connected) && <span className="plugin-count">{plugins.length} 个</span>}
            </div>

            {activePlugin !== null && runtimeError?.pluginId === activePlugin.id && (
              <Alert
                className="panel-alert"
                type="error"
                showIcon
                title="插件运行时加载失败"
                description={runtimeError.message}
                action={
                  <Button size="small" onClick={() => setRuntimeError(null)}>
                    重试
                  </Button>
                }
              />
            )}

            {plugins.length === 0 ? (
              <div className="plugin-empty">
                <div className="panel-symbol" aria-hidden="true">
                  <ApiOutlined />
                </div>
                <p>{state !== null ? '尚未安装插件' : connected ? '正在读取插件列表' : '等待连接控制端'}</p>
                {state !== null && connected && <a href="#install-plugin">前往安装插件</a>}
              </div>
            ) : (
              <div className="plugin-list" role="list" aria-labelledby="plugins-title">
                {activePlugin && renderPlugin(activePlugin)}
                {inactivePlugins.length > 0 && (
                  <div className="plugin-list-scroll" tabIndex={0}>
                    {inactivePlugins.map(renderPlugin)}
                  </div>
                )}
              </div>
            )}
          </section>

          <div className="dashboard-side">
            <section className="dashboard-panel" aria-labelledby="peripheral-title">
              <div className="panel-heading">
                <h2 id="peripheral-title">外设状态</h2>
              </div>
              <dl className="status-list">
                <div>
                  <dt>运行</dt>
                  <dd className={peripheral?.running ? 'status-positive' : undefined}>
                    {peripheral ? (peripheral.running ? '运行中' : '已停止') : '—'}
                  </dd>
                </div>
                <div>
                  <dt>广播</dt>
                  <dd className={peripheral?.advertising ? 'status-positive' : undefined}>
                    {peripheral ? (peripheral.advertising ? '广播中' : '未广播') : '—'}
                  </dd>
                </div>
                <div>
                  <dt>Central</dt>
                  <dd className={peripheral?.connectedAddress ? 'status-address' : undefined}>
                    {peripheral ? (peripheral.connectedAddress ?? '未连接') : '—'}
                  </dd>
                </div>
              </dl>
              {peripheral?.connectedAddress && (
                <Button
                  className="disconnect-button"
                  icon={<DisconnectOutlined />}
                  loading={disconnecting}
                  onClick={() => void handleDisconnect()}
                >
                  断开 Central
                </Button>
              )}
              {peripheral && peripheral.webUiSessionCount !== 1 && (
                <Alert
                  className="panel-alert"
                  type="error"
                  showIcon
                  title="检测到多个 Web 控制会话"
                  description={`当前有 ${peripheral.webUiSessionCount} 个页面同时连接。请关闭其他 WebUI 标签页，或重启模拟器，只保留一个页面后再开启断点。多会话可能导致旧页面同时响应 Central。`}
                />
              )}
              {peripheral?.lastError && (
                <Alert
                  className="panel-alert"
                  type="error"
                  showIcon
                  title="外设错误"
                  description={peripheral.lastError}
                />
              )}
              {diagnostics && (
                <details className="peripheral-details">
                  <summary>调试信息</summary>
                  <dl className="status-list diagnostics-list">
                    {diagnostics.map(({ label, value }) => (
                      <div key={label}>
                        <dt>{label}</dt>
                        <dd>{value}</dd>
                      </div>
                    ))}
                  </dl>
                </details>
              )}
            </section>

            <section id="install-plugin" className="dashboard-panel" aria-labelledby="upload-title">
              <div className="panel-heading">
                <h2 id="upload-title">安装插件</h2>
              </div>
              <Dragger
                aria-label="选择 ZIP 插件包"
                accept=".zip"
                multiple={false}
                maxCount={1}
                showUploadList={false}
                disabled={!connected || installBusy}
                beforeUpload={beforeUpload}
                customRequest={customUploadRequest}
                className="upload-dropzone"
              >
                <div className="panel-symbol" aria-hidden="true">
                  <UploadOutlined />
                </div>
                <p className="upload-title">
                  {installBusy ? '正在安装插件' : connected ? '选择文件或拖到这里' : '连接控制端后可安装'}
                </p>
                <p className="upload-hint">ZIP 格式，最大 32 MB</p>
              </Dragger>
              <form className="plugin-url-form" onSubmit={handleInstallFromUrl}>
                <Input
                  aria-label="插件包 URL"
                  prefix={<LinkOutlined aria-hidden="true" />}
                  placeholder="https://example.com/plugin.zip"
                  value={pluginUrl}
                  onChange={(event) => setPluginUrl(event.target.value)}
                  disabled={!connected || installBusy}
                  allowClear
                />
                <Button
                  type="primary"
                  htmlType="submit"
                  icon={<DownloadOutlined />}
                  loading={importingFromUrl}
                  disabled={!connected || installBusy || pluginUrl.trim().length === 0}
                >
                  从 URL 安装
                </Button>
              </form>
              {(uploadStatus.type === 'downloading' || uploadStatus.type === 'uploading') && (
                <div className="upload-progress" role="status">
                  <Flex justify="space-between" align="center" gap={12}>
                    <Text>{uploadStatus.message}</Text>
                    {uploadStatus.type === 'uploading' && <Text>{uploadProgress}%</Text>}
                    {uploadStatus.type === 'downloading' && uploadStatus.percent !== null && (
                      <Text>{uploadStatus.percent}%</Text>
                    )}
                  </Flex>
                  <Progress
                    percent={
                      uploadStatus.type === 'uploading'
                        ? uploadProgress
                        : (uploadStatus.percent ?? 0)
                    }
                    status="active"
                    showInfo={false}
                  />
                </div>
              )}
              {uploadStatus.type === 'error' && (
                <Alert className="panel-alert" type="error" showIcon title={uploadStatus.message} />
              )}
              <p className="upload-note">
                <SafetyCertificateOutlined aria-hidden="true" />
                仅安装可信来源的插件包
              </p>
              {peripheral?.pluginCoreVersion && (
                <p className="sdk-version">
                  plugin-core v{peripheral.pluginCoreVersion}
                  {peripheral.minimumPluginCoreVersion && ` · 最低支持 v${peripheral.minimumPluginCoreVersion}`}
                </p>
              )}
            </section>
          </div>
        </div>
      </Content>
    </Layout>
  )
}

function App() {
  const [themeMode, setThemeMode] = useState<PluginTheme>(INITIAL_THEME)
  const antdTheme = useMemo(() => createAppTheme(themeMode), [themeMode])
  const toggleTheme = useCallback(() => {
    setThemeMode((current) => (current === 'dark' ? 'light' : 'dark'))
  }, [])

  useEffect(() => {
    applyThemeMode(themeMode)
    persistThemeMode(themeMode)
  }, [themeMode])

  return (
    <ConfigProvider locale={zhCN} theme={antdTheme}>
      <AntApp>
        <ControlDashboard themeMode={themeMode} onToggleTheme={toggleTheme} />
      </AntApp>
    </ConfigProvider>
  )
}

export default App
