const sharedModules = /^(?:@ble-peripheral\/plugin-core(?:\/.*)?|react(?:-dom)?(?:\/.*)?)$/;

export default {
  base: './',
  build: {
    outDir: 'dist',
    emptyOutDir: true,
    lib: {
      entry: 'src/plugin-entry.tsx',
      formats: ['es'],
      fileName: () => 'plugin.js',
      cssFileName: 'plugin',
    },
    rollupOptions: {
      external: (id) => sharedModules.test(id),
    },
  },
}
