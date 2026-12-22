import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import type {
  PluginClientConnection,
  PluginControlState,
  PluginTheme,
} from '@ble-peripheral/plugin-core'
import { ControlClient, errorMessage } from './controlClient'
import type {
  ConnectionStatus,
  ControlEvent,
  InstalledPlugin,
  LogLevel,
  PeripheralState,
  PluginsResponse,
} from '../types'

function writeControlLog(message: string, level: LogLevel = 'info'): void {
  const formatted = `[BLE][${level}] ${message}`
  if (level === 'error') {
    console.error(formatted)
  } else if (level === 'warning') {
    console.warn(formatted)
  } else {
    console.info(formatted)
  }
}

export function useControlClient(token: string, themeMode: PluginTheme) {
  const [status, setStatus] = useState<ConnectionStatus>('connecting')
  const [state, setState] = useState<PeripheralState | null>(null)
  const [plugins, setPlugins] = useState<InstalledPlugin[]>([])
  const clientRef = useRef<ControlClient | null>(null)
  const statusRef = useRef<ConnectionStatus>('connecting')
  const themeRef = useRef<PluginTheme>(themeMode)
  const eventListeners = useRef(new Set<(event: Record<string, unknown>) => void>())
  const controlStateListeners = useRef(new Set<(state: PluginControlState) => void>())
  const themeListeners = useRef(new Set<(theme: PluginTheme) => void>())

  const updateStatus = useCallback((next: ConnectionStatus) => {
    statusRef.current = next
    setStatus(next)
    const pluginState = toPluginControlState(next)
    controlStateListeners.current.forEach((listener) => listener(pluginState))
  }, [])

  const subscribeEvents = useCallback(
    (listener: (event: Record<string, unknown>) => void) => {
      eventListeners.current.add(listener)
      return () => eventListeners.current.delete(listener)
    },
    [],
  )

  const subscribeControlState = useCallback(
    (listener: (state: PluginControlState) => void) => {
      controlStateListeners.current.add(listener)
      return () => controlStateListeners.current.delete(listener)
    },
    [],
  )

  const getControlState = useCallback(
    (): PluginControlState => toPluginControlState(statusRef.current),
    [],
  )

  const getTheme = useCallback((): PluginTheme => themeRef.current, [])

  const subscribeTheme = useCallback((listener: (theme: PluginTheme) => void) => {
    themeListeners.current.add(listener)
    return () => themeListeners.current.delete(listener)
  }, [])

  useEffect(() => {
    themeRef.current = themeMode
    themeListeners.current.forEach((listener) => listener(themeMode))
  }, [themeMode])

  const pluginRequest = useCallback(
    async (
      type: string,
      fields: Record<string, unknown> = {},
      timeoutMs?: number,
    ): Promise<Record<string, unknown>> => {
      const client = clientRef.current
      if (!client?.connected) throw new Error('WebSocket 未连接')
      return (await client.request(type, fields, timeoutMs)) as unknown as Record<string, unknown>
    },
    [],
  )

  const pluginConnection = useMemo<PluginClientConnection>(
    () => ({
      request: pluginRequest,
      subscribeEvents,
      getControlState,
      subscribeControlState,
      getTheme,
      subscribeTheme,
    }),
    [
      getControlState,
      getTheme,
      pluginRequest,
      subscribeControlState,
      subscribeTheme,
      subscribeEvents,
    ],
  )

  const refresh = useCallback(async () => {
    const client = clientRef.current
    if (!client?.connected) {
      writeControlLog('控制端未连接，无法刷新状态', 'warning')
      return null
    }

    try {
      const snapshot = await client.refresh()
      setState(snapshot.state)
      setPlugins(snapshot.plugins)
      writeControlLog('状态与插件列表已刷新', 'success')
      return snapshot
    } catch (error) {
      writeControlLog(`刷新失败：${errorMessage(error)}`, 'error')
      return null
    }
  }, [])

  useEffect(() => {
    const handleEvent = (event: ControlEvent) => {
      eventListeners.current.forEach((listener) => listener(event as unknown as Record<string, unknown>))
      if (event.event === 'state_changed' && event.state) {
        setState(event.state)
        return
      }
      if (event.event === 'plugins_changed' && Array.isArray(event.plugins)) {
        setPlugins(event.plugins)
      }
    }

    const client = new ControlClient(token, {
      onStatus: updateStatus,
      onLog: writeControlLog,
      onConnected: () => {
        void refresh()
      },
      onEvent: handleEvent,
    })
    clientRef.current = client
    client.start()

    return () => {
      client.close()
      clientRef.current = null
    }
  }, [refresh, token, updateStatus])

  const disconnectCentral = useCallback(async () => {
    const client = clientRef.current
    if (!client?.connected) throw new Error('WebSocket 未连接')
    await client.request('disconnect')
    writeControlLog('已请求断开 central', 'success')
  }, [])

  const activatePlugin = useCallback(
    async (pluginId: string) => {
      const client = clientRef.current
      if (!client?.connected) throw new Error('WebSocket 未连接')
      const response = await client.request<PluginsResponse>('activate_plugin', { pluginId })
      setPlugins(response.plugins ?? [])
      writeControlLog(`插件已激活：${pluginId}`, 'success')
      return response.plugins ?? []
    },
    [],
  )

  const deletePlugin = useCallback(
    async (pluginId: string) => {
      const client = clientRef.current
      if (!client?.connected) throw new Error('WebSocket 未连接')
      const response = await client.request<PluginsResponse>('delete_plugin', { pluginId })
      setPlugins(response.plugins ?? [])
      writeControlLog(`插件已删除：${pluginId}`, 'warning')
      return response.plugins ?? []
    },
    [],
  )

  const deactivatePlugin = useCallback(
    async (pluginId: string) => {
      const client = clientRef.current
      if (!client?.connected) throw new Error('WebSocket 未连接')
      const response = await client.request<PluginsResponse>('deactivate_plugin', { pluginId })
      setPlugins(response.plugins ?? [])
      writeControlLog(`插件已停用：${pluginId}`, 'warning')
      return response.plugins ?? []
    },
    [],
  )

  const uploadPlugin = useCallback(
    async (file: File, onProgress: (percent: number) => void) => {
      const client = clientRef.current
      if (!client?.connected) throw new Error('WebSocket 未连接')

      const response = await client.uploadPackage(file, onProgress)
      const nextPlugins = response.plugins ?? []
      setPlugins(nextPlugins)
      const installed = response.plugin
      writeControlLog(`插件安装成功：${installed?.id ?? file.name}`, 'success')
      return {
        plugin: installed,
        plugins: nextPlugins,
      }
    },
    [],
  )

  return {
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
  }
}

function toPluginControlState(status: ConnectionStatus): PluginControlState {
  if (status === 'connected') return 'connected'
  if (status === 'connecting' || status === 'reconnecting') return 'connecting'
  return 'disconnected'
}
