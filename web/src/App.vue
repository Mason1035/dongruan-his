<script setup lang="ts">
import { onMounted, onBeforeUnmount, watch } from 'vue'
import { useHis } from './store'
import { useRoute } from 'vue-router'
import { ElConfigProvider } from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import { problem } from './utils'
import { useQueueEvents } from './queueEvents'
const his = useHis(),
  route = useRoute()
let timer = 0
function expire() {
  his.reset()
  problem(new Error('登录已过期，请重新登录'))
}
const publicPage = (path: string) => path === '/screen' || path.startsWith('/pay/')
function update() {
  if (his.data && !his.busy && !his.pending && !document.hidden && !publicPage(route.path))
    his.refresh(his.day, true)
}
useQueueEvents(
  () =>
    !publicPage(route.path) &&
    !!his.data &&
    (his.role === 'DOCTOR' || his.role === 'NURSE' ||
      (his.role === 'PATIENT' && his.live.some((v) => ['WAITING', 'CALLED'].includes(v.visitState) || !!v.returnLine))),
  update,
)
watch(
  () => route.path,
  (to, from) => {
    if (publicPage(from) && !publicPage(to) && !his.hello) his.init()
  },
)
onMounted(() => {
  if (!publicPage(location.hash.slice(1).split('?')[0] || '')) his.init()
  timer = window.setInterval(update, 6500)
  window.addEventListener('session-expired', expire)
  document.addEventListener('visibilitychange', update)
})
onBeforeUnmount(() => {
  clearInterval(timer)
  window.removeEventListener('session-expired', expire)
  document.removeEventListener('visibilitychange', update)
})
</script>
<template>
  <ElConfigProvider :locale="zhCn"><router-view /></ElConfigProvider>
</template>
