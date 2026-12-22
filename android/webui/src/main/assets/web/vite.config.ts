import react, { reactCompilerPreset } from '@vitejs/plugin-react'
import babel from '@rolldown/plugin-babel'
import { readFileSync } from 'node:fs'
import { defineConfig, loadEnv } from 'vite'
import {
  isSharedPluginEntry,
  isSharedRuntimeAsset,
  isSharedRuntimeChunk,
  SHARED_DEPENDENCY_GROUPS,
} from './vite.shared.ts'

const webPackage = JSON.parse(
  readFileSync(new URL('./package.json', import.meta.url), 'utf8'),
) as { version: string }
const repositoryVersion = JSON.parse(
  readFileSync(new URL('../../../../../../version.json', import.meta.url), 'utf8'),
) as { version: string }

if (webPackage.version !== repositoryVersion.version) {
  throw new Error(
    `WebUI version ${webPackage.version} must match repository version ${repositoryVersion.version}`,
  )
}

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  const proxyTarget = env.BLE_PERIPHERAL_TARGET || 'http://127.0.0.1:43023'

  return {
    base: './',
    plugins: [react(), babel({ presets: [reactCompilerPreset()] })],
    server: {
      host: '127.0.0.1',
      proxy: {
        '/control': {
          target: proxyTarget,
          ws: true,
        },
      },
    },
    build: {
      outDir: 'dist',
      emptyOutDir: true,
      chunkSizeWarningLimit: 1000,
      rolldownOptions: {
        preserveEntrySignatures: 'strict',
        input: {
          index: 'index.html',
          'shared/plugin-core': 'src/shared/plugin-core.ts',
          'shared/react': 'src/shared/react.ts',
          'shared/react-dom': 'src/shared/react-dom.ts',
          'shared/react-dom-client': 'src/shared/react-dom-client.ts',
          'shared/jsx-runtime': 'src/shared/jsx-runtime.ts',
        },
        output: {
          entryFileNames: (chunk) =>
            isSharedPluginEntry(chunk.name) ? '[name].js' : 'assets/[name]-[hash].js',
          chunkFileNames: (chunk) =>
            isSharedRuntimeChunk(chunk.name) ? 'assets/[name].js' : 'assets/[name]-[hash].js',
          assetFileNames: (asset) =>
            isSharedRuntimeAsset(asset.names)
              ? 'assets/[name][extname]'
              : 'assets/[name]-[hash][extname]',
          codeSplitting: {
            groups: SHARED_DEPENDENCY_GROUPS,
          },
        },
      },
    },
  }
})
