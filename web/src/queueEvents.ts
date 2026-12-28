import { onBeforeUnmount, onMounted, watch, ref } from 'vue'

// A stream carries no identity or clinical data. Fetches retain the current tab’s own session.
// Hidden tabs disconnect so an HTTP/1.1 connection limit cannot block other workbenches.
export function useQueueEvents(enabled: () => boolean, refresh: () => void) {
  const visible = ref(false)
  function sync() {
    visible.value = !document.hidden && navigator.onLine !== false
  }
  onMounted(() => {
    document.addEventListener('visibilitychange', sync)
    window.addEventListener('online', sync)
    window.addEventListener('offline', sync)
    sync()
  })
  onBeforeUnmount(() => {
    document.removeEventListener('visibilitychange', sync)
    window.removeEventListener('online', sync)
    window.removeEventListener('offline', sync)
  })
  watch(
    () => visible.value && enabled(),
    (active, _, clean) => {
      if (!active || !window.EventSource) return
      const stream = new EventSource('/api/screen/events')
      stream.addEventListener('queue', refresh)
      clean(() => {
        stream.removeEventListener('queue', refresh)
        stream.close()
      })
    },
  )
}
