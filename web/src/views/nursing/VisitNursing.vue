<script setup lang="ts">
import {computed,ref} from 'vue'
import {useHis} from '../../store'
import {ticket,confirm} from '../../utils'
import type {Visit} from '../../types'
import {labelVitals,dateTime,type NursingSummary,type NursingTask} from './types'
const p=defineProps<{visit:Visit;data:NursingSummary;locked?:boolean}>()
const emit=defineEmits<{changed:[]}>()
const h=useHis(),task=ref(''),reasons=ref<Record<number,string>>({})
const doctor=computed(()=>h.can('DOCTOR'))
const active=computed(()=>doctor.value && p.visit.visitState==='IN_VISIT')
const open=computed(()=>p.data.tasks.filter(t=>t.state==='OPEN'))
const notices=computed(()=>p.data.observations.filter(o=>o.concern&&!o.acknowledgedAt))
const expanded=ref(false)
const latest=computed(()=>p.data.observations[0])
async function submit(action:'order'|'ack'|'cancel',caption:string,revision=0,t?:NursingTask) {
  const v=p.visit, text=action==='order'?task.value:t?reasons.value[t.id]:''
  const subject=t?.content||text||p.data.observations.find(o=>o.revision===revision)?.concern
  if(!await confirm(v.realName+' · '+ticket(v.queueNo)+' · 卡号 '+v.patientId+'\n'+subject,'核对患者及护理事项',caption))return
  if(h.offline||h.busy||p.visit.id!==v.id||p.locked)return
  if(await h.act('/nursing/'+v.id,{action,revision,patientId:v.patientId,doctorId:v.doctorId,taskId:t?.id,text},caption+'成功')){
    if(action==='order'){task.value='';expanded.value=false}
    if(t)delete reasons.value[t.id]
  }
  emit('changed')
}
</script>
<template>
<section v-if="latest || active || data.tasks.length" class="nurse-note" aria-label="分诊与护理记录">
  <header><strong>分诊与护理</strong><span v-if="latest">{{labelVitals(latest)}}</span><small v-else>暂无分诊测量</small><small v-if="latest">{{dateTime(latest.recordedAt)}} {{latest.author}}</small></header>
  <p v-for="item of notices" :key="item.revision" class="warning">分诊上报 · {{item.concern}}
    <button type="button" class="link" v-if="doctor" :disabled="h.busy||h.offline||locked" @click="submit('ack','确认已阅',item.revision)">确认已阅</button>
  </p>
  <details v-if="data.observations.length>1 || active || data.tasks.length || latest?.acknowledgedAt" :open="expanded" @toggle="expanded=($event.currentTarget as HTMLDetailsElement).open">
    <summary :class="{pending:open.length>0}">{{doctor?'护理任务与记录':'测量记录'}} {{open.length?'· '+open.length+' 项待执行':''}}</summary>
    <div v-for="o in data.observations.filter((v,i)=>i>0||v.acknowledgedAt)" :key="o.revision" class="n-line">
      {{dateTime(o.recordedAt)}} · {{labelVitals(o)}} <small>{{o.author}}</small>
      <p v-if="o.acknowledgedAt">上报已阅 · {{o.concern}} · {{o.acknowledgedBy}} · {{dateTime(o.acknowledgedAt)}}</p>
    </div>
    <div v-for="t of data.tasks" :key="t.id" class="n-line">
      <strong>{{t.state==='OPEN'?'待执行':t.state==='DONE'?'已完成':'已撤销'}}</strong> {{t.content}}
      <small>{{t.creator}} · {{dateTime(t.createdAt)}}</small>
      <p v-if="t.outcome">{{t.outcome}} · {{t.executor}} {{t.completedAt&&dateTime(t.completedAt)}}</p>
      <div v-if="active&&t.state==='OPEN'" class="n-row"><input v-model="reasons[t.id]" aria-label="撤销护理原因" maxlength="260" placeholder="如需撤销，请填写原因"/>
      <button class="link danger" type="button" :disabled="!reasons[t.id]?.trim()||h.busy||locked||h.offline" @click="submit('cancel','撤销任务',t.revision,t)">撤销任务</button></div>
    </div>
    <form v-if="active" class="n-row" @submit.prevent="submit('order','下达护理任务')">
      <input v-model.trim="task" maxlength="260" aria-label="护理任务" required placeholder="填写护士需执行的事项，收费处置请另开医嘱"/>
      <button type="submit" class="secondary" :disabled="!task||h.busy||locked||h.offline">下达护理任务</button>
    </form>
  </details>
</section>
</template>
<style scoped>
.nurse-note{border:1px solid var(--hair);border-left:3px solid #0d9488;border-radius:6px;margin:10px 0;padding:10px 14px;font-size:14px;line-height:1.65;overflow-wrap:anywhere}
header,.n-row{display:flex;flex-wrap:wrap;align-items:center;gap:8px 14px}
header small,small{color:var(--muted)}.n-line{border-top:1px solid var(--hair);padding:8px 0}.n-row{margin:8px 0}.n-row input{flex:1;min-width:140px}
summary.pending{color:#9a3412;font-weight:650}summary{cursor:pointer;padding:4px 0;font-weight:600}summary:focus-visible{outline:2px solid #2563eb}
</style>
