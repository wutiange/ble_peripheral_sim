export type ConnectionStatus =
  | 'connecting'
  | 'connected'
  | 'disconnected'
  | 'reconnecting'

export type LogLevel = 'info' | 'success' | 'warning' | 'error'

export interface PeripheralState {
  running: boolean
  advertising: boolean
  connectedAddress: string | null
  connectedBonded: boolean
  mtu: number
  subscribedCharacteristics: number
  gattTableReady: boolean
  peripheralId: string
  peripheralName: string
  peripheralVersion: string
  webUiVersion?: string
  pluginCoreVersion?: string
  minimumPluginCoreVersion?: string
  framesSent: number
  framesReceived: number
  lastError: string | null
  webUiUrl: string | null
  webUiSessionCount: number
}

export interface PluginConfigField {
  key: string
  type: string
  label: string
  default: string
}

export interface PluginRuntime {
  format: 'web'
  apiVersion: number
  pluginCoreVersion: string
  entry: string
}

export interface InstalledPlugin {
  schemaVersion: number
  id: string
  name: string
  version: string
  description: string
  icon?: string | null
  runtime: PluginRuntime
  configFields: PluginConfigField[]
  active: boolean
  compatible?: boolean
  compatibilityError?: string | null
}

export interface ResponseEnvelope {
  type: 'response'
  requestId: string
  ok: boolean
  error?: string
}

export interface StateResponse extends ResponseEnvelope {
  state: PeripheralState
}

export interface PluginsResponse extends ResponseEnvelope {
  plugins: InstalledPlugin[]
}

export interface CommitPluginResponse extends PluginsResponse {
  plugin: InstalledPlugin | null
}

export interface ControlEvent {
  type: 'event'
  event: string
  state?: PeripheralState
  plugins?: InstalledPlugin[]
  [key: string]: unknown
}
