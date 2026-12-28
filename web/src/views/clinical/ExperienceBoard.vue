<script setup lang="ts">
import {ref,computed,onMounted,watch} from 'vue'
import {addDay,confirm} from '../../utils'
import {useHis} from '../../store'
import {useResource} from './records'
import {guardEdit} from '../../desk/workspace'
const h=useHis(),from=ref(addDay(h.today,-29)),to=ref(h.today),department=ref(''),doctor=ref(0),bio=ref(''),original=ref(''),revision=ref(0)
interface Result {department:string;doctor:string;topic:string;score:number;count:number}
const {rows,error,read,loading}=useResource<Result[]>(()=>'/admin/service-feedback?from='+from.value+'&to='+to.value,[])
const filtered=computed(()=>rows.value.filter(x=>!department.value||x.department===department.value))
const total=computed(()=>filtered.value.reduce((n,x)=>n+x.count,0))
const mean=computed(()=>total.value?(filtered.value.reduce((n,x)=>n+x.count*x.score,0)/total.value).toFixed(2):'—')
const dirty=computed(()=>bio.value!==original.value)
guardEdit({scope:'experience',label:()=>'医生出诊介绍',dirty:()=>dirty.value})
const doc=computed(()=>h.board.doctors.find(d=>d.id===doctor.value))
function select(d:number){
  doctor.value=d
  const entry=h.board.bios?.find(x=>x.doctorId===d)
  original.value=bio.value=entry?.description||''
  revision.value=entry?.revision||0
}
async function save(){
  if(!doc.value||h.busy||h.offline||!dirty.value)return
  if(!await confirm(doc.value.department+' · '+doc.value.name+'\n'+(bio.value.trim()||'清空患者端介绍'),'核对公开内容','保存'))return
  if(await h.act('/admin/doctor-introduction',{doctorId:doctor.value,revision:revision.value,description:bio.value},'已更新出诊介绍','PUT'))select(doctor.value)
}
onMounted(()=>{select(h.board.doctors[0]?.id||0);void read()})
watch([from,to],()=>{if(from.value&&to.value)void read(true)})
</script>
<template>
<div class="exp-layout">
  <section class="panel">
    <h2>就诊评价</h2>
    <div class="buttonrow">
      <input type="date" v-model="from" :max="to" aria-label="评价起日"/>
      <input type="date" v-model="to" :min="from" :max="h.today" aria-label="评价止日"/>
      <select v-model="department" aria-label="评价科室"><option value="">全部科室</option>
        <option v-for="d of [...new Set(rows.map(r=>r.department))]" :key="d">{{d}}</option></select>
      <button class="link" :disabled="loading||!from||!to" @click="read()">刷新</button>
    </div>
    <p class="hint">按提交日统计 · {{total}} 份 · 平均 {{mean}} 分</p>
    <div v-if="total" class="statistics">
      <div v-for="i in [5,4,3,2,1]" :key="i"><span>{{i}} 分</span><progress :max="total" :value="filtered.filter(x=>x.score===i).reduce((n,x)=>n+x.count,0)"/><span>{{filtered.filter(x=>x.score===i).reduce((n,x)=>n+x.count,0)}} 份</span></div>
    </div>
    <p v-if="error" class="warning">{{error}}</p>
    <div v-else-if="!filtered.length" class="empty">{{loading?'载入中…':'当前范围暂无就诊评价'}}</div>
    <div class="summary-table" v-else>
    <table><thead><tr><th>科室</th><th>医生</th><th>环节</th><th>分值</th><th>份数</th></tr></thead>
      <tbody><tr v-for="(r,i) of filtered" :key="i"><td>{{r.department}}</td><td>{{r.doctor}}</td><td>{{r.topic}}</td><td>{{r.score}}</td><td>{{r.count}}</td></tr></tbody></table>
    </div>
  </section>
  <form class="panel form" @submit.prevent="save">
    <h2>患者端出诊介绍</h2>
    <label>医生<select :value="doctor" :disabled="dirty||h.busy" @change="select(Number(($event.target as HTMLSelectElement).value))">
      <option v-for="d in h.board.doctors" :key="d.id" :value="d.id">{{d.department}} · {{d.name}} · {{d.title}}</option>
    </select></label>
    <label>核准的门诊介绍<textarea :disabled="h.restricted('PROFILE')" v-model="bio" rows="7" maxlength="300" placeholder="仅填写已经确认的门诊范围与就诊提示，不含联系方式及患者信息。"/></label>
    <small>保存后将显示在患者找医生和选择时段页面。</small>
    <div class="buttonrow"><button class="secondary" type="button" :disabled="!dirty" @click="select(doctor)">放弃修改</button><button class="primary" :disabled="h.restricted('PROFILE')||h.offline||h.busy||!dirty">保存介绍</button></div>
  </form>
</div>
</template>
<style scoped>
.exp-layout{display:grid;grid-template-columns:minmax(0,2fr) minmax(270px,1fr);align-items:start;gap:16px}.exp-layout .panel{min-width:0}.statistics{padding:12px 0;display:grid;gap:6px}
.statistics div{display:grid;align-items:center;grid-template-columns:3em 1fr 4em;gap:8px}.statistics progress{accent-color:#0d9488;width:100%;height:10px}.summary-table{overflow:auto}.exp-layout h2{font-size:17px}
@media(max-width:1050px){.exp-layout{grid-template-columns:minmax(0,1fr)}}
</style>
