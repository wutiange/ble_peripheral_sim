import {
  createPluginContext,
  installPluginContext,
  type PluginClientConnection,
  type PluginContext,
} from '@ble-peripheral/plugin-core'
import type { ComponentType } from 'react'
import type { InstalledPlugin } from '../types'

interface PluginFrontendModule {
  default: ComponentType
  initialize?: () => (() => void) | void
  dispose?: () => void
}

interface PluginEventGate {
  readonly connection: PluginClientConnection
  activate(): void
  close(): void
}

export interface LoadedPluginRuntime {
  plugin: InstalledPlugin
  component: ComponentType
  context: PluginContext
  gate: PluginEventGate
  dispose: () => void
}

const MAX_GATED_EVENTS = 256

function pluginEntryUrl(plugin: InstalledPlugin): URL {
  const url = new URL(pluginAssetUrl(plugin, plugin.runtime.entry))
  url.searchParams.set('v', plugin.version)
  return url
}

export function pluginAssetUrl(plugin: InstalledPlugin, assetPath: string): string {
  const encodedPath = assetPath
    .split('/')
    .map((segment) => encodeURIComponent(segment))
    .join('/')
  return new URL(
    `/plugins/${encodeURIComponent(plugin.id)}/${encodedPath}`,
    window.location.origin,
  ).toString()
}

export function pluginStyleUrl(plugin: InstalledPlugin): string {
  return new URL('./plugin.css', pluginEntryUrl(plugin)).toString()
}

/**
 * Buffer events after Android switches profiles and replay them once the
 * plugin has registered its listeners.
 */
function createPluginEventGate(source: PluginClientConnection): PluginEventGate {
  type GateMode = 'capture' | 'open' | 'closed'
  const listeners = new Set<(event: Record<string, unknown>) => void>()
  const pending: Record<string, unknown>[] = []
  let mode: GateMode = 'capture'

  const unsubscribeSource = source.subscribeEvents((event) => {
    if (mode === 'capture') {
      pending.push(event)
      if (pending.length > MAX_GATED_EVENTS) pending.shift()
      return
    }
    if (mode === 'open') {
      listeners.forEach((listener) => listener(event))
    }
  })

  const connection: PluginClientConnection = {
    request: (...args) => source.request(...args),
    subscribeEvents(listener) {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    getControlState: () => source.getControlState(),
    subscribeControlState: (listener) => source.subscribeControlState(listener),
    getTheme: () => source.getTheme(),
    subscribeTheme: (listener) => source.subscribeTheme(listener),
  }

  return {
    connection,
    activate() {
      if (mode === 'closed') return
      mode = 'open'
      const events = pending.splice(0)
      events.forEach((event) => listeners.forEach((listener) => listener(event)))
    },
    close() {
      if (mode === 'closed') return
      mode = 'closed'
      pending.length = 0
      unsubscribeSource()
      listeners.clear()
    },
  }
}

export async function loadPluginRuntime(
  plugin: InstalledPlugin,
  connection: PluginClientConnection,
): Promise<LoadedPluginRuntime> {
  const gate = createPluginEventGate(connection)
  const context = createPluginContext(gate.connection)
  const uninstallContext = installPluginContext(context)
  const release = () => {
    context.close()
    uninstallContext()
    gate.close()
  }
  try {
    const module = (await import(
      /* @vite-ignore */ pluginEntryUrl(plugin).toString()
    )) as PluginFrontendModule
    if (typeof module.default !== 'function') {
      throw new Error('插件入口缺少页面组件')
    }
    const initializedCleanup = module.initialize?.()
    if (initializedCleanup !== undefined && typeof initializedCleanup !== 'function') {
      throw new Error('插件 initialize 必须返回可选的清理函数')
    }
    return {
      plugin,
      component: module.default,
      context,
      gate,
      dispose: () => {
        try {
          initializedCleanup?.()
          module.dispose?.()
        } finally {
          release()
        }
      },
    }
  } catch (error) {
    release()
    throw error
  }
}

export function activatePluginRuntime(loaded: LoadedPluginRuntime): void {
  loaded.gate.activate()
  void loaded.context.refreshBleState()
}
