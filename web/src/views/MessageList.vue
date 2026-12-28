<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { api } from '../api'
import { useHis } from '../store'
import { problem } from '../utils'
const h = useHis()
const tab=ref('全部')
const labels=['全部','叫号与挂号','缴费','医技','药房','公告']
const category=(s:string)=> /药房|取药|发药|处方|审方|退药/.test(s)?'药房':/支付|缴费|收款|退费|退款/.test(s)?'缴费':/检查|检验|报告|处置|标本|采样/.test(s)?'医技':/叫号|挂号|候诊|报到|改约|排队|停诊|退号|过号|候补/.test(s)?'叫号与挂号':'其他'
const messages=computed(()=>h.board.messages?.filter(m=>tab.value==='全部'||category(m.activity)===tab.value)??[])
const notices=computed(()=>['全部','公告'].includes(tab.value)?h.board.bulletins||[]:[])
watch(()=>h.data?.actor.patientId,()=>{tab.value='全部'})
async function acknowledge(id:number) {
  if(h.offline||h.busy||!notices.value.some(n=>n.id===id&&!n.read))return
  await h.act('/bulletins/'+id+'/read',{patientId:h.board.actor.patientId??null},'已确认阅读')
}
function read() {
  const id = h.board.messages?.[0]?.id || 0
  const session = h.sessionNumber
  if (id > h.board.read)
    api('/messages/read', { id })
      .then(() => {
        if (session === h.sessionNumber && h.data) h.board.read = Math.max(id, h.board.read)
      })
      .catch(problem)
}
onMounted(read)
watch(
  () => h.data?.messages?.[0]?.id,
  () => {
    if (h.data) read()
  },
)
function open(id: number | null) {
  if (id && h.can('PATIENT', 'REG', 'DOCTOR')) {
    h.show = ''
    h.view(id)
  }
}
</script>
<template>
  <div class="notice-list">
    <div v-if="h.board.messages?.length||h.board.bulletins?.length" class="notice-tabs" role="group" aria-label="按消息类型查看">
      <button v-for="item in labels" :key="item" :aria-pressed="item===tab" @click="tab=item">{{item}}</button>
    </div>
    <article v-for="n in notices" :key="'notice-'+n.id" class="bulletin">
      <strong><I name="Megaphone" :size="17"/> {{n.heading}}</strong>
      <small>院内公告 · {{n.publishedAt.slice(0,16).replace('T',' ')}}</small>
      <p>{{n.body}}</p>
      <small v-if="n.read">已确认阅读</small>
      <button v-else :disabled="h.offline||h.busy" @click="acknowledge(n.id)">我已阅读</button>
    </article>
    <div v-if="!messages.length&&!notices.length" class="empty"><I name="Inbox" />{{tab==='全部'?'暂时没有新消息':'暂无此类消息'}}</div>
    <button
      v-for="m of messages"
      :key="m.id"
      :disabled="!h.can('PATIENT', 'REG', 'DOCTOR')"
      @click="open(m.registerId)"
    >
      <I :name="m.activity.includes('叫号') ? 'Megaphone' : m.activity.includes('药') ? 'Pill' : 'Bell'" />
      <span
        >{{ m.activity
        }}<small>{{ m.createdAt.replace('T', ' ').slice(0, 16) }} · 就诊单 {{ m.registerId }}</small></span
      >
      <I v-if="h.can('PATIENT', 'REG', 'DOCTOR')" class="last" name="ChevronRight" :size="16" />
    </button>
  </div>
</template>
<style scoped>
.notice-list button {
  display: flex;
  align-items: center;
  gap: 14px;
  text-align: left;
  width: 100%;
  border-bottom: 1px solid var(--hair);
  padding: 17px 4px;
  color: var(--ink);
  font-size: 15px;
  font-weight: 560;
  opacity: 1;
}
.notice-list button:enabled:hover {
  color: var(--teal);
}
.notice-list svg {
  color: var(--teal);
}
.notice-list small {
  display: block;
  margin-top: 5px;
  font-size: 12px;
  font-weight: 450;
  color: var(--mid);
}
.notice-list .notice-tabs{display:flex;gap:4px;flex-wrap:wrap;padding:4px 0;border-bottom:1px solid var(--hair)}
.notice-list .notice-tabs button,.notice-list .bulletin button{width:auto;min-height:44px;padding:6px 9px;font-size:14px;border-radius:6px;border:1px solid transparent}
.notice-list .notice-tabs button[aria-pressed=true],.notice-list .bulletin button{background:var(--pale,#eff6ff);color:#1d4ed8}
.bulletin{padding:14px 4px;border-bottom:1px solid var(--hair);overflow-wrap:anywhere;text-align:left}
.bulletin strong{font-size:16px}
.bulletin p{white-space:pre-line;line-height:1.65;margin:10px 0;color:var(--ink)}
:global(html.dr-night .notice-list .notice-tabs button[aria-pressed=true]),:global(html.dr-night .notice-list .bulletin button){background:#143b56;color:#bae6fd}
:global(html.care-large .notice-list button),:global(html.care-large .notice-list .bulletin p){font-size:18px}
</style>
