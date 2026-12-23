import { MAX_PLUGIN_BYTES } from './controlClient'

const PLUGIN_DOWNLOAD_TIMEOUT_MS = 120_000

export type PluginDownloadProgress = (
  receivedBytes: number,
  totalBytes: number | null,
) => void

export function pluginUrlHost(value: string): string {
  try {
    return parsePluginUrl(value).host
  } catch {
    return '远程地址'
  }
}

export async function downloadPluginPackageFromUrl(
  value: string,
  onProgress?: PluginDownloadProgress,
): Promise<File> {
  const url = parsePluginUrl(value)
  const controller = new AbortController()
  const timeout = setTimeout(() => controller.abort(), PLUGIN_DOWNLOAD_TIMEOUT_MS)

  try {
    const response = await fetch(url, {
      cache: 'no-store',
      credentials: 'omit',
      redirect: 'follow',
      signal: controller.signal,
      headers: {
        Accept: 'application/zip, application/octet-stream, */*',
      },
    })
    if (!response.ok) {
      throw new Error(`下载失败（HTTP ${response.status}）`)
    }

    const totalBytes = parseContentLength(response.headers.get('content-length'))
    if (totalBytes !== null && totalBytes > MAX_PLUGIN_BYTES) {
      throw new Error('插件包不能超过 32 MB')
    }

    const bytes = await readResponseBytes(response, totalBytes, onProgress)
    if (bytes.byteLength === 0) {
      throw new Error('插件包为空')
    }

    return new File([bytes], pluginPackageName(url), { type: 'application/zip' })
  } catch (error) {
    if (controller.signal.aborted) {
      throw new Error('插件下载超时')
    }
    if (error instanceof TypeError) {
      throw new Error('无法下载插件包，请检查地址、网络或跨域访问限制')
    }
    throw error instanceof Error ? error : new Error(String(error))
  } finally {
    clearTimeout(timeout)
  }
}

function parsePluginUrl(value: string): URL {
  const trimmed = value.trim()
  if (trimmed.length === 0) {
    throw new Error('请输入插件 URL')
  }
  if (trimmed.length > 2048) {
    throw new Error('插件 URL 过长')
  }

  let url: URL
  try {
    url = new URL(trimmed)
  } catch {
    throw new Error('插件 URL 格式无效')
  }
  if (url.protocol !== 'https:' && url.protocol !== 'http:') {
    throw new Error('仅支持 HTTP 或 HTTPS 插件 URL')
  }
  if (url.username.length > 0 || url.password.length > 0) {
    throw new Error('插件 URL 不能包含用户名或密码')
  }
  return url
}

function parseContentLength(value: string | null): number | null {
  if (value === null) return null
  const length = Number(value)
  return Number.isSafeInteger(length) && length >= 0 ? length : null
}

async function readResponseBytes(
  response: Response,
  totalBytes: number | null,
  onProgress?: PluginDownloadProgress,
): Promise<Uint8Array<ArrayBuffer>> {
  const reader = response.body?.getReader()
  if (reader === undefined) {
    const bytes = new Uint8Array(await response.arrayBuffer())
    if (bytes.byteLength > MAX_PLUGIN_BYTES) {
      throw new Error('插件包不能超过 32 MB')
    }
    onProgress?.(bytes.byteLength, totalBytes ?? bytes.byteLength)
    return bytes
  }

  const chunks: Uint8Array[] = []
  let receivedBytes = 0
  try {
    while (true) {
      const { done, value } = await reader.read()
      if (done) break
      if (value.byteLength === 0) continue
      receivedBytes += value.byteLength
      if (receivedBytes > MAX_PLUGIN_BYTES) {
        await reader.cancel()
        throw new Error('插件包不能超过 32 MB')
      }
      chunks.push(value)
      onProgress?.(receivedBytes, totalBytes)
    }
  } finally {
    reader.releaseLock()
  }

  const bytes = new Uint8Array(receivedBytes)
  let offset = 0
  for (const chunk of chunks) {
    bytes.set(chunk, offset)
    offset += chunk.byteLength
  }
  return bytes
}

function pluginPackageName(url: URL): string {
  const rawName = url.pathname.split('/').filter(Boolean).at(-1) ?? ''
  let decodedName = rawName
  try {
    decodedName = decodeURIComponent(rawName)
  } catch {
    // Keep the raw segment when the URL contains malformed percent escapes.
  }
  const safeName = decodedName
    .replace(/[^A-Za-z0-9._-]+/g, '_')
    .replace(/^\.+/, '')
  return safeName.toLowerCase().endsWith('.zip') ? safeName : 'plugin-from-url.zip'
}
