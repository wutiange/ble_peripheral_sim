import {
  applyPluginCommand,
  INITIAL_PLUGIN_STATE,
  type PluginState,
} from './model.js'

let state = INITIAL_PLUGIN_STATE
const listeners = new Set<() => void>()

export function getPluginState(): PluginState {
  return state
}

export function subscribePluginState(listener: () => void): () => void {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

export function dispatchPluginCommand(payload: unknown): PluginState | null {
  const next = applyPluginCommand(state, payload)
  if (next === null) return null
  state = next
  listeners.forEach((listener) => listener())
  return next
}

export function resetPluginState(): void {
  state = INITIAL_PLUGIN_STATE
  listeners.forEach((listener) => listener())
}
