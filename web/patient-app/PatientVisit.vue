<script setup lang="ts">
import { computed, ref, onMounted, onBeforeUnmount } from 'vue'
import { ElDrawer } from 'element-plus'
import { useHis } from '../src/store'
import { api } from '../src/api'
import type { Detail, Intake } from '../src/types'
import { usePatientBack } from '../src/patientBack'
import { money, ticket, states, time, kinds, status, vid } from '../src/utils'
import { slotText, arrivalHint } from '../src/appointments'
import { feesPaper, visitPaper } from '../src/visitPaper'
import { channels } from '../src/payments'
import SavePdf from '../src/views/SavePdf.vue'
import VisitSteps from '../src/views/VisitSteps.vue'
import VisitNursing from '../src/views/nursing/VisitNursing.vue'
import PatientTextSize from '../src/views/PatientTextSize.vue'
import PatientIntake from '../src/views/PatientIntake.vue'
import PatientBill from '../src/views/patient-bill/PatientBill.vue'
import ClinicalProgress from '../src/views/ClinicalProgress.vue'
import OrderDocument from '../src/views/OrderDocument.vue'
import ExamReservation from '../src/views/clinical/ExamReservation.vue'
import ChartFieldsEditor from '../src/views/clinical/ChartFieldsEditor.vue'

const h = useHis()
const id = h.detailId, patient = h.board.actor.patientId, session = h.sessionNumber
const tabs = { orders: '项目与报告', note: '门诊病历', fees: '费用明细', timeline: '就诊轨迹' }
const short = { orders: '项目', note: '病历', fees: '费用', timeline: '轨迹' }
type Key = keyof typeof tabs
const tab = ref<Key>(h.detailTab === 'intake' ? 'note' :
  Object.hasOwn(tabs, h.detailTab) ? h.detailTab as Key : 'orders')
const detail = ref<Detail>()
const visit = computed(() => detail.value?.visit)
const doctor = computed(() => visit.value && h.doctor(visit.value.doctorId))
const failed = ref(false)
const current = () => h.data?.actor.role === 'PATIENT' && h.data.actor.patientId === patient &&
  h.sessionNumber === session && h.detailId === id
const locked = computed(() => h.offline || h.busy || failed.value || !current())
const canReport = computed(() => !!visit.value &&
  ['BOOKED', 'WAITING', 'CALLED', 'IN_VISIT'].includes(visit.value.visitState) &&
  !['SUSPENDED', 'EXPIRED'].includes(visit.value.arrivalStatus || ''))
const items = computed(() => [...(detail.value?.orders || [])].sort((a, b) =>
  Number(b.id === h.detailOrderId) - Number(a.id === h.detailOrderId)))
let seq = 0, timer = 0
async function load() {
  if (!current() || document.hidden) return
  const n = ++seq
  try {
    const data = await api<Detail>('/visits/' + id)
    if (n !== seq || !current()) return
    if (data.visit.id !== id || data.visit.patientId !== patient) throw new Error()
    detail.value = {
      ...data,
      receipts: data.receipts.filter(r => r.registerId === id),
      orders: data.orders.filter(o => o.registerId === id),
    }
    failed.value = false
  } catch {
    if (n === seq && current()) {
      detail.value = undefined
      failed.value = true
    }
  }
}
function close() {
  if (!current()) return
  h.detailId = h.detailOrderId = 0
  h.detailTab = ''
}
function saved(data: Intake) {
  if (current() && detail.value) {
    seq++
    detail.value.intake = data
    void h.refresh(h.day, true)
  }
}
function reschedule() {
  if (!visit.value || locked.value) return
  const v = visit.value
  close()
  h.moveBooking(v)
}
async function cancel() {
  if (!visit.value || locked.value) return
  if (await h.transition(visit.value, 'cancel') && current()) {
    tab.value = 'timeline'
    await load()
  }
}
async function checkIn() {
  if (visit.value && !locked.value && await h.checkIn(visit.value)) await load()
}
usePatientBack(10, close)
onMounted(() => {
  void load()
  timer = window.setInterval(load, 8500)
  document.addEventListener('visibilitychange', load)
})
onBeforeUnmount(() => {
  seq++
  clearInterval(timer)
  document.removeEventListener('visibilitychange', load)
})
</script>

<template>
  <ElDrawer :model-value="true" append-to-body size="min(100%, 680px)" class="patient-detail app-visit"
    :close-on-click-modal="false" @close="close">
    <template #header><h2>就诊详情</h2><PatientTextSize /></template>
    <p v-if="failed" class="warning">暂时无法同步就诊记录。<button class="link" @click="load">重试</button></p>
    <p v-else-if="!visit || !detail" role="status">正在读取就诊记录…</p>
    <template v-else-if="current()">
      <div class="summary visit-heading">
        <div class="patient-id">
          <span>{{ ticket(visit.queueNo) }}</span>
          <h2>{{ visit.realName }}</h2>
          <span class="last tag" :class="visit.visitState">{{ h.offline ? '待同步' : states[visit.visitState] }}</span>
        </div>
        <p>{{ visit.visitDay }}　{{ slotText(visit.slotCode) }}</p>
        <p class="encounter-place">{{ doctor?.department }}　{{ doctor?.name }}　{{ doctor?.room }}</p>
        <div class="id-strip">
          <small>{{ vid(id) }}　就诊卡号 {{ patient }}</small>
          <SavePdf v-if="canReport && visit.visitState !== 'IN_VISIT' && !h.offline"
            label="凭证" :paper="() => visitPaper(visit!, doctor)" />
        </div>
      </div>
      <p v-if="['BOOKED', 'EXPIRED', 'NO_SHOW'].includes(visit.visitState)" class="hint">
        {{ h.offline ? '就诊状态待同步，请以现场提示为准。' : arrivalHint(visit) }}
      </p>
      <div class="row" v-if="visit.visitState === 'BOOKED' && visit.arrivalStatus !== 'EXPIRED'">
        <button v-if="visit.arrivalStatus === 'OPEN'" class="primary" :disabled="locked" @click="checkIn">到院报到</button>
        <button class="secondary" :disabled="locked" @click="reschedule">改约时间</button>
        <button class="link danger last" :disabled="locked" @click="cancel">退号退款</button>
      </div>
      <button v-else-if="['WAITING', 'CALLED'].includes(visit.visitState)" class="link danger" :disabled="locked" @click="cancel">退号退款</button>
      <VisitNursing v-if="detail.nursing" :key="id" :visit="visit" :data="detail.nursing" :locked="locked" @changed="load" />
      <div class="tabs">
        <button v-for="(label, k) in tabs" :key="k" :class="{ active: tab === k }"
          :aria-pressed="tab === k" :aria-label="label" @click="tab = k">
          <span class="tab-full">{{ label }}</span><span class="tab-short">{{ short[k] }}</span>
        </button>
      </div>
      <section v-if="tab === 'orders'">
        <p class="empty" v-if="!items.length">本次就诊暂无检查或处方</p>
        <article v-for="o in items" :key="o.id" :class="{ 'focused-order': o.id === h.detailOrderId }">
          <div class="row"><small>{{ kinds[o.kind] }}</small><b>{{ o.itemName }}</b>
            <span class="tag last" :class="o.orderState">{{ status(o) }}</span>
          </div>
          <p class="hint">{{ time(o.createdAt) }}　{{ money(o.unitPrice) }} × {{ o.quantity }}　合计 {{ money(o.unitPrice * o.quantity) }}</p>
          <p v-if="o.instruction">{{ o.instruction }}</p>
          <ClinicalProgress :order="o" />
          <OrderDocument :order="o" :visit="visit" :doctor="doctor" />
          <ExamReservation v-if="o.kind==='CHECK' && o.orderState==='PAID' && visit.visitState==='IN_VISIT' && (!o.progress || o.progress.stage==='SCHEDULED')"
            :key="o.id+'-'+(o.progress?.revision || 0)" :order="o" :visit="visit" :locked="locked" @changed="load" />
          <p v-for="extra in detail.amendments?.filter(m => m.orderId === o.id)" :key="extra.version">
            报告补记第 {{ extra.version }} 版　{{ extra.publishedAt.slice(0,10) }}　{{ extra.text }}
          </p>
          <button v-if="o.orderState === 'UNPAID'" :disabled="locked" class="primary" @click="h.payLine(o)">去缴费</button>
        </article>
      </section>
      <section v-else-if="tab === 'note'">
        <PatientIntake v-if="canReport" :key="visit.bookingRevision" :record="detail" :unavailable="failed" @saved="saved" @reload="load"/>
        <article v-if="detail.note">
          <h3>门诊病历</h3>
          <small>第 {{ detail.note.revision }} 版　{{ detail.note.updatedAt?.replace('T', ' ').slice(0,16) }}</small>
          <dl>
            <dt>主诉</dt><dd>{{ detail.note.complaint || '暂未记录' }}</dd>
            <dt>现病史</dt><dd>{{ detail.note.history || '暂未记录' }}</dd>
            <dt>过敏史</dt><dd>{{ detail.note.allergy || '暂未记录' }}</dd>
            <dt>诊断</dt><dd>{{ detail.note.diagnosis || '暂未记录' }}</dd>
            <dt>处理意见</dt><dd>{{ detail.note.advice || '暂未记录' }}</dd>
          </dl>
          <ChartFieldsEditor v-if="detail.note.details" readonly :model-value="detail.note.details" />
        </article>
        <p v-else class="empty">暂无医生填写的病历</p>
      </section>
      <section v-else-if="tab === 'fees'" class="fee-sheet">
        <PatientBill :key="id" :visit="visit" :receipts="detail.receipts" :orders="detail.orders" />
        <div class="row">
          <b>累计实收 {{ money(detail.receipts.reduce((s, r) => s + r.amount, 0)) }}</b>
          <SavePdf class="last" label="费用" :paper="() => feesPaper(detail!)" />
        </div>
        <article v-for="r in detail.receipts" :key="r.id">
          <div class="row">
            <span>{{ r.method }} · {{ r.itemName || detail.orders.find(i => i.id === r.orderId)?.itemName || '挂号费' }}</span>
            <strong class="last">{{ money(r.amount) }}</strong>
          </div>
          <p>{{ r.createdAt.replace('T',' ').slice(0,19) }}　{{ channels[r.payChannel] }} · 模拟</p>
          <small>流水 #{{ r.id }}　经办 {{ r.actor }}</small>
          <p v-if="r.tradeNo">商户单号　{{ r.tradeNo }}</p>
          <p v-if="r.originalNo">原收款单　{{ r.originalNo }}</p>
        </article>
      </section>
      <section v-else>
        <VisitSteps :record="detail" />
        <article v-for="e in detail.events" :key="e.id">
          <b>{{ e.activity }}</b><p>{{ e.createdAt.replace('T', ' ').slice(0,19) }} · {{ e.actor }}</p>
        </article>
      </section>
    </template>
  </ElDrawer>
</template>

<style scoped>
.visit-heading {background:var(--night-tint-mint, #eaf7f4); border-radius:16px; padding:16px; margin-bottom:12px}
.visit-heading .patient-id > span:first-child {color:var(--night-copy-mint, #00695d)}
.visit-heading small,.visit-heading .encounter-place,.visit-heading h2 {color:var(--night-title, #184943)}
.row {display:flex; gap:9px; align-items:center; flex-wrap:wrap}
.tabs {display:flex; margin:18px 0 10px;gap:2px}
.tabs button {flex:1; padding:10px 2px; min-height:46px; font-size:14px}
.tabs button:first-child {flex:1.35}
.tab-short {display:none}
.focused-order {border-top:2px solid var(--teal)}
@media(max-width:389px) {
  .tabs button:first-child {flex:1}
  .tab-full {display:none}
  .tab-short {display:inline}
}
:global(html.care-large .app-visit .tab-full) {display:none}
:global(html.care-large .app-visit .tab-short) {display:inline;font-size:18px}
.tabs .active {color:var(--action); box-shadow:inset 0 -3px var(--action);font-weight:650}
article {padding:16px 0; border-bottom:1px solid var(--line);overflow-wrap:anywhere}
p {margin:7px 0;line-height:1.6}
small,dt {color:var(--muted)}
dt {margin-top:14px}
dd {white-space:pre-wrap;margin:4px 0;line-height:1.6}
</style>
