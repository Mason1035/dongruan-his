<script setup lang="ts">
import {ref,computed,watch,onBeforeUnmount} from 'vue'
import type {Visit,Item} from '../../types'
import {useHis} from '../../store'
import {type Availability,useResource} from './records'
import {confirm,addDay} from '../../utils'
import {machineSlots} from './slots'
const p=defineProps<{order:Item;visit:Visit;locked:boolean}>()
const emit=defineEmits<{changed:[]}>()
const h=useHis(),opened=ref(false),day=ref(h.today),choice=ref(''),at=ref(''),clock=ref(Date.now()),asking=ref(false)
const {rows,loading,error,read}=useResource<Availability>(()=>'/clinical/devices?day='+day.value+'&service='+p.order.itemId,{devices:[],busy:[]})
const machine=computed(()=>rows.value.devices.find(d=>d.code===choice.value)||rows.value.devices[0])
const slots=computed(()=>machine.value?machineSlots(day.value,machine.value,rows.value.busy,clock.value):[])
const next=computed(()=>slots.value.find(s=>s.available&&s.at===at.value))
const valid=computed(()=>!h.offline&&!p.locked&&!h.busy&&!loading.value&&!error.value&&p.visit.patientId===h.data?.actor.patientId
   && p.order.registerId===p.visit.id&&p.order.orderState==='PAID'&&(!p.order.progress||p.order.progress.stage==='SCHEDULED'))
let timer=0
onBeforeUnmount(()=>window.clearInterval(timer))
function refresh(){
  clock.value=Date.now();at.value=''
  if(opened.value&&day.value>=h.today&&day.value<=addDay(h.today,30))void read(true)
}
watch(day,refresh)
watch(opened,b=>{
  window.clearInterval(timer)
  if(b){refresh();timer=window.setInterval(()=>clock.value=Date.now(),15000)}
})
watch(choice,()=>at.value='')
async function reserve(){
  const d=machine.value,target=next.value,o=p.order,v=p.visit,revision=o.progress?.revision||0
  if(!d||!target||asking.value||!valid.value)return
  asking.value=true
  try{
    if(!await confirm(v.realName+' · 卡号 '+v.patientId+' · '+o.itemName+' #'+o.id+'\n'+day.value+' '+target.time+'–'+target.end+'　'+d.room+' · '+d.name,
        revision?'核对检查改约':'核对检查预约',revision?'确认改约':'确认预约'))return
    if(!valid.value||target.at!==next.value?.at||d!==machine.value||v.id!==p.visit.id||o.id!==p.order.id||revision!==(p.order.progress?.revision||0))return
    if(await h.act('/clinical/visits/'+v.id+'/orders/'+o.id+'/reserve',{
      revision,patientId:v.patientId,appointmentAt:target.at,device:d.code,deviceRevision:d.revision
    },'检查时间已确定'))opened.value=false
    else refresh()
    emit('changed')
  }finally{asking.value=false}
}
</script>
<template>
<section class="exam-book">
  <button class="secondary" type="button" :aria-expanded="opened" :disabled="locked||h.offline||asking" @click="opened=!opened">
    <I name="CalendarDays" :size="16"/>{{opened?'收起时段':order.progress?'改约检查时间':'预约检查时间'}}
  </button>
  <div v-if="opened">
    <label>日期（北京时间）<input aria-label="检查日期" type="date" v-model="day" :min="h.today" :max="addDay(h.today,30)" required/></label>
    <p v-if="!day||day<h.today||day>addDay(h.today,30)">请选择今天起 30 天内的日期。</p>
    <p v-else-if="loading" role="status">正在查看可预约的时段…</p>
    <p v-else-if="error" class="warning">{{error}} <button class="link" @click="refresh">重新查询</button></p>
    <p v-else-if="!machine">暂时没有可预约的设备，请联系检查区。</p>
    <template v-else>
      <label>检查地点<select :value="machine.code" @change="choice=($event.target as HTMLSelectElement).value">
        <option v-for="d in rows.devices" :key="d.code" :value="d.code">{{d.room}} · {{d.name}}</option>
      </select></label>
      <p>{{machine.briefing}}</p>
      <small>每个时段 {{machine.minutes}} 分钟 · 选中后请核对再确认</small>
      <div class="periods" v-if="slots.some(t=>t.available)">
        <button type="button" v-for="s in slots" :key="s.at" :disabled="!s.available || !valid || asking" :aria-pressed="s.at===at" @click="at=s.at">
          {{s.time}}<small v-if="!s.available">已约</small>
        </button>
      </div>
      <p v-else class="hint">当日该设备没有可约时段，请换个日期或地点。</p>
      <button v-if="next" class="primary" :disabled="!valid||asking" @click="reserve">确认 {{day.slice(5)}} {{next.time}}–{{next.end}}</button>
    </template>
  </div>
</section>
</template>
<style scoped>
.exam-book{min-width:0;margin-top:8px;overflow-wrap:anywhere}
.exam-book>div{padding:10px;background:var(--paper);border-radius:8px;display:grid;grid-template-columns:minmax(0,1fr);gap:8px}
.exam-book :is(button,select,input){min-height:44px;white-space:normal;max-width:100%;font:inherit}
.exam-book :is(select,input){display:block;width:100%;min-width:0}
.periods{display:grid;grid-template-columns:repeat(auto-fit,minmax(64px,1fr));gap:6px;max-height:204px;overflow:auto}
.periods button{border:1px solid var(--line);border-radius:6px;background:var(--night-surface,#fff);color:var(--ink);padding:4px}
.periods button[aria-pressed=true]{background:var(--night-solid-brand,#086962);color:#fff;font-weight:650}.periods small{display:block}
</style>
