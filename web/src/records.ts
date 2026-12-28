import { onActivated, onDeactivated, computed, onBeforeUnmount, onMounted, ref, shallowRef, watch, type Ref } from 'vue'
import { api } from './api'

// Keep the request tied to the displayed day. Never mix late responses with a new list.
export function useRecords<T>(url: () => string) {
  const records = shallowRef<T[]>([])
  const error = ref(''),
    busy = ref(false)
  let seq = 0,
    timer = 0
  async function refresh() {
    const n = ++seq
    busy.value = true
    try {
      const result = await api<T[]>(url())
      if (seq !== n) return false
      records.value = result
      error.value = ''
      return true
    } catch (e) {
      if (seq === n) error.value = e instanceof Error ? e.message : '获取记录失败'
      return false
    } finally {
      if (seq === n) busy.value = false
    }
  }
  watch(
    url,
    () => {
      records.value = []
      error.value = ''
      refresh()
    },
    { immediate: true },
  )
  let inactive=false
  onDeactivated(()=>{inactive=true;seq++;busy.value=false})
  onActivated(()=>{if(inactive) {inactive=false;void refresh()}})
  onMounted(() => {
    timer = window.setInterval(() => {
      if (!inactive && !document.hidden && !busy.value) refresh()
    }, 10000)
  })
  onBeforeUnmount(() => {
    seq++
    clearInterval(timer)
  })
  return { records, refresh, error, busy }
}

export function usePages<T>(rows: Ref<T[]>, size = 12) {
  const page = ref(1)
  const total = computed(() => rows.value.length)
  const pages = computed(() => Math.max(1, Math.ceil(total.value / size)))
  const current = computed(() => rows.value.slice((page.value - 1) * size, page.value * size))
  watch(pages, (n) => (page.value = Math.min(n, page.value)))
  function reset() {
    page.value = 1
  }
  return { page, pages, total, current, reset }
}
