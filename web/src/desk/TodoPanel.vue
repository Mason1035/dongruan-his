<script setup lang="ts">
import { computed } from 'vue'
import { useHis } from '../store'
import { ticket, vid, states, status } from '../utils'

const h = useHis()
const emit=defineEmits<{ open:[module:string, id?:number, state?:string] }>()
const work = computed(() => {
  if(h.role==='NURSE')return (h.board.nurseTodos||[]).map(r=>({name:ticket(r.queueNo)+' · '+r.name,label:vid(r.id),status:r.task,key:'triage',id:r.id,state:r.task}))
  if (h.role==='DOCTOR') return [...(h.board.alertCount?[{name:'重要结果交接',label:'医技提醒',status:h.board.alertCount+' 项待处理',key:'cases',id:0,state:''}]:[]),...h.workingVisits
    .filter(v=>['CALLED','IN_VISIT','WAITING'].includes(v.visitState))
    .sort((a,b)=>Number(b.visitState==='CALLED')-Number(a.visitState==='CALLED')||a.queueRank-b.queueRank)
    .map(v=>({name:ticket(v.queueNo)+' · '+v.realName, label:vid(v.id)+' · '+v.visitDay, status:states[v.visitState],key:'clinic',id:v.id,state:v.visitState}))]
  if (h.role==='MANAGER' || h.role==='ADMIN') {
    const full=h.board.doctors.filter(d=>d.remaining<=0 || d.temporaryClosure)
    return full.map(d=>({ name:d.department+' · '+d.name,label:h.day+' · '+d.room,status:d.temporaryClosure?'停诊':'无余号',key:'schedule',id:0,state:'' }))
  }
  const billing=h.role==='REG', pharmacy=h.role==='PHARMACY'
  return h.workingOrders.filter(o => billing ? o.orderState==='UNPAID' :
    o.orderState==='PAID' && (pharmacy?o.kind==='RX':o.kind===h.role)).flatMap(o => {
      const v=h.visit(o.registerId)
      return v?[{name:v.realName+' · '+o.itemName,label:vid(v.id)+' · '+v.visitDay, status:status(o),key:billing?'billing':pharmacy?'pharmacy':'tests',id:v.id,state:o.orderState}]:[]
    })
})
</script>
<template>
  <div class="mine-work">
    <h3>{{h.can('MANAGER')?'需关注的排班':'我的待办'}} <span>{{work.length}}</span></h3>
    <p v-if="h.offline" class="warning">暂未同步，请重连后查看。</p>
    <p v-else-if="!work.length" class="empty"><I name="CheckCheck" :size="24"/>当前工作日没有{{ h.can('MANAGER')?'停诊或满号的排班':'待处理事项' }}</p>
    <button v-else v-for="(w,i) of work" :key="w.key+w.id+'-'+i" @click="emit('open',w.key,w.id,w.state)">
      <span>{{w.name}}<small>{{w.label}}</small></span><b>{{w.status}}</b><I name="ChevronRight" :size="15"/>
    </button>
  </div>
</template>
<style scoped>
.mine-work h3{padding:8px 10px 12px;border-bottom:1px solid var(--line)}
.mine-work h3 span{font-size:14px;color:var(--action)}
.mine-work button{display:flex;width:100%;align-items:center;gap:8px;white-space:normal;text-align:left;padding:10px;border-bottom:1px solid var(--hair);color:var(--ink)}
.mine-work button:hover{background:var(--wash)}
.mine-work button span{flex:1;overflow-wrap:anywhere}
.mine-work b{color:var(--good);font-size:12px}
.mine-work small{display:block;color:var(--mid);font-size:12px}
</style>
