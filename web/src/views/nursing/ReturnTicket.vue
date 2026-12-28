<script setup lang="ts">
import {computed,ref} from 'vue'
import type {Visit} from '../../types'
import {useHis} from '../../store'
import {confirm,ticket} from '../../utils'
const p=defineProps<{visit:Visit;offline:boolean}>()
const h=useHis(), asking=ref(false)
const room=computed(()=>h.doctor(p.visit.doctorId)?.room || '原诊室（请到分诊台核对）')
const line=computed(()=>p.visit.returnLine)
async function join() {
  const v=p.visit
  if(asking.value||p.offline||!v.canReturn||h.busy)return
  asking.value=true
  try {
    if(!await confirm(v.realName+' · 就诊卡 '+v.patientId+'\n已到达 '+room.value+' 附近？报到后请等回诊叫号，无需再挂号或付款。','确认回诊报到','已到诊区，报到'))return
    if(p.offline||!navigator.onLine||h.busy||h.board.actor.patientId!==v.patientId||p.visit.id!==v.id||!p.visit.canReturn)return
    await h.act('/nursing/'+v.id,{patientId:v.patientId,doctorId:v.doctorId,action:'join',revision:0},'回诊报到成功，请留意叫号')
  }finally{asking.value=false}
}
</script>
<template>
  <div v-if="!offline&&(visit.canReturn||line)" class="back-ticket" :class="{called:line?.state==='CALLED'}">
    <div v-if="line" role="status" :key="line.revision">
      <strong>{{line.state==='SEEN'?'医生已继续接诊':line.state==='CALLED'?'已叫到您的回诊号 '+ticket(line.number):'回诊候诊 · '+ticket(line.number)}}</strong>
      <p v-if="line.state==='CALLED'">请前往 {{room}} 就诊</p>
      <p v-else-if="line.state==='WAITING'">回诊队列第 {{line.position}} 位，请在 {{room}} 附近等候叫号。</p>
      <p v-else>沿用本次就诊，请留意医生安排。</p>
    </div>
    <template v-else>
      <strong>已到原诊区？</strong>
      <p>{{room}} · 沿用原就诊，免挂号费</p>
      <button type="button" class="primary" @click="join" :disabled="h.busy||asking">回诊报到</button>
    </template>
  </div>
</template>
<style scoped>
.back-ticket{padding:12px 14px;margin:12px 0;border:1px solid #99c9d9;border-radius:10px;background:#f0f9ff;color:#124b73;overflow-wrap:anywhere}
.back-ticket.called{background:#fff7ed;color:#9a3412;border-color:#fdba74}.back-ticket p{margin:4px 0;line-height:1.55}.back-ticket button{min-height:46px;width:100%;margin-top:8px}
:global(html.dr-night .back-ticket){background:#143553;color:#c7e8ff}:global(html.dr-night .back-ticket.called){background:#422410;color:#ffdcaa}
</style>
