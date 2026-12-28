<script setup lang="ts">
import {ref} from 'vue'
import {ElDialog} from 'element-plus'
import {useHis} from '../../store'
import {confirm,vid} from '../../utils'
import type {Visit} from '../../types'
const p=defineProps<{visit:Visit}>()
const h=useHis(),shown=ref(false),score=ref(0),topic=ref('整体体验'),pending=ref(false)
const scores=['很不满意','不满意','一般','满意','很满意']
async function rate(){
  const v=p.visit
  if(h.offline||pending.value||h.busy||!score.value)return
  pending.value=true
  try{
    const rating={score:score.value,topic:topic.value,patientId:v.patientId}
    if(!await confirm(v.realName+' · '+vid(v.id)+'\n'+rating.topic+' · '+scores[rating.score-1]+'，提交后不可修改。','提交就诊评价','提交'))return
    if(shown.value&&v.id===p.visit.id&&h.data?.actor.patientId===v.patientId&&!h.offline&&
         await h.act('/patient/feedback/'+v.id,rating,'感谢您的评价'))shown.value=false
  }finally{pending.value=false}
}
</script>
<template>
<small v-if="h.board.ratedVisits?.includes(visit.id)">已评价</small>
<button v-else type="button" class="link rate" :disabled="h.offline || h.busy" @click="shown=true">评价本次就诊</button>
<ElDialog v-if="shown" :model-value="true" append-to-body title="就诊体验" width="min(400px, 94%)" :close-on-click-modal="false" @close="shown=false">
  <form class="form rating" @submit.prevent="rate">
    <strong>{{visit.realName}}　{{visit.visitDay}} · {{h.doctor(visit.doctorId)?.name||'门诊'}} · {{vid(visit.id)}}</strong>
    <label>评价环节<select v-model="topic"><option v-for="t of ['整体体验','预约挂号','候诊秩序','医患沟通','检查检验','取药服务','缴费退费']" :key="t">{{t}}</option></select></label>
    <div class="scores" aria-label="体验评分">
      <button v-for="(label,i) of scores" type="button" :key="i" :aria-pressed="score===i+1" :aria-label="i+1+' 分 '+label" @click="score=i+1">{{i+1}}</button>
    </div>
    <p role="status">{{scores[score-1]||'1 分为很不满意，5 分为很满意'}}</p>
    <small>每次就诊可评价一次，管理端仅查看汇总。</small>
    <button type="submit" class="primary" :disabled="!score||h.offline||pending||h.busy">提交评价</button>
  </form>
</ElDialog>
</template>
<style scoped>
.scores{display:grid;grid-template-columns:repeat(5,1fr);gap:4px}.rating :is(button,select),.rate{min-height:44px}
.scores button{color:var(--ink);background:var(--paper);border:1px solid var(--line);border-radius:6px;font-weight:650;font-size:18px}
.scores button[aria-pressed=true]{color:white;background:#086962}
</style>
