import type {
  CommitPluginResponse,
  ControlEvent,
  LogLevel,
  ResponseEnvelope,
  StateResponse,
  PluginsResponse,
  ConnectionStatus,
  InstalledPlugin,
  PeripheralState,
} from '../types'

interface PendingRequest {
  resolve: (value: ResponseEnvelope) => void
  reject: (reason: Error) => void
  timer: ReturnType<typeof setTimeout>
}

interface ControlClientHandlers {
  onStatus: (status: ConnectionStatus) => void
  onLog: (message: string, level?: LogLevel) => void
  onConnected: () => void
  onEvent: (event: ControlEvent) => void
}

const SOCKET_PATH = '/control'
const SOCKET_PROTOCOL = 'ble-peripheral.v1'
const REQUEST_TIMEOUT_MS = 15_000
const RECONNECT_DELAY_MS = 2_000
const HEARTBEAT_INTERVAL_MS = 15_000
const UPLOAD_CHUNK_BYTES = 64 * 1024
const UPLOAD_BUFFER_HIGH_WATER_MARK = 1024 * 1024
export const MAX_PLUGIN_BYTES = 32 * 1024 * 1024

function createRequestId(): string {
  if (typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID()
  }

  const bytes = new Uint8Array(16)
  crypto.getRandomValues(bytes)
  bytes[6] = (bytes[6] & 0x0f) | 0x40
  bytes[8] = (bytes[8] & 0x3f) | 0x80
  const hex = Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('')
  return [
    hex.slice(0, 8),
    hex.slice(8, 12),
    hex.slice(12, 16),
    hex.slice(16, 20),
    hex.slice(20),
  ].join('-')
}

function delay(milliseconds: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, milliseconds))
}

export class ControlClient {
  private readonly token: string
  private readonly handlers: ControlClientHandlers
  private readonly pending = new Map<string, PendingRequest>()
  private socket: WebSocket | null = null
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null
  private heartbeatTimer: ReturnType<typeof setInterval> | null = null
  private stopped = false

  constructor(token: string, handlers: ControlClientHandlers) {
    this.token = token
    this.handlers = handlers
  }

  get connected(): boolean {
    return this.socket?.readyState === WebSocket.OPEN
  }

  start(): void {
    this.stopped = false
    this.connect()
  }

  close(): void {
    this.stopped = true
    this.clearTimers()
    const socket = this.socket
    this.socket = null
    if (socket) {
      socket.close()
    }
    this.rejectPending('控制台已关闭')
  }

  async request<T extends ResponseEnvelope>(
    type: string,
    fields: Record<string, unknown> = {},
    timeoutMs = REQUEST_TIMEOUT_MS,
  ): Promise<T> {
    const socket = this.socket
    if (!socket || socket.readyState !== WebSocket.OPEN) {
      throw new Error('WebSocket 未连接')
    }

    const requestId = createRequestId()
    const message = { type, requestId, ...fields }

    return new Promise<T>((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pending.delete(requestId)
        reject(new Error(`${type} 请求超时`))
      }, timeoutMs)

      this.pending.set(requestId, {
        resolve: (response) => resolve(response as T),
        reject,
        timer,
      })

      try {
        socket.send(JSON.stringify(message))
      } catch (error) {
        clearTimeout(timer)
        this.pending.delete(requestId)
        reject(error instanceof Error ? error : new Error(String(error)))
      }
    })
  }

  async refresh(): Promise<{ state: PeripheralState; plugins: InstalledPlugin[] }> {
    const [stateResponse, pluginsResponse] = await Promise.all([
      this.request<StateResponse>('get_state'),
      this.request<PluginsResponse>('list_plugins'),
    ])
    return {
      state: stateResponse.state,
      plugins: pluginsResponse.plugins ?? [],
    }
  }

  async uploadPackage(
    file: File,
    onProgress: (percent: number) => void,
  ): Promise<CommitPluginResponse> {
    if (!this.connected) {
      throw new Error('WebSocket 未连接')
    }
    if (file.size <= 0) {
      throw new Error('插件包为空')
    }
    if (file.size > MAX_PLUGIN_BYTES) {
      throw new Error('插件包不能超过 32 MB')
    }

    const bytes = await file.arrayBuffer()
    const uploadId = createRequestId()
    await this.request('plugin_begin', {
      uploadId,
      size: bytes.byteLength,
      fileName: file.name,
    })

    for (let offset = 0; offset < bytes.byteLength; offset += UPLOAD_CHUNK_BYTES) {
      while ((this.socket?.bufferedAmount ?? 0) > UPLOAD_BUFFER_HIGH_WATER_MARK) {
        await delay(20)
        if (!this.connected) {
          throw new Error('上传过程中 WebSocket 已断开')
        }
      }
      if (!this.socket) {
        throw new Error('上传过程中 WebSocket 已断开')
      }
      const end = Math.min(offset + UPLOAD_CHUNK_BYTES, bytes.byteLength)
      this.socket.send(bytes.slice(offset, end))
      onProgress(Math.round((end / bytes.byteLength) * 100))
    }

    return this.request<CommitPluginResponse>(
      'plugin_commit',
      { uploadId, size: bytes.byteLength },
      30_000,
    )
  }

  private connect(): void {
    this.clearReconnectTimer()
    this.handlers.onStatus('connecting')
    this.handlers.onLog('正在连接 WebSocket 控制通道')

    const scheme = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
    const url = new URL(`${scheme}//${window.location.host}${SOCKET_PATH}`)
    if (this.token) url.searchParams.set('token', this.token)

    let socket: WebSocket
    try {
      socket = new WebSocket(url, SOCKET_PROTOCOL)
    } catch (error) {
      this.handlers.onLog(
        `无法创建 WebSocket：${error instanceof Error ? error.message : String(error)}`,
        'error',
      )
      this.scheduleReconnect()
      return
    }

    socket.binaryType = 'arraybuffer'
    this.socket = socket

    socket.onopen = () => {
      if (this.socket !== socket || this.stopped) return
      this.handlers.onStatus('connected')
      this.handlers.onLog('WebSocket 已连接', 'success')
      this.startHeartbeat()
      this.handlers.onConnected()
    }

    socket.onmessage = (event) => {
      if (this.socket !== socket || this.stopped) return
      this.handleMessage(event.data)
    }

    socket.onerror = () => {
      if (this.socket !== socket || this.stopped) return
      this.handlers.onLog('WebSocket 连接错误', 'warning')
    }

    socket.onclose = (event) => {
      if (this.socket !== socket) return
      this.socket = null
      this.stopHeartbeat()
      this.rejectPending('WebSocket 已断开')
      if (this.stopped) return
      this.handlers.onStatus('reconnecting')
      this.handlers.onLog(
        `WebSocket 已断开（code=${event.code}, reason=${event.reason || '-'}）, 2 秒后重连`,
        'warning',
      )
      this.scheduleReconnect()
    }
  }

  private handleMessage(data: unknown): void {
    if (typeof data !== 'string') {
      const bytes = data instanceof ArrayBuffer ? data.byteLength : '未知'
      this.handlers.onLog(`收到二进制帧：${bytes} 字节`, 'info')
      return
    }

    let message: Record<string, unknown>
    try {
      message = JSON.parse(data) as Record<string, unknown>
    } catch (error) {
      this.handlers.onLog(
        `收到无效 JSON：${error instanceof Error ? error.message : String(error)}`,
        'error',
      )
      return
    }

    if (message.type === 'event') {
      this.handlers.onEvent(message as unknown as ControlEvent)
      return
    }

    const requestId = typeof message.requestId === 'string' ? message.requestId : ''
    const waiter = this.pending.get(requestId)
    if (!waiter) {
      this.handlers.onLog(`收到未关联的响应：${requestId || 'unknown'}`, 'warning')
      return
    }

    this.pending.delete(requestId)
    clearTimeout(waiter.timer)
    if (message.ok === false) {
      waiter.reject(new Error(typeof message.error === 'string' ? message.error : '请求失败'))
    } else {
      waiter.resolve(message as unknown as ResponseEnvelope)
    }
  }

  private startHeartbeat(): void {
    this.stopHeartbeat()
    this.heartbeatTimer = setInterval(() => {
      if (!this.connected) return
      void this.request('heartbeat', { timestamp: Date.now() }).catch(() => undefined)
    }, HEARTBEAT_INTERVAL_MS)
  }

  private scheduleReconnect(): void {
    if (this.stopped) return
    this.clearReconnectTimer()
    this.reconnectTimer = setTimeout(() => this.connect(), RECONNECT_DELAY_MS)
  }

  private clearTimers(): void {
    this.clearReconnectTimer()
    this.stopHeartbeat()
  }

  private clearReconnectTimer(): void {
    if (this.reconnectTimer !== null) {
      clearTimeout(this.reconnectTimer)
      this.reconnectTimer = null
    }
  }

  private stopHeartbeat(): void {
    if (this.heartbeatTimer !== null) {
      clearInterval(this.heartbeatTimer)
      this.heartbeatTimer = null
    }
  }

  private rejectPending(message: string): void {
    this.pending.forEach((waiter) => {
      clearTimeout(waiter.timer)
      waiter.reject(new Error(message))
    })
    this.pending.clear()
  }
}

export function errorMessage(error: unknown): string {
  return error instanceof Error ? error.message : String(error)
}

export function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}
