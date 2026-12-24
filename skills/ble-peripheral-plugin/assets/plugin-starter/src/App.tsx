import { useSyncExternalStore } from 'react'
import { getPluginContext } from '@ble-peripheral/plugin-core'
import { getPluginState, subscribePluginState } from './store.js'

export default function App() {
  const context = getPluginContext()
  const runtime = useSyncExternalStore(context.subscribe, context.getSnapshot)
  const state = useSyncExternalStore(subscribePluginState, getPluginState)

  return (
    <main className="ble-plugin" data-theme={runtime.theme}>
      <h1>Example BLE Plugin</h1>
      <p>Replace this starter page with the requested plugin UI and behavior.</p>
      <dl>
        <dt>Enabled</dt>
        <dd>{state.enabled ? 'yes' : 'no'}</dd>
        <dt>Updates</dt>
        <dd>{state.updates}</dd>
      </dl>
    </main>
  )
}
