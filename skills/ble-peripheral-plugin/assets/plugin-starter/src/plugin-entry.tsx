import './styles.css'
import { gatt } from './generated/gatt.js'
import App from './App.js'
import { dispatchPluginCommand, resetPluginState } from './store.js'

export default App

export function initialize(): () => void {
  const decoder = new TextDecoder('utf-8', { fatal: true })
  const encoder = new TextEncoder()

  const unsubscribe = gatt.command.onWrite(({ value }) => {
    let payload: unknown
    try {
      payload = JSON.parse(decoder.decode(value))
    } catch {
      return
    }
    const next = dispatchPluginCommand(payload)
    if (next === null) return
    void gatt.state.notify(encoder.encode(JSON.stringify(next))).catch(() => undefined)
  })

  return () => {
    unsubscribe()
    gatt.close()
    resetPluginState()
  }
}

export function dispose(): void {
  gatt.close()
}
