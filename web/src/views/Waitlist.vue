<script setup lang="ts">
import { computed, ref, watch, onMounted, onBeforeUnmount } from 'vue'
import type { WaitTicket } from '../types'
import { useHis } from '../store'
import { money, confirm } from '../utils'
import { dateText, slotText } from '../appointments'
import { countdown } from '../payments'

const h=useHis()
const props=defineProps<{inbox?:boolean}>()
const current=ref(Date.now()), refreshed=ref(Date.now())
let timer=0
const rows=computed(()=>[...(h.board.waitlist || [])].filter(r=>props.inbox || ['OFFERED','WAITING'].includes(r.state))
  .sort((a,b)=>Number(b.state==='OFFERED') - Number(a.state==='OFFERED')))
watch(()=>h.board.waitlist,()=>{refreshed.value=current.value=Date.now()})
onMounted(()=>{timer=window.setInterval(()=>{current.value=Date.now()},1000)})
onBeforeUnmount(()=>window.clearInterval(timer))
const remaining=(r:WaitTicket)=>Math.max(0,r.remainingSeconds - Math.floor((current.value-refreshed.value)/1000))
function accept(r:WaitTicket){
  const d=h.doctor(r.doctorId), p=h.board.profile
  if (!p || !d || !remaining(r) || h.checkout) return
  h.checkout={label:'候补挂号 · '+d.department+' · '+d.name, amount:d.fee,
    registration:{waitId:r.id,doctorId:r.doctorId,day:r.day,slot:r.slot,cardId:p.id,realName:p.realName,
      gender:p.gender,age:p.age,expectedFee:d.fee,expectedDepartment:d.department,expectedDoctor:d.name}}
}
async function leave(r:WaitTicket){
  if (await confirm(dateText(r.day)+' '+slotText(r.slot)+'，取消后需重新排队，不产生费用。','取消候补','确认取消'))
    await h.act('/appointments/waitlist/'+r.id,undefined,'已取消候补','DELETE')
}
</script>
<template>
  <section v-if="rows.length" class="waiting-list" aria-label="我的候补">
    <article v-for="row of rows" :key="row.id" :class="{offered:row.state==='OFFERED'}">
      <div class="headline"><I name="Clock3" :size="18"/>
        <strong role="status">{{ row.state==='OFFERED'?'候补有号了':row.state==='WAITING'?'候补排队中':row.state==='STOPPED'?'排班调整，候补已结束':'候补已过期' }}</strong>
        <span v-if="row.state==='OFFERED'" class="last">{{countdown(remaining(row))}}</span>
        <span v-else-if="row.state==='WAITING'" class="last">前方 {{row.ahead}} 人</span>
      </div>
      <b>{{h.doctor(row.doctorId)?.department}} · {{h.doctor(row.doctorId)?.name}}医生</b>
      <div>{{dateText(row.day)}}　{{slotText(row.slot)}}</div>
      <p v-if="row.state==='OFFERED'">已为{{h.board.profile?.realName}}保留此号。请在倒计时结束前完成付款。</p>
      <p v-else-if="row.state==='WAITING'">有号后会在这里提醒您。请及时查看，暂不收费。</p>
      <p v-else>未扣款，可重新选择其他时段。</p>
      <div class="actions">
        <button v-if="['WAITING','OFFERED'].includes(row.state)" class="link" @click="leave(row)" :disabled="h.offline||h.busy">取消候补</button>
        <button v-else class="link" @click="h.openRegistration(row.doctorId)">重新查号</button>
        <button v-if="row.state==='OFFERED' && remaining(row)" class="primary last" :disabled="h.offline||h.busy||!h.doctor(row.doctorId)" @click="accept(row)">去挂号 {{money(h.doctor(row.doctorId)?.fee||0)}}</button>
        <button v-else-if="row.state==='OFFERED'" class="link last" @click="h.refresh()">刷新状态</button>
      </div>
    </article>
  </section>
</template>
<style scoped>
.waiting-list{display:grid;gap:12px}
.waiting-list article{padding:16px 18px;display:grid;gap:5px;border:1px solid var(--night-edge, #c9dddc);border-radius:16px;background:var(--night-surface, white);color:var(--night-title, #254740)}
.headline,.actions{display:flex;align-items:center;gap:7px;flex-wrap:wrap}
.headline{color:var(--night-copy-mint, #076452);padding-bottom:9px;border-bottom:1px dashed var(--night-edge, #c9dddc);margin-bottom:5px}
.headline span{font-weight:650;font-variant-numeric:tabular-nums}
.waiting-list .offered{background:var(--night-well, #fff9e9);border-color:var(--night-edge-amber, #dbb377)}
.offered .headline{color:var(--night-copy-amber, #873f04);border-color:var(--night-edge, #dcc7a7)}
.waiting-list p{font-size:.95em;line-height:1.55;margin:0;color:var(--night-copy, #506764)}
.actions button{min-height:42px}
</style>
