<script setup lang="ts">
import { computed, defineAsyncComponent } from 'vue'
import { useHis, type Nav } from '../store'
import { addDay } from '../utils'
import type { Jump } from './workspace'
import { portal } from '../api'
import CardReader from '../views/CardReader.vue'
import Queue from '../views/Queue.vue'
import Overview from '../views/Overview.vue'
import Events from '../views/Events.vue'

const Governance = defineAsyncComponent(()=>import('../views/governance/Governance.vue'))
const Corrections = defineAsyncComponent(()=>import('../views/clinical/Corrections.vue'))
const ExperienceBoard = defineAsyncComponent(()=>import('../views/clinical/ExperienceBoard.vue'))
const Machines = defineAsyncComponent(()=>import('../views/clinical/Machines.vue'))
const FollowUp = defineAsyncComponent(()=>import('../views/clinical/FollowUp.vue'))
const CriticalList = defineAsyncComponent(()=>import('../views/clinical/CriticalList.vue'))
const Triage = defineAsyncComponent(() => import('../views/nursing/Triage.vue'))
const MedicinePrices = defineAsyncComponent(() => import('../views/stock/MedicinePrices.vue'))
const PurchaseApprovals = defineAsyncComponent(() => import('../views/stock/PurchaseApprovals.vue'))
const AdminConsole = defineAsyncComponent(() => import('../views/AdminConsole.vue'))
const Clinic = defineAsyncComponent(() => import('../views/Clinic.vue'))
const Guide = defineAsyncComponent(() => import('../views/Guide.vue'))
const WorkOrders = defineAsyncComponent(() => import('../views/WorkOrders.vue'))
const Schedule = defineAsyncComponent(() => import('../views/Schedule.vue'))
const VisitTrace = defineAsyncComponent(() => import('../views/VisitTrace.vue'))
const props = defineProps<{ page:Nav; jump?:Jump }>()
const emit=defineEmits<{consumed:[]}>()
const h=useHis()
const admin=portal==='admin'
const dates = computed(() => ['operations','insights','schedule','trace','log','queue','billing','clinic','tests','pharmacy'].includes(props.page.key))
function register(){ h.openRegistration(0, h.day<h.today ? h.today : h.day) }
</script>
<template>
  <section class="desk-page" :data-module="page.key">
    <div v-if="page.key!=='home'" class="title-row desk-heading">
      <h1>{{ page.label }}</h1>
      <span v-if="page.key==='clinic' && h.board.actor.doctorId" class="clinic-place"><I name="MapPin" :size="15"/>{{ h.doctor(h.board.actor.doctorId)?.room || h.board.actor.unit }}</span>
      <span class="stretch"></span>
      <label v-if="dates" class="datepick"><I name="CalendarDays" :size="16"/><input
        type="date" :value="h.day" :aria-label="admin?'管理日期':'工作日期'" :max="addDay(h.today,6)"
        @change="h.pickDay(($event.target as HTMLInputElement).value)" /></label>
      <button v-if="dates && h.day!==h.today" class="link" @click="h.pickDay(h.today)" title="回到今天">今天</button>
      <button v-if="dates" aria-label="刷新当前工作日" title="刷新当前工作日" class="icon-btn desk-refresh" :disabled="h.pending||h.busy" @click="h.pickDay(h.day)"><I name="RefreshCw" :size="16"/></button>
      <CardReader v-if="h.role==='REG' && ['billing','queue'].includes(page.key)" />
      <button v-if="h.can('REG') && ['queue','billing','schedule','trace'].includes(page.key)" class="primary" @click="register"><I name="Plus"/>现场挂号</button>
    </div>
    <AdminConsole v-if="admin && page.group==='综合管理'" :page="page" />
    <Governance v-else-if="admin && page.key==='governance' && h.board.actor.account==='ROOT' && h.role==='ADMIN'"/>
    <Corrections v-else-if="page.key==='corrections' && h.role==='ADMIN'"/>
    <Machines v-else-if="page.key==='machines'"/>
    <div v-else-if="page.key==='cases' && h.role==='DOCTOR'" class="panel"><CriticalList /><FollowUp /></div>
    <ExperienceBoard v-else-if="page.key==='experience'"/>
    <Triage v-else-if="page.key==='triage'" :jump="jump" @consumed="emit('consumed')"/>
    <MedicinePrices v-else-if="page.key==='pricing'"/>
    <PurchaseApprovals v-else-if="page.key==='approvals'" />
    <Overview v-else-if="page.key==='home'" @register="register"/>
    <Queue v-else-if="page.key==='queue'" />
    <Clinic :jump="jump" @consumed="emit('consumed')" v-else-if="page.key==='clinic'" />
    <Schedule v-else-if="page.key==='schedule'" />
    <WorkOrders :jump="jump" @consumed="emit('consumed')" v-else-if="['billing','pharmacy','tests'].includes(page.key)" :mode="page.key" />
    <Events v-else-if="page.key==='log'" full />
    <VisitTrace v-else-if="page.key==='trace' && h.role==='ADMIN'" />
    <Guide v-else-if="page.key==='guide'" />
  </section>
</template>
