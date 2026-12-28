<script setup lang="ts">
import {computed} from 'vue'
import {useHis} from '../../store'
const p=defineProps<{id:number;name:string;brief?:boolean}>()
const h=useHis()
const entry=computed(()=>h.board.preferences?.find(x=>x.patientId===h.board.actor.patientId && x.doctorId===p.id))
const on=computed(()=>!!entry.value?.selected)
const intro=computed(()=>h.board.bios?.find(x=>x.doctorId===p.id)?.description)
async function toggle(){
  if(h.offline||h.busy||!h.data?.actor.patientId||!h.board.doctors.some(x=>x.id===p.id))return
  await h.act('/patient/preference',{patientId:h.board.actor.patientId,doctorId:p.id,selected:!on.value,revision:entry.value?.revision||0},
    on.value?'已取消收藏':'已加入常用医生','PUT')
}
</script>
<template>
<div class="bio-link">
  <button type="button" class="link favorite-doctor" :aria-pressed="on" :aria-label="(on?'取消收藏':'收藏')+name" :disabled="h.busy||h.offline" @click="toggle">
    <I :name="on?'StarOff':'Star'" :size="17"/>{{on?'已收藏':brief?'收藏':'收藏这位医生'}}
  </button>
  <p v-if="!brief&&intro">{{intro}}</p>
</div>
</template>
<style scoped>.bio-link{min-width:0;line-height:1.6;overflow-wrap:anywhere}.bio-link .favorite-doctor{min-height:44px;white-space:nowrap;min-width:56px;font-size:.94em;display:inline-flex;gap:4px;align-items:center;justify-content:center}
.favorite-doctor[aria-pressed=true]{font-weight:600;color:var(--teal-dark)}</style>
