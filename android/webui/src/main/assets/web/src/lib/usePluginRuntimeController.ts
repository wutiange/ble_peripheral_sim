import { useCallback, useEffect, useRef, useState } from 'react'
import type { PluginClientConnection } from '@ble-peripheral/plugin-core'
import type { ConnectionStatus, InstalledPlugin, PeripheralState } from '../types'
import { errorMessage } from './controlClient'
import {
  activatePluginRuntime,
  loadPluginRuntime,
  type LoadedPluginRuntime,
} from './pluginRuntime'

interface RuntimeNotifier {
  success(content: string): void
  error(content: string): void
}

interface UsePluginRuntimeControllerArgs {
  status: ConnectionStatus
  state: PeripheralState | null
  plugins: InstalledPlugin[]
  pluginConnection: PluginClientConnection
  refresh: () => Promise<unknown>
  activatePlugin: (pluginId: string) => Promise<InstalledPlugin[]>
  deactivatePlugin: (pluginId: string) => Promise<InstalledPlugin[]>
  deletePlugin: (pluginId: string) => Promise<InstalledPlugin[]>
  notifier: RuntimeNotifier
}

export function usePluginRuntimeController({
  status,
  state,
  plugins,
  pluginConnection,
  refresh,
  activatePlugin,
  deactivatePlugin,
  deletePlugin,
  notifier,
}: UsePluginRuntimeControllerArgs) {
  const [loadedPlugin, setLoadedPlugin] = useState<LoadedPluginRuntime | null>(null)
  const [showPluginPage, setShowPluginPage] = useState(false)
  const [loadingPluginId, setLoadingPluginId] = useState<string | null>(null)
  const [runtimeError, setRuntimeError] = useState<{
    pluginId: string
    message: string
  } | null>(null)
  const [startingPluginId, setStartingPluginId] = useState<string | null>(null)
  const [stoppingPluginId, setStoppingPluginId] = useState<string | null>(null)
  const [deletingPluginId, setDeletingPluginId] = useState<string | null>(null)
  const loadedPluginRef = useRef<LoadedPluginRuntime | null>(null)
  const startingPluginIdRef = useRef<string | null>(null)
  const mountedRef = useRef(true)

  const connected = status === 'connected'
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

  const dismissRuntimeError = useCallback(() => setRuntimeError(null), [])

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

  const handleActivatePlugin = async (plugin: InstalledPlugin) => {
    if (!connected || plugin.active || startingPluginIdRef.current !== null) return
    if (!hasSingleWebSession) {
      notifier.error(
        `检测到 ${state?.webUiSessionCount ?? 0} 个 Web 控制会话。请关闭其他 WebUI 标签页，只保留当前页面后再激活插件`,
      )
      return
    }
    if (plugin.compatible === false) {
      notifier.error(plugin.compatibilityError || '插件与当前 WebUI 不兼容')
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
      notifier.success(`插件已激活：${plugin.name}`)
    } catch (error) {
      if (candidate !== null) candidate.dispose()
      await deactivatePlugin(plugin.id).catch(() => undefined)
      await refresh()
      notifier.error(`激活失败：${errorMessage(error)}`)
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
      notifier.success(`插件已停用：${plugin.name}`)
    } catch (error) {
      await refresh()
      notifier.error(`停用失败：${errorMessage(error)}`)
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
      notifier.success(`插件已删除：${plugin.name}`)
    } catch (error) {
      notifier.error(`删除失败：${errorMessage(error)}`)
    } finally {
      setDeletingPluginId(null)
    }
  }

  const handleOpenPlugin = (plugin: InstalledPlugin) => {
    const current = loadedPluginRef.current
    if (!plugin.active || plugin.compatible === false || current?.plugin.id !== plugin.id) return
    setShowPluginPage(true)
  }

  return {
    activePlugin,
    inactivePlugins,
    loadedPlugin,
    showPluginPage,
    setShowPluginPage,
    runtimeError,
    dismissRuntimeError,
    loadingPluginId,
    startingPluginId,
    stoppingPluginId,
    deletingPluginId,
    canChangeActivation,
    handleActivatePlugin,
    handleDeactivatePlugin,
    handleDeletePlugin,
    handleOpenPlugin,
  }
}
