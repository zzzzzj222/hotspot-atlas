import { defineConfig } from 'vite'
import { readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue(), {
    // MapLibre 的 dist/package.json 缺少版本，沿用原组件的许可修正。
    name: 'geo-license',
    writeBundle({dir}) {
      const meta = JSON.parse(readFileSync('node_modules/maplibre-gl/package.json','utf8'))
      const file = join(dir, 'THIRD_PARTY.md')
      const notices = readFileSync(file,'utf8')
      writeFileSync(file, notices.replace('## maplibre-gl - 0.0.0', '## maplibre-gl - '+meta.version+' ('+meta.license+')'))
    }
  }],
  server: { host: '127.0.0.1', proxy: { '/api': { target: 'http://127.0.0.1:5188', changeOrigin: true } } },
  build: { target: 'es2022', license: { fileName: 'THIRD_PARTY.md' } }
})
