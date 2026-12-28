<script setup lang="ts">
import {computed,ref} from 'vue'
import {useHis} from '../../store'
import {money} from '../../utils'
import DoctorPreference from './DoctorPreference.vue'
const h=useHis(),mode=ref('全部'),dept=ref('')
const stars=computed(()=>h.board.preferences?.filter(p=>p.selected&&p.patientId===h.board.actor.patientId).map(p=>p.doctorId)||[])
const recent=computed(()=>[...new Set(h.visits.filter(v=>v.patientId===h.board.actor.patientId && ['FINISHED','IN_VISIT'].includes(v.visitState))
   .sort((a,b)=>b.visitDay.localeCompare(a.visitDay)||b.id-a.id).map(v=>v.doctorId))])
const physicians=computed(()=>{
  const ids=mode.value==='已收藏'?stars.value:mode.value==='看过的'?recent.value:null
  const items=h.board.doctors.filter(d=>(!dept.value||dept.value===d.department)&&(!ids||ids.includes(d.id)))
  return ids?items.sort((a,b)=>ids.indexOf(a.id)-ids.indexOf(b.id)):items
})
</script>
<template>
<details class="care-doctors">
  <summary>按科室找医生 <small>　常用医生 · {{stars.length}}</small></summary>
  <div class="switcher">
    <button type="button" v-for="key of ['全部','已收藏','看过的']" :key="key" :aria-pressed="mode===key" @click="mode=key;dept=''">{{key}}</button>
  </div>
  <select v-model="dept" aria-label="选择科室"><option value="">全部科室</option><option v-for="d in h.departments" :key="d">{{d}}</option></select>
  <div v-for="d in physicians" :key="d.id" class="physician">
    <button class="find" type="button" :disabled="h.offline || h.busy" @click="h.openRegistration(d.id)">
      <strong>{{d.name}}</strong>　{{d.title}}<small>{{d.department}} · {{d.room}}</small>
      <small>{{money(d.fee)}} · 查看排班</small>
    </button>
    <DoctorPreference :id="d.id" :name="d.name" brief />
    <p v-if="h.board.bios?.find(x=>x.doctorId===d.id)?.description">{{h.board.bios?.find(x=>x.doctorId===d.id)?.description}}</p>
  </div>
  <p class="empty" v-if="!physicians.length">{{mode==='已收藏'?'暂无匹配的收藏医生，可在「全部」里点收藏。':mode==='看过的'?'暂无正在出诊的历史接诊医生。':'未找到匹配的医生。'}}</p>
</details>
</template>
<style scoped>
.switcher{display:grid;grid-template-columns:repeat(3,1fr);gap:4px;margin:8px 0}
.switcher button,.care-doctors .find{text-align:left;min-height:44px;white-space:normal;font-size:1em;display:block;color:var(--ink);border:none}
.switcher button{border-radius:6px;text-align:center;padding:4px;justify-content:center}
.switcher [aria-pressed=true]{background:var(--mint);color:var(--teal-dark);font-weight:650}
.physician{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:6px;align-items:center;border-bottom:1px solid var(--line);padding:8px 0}
.physician .find{padding:4px 0}.physician small{display:block;line-height:1.6}.physician p{grid-column:1/-1;line-height:1.65;overflow-wrap:anywhere;color:var(--mid)}
</style>
