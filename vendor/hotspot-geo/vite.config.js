import { readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  base: './',
  envDir: false,
  publicDir: false,
  plugins: [vue(), {
    name: 'standalone-example',
    generateBundle() {
      for (const name of ['index.html', 'LICENSE']) {
        this.emitFile({ type: 'asset', fileName: name, source: readFileSync(name, 'utf8') })
      }
    },
    writeBundle({ dir }) {
      // MapLibre's dist/package.json omits version and license. Use the installed package metadata.
      const { version, license } = JSON.parse(readFileSync('node_modules/maplibre-gl/package.json', 'utf8'))
      const file = join(dir, 'THIRD_PARTY.md')
      const notices = readFileSync(file, 'utf8')
      writeFileSync(file, notices.replace('## maplibre-gl - 0.0.0', '## maplibre-gl - ' + version + ' (' + license + ')'))
    }
  }],
  define: { 'process.env.NODE_ENV': JSON.stringify('production') },
  build: {
    target: 'es2022',
    license: { fileName: 'THIRD_PARTY.md' },
    lib: {
      entry: 'src/index.js',
      formats: ['es'],
      fileName: () => 'hotspot-geo.js',
      cssFileName: 'hotspot-geo'
    },
    cssCodeSplit: false
  }
})
