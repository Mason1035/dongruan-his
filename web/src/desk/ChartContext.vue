<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { Detail } from '../types'
import ClinicalContext from '../views/ClinicalContext.vue'
import VisitHistory from '../views/VisitHistory.vue'
import VisitSteps from '../views/VisitSteps.vue'
import { time } from '../utils'
const props=defineProps<{record:Detail; tab?:string}>()
const emit=defineEmits<{go:[tab:string]}>()
const compare=ref(false)
const inVisit=computed(()=>props.record.visit.visitState==='IN_VISIT')
const events=computed(()=>[...props.record.events].sort((a,b)=>b.createdAt.localeCompare(a.createdAt)).slice(0,3))
watch(()=>[props.record.visit.id,props.tab],()=>{ compare.value=false })
</script>
<template>
  <aside class="chart-aside" :class="{'show-comparison':compare}" aria-label="就诊参考">
    <button type="button" v-if="compare" class="context-toggle link" @click="compare=false"><I name="ArrowLeft" :size="16"/>返回本次病情</button>
    <VisitHistory v-if="compare" :id="record.visit.id" :records="record.previous" :shared="record.sharedHistory"
      :shared-pending="record.intake?.shareHistory === true && !inVisit" :state="record.visit.visitState" />
    <template v-else>
      <ClinicalContext :record="record" @history="emit('go','history')" />
      <button v-if="tab && tab!=='history' && (record.previous?.length || record.sharedHistory?.length)"
        type="button" class="context-toggle secondary" @click="compare=true">
        <I name="Columns3" :size="15"/>并排对照既往病历
      </button>
      <div class="chart-activity">
        <div class="row"><h3>就诊动态</h3>
          <button type="button" class="link last" @click="emit('go','timeline')">完整轨迹<I name="ChevronRight" :size="15"/></button>
        </div>
        <ol v-if="events.length">
          <li v-for="e in events" :key="e.id">
            <time :title="e.createdAt.replace('T',' ')">{{ e.createdAt.startsWith(record.visit.visitDay) ? time(e.createdAt) : e.createdAt.slice(5,10) }}</time>
            <span>{{e.activity}}</span>
          </li>
        </ol>
        <p v-else class="hint">暂无就诊动态</p>
        <details v-if="tab" class="chart-steps"><summary>门诊流程进度</summary><VisitSteps :record="record"/></details>
      </div>
    </template>
  </aside>
</template>
