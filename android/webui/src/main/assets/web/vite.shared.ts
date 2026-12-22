/**
 * Runtime dependencies shared by the control console and future plugin UIs.
 *
 * Keep these groups stable so plugin builds can reuse the same chunk layout and
 * avoid shipping duplicate React/Ant Design runtimes.
 */
export const SHARED_DEPENDENCY_GROUPS = [
  {
    name: 'vendor-react',
    test: /node_modules[\\/](?:react|react-dom|react-is|scheduler|use-sync-external-store)[\\/]/,
    priority: 30,
    minSize: 0,
  },
  {
    name: 'vendor-antd',
    test: /node_modules[\\/](?:antd|@ant-design|@rc-component|rc-[^\\/]+)[\\/]/,
    priority: 20,
    minSize: 0,
  },
  {
    name: 'vendor-misc',
    test: /node_modules[\\/]/,
    priority: 10,
    minSize: 0,
  },
]

export const SHARED_CHUNK_PREFIX = 'vendor-'
export const BUNDLER_RUNTIME_CHUNK = 'rolldown-runtime'
export const SHARED_PLUGIN_ENTRY_PREFIX = 'shared/'

export function isSharedRuntimeChunk(name: string): boolean {
  return name === BUNDLER_RUNTIME_CHUNK || name.startsWith(SHARED_CHUNK_PREFIX)
}

export function isSharedPluginEntry(name: string): boolean {
  return name.startsWith(SHARED_PLUGIN_ENTRY_PREFIX)
}

export function isSharedRuntimeAsset(names: string[]): boolean {
  return names.some(
    (name) => name.startsWith(SHARED_CHUNK_PREFIX) || name.startsWith(`_${SHARED_CHUNK_PREFIX}`),
  )
}
