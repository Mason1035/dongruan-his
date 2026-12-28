import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import { fileURLToPath, URL } from 'node:url'

export default defineConfig({
  plugins: [vue()],
  resolve: { alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) } },
  server: { host: '127.0.0.1', proxy: { '/api': process.env.HIS_API || 'http://127.0.0.1:8092' } },
  build: { chunkSizeWarningLimit: 670, license: { fileName: 'third-party-licenses.txt' } },
})
