import { ref, watch } from 'vue'
import { night } from '../src/theme'
import { problem } from '../src/utils'

declare global {
  interface Window { patientBack?: () => boolean }
}

// One port is handed to the packaged top-level page by Android. No global Java object.
let port: MessagePort | undefined
export const nativeReady = ref(false)
export function sendNative(command: string) {
  if (port) port.postMessage(command)
  else problem(new Error('系统服务还未就绪，请稍后重试。'))
}

const theme = () => port?.postMessage(night.value ? 'dark' : 'light')
watch(night, theme)
window.addEventListener('message', e => {
  if (window.top !== window || port || e.data !== 'dr-patient-v1' || e.ports.length !== 1) return
  port = e.ports[0]
  document.documentElement.classList.add('native-files')
  nativeReady.value = true
  theme()
})

// Report, appointment and demo-image links point to local Blobs, never to remote files.
// Start the read before the caller revokes its object URL.
document.addEventListener('click', async e => {
  const a = e.target instanceof Element ? e.target.closest('a[download]') : null
  if (!port || !(a instanceof HTMLAnchorElement) || !a.href.startsWith('blob:')) return
  e.preventDefault()
  const ext = a.download.split('.').pop()
  try {
    if (ext !== 'pdf' && ext !== 'ics' && ext !== 'svg') throw new Error()
    const file = await (await fetch(a.href)).blob()
    if (!file.size || file.size > 10 * 1024 * 1024) throw new Error()
    const data = await new Promise<string>((resolve, reject) => {
      const reader = new FileReader()
      reader.onload = () => resolve(String(reader.result).split(',')[1] || '')
      reader.onerror = reject
      reader.readAsDataURL(file)
    })
    sendNative('file:' + ext + ':' + data)
  } catch {
    problem(new Error('文件生成失败，请重新打开这条记录后重试。'))
  }
}, true)
