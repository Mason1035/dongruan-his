<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'

const emit = defineEmits<{ scan: [value: string] }>()
type Detector = new (options: { formats: string[] }) => {
  detect: (frame: HTMLVideoElement) => Promise<{ rawValue: string }[]>
}
const Scanner = (window as Window & { BarcodeDetector?: Detector }).BarcodeDetector
const available = !!Scanner && !!navigator.mediaDevices?.getUserMedia
const view = ref<HTMLVideoElement>(),
  scanning = ref(false),
  hint = ref('')
let stream: MediaStream | undefined,
  timer = 0,
  version = 0
function stop() {
  ++version
  clearTimeout(timer)
  stream?.getTracks().forEach((track) => track.stop())
  stream = undefined
  if (view.value) view.value.srcObject = null
  scanning.value = false
}
async function start() {
  if (!Scanner || scanning.value) return
  const seq = ++version
  hint.value = ''
  scanning.value = true
  try {
    const detector = new Scanner({ formats: ['qr_code'] })
    const input = await navigator.mediaDevices.getUserMedia({
      video: { facingMode: 'environment' },
      audio: false,
    })
    if (seq !== version || !view.value) {
      input.getTracks().forEach((track) => track.stop())
      return
    }
    stream = input
    view.value.srcObject = input
    await view.value.play()
    const frame = async () => {
      if (seq !== version || !view.value) return
      try {
        const [match] = await detector.detect(view.value)
        if (seq !== version) return
        if (!match) {
          timer = window.setTimeout(frame, 210)
          return
        }
        stop()
        if (/^DRC-[A-Za-z0-9_-]{32}$/.test(match.rawValue)) emit('scan', match.rawValue)
        else hint.value = '未识别到电子就诊码，请核对后重试。'
      } catch {
        failed(seq)
      }
    }
    await frame()
  } catch {
    failed(seq)
  }
}
function failed(seq: number) {
  if (seq !== version) return
  stop()
  hint.value = '暂时无法使用摄像头，请粘贴电子码或改用卡号核验。'
}
onMounted(() => document.addEventListener('visibilitychange', stop))
onBeforeUnmount(() => {
  document.removeEventListener('visibilitychange', stop)
  stop()
})
</script>
<template>
  <div v-if="available" class="card-scanner">
    <video v-show="scanning" ref="view" muted playsinline aria-label="电子就诊码取景框" />
    <button type="button" class="link" @click="scanning ? stop() : start()">
      <I name="QrCode" />{{ scanning ? '停止扫码' : '打开摄像头扫码' }}
    </button>
    <p v-if="hint" role="status">{{ hint }}</p>
  </div>
</template>
<style scoped>
.card-scanner video {
  width: 100%;
  max-height: 230px;
  background: var(--paper);
  border-radius: 10px;
}
.card-scanner button {
  min-height: 44px;
}
</style>
