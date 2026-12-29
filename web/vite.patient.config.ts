import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import { fileURLToPath } from 'node:url'

const here = (path: string) => fileURLToPath(new URL(path, import.meta.url))

export default defineConfig(({ mode }) => {
  if (mode !== 'patient-app') throw new Error('请使用 --mode patient-app 构建患者客户端')
  return {
    root: here('./patient-app/'),
    publicDir: here('./public/'),
    plugins: [vue(), {
      name: 'patient-entry-check',
      generateBundle(_options, bundle) {
        for (const chunk of Object.values(bundle)) {
          if (chunk.type !== 'chunk') continue
          for (const id of Object.keys(chunk.modules)) {
            if (/\/(?:Shell|Screen|Staff|Encounter|OrderForm|OrderActions|MobilePayment|AssistantConfig|Queue|Governance|Pharmacy|ClinicalDesk|WorkBench)\.vue$/.test(id))
              this.error('患者客户端不能引入此模块 ' + id)
          }
        }
      },
    }],
    resolve: { alias: { '@': here('./src') } },
    server: { host: '127.0.0.1', proxy: process.env.HIS_API ? { '/api': process.env.HIS_API } : undefined },
    build: {
      target: 'chrome105',
      outDir: here('../android-patient/build/site/'),
      emptyOutDir: true,
      license: { fileName: 'third-party-licenses.txt' },
      chunkSizeWarningLimit: 800,
    },
  }
})
