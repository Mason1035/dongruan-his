<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useHis } from '../store'
import { openVisits } from './journey/patientGuide'
import Waitlist from './Waitlist.vue'
import ReturnTicket from './nursing/ReturnTicket.vue'
import PatientTasks from './journey/PatientTasks.vue'
import VisitCard from './VisitCard.vue'
import ArrivalPanel from './arrival/ArrivalPanel.vue'
import { ticket, states, status, problem, success } from '../utils'
import { slotText, dateText, reminder } from '../appointments'
import type { Visit, Item } from '../types'
import { hasPublishedReport } from '../clinical'
const props = defineProps<{ disconnected: boolean }>()
const h = useHis()
const all = ref(false)
function saveReminder(v: Visit) {
  try {
    const content = reminder(v.visitDay, v.slotCode || '')
    if (!content) throw new Error('无法读取预约时间，请刷新后重试')
    const file = URL.createObjectURL(new Blob([content], { type: 'text/calendar;charset=utf-8' }))
    const link = document.createElement('a')
    link.download = '门诊预约-' + v.visitDay + '.ics'
    link.href = file
    document.body.append(link)
    link.click()
    link.remove()
    window.setTimeout(() => URL.revokeObjectURL(file), 60000)
    success('请在系统日历中确认导入。改约或退号后请手动更新日历。')
  } catch {
    problem(new Error('当前浏览器无法保存提醒，请记下报到时间或换用系统浏览器。'))
  }
}
const closed = (v: Visit) => ['FINISHED', 'CANCELLED', 'NO_SHOW', 'EXPIRED'].includes(v.visitState)
const owned = computed(() => h.visits.filter(v => v.patientId === h.board.actor.patientId))
const current = computed(() => openVisits(h.visits, h.orders, h.board.actor.patientId))
const older = computed(() => owned.value.filter(closed))
const cards = computed(() => [...current.value, ...(all.value ? older.value : older.value.slice(0, 3))])
const itemsByVisit = computed(() => {
  const groups = new Map<number, Item[]>()
  for (const o of h.orders) {
    if (!groups.has(o.registerId)) groups.set(o.registerId, [])
    groups.get(o.registerId)!.push(o)
  }
  return groups
})
const lines = (v: Visit) => itemsByVisit.value.get(v.id) || []
const phases = ['报到', '候诊', '接诊', '医嘱', '结诊']
function phase(v: Visit) {
  if (v.visitState === 'BOOKED') return 0
  if (v.visitState === 'WAITING' || v.visitState === 'CALLED') return 1
  if (v.visitState === 'IN_VISIT') return lines(v).length ? 3 : 2
  return 4
}
function arrivalAction(id: number, action: 'checkIn' | 'remind' | 'reschedule') {
  if (props.disconnected || h.offline || h.busy) return
  const visit = current.value.find(v => v.id === id && v.visitState === 'BOOKED')
  if (!visit) return
  if (action === 'checkIn' && visit.arrivalStatus === 'OPEN') void h.checkIn(visit)
  if (action === 'remind' && (visit.arrivalStatus === 'EARLY' || visit.arrivalStatus === 'FUTURE'))
    saveReminder(visit)
  if (action === 'reschedule' && visit.arrivalStatus === 'SUSPENDED') h.moveBooking(visit)
}

const router = useRouter()
function currentVisit(id: number) {
  return current.value.find(v => v.id === id && v.patientId === h.board.actor.patientId && v.visitState === 'IN_VISIT')
}
function payTask({ visitId, item }: { visitId: number; item?: Item }) {
  if (props.disconnected || h.offline || h.busy || h.checkout || !currentVisit(visitId)) return
  // Resolve the clicked item again against the current card, even after an automatic refresh.
  const due = h.unpaidFor(visitId)
  const line = item && due.find(o => o.id === item.id)
  if (line) h.payLine(line)
  else if (!item && due.length > 1) h.payTogether(visitId)
  else problem(new Error('待缴项目已更新，请核对后再选择。'))
}
function viewTask({ visitId, tab, itemId }: { visitId: number; tab: string; itemId?: number }) {
  if (currentVisit(visitId)) h.view(visitId, tab, itemId)
}
function guideTask({ visitId, to, clinic }: { visitId: number; to?: string; clinic?: number }) {
  const visit = currentVisit(visitId)
  if (!visit) return
  if (to) void router.push({ path: '/guide', query: { to } })
  else if (clinic === visit.doctorId) void router.push({ path: '/guide', query: { clinic } })
}
</script>
<template>
  <div class="patient-layout" :class="{ ongoing: current.length }">
    <div class="care-tools">
      <VisitCard />
      <slot />
    </div>
    <div class="patient-records">
      <Waitlist />
      <template v-for="(v, i) in cards" :key="v.patientId + '-' + v.id">
        <h2 v-if="i === current.length" class="previous">
          历史就诊 <small>{{ older.length }} 次</small>
        </h2>
        <section class="panel visit-card" :class="{ priority: i === 0 && !closed(v) }">
          <div class="row visit-date">
            <I name="CalendarDays" :size="16" />
            <span
              >{{ v.visitDay === h.today ? '今天' : closed(v) ? v.visitDay : dateText(v.visitDay) }}
              {{ v.slotCode === 'WALK_IN' && v.arrivalStatus === 'OPEN' ? '' : slotText(v.slotCode) }}</span
            >
            <span v-if="!closed(v) && (disconnected || h.offline)" class="tag last">待同步</span>
            <span v-else class="tag last" :class="v.visitState">{{
              v.arrivalStatus === 'SUSPENDED' ? '临时停诊'
                : v.visitState === 'WAITING' && v.skippedCount > 0 ? '过号已重排' : states[v.visitState]
            }}</span>
          </div>
          <div class="visit-room">
            <div>
              <h2>
                <template v-if="h.doctor(v.doctorId)">
                  {{ h.doctor(v.doctorId).department }} · <span>{{ h.doctor(v.doctorId).name }}</span>
                </template>
                <template v-else>门诊信息待确认</template>
              </h2>
              <div class="visit-attendee"><span>{{ v.realName }}</span><span>{{ h.doctor(v.doctorId)?.room }}</span></div>
            </div>
            <div class="visit-number">
              <b class="ticket">{{ ticket(v.queueNo) }}</b
              ><small>就诊凭证</small>
            </div>
          </div>
          <ArrivalPanel
            :visit="v"
            :doctor="h.doctor(v.doctorId)"
            :substitute="v.substituteId ? h.doctor(v.substituteId) : null"
            :active-patient-id="h.board.actor.patientId"
            :offline="disconnected"
            :syncing="!disconnected && h.offline"
            :busy="h.busy"
            :has-orders="lines(v).length > 0"
            @check-in="arrivalAction($event, 'checkIn')"
            @remind="arrivalAction($event, 'remind')"
            @reschedule="arrivalAction($event, 'reschedule')"
          />
          <ol v-if="!closed(v)" class="phases">
            <li
              v-for="(s, n) of phases"
              :key="s"
              :class="{ past: n < phase(v), now: n === phase(v) }"
              :aria-current="phase(v) === n ? 'step' : undefined"
            >
              <span
                ><I v-if="n < phase(v)" name="Check" :size="13" :weight="3" /><template v-else>{{
                  n + 1
                }}</template></span
              >{{ s }}
            </li>
          </ol>
          <p class="hint" v-if="!h.offline && !disconnected && v.visitState==='WAITING' && (v.ahead||0)>=(h.board.parameters?.BUSY_QUEUE||10)">当前候诊人数较多，请在候诊区留意叫号。已报到的号无需重新挂号。</p>
          <ReturnTicket v-if="v.visitState==='IN_VISIT'" :visit="v" :offline="disconnected||h.offline"/>
          <PatientTasks
            v-if="v.visitState === 'IN_VISIT' && lines(v).length"
            :visit="v"
            :items="lines(v)"
            :doctor="h.doctor(v.doctorId)"
            :services="h.board.services"
            :offline="disconnected || h.offline"
            @pay="payTask"
            @view="viewTask"
            @guide="guideTask"
          />
          <template v-else-if="closed(v)">
            <div v-for="o in lines(v)" :key="o.id" class="row patient-item">
              <span>{{ o.itemName }}</span>
              <button v-if="o.document?.decision" class="link last" @click="h.view(v.id, 'orders', o.id)">
                {{ status(o) }} · 查看详情
              </button>
              <button v-else-if="hasPublishedReport(o)" class="link last" @click="h.view(v.id, 'orders', o.id)">查看报告</button>
              <span v-else class="last muted">{{ status(o) }}</span>
            </div>
          </template>
          <div class="buttonrow">
            <button class="secondary" @click="h.view(v.id)">
              就诊详情<I name="ChevronRight" :size="16" />
            </button>
            <button
              v-if="!closed(v) && v.arrivalStatus !== 'EXPIRED' && v.arrivalStatus !== 'SUSPENDED'"
              type="button" class="intake-launch"
              :aria-label="h.board.actor.ownerId === v.patientId ? '填写病情与病历授权，选填' : '代家人填写病情，选填'"
              :disabled="h.busy || h.offline || disconnected"
              @click="h.view(v.id, 'intake')"
            >
              <I name="FileText" :size="17" /><b>填写病情</b>
              <span class="intake-context">{{ h.board.actor.ownerId === v.patientId ? '病历授权 · 选填' : '代家人填写 · 选填' }}</span>
              <span class="intake-brief">选填</span>
              <I name="ChevronRight" :size="15" />
            </button>
            <RouterLink v-if="!closed(v) && h.doctor(v.doctorId)" class="link" :to="{ path: '/guide', query: { clinic: v.doctorId } }"
              >查看位置</RouterLink
            >
            <button
              v-if="v.visitState === 'BOOKED' && !['EXPIRED','SUSPENDED'].includes(v.arrivalStatus||'')"
              class="link"
              :disabled="h.busy || h.offline || disconnected"
              @click="h.moveBooking(v)"
            >
              改约时间
            </button>
            <button
              v-if="v.visitDay >= h.today && ['BOOKED', 'WAITING', 'CALLED'].includes(v.visitState)"
              class="link danger last"
              :disabled="h.busy || h.offline || disconnected"
              @click="h.transition(v, 'cancel')"
            >
              退号
            </button>
            <button
              v-if="v.visitState === 'FINISHED'"
              class="link last"
              @click="h.openRegistration(v.doctorId)"
            >
              预约复诊<I name="CalendarPlus" :size="15" />
            </button>
          </div>

        </section>
      </template>
      <button class="link" v-if="older.length > 3" @click="all = !all">
        {{ all ? '收起历史记录' : '查看全部 ' + older.length + ' 次历史记录'
        }}<I :name="all ? 'ChevronUp' : 'ChevronDown'" :size="15" />
      </button>
      <div class="empty panel" v-if="!cards.length && !h.board.waitlist?.some(r=>['OFFERED','WAITING'].includes(r.state))">
        <I name="CalendarPlus" :size="28" />还没有就诊记录，挂号后可在这里报到、查看排队进度。
      </div>
    </div>
  </div>
</template>

<style scoped>

.visit-card {
  overflow-wrap: anywhere;
  border-radius: 18px;
}
.priority {
  border-color: var(--night-edge, #9cd5c9);
  box-shadow: 0 6px 20px #0054460a;
}
.visit-date {
  font-weight: 570;
  font-variant-numeric: tabular-nums;
  gap: 8px;
  color: var(--night-copy, #245f57);
}
.visit-date .tag {
  flex-shrink: 0;
}
.visit-room {
  margin: 16px 0;
  display: flex;
  gap: 12px;
  justify-content: space-between;
  align-items: center;
  color: var(--night-copy, #526f70);
}
.visit-attendee { display: flex; flex-wrap: wrap; gap: 2px 12px; overflow-wrap: anywhere; }
.visit-room > div:first-child { min-width: 0; }
.visit-room h2 {
  font-size: 19px;
  margin: 0 0 5px;
  color: var(--night-title, #153a3b);
}
.visit-room h2 span {
  display: inline-block;
  max-width: 100%;
}
.visit-number {
  text-align: right;
  flex-shrink: 0;
  display: grid;
  gap: 2px;
}
.visit-number b {
  font-size: 24px;
  color: var(--night-copy-mint, #006c61);
  line-height: 1.1;
}
.visit-card .buttonrow {
  gap: 8px 16px;
  flex-wrap: wrap;
  margin-top: 6px;
}
.visit-card .buttonrow > * {
  min-height: 44px;
}
.patient-card .care-proxy {
  display: inline-flex;
  position: relative;
  z-index: 1;
  line-height: 1.4;
  font-weight: 700;
  padding: 3px 8px;
  border-radius: 6px;
  background: var(--night-tint-amber, #ffefc1);
  color: var(--night-copy-amber, #683a02);
  font-size: 14px;
}
.visit-card .buttonrow a.link {
  display: inline-flex;
  align-items: center;
  min-height: 44px;
}
.patient-item > .link {
  max-width: 100%;
  white-space: normal;
  text-align: left;
  overflow-wrap: anywhere;
  min-height: 44px;
  flex-shrink: 0;
}
.patient-item {
  font-size: 15px;
  padding-top: 6px;
  flex-wrap: wrap;
}
@media (max-width: 900px) {
  .ongoing .patient-records {
    display: contents;
  }
  .ongoing .priority {
    order: -1;
    margin: 0;
  }
  .ongoing .care-tools {
    display: flex;
    flex-direction: column;
  }
  .ongoing .care-tools :deep(.care-quick) {
    order: -1;
    margin: 0 0 12px;
  }
  .ongoing .patient-card {
    display: flex;
    align-items: center;
    gap: 12px;
    flex-wrap: wrap;
  }
  .ongoing .patient-card strong {
    margin: 0 !important;
    font-size: 16px;
  }
  .ongoing .patient-card img {
    display: none;
  }
  .patient-records .visit-card {
    margin-bottom: 0;
    padding: 17px;
  }
  .patient-records .visit-card + .visit-card {
    margin-top: 14px;
  }
  .ongoing .patient-records .visit-card + .visit-card {
    margin-top: 0;
  }
  .visit-card .buttonrow {
    gap: 6px 12px;
    justify-content: space-between;
  }
  .visit-card .buttonrow .last {
    margin-left: 0;
  }
  .visit-card .buttonrow:has(> :nth-child(4)) {
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 0 12px;
  }
  .visit-card .buttonrow:has(> :nth-child(4)) > * {
    justify-content: center;
    text-align: center;
  }
  .visit-card .buttonrow .secondary {
    padding: 0;
    border: none;
    background: transparent;
    color: var(--teal);
    box-shadow: none;
  }
}
@media screen and (max-width: 374px) and (max-height: 740px) {
  .patient-records .visit-card.priority {
    padding: 11px 13px;
  }
  .priority .visit-room {
    margin: 10px 0;
  }
  .priority .phases {
    padding: 3px 0 7px;
  }
}
.visit-card .buttonrow .intake-launch {
  order: 1; display:flex; align-items:center; flex-wrap:wrap; width:100%; gap:5px;
  padding:9px 0 0; margin-top:10px; min-height:46px; border:0; border-radius:0;
  border-top:1px solid var(--line); background:none; text-align:left; line-height:1.5;
  color:var(--teal-dark); font-size:15px; white-space:normal; justify-content:flex-start;
}
.intake-launch span { color:var(--mid); font-size:13px; margin-left:auto; font-weight:400 }
:global(html.care-large .intake-launch) { font-size:17px }
:global(html.care-large .intake-launch span) { font-size:15px }
.intake-brief {display:none}
@media screen and (max-width: 600px) {
  .visit-card .buttonrow:has(.intake-launch) {
    display:grid; grid-template-columns:repeat(6,minmax(0,1fr)); gap: 0 4px;
    border-top:1px solid var(--line); padding-top:2px;
  }
  .visit-card .buttonrow:has(.intake-launch) > * {
    grid-column:span 3; justify-content:center; text-align:center; padding-inline:0;
    margin-left:0; min-width:0; min-height:44px; white-space:normal;
  }
  .visit-card .buttonrow:has(.intake-launch):has(> :nth-child(5)) > :nth-child(n + 3) {
    grid-column:span 2;
  }
  .visit-card .buttonrow:has(.intake-launch) > :last-child:nth-child(3) {grid-column:span 6}
  .visit-card .buttonrow .intake-launch {
    order:0; padding:0; margin:0; min-height:44px; border:0; justify-content:center; gap:4px;
  }
  .buttonrow .intake-launch .intake-brief {display:inline; margin:0}
  .buttonrow .intake-launch .intake-context,
  .buttonrow .intake-launch svg:last-child {display:none}
}
@media screen and (max-width: 359px) {
  .visit-card .buttonrow .intake-launch svg {display:none}
  .priority .phases { margin-block:4px }
}
</style>
