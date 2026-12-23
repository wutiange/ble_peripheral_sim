import { useCallback, useState } from 'react'
import type { InstalledPlugin } from '../types'
import { errorMessage, formatBytes } from './controlClient'
import { downloadPluginPackageFromUrl, pluginUrlHost } from './pluginUrlImport'

export type PluginInstallStatus =
  | { type: 'idle'; message: '' }
  | { type: 'downloading'; message: string; percent: number | null }
  | {
      type: 'uploading'
      source: 'file' | 'url'
      message: string
      percent: number
    }
  | { type: 'error'; message: string }

export interface PluginInstallResult {
  plugin: InstalledPlugin | null
  plugins: InstalledPlugin[]
}

type UploadPlugin = (
  file: File,
  onProgress: (percent: number) => void,
) => Promise<PluginInstallResult>

interface InstallNotifier {
  warning(content: string): void
  success(content: string): void
  error(content: string): void
}

export function usePluginInstaller(
  uploadPlugin: UploadPlugin,
  notifier: InstallNotifier,
) {
  const [status, setStatus] = useState<PluginInstallStatus>({
    type: 'idle',
    message: '',
  })
  const [pluginUrl, setPluginUrl] = useState('')

  const busy = status.type === 'downloading' || status.type === 'uploading'

  const installFile = useCallback(
    async (file: File, source: 'file' | 'url' = 'file') => {
      setStatus({
        type: 'uploading',
        source,
        percent: 0,
        message: `准备上传 ${file.name}（${formatBytes(file.size)}）`,
      })

      try {
        const result = await uploadPlugin(file, (percent) => {
          setStatus({
            type: 'uploading',
            source,
            percent,
            message:
              percent >= 100
                ? '上传完成，正在校验并安装插件…'
                : `正在上传 ${file.name}（${percent}%）`,
          })
        })
        setStatus({ type: 'idle', message: '' })
        return result
      } catch (error) {
        const text = errorMessage(error)
        setStatus({ type: 'error', message: `上传失败：${text}` })
        throw new Error(text)
      }
    },
    [uploadPlugin],
  )

  const announceInstallResult = useCallback(
    (result: PluginInstallResult, fallbackName: string) => {
      if (result.plugin?.compatible === false) {
        notifier.warning(
          `${result.plugin.name} 已安装，但与当前 WebUI 不兼容：${
            result.plugin.compatibilityError || `需要 plugin-core ${result.plugin.runtime.pluginCoreVersion || '—'}`
          }`,
        )
      } else {
        notifier.success(`插件安装成功：${result.plugin?.name ?? fallbackName}`)
      }
    },
    [notifier],
  )

  const installFromUrl = useCallback(async () => {
    const value = pluginUrl.trim()
    if (value.length === 0) {
      notifier.warning('请输入插件 URL')
      return false
    }

    const sourceHost = pluginUrlHost(value)
    setStatus({
      type: 'downloading',
      message: `正在下载 ${sourceHost} 的插件包…`,
      percent: null,
    })

    try {
      const file = await downloadPluginPackageFromUrl(
        value,
        (receivedBytes, totalBytes) => {
          const percent =
            totalBytes !== null && totalBytes > 0
              ? Math.min(100, Math.floor((receivedBytes / totalBytes) * 100))
              : null
          setStatus({
            type: 'downloading',
            message:
              percent === null
                ? `正在下载 ${sourceHost}（${formatBytes(receivedBytes)}）`
                : `正在下载 ${sourceHost}（${percent}%）`,
            percent,
          })
        },
      )
      const result = await installFile(file, 'url')
      announceInstallResult(result, file.name)
      setPluginUrl('')
      return true
    } catch (error) {
      const text = errorMessage(error)
      setStatus({ type: 'error', message: `从 URL 安装失败：${text}` })
      notifier.error(`从 URL 安装失败：${text}`)
      return false
    }
  }, [announceInstallResult, installFile, notifier, pluginUrl])

  return {
    status,
    pluginUrl,
    setPluginUrl,
    busy,
    installFile,
    announceInstallResult,
    installFromUrl,
  }
}
