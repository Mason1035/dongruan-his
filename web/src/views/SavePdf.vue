<script setup lang="ts">
import { onBeforeUnmount,ref } from 'vue'
import type { Paper } from '../paper'
import { problem } from '../utils'
const props=defineProps<{label:string; paper: () => Paper}>()
const busy = ref(false)
let mounted = true
onBeforeUnmount(()=>{mounted=false})
async function save(){
  if (busy.value) return
  const sheet=props.paper()
  busy.value=true
  try {
    const {makePaper}=await import('../paper')
    if(!mounted)return
    const url=URL.createObjectURL(makePaper(sheet))
    const link=document.createElement('a')
    // The download list is often shared on a classroom or front-desk device.
    link.download='东软云医疗-'+sheet.title+'.pdf'
    link.href=url
    link.rel='noopener'
    document.body.append(link)
    try { link.click() } finally {
      link.remove()
      window.setTimeout(()=>URL.revokeObjectURL(url),60000)
    }
  } catch {
    problem(new Error('当前环境无法保存 PDF，请在系统浏览器中打开后重试。'))
  } finally {busy.value=false}
}
</script>
<template>
  <button type="button" class="link paper-action" :disabled="busy" @click="save">
    <I name="Download" :size="16" />{{ busy ? '正在生成…' : '下载'+label+' PDF' }}
  </button>
</template>
<style scoped>
button.paper-action{ display:inline-flex;align-items:center;justify-content:center;gap:5px; min-height:42px; padding:6px 4px;white-space:nowrap }
@media print { button.paper-action{ display:none!important } }
</style>
