export interface PluginState {
  readonly enabled: boolean
  readonly updates: number
}

export const INITIAL_PLUGIN_STATE: PluginState = {
  enabled: false,
  updates: 0,
}

/** Replace this sample contract with the real command/state model. */
export function applyPluginCommand(
  state: PluginState,
  payload: unknown,
): PluginState | null {
  if (!isRecord(payload) || typeof payload.enabled !== 'boolean') return null
  return {
    enabled: payload.enabled,
    updates: state.updates + 1,
  }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}
