<script setup lang="ts">
import DoctorDirectory from './clinical/DoctorDirectory.vue'
import Experience from './clinical/Experience.vue'
import FollowUp from './clinical/FollowUp.vue' 
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import PatientTextSize from './PatientTextSize.vue'
import { useHis } from '../store'
import { useRoute } from 'vue-router'
import { money, states, ticket } from '../utils'
import { slotText } from '../appointments'
import Patient from './Patient.vue'
import { buildArrivalView } from './arrival/arrival'
import AccountSettings from './AccountSettings.vue'
import Waitlist from './Waitlist.vue'
import MessageList from './MessageList.vue'
import PrescriptionList from './rx/PrescriptionList.vue'
import HealthRecords from './health-records/HealthRecords.vue'
import ReportCenter from './report-center/ReportCenter.vue'
const Guide = defineAsyncComponent(() => import('./Guide.vue'))
withDefaults(defineProps<{ brand?: string }>(), { brand: '东软云医疗' })
const h = useHis(),
  route = useRoute()
const tabs = [
  { key: 'patient', label: '首页', icon: 'FileHeart' },
  { key: 'records', label: '就诊档案', icon: 'FolderClock' },
  { key: 'guide', label: '院内导览', icon: 'Map' },
  { key: 'inbox', label: '消息', icon: 'Bell' },
  { key: 'profile', label: '我的', icon: 'UserRound' },
]
const delegated = computed(() => h.board.actor.ownerId !== h.board.actor.patientId)
const page = computed(() => String(route.params.page || 'patient'))
const disconnected = ref(!navigator.onLine)
function networkChanged() {
  disconnected.value = !navigator.onLine
  // All tabs share one connectivity state. Keep stale directions hidden until the board refresh succeeds.
  h.offline = true
  if (!disconnected.value) void h.refresh(h.day, true)
}
onMounted(() => {
  if (disconnected.value) h.offline = true
  window.addEventListener('offline', networkChanged)
  window.addEventListener('online', networkChanged)
})
onBeforeUnmount(() => {
  window.removeEventListener('offline', networkChanged)
  window.removeEventListener('online', networkChanged)
})
const owned = computed(() => h.visits.filter(v => v.patientId === h.board.actor.patientId))
const ids = computed(() => new Set(owned.value.map(v => v.id)))
const due = computed(() => h.orders.filter(o => ids.value.has(o.registerId) && o.orderState === 'UNPAID'))
const unread = computed(() => (h.board.bulletins||[]).filter(m=>!m.read).length + h.board.messages.filter((e) => e.id > h.board.read).length + (h.board.waitlist?.filter(w=>w.state==='OFFERED').length||0))
const latest = computed(() => {
  if (h.offline || disconnected.value || page.value === 'patient') return
  const revisit=owned.value.find(v=>v.returnLine?.state==='CALLED'&&v.visitState==='IN_VISIT')
  if(revisit?.returnLine)return {
    announceKey:'return-'+revisit.id+'-'+revisit.returnLine.revision,
    headline:'回诊已叫到 '+ticket(revisit.returnLine.number),
    nextStep:h.doctor(revisit.doctorId)?.room||'请联系分诊台核对诊室'
  }
  const visit = owned.value.find(v => v.visitState === 'CALLED' && v.visitDay === h.today)
  if (visit) return buildArrivalView({
    visit,
    activePatientId: h.board.actor.patientId,
    doctor: h.doctor(visit.doctorId),
  })
})
const records = ref('全部')
const choices = ['全部', '待缴费', '报告', '处方', '健康时间轴']
const recordDoctors = computed(()=>[...(h.board.pastDoctors||[]),...(h.board.doctors||[])])
watch(()=>h.data?.actor.patientId,()=>{records.value='全部'})
watch(() => route.query?.section, section => {
  if (section === 'payment') records.value = '待缴费'
  if (section === 'reports') records.value = '报告'
  if (section === 'pharmacy') records.value = '处方'
  if (section === 'health') records.value = '健康时间轴'
  if (section === 'records') records.value = '全部'
}, { immediate: true })
const visits = computed(() =>
  owned.value.filter(
    (v) =>
      records.value === '全部' ||
      h.orders.some(
        (o) =>
          o.registerId === v.id &&
          (records.value === '处方' ? o.kind === 'RX' : o.orderState === 'UNPAID'),
      ),
  ),
)
type ReportTarget = { visitId: number; itemId?: number; tab?: 'orders' | 'fees' }
function viewHealthItem({visitId,itemId,tab}:ReportTarget){
  if(h.offline||disconnected.value||!navigator.onLine||h.busy||h.detailId||h.checkout||!ids.value.has(visitId))return
  if(itemId!==undefined&&!h.orders.some(o=>o.id===itemId&&o.registerId===visitId&&
    (o.kind==='RX'||(o.orderState==='DONE'&&o.report?.trim()&&(!o.progress||o.progress.stage==='COMPLETED')))))return
  h.view(visitId,tab||'orders',itemId||0)
}
function viewReportItem({ visitId, itemId, tab }: ReportTarget) {
  if (!ids.value.has(visitId) || h.detailId || h.checkout) return
  if (itemId != null && !h.orders.some(o => o.id === itemId && o.registerId === visitId && o.kind !== 'RX')) return
  h.view(visitId, tab || 'orders', itemId || 0)
}
function payPrescription(target:Required<Pick<ReportTarget,'visitId'|'itemId'>>) {
  if (!navigator.onLine || h.offline || disconnected.value || h.busy || h.detailId || h.checkout || !ids.value.has(target.visitId)) return
  const line=h.unpaidFor(target.visitId).find(o=>o.kind==='RX' && o.id===target.itemId && o.registerId===target.visitId)
  if(line) h.payLine(line)
}
function payReportItem({ visitId, itemId }: ReportTarget) {
  if (disconnected.value || h.offline || h.busy || h.checkout || !navigator.onLine) return
  if (!owned.value.some(v => v.id === visitId && v.visitState === 'IN_VISIT')) return
  const line = h.unpaidFor(visitId).find(o => o.id === itemId && o.kind !== 'RX')
  if (line) h.payLine(line)
}
</script>
<template>
  <div class="care-app">
    <header>
      <RouterLink to="/patient"><img src="/mark.svg" alt="" /><b>{{ brand }}</b></RouterLink>
      <PatientTextSize />
      <RouterLink
        to="/profile"
        class="care-person"
        :aria-label="
          (delegated ? '正在代办 · ' : '当前就诊人 · ') + h.board.profile?.realName + '，切换就诊人'
        "
        ><span class="acting" v-if="delegated">代办中</span>{{ h.board.profile?.realName
        }}<I name="ChevronDown" :size="15"
      /></RouterLink>
    </header>
    <nav aria-label="患者导航">
      <RouterLink
        v-for="tab in tabs"
        :key="tab.key"
        :aria-label="tab.label"
        :aria-current="page === tab.key ? 'page' : undefined"
        :class="{ selected: page === tab.key }"
        :to="'/' + tab.key"
      >
        <I :name="tab.icon" :size="20" /><span class="nav-caption">{{ tab.label }}</span
        ><span class="nav-short" v-if="tab.key === 'records' || tab.key === 'guide'">{{
          tab.key === 'records' ? '档案' : '导览'
        }}</span
        ><em v-if="tab.key === 'inbox' && unread">{{ unread > 9 ? '9+' : unread }}</em>
      </RouterLink>
    </nav>
    <main>
      <p v-if="disconnected || h.offline" class="warning" role="status">
        {{ disconnected ? '连接暂时中断，请以现场叫号为准。' : '正在重新同步，暂以现场叫号为准。' }}
      </p>
      <div v-else-if="latest" role="status" aria-live="polite" aria-atomic="true">
        <RouterLink class="callout" to="/patient" :key="latest.announceKey">
          <I name="Megaphone" /><span>{{ latest.headline }}。{{ latest.nextStep }}</span>
        </RouterLink>
      </div>
      <template v-if="page === 'patient'">
        <div class="notice" v-if="h.board.settings.notice">
          <I name="Megaphone" :size="16" />{{ h.board.settings.notice }}
        </div>
        <Patient :disconnected="disconnected">
          <div class="care-quick">
            <button class="appointment" @click="h.openRegistration()">
              <I name="CalendarPlus" :size="21" />预约挂号<I name="ArrowRight" class="last" />
            </button>
            <button @click="h.show = 'assistant'"><I name="Sparkles" />智能导诊</button>
            <RouterLink to="/records" @click="records = '待缴费'"
              ><I name="WalletCards" />门诊缴费 <em v-if="due.length">{{ due.length }}</em></RouterLink
            >
            <RouterLink to="/records" @click="records = '报告'"><I name="ClipboardCheck" />查报告</RouterLink>
            <RouterLink to="/guide"><I name="Navigation" />3D 导览</RouterLink>
          </div>
          <DoctorDirectory :key="h.board.actor.patientId??0"/>
        </Patient>
      </template>
      <Guide v-else-if="page === 'guide'" />
      <section v-else class="panel patient-section">
        <div class="care-section-title">
          <h1>{{ page === 'profile' ? '个人中心' : page === 'inbox' ? '消息中心' : '就诊档案' }}</h1>
          <button type="button" class="link" @click="h.show = 'assistant'">
            <I name="Sparkles" :size="17" />智能导诊
          </button>
        </div>
        <AccountSettings v-if="page === 'profile'" />
        <template v-else-if="page === 'inbox'"><Waitlist inbox /><FollowUp :key="h.board.actor.patientId??0"/><MessageList /></template>
        <template v-else>
          <div class="tabs record-tabs" role="group" aria-label="就诊档案栏目">
            <button v-for="key in choices" :key="key" :aria-pressed="records === key" :class="{ on: records === key }"
              @click="records = key; if (route.query?.section) $router.replace('/records')">
              {{ key }}
            </button>
          </div>
          <HealthRecords v-if="records === '健康时间轴'"
            :key="h.board.actor.patientId ?? 'no-card'" :patient-id="h.board.actor.patientId"
            :visits="h.visits" :orders="h.orders" :doctors="recordDoctors"
            :offline="disconnected||h.offline" @view="viewHealthItem"/>
          <ReportCenter
            v-else-if="records === '报告'"
            :key="h.board.actor.patientId ?? 'no-card'"
            :active-patient-id="h.board.actor.patientId"
            :visits="owned"
            :orders="h.orders"
            :doctors="h.board.doctors"
            :past-doctors="h.board.pastDoctors"
            :services="h.board.services"
            :offline="disconnected"
            :syncing="!disconnected && h.offline"
            :busy="h.busy || !!h.checkout"
            @view="viewReportItem"
            @pay="payReportItem"
          />
          <template v-else>
            <div class="file-row" v-for="v in visits" :key="v.id">
              <div class="row">
                <strong>{{ h.doctor(v.doctorId)?.department || '门诊' }} · {{ h.doctor(v.doctorId)?.name || '医生信息待更新' }}</strong
                ><small class="last">{{ (disconnected || h.offline) && ['BOOKED', 'WAITING', 'CALLED'].includes(v.visitState)
                  ? '待同步' : states[v.visitState] }}</small>
              </div>
              <p>{{ v.visitDay }} {{ slotText(v.slotCode) }}　{{ ticket(v.queueNo) }}</p>
              <button
                v-if="records!=='处方' && h.unpaidFor(v.id).length > 1"
                class="primary"
                @click="h.payTogether(v.id)"
                :disabled="disconnected || h.offline || h.busy || !!h.checkout"
              >
                合并缴费 · {{ h.unpaidFor(v.id).length }} 项
              </button>
              <PrescriptionList v-if="records==='处方'" :key="v.patientId+'-'+v.id"
                :visit-id="v.id" :items="h.orders" :offline="disconnected||h.offline"
                :busy="h.busy||!!h.checkout||!!h.detailId" @view="viewHealthItem" @pay="payPrescription" />
              <div v-for="o in (records==='处方'?[]:due.filter((i) => i.registerId === v.id))" :key="o.id" class="row">
                {{ o.itemName
                }}<button class="link last" :disabled="disconnected || h.offline || h.busy || !!h.checkout" @click="h.payLine(o)">
                  缴费 {{ money(o.quantity * o.unitPrice) }}
                </button>
              </div>
              <div class="row file-actions">
                <button @click="h.view(v.id, 'note')">病历</button
                ><button @click="h.view(v.id, 'orders')">报告与处方</button
                ><button @click="h.view(v.id, 'fees')">支付记录</button>
              </div>
              <div class="row repeat-actions" v-if="v.visitState==='FINISHED'">
                <button type="button" class="link" v-if="h.board.doctors.some(d=>d.id===v.doctorId)" :disabled="h.offline||h.busy" @click="h.openRegistration(v.doctorId)">再约这位医生</button>
                <Experience :visit="v" :key="v.patientId+'-'+v.id" />

              </div>
            </div>
            <p v-if="!visits.length" class="empty">暂无符合条件的就诊记录</p>
          </template>
        </template>
      </section>
      <footer v-if="h.board.settings.hotline">
        门诊服务电话　<a
          v-if="/^[0-9() +\-]{3,22}$/.test(h.board.settings.hotline)"
          :href="'tel:' + h.board.settings.hotline"
          >{{ h.board.settings.hotline }}</a
        ><span v-else>{{ h.board.settings.hotline }}</span>
      </footer>
    </main>
  </div>
</template>
<style scoped>
.care-app {
  min-height: 100svh;
  background: var(--night-well, #f1f7f5);
  color: var(--night-title, #1d4142);
  --gap: 24px;
  padding: 0 max(4vw, 18px) 60px;
}
.care-app > header,
.care-app main,
.care-app nav {
  max-width: 1080px;
  margin: auto;
}
.care-app > header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 78px;
}
.care-app > header a {
  display: flex;
  gap: 10px;
  align-items: center;
}
.care-app > header b {
  font-size: 21px;
  letter-spacing: 0.5px;
}
.care-app > header img {
  width: 38px;
}
.large-type {
  margin-left: auto;
  margin-right: 15px;
}
.care-person .acting {
  display: inline-block;
  font-size: 13px;
  border-radius: 6px;
  padding: 2px 7px;
  color: var(--night-copy-amber, #673706);
  background: var(--night-tint-amber, #ffedbd);
  margin-right: 6px;
}
.nav-short {
  display: none;
}
@media screen and (max-width: 370px) {
  .care-app nav a:has(.nav-short) .nav-caption {
    display: none;
  }
  .care-app nav a .nav-short {
    display: inline;
  }
}
.care-person {
  max-width: 35%;
  overflow-wrap: anywhere;
  line-height: 1.25;
  color: var(--night-copy-mint, #126f64);
  font-weight: 600;
}
.care-app nav {
  display: flex;
  gap: 32px;
  align-items: center;
  border-bottom: 1px solid var(--night-edge, #d9e8e4);
  margin-bottom: 25px;
}
.care-app nav a {
  position: relative;
  display: flex;
  align-items: center;
  gap: 9px;
  color: var(--night-copy, #56726e);
  font-size: 15px;
  padding: 12px 0 15px;
  border-bottom: 3px solid transparent;
}
.care-app nav .selected {
  color: var(--night-copy-mint, #007366);
  font-weight: 650;
  border-color: #007366;
}
.care-app em {
  font-size: 11px;
  line-height: 16px;
  min-width: 16px;
  padding: 0 4px;
  font-style: normal;
  text-align: center;
  background: #cd4836;
  color: white;
  border-radius: 10px;
  position: absolute;
  right: -13px;
  top: 2px;
}
.care-app :deep(.patient-card) {
  position: relative;
  top: 0;
  padding: 24px;
  background: linear-gradient(110deg, #00595a, #008877);
  border-radius: 18px;
}
.care-app :deep(.patient-card img) {
  opacity: 0.88;
  width: 61%;
}
.care-app :deep(.patient-card strong) {
  margin: 17px 0 4px;
}
.care-app :deep(.care-tools) {
  position: sticky;
  top: 18px;
}
.care-quick {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 9px;
  margin-top: 14px;
}
.care-quick > * {
  display: flex;
  align-items: center;
  background: var(--night-surface, #fff);
  padding: 15px;
  border-radius: 12px;
  gap: 9px;
  color: var(--night-copy-mint, #194e49);
  font-weight: 570;
  position: relative;
}
.care-quick svg {
  color: var(--night-copy-mint, #008678);
}
.care-quick em {
  right: 6px;
  top: 6px;
}
.care-quick .appointment {
  grid-column: span 2;
  background: #007668;
  padding: 16px;
  font-size: 16px;
  color: white;
}
.appointment svg {
  color: white;
}
.care-doctors {
  margin-top: 16px;
  padding: 15px 17px;
  background: var(--night-surface, white);
  border-radius: 12px;
}
.care-doctors summary {
  cursor: pointer;
  font-weight: 580;
}
.care-doctors select {
  width: 100%;
  margin: 16px 0 6px;
  padding: 9px;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: var(--night-surface, white);
}
.care-doctors button {
  display: flex;
  width: 100%;
  justify-content: space-between;
  text-align: left;
  align-items: center;
  padding: 13px 0;
  border-bottom: 1px solid var(--line);
}
.care-doctors small {
  display: block;
  color: var(--mid);
  margin-top: 4px;
}
.care-doctors button > span + span {
  text-align: right;
}
.callout,
.notice {
  display: flex;
  align-items: center;
  background: var(--night-tint-amber, #fff0d6);
  color: var(--night-copy-amber, #8d4900);
  border-radius: 12px;
  gap: 10px;
  padding: 13px 17px;
  margin-bottom: 18px;
  overflow-wrap: anywhere;
}
.notice {
  background: var(--night-tint-mint, #e2f1ec);
  color: var(--night-copy-mint, #15554e);
}
.patient-section {
  max-width: 780px;
  margin: auto;
  padding: 26px;
}
.care-section-title {
  display:flex;
  align-items:center;
  flex-wrap:wrap;
  justify-content:space-between;
  gap:6px;
  margin-bottom:14px;
}
.care-section-title .link { min-height:44px }
.patient-section h1 {
  margin: 0;
  font-size: 22px;
}
.file-row {
  border-top: 1px solid var(--line);
  padding: 18px 0;
}
.file-row p,
footer {
  color: var(--mid);
  margin: 8px 0;
}
.file-row .row {
  flex-wrap: wrap;
}
.file-actions {
  color: var(--teal);
  margin-top: 15px;
  gap: 22px;
  font-weight: 580;
}
@media (max-width: 900px) {
  .care-app > header a {
    gap: 6px;
  }
  .care-app > header b {
    white-space: nowrap;
  }
  .large-type {
    margin-right: 10px;
  }
  .care-app > header .care-person {
    display: block;
    max-width: 29%;
    text-overflow: ellipsis;
    overflow: hidden;
    white-space: nowrap;
  }
  .care-app .care-person .acting {
    width: fit-content;
    display: block;
    margin: 0 0 2px auto;
    font-size: 12px;
  }
  .care-app > header .care-person {
    text-align: right;
  }
  .care-app > header .care-person svg {
    vertical-align: middle;
  }
  .file-actions button {
    min-height: 40px;
  }
  .care-app {
    padding: 0 15px calc(95px + env(safe-area-inset-bottom));
    --gap: 15px;
  }
  .care-app > header {
    height: 68px;
  }
  .care-app > header b {
    font-size: 18px;
  }
  .care-app > header img {
    width: 32px;
  }
  .care-app nav {
    position: fixed;
    z-index: 24;
    bottom: 0;
    left: 0;
    right: 0;
    margin: 0;
    gap: 0;
    justify-content: space-around;
    background: var(--night-surface, white);
    padding: 7px 0 calc(env(safe-area-inset-bottom) + 5px);
    box-shadow: 0 -4px 24px #2143390b;
    border-top: 1px solid var(--night-edge, #dae7e4);
  }
  .care-app nav a {
    flex: 1;
    font-size: 12px;
    flex-direction: column;
    gap: 5px;
    padding: 6px 0;
    border: none;
  }
  .care-app nav em {
    right: 14%;
    top: 2px;
  }
  .care-app :deep(.care-tools) {
    position: static;
  }
  .care-app :deep(.patient-layout) {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
  }
  .care-app :deep(.patient-card) {
    padding: 20px;
  }
  .care-app :deep(.patient-card img) {
    width: 51%;
  }
  .care-quick {
    grid-template-columns: repeat(4, 1fr);
    gap: 7px;
  }
  .care-quick > * {
    padding: 13px 0;
    font-size: 13px;
    flex-direction: column;
    gap: 6px;
  }
  .care-quick .appointment {
    flex-direction: row;
    grid-column: span 4;
  }
  .care-doctors {
    margin-top: 10px;
  }
  .patient-section {
    padding: 20px 16px;
  }
}
.tabs.record-tabs{display:flex;flex-wrap:wrap;gap:2px 10px;justify-content:flex-start;overflow:visible;height:auto}
.tabs.record-tabs button{flex:0 0 auto;min-height:44px;padding:0 4px;white-space:nowrap}
@media(max-width:479px){
  .tabs.record-tabs{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));width:100%;padding:0;gap:0 4px}
  .tabs.record-tabs button{padding:0;min-width:0;justify-content:center;font-size:14px}
  .tabs.record-tabs button:last-child{grid-column:1/-1;justify-content:center;background:var(--pale,#eff6ff);border-radius:6px;color:#1d4ed8;margin:3px 0 8px}
  :global(html.dr-night .tabs.record-tabs button:last-child){background:#16334c;color:#bae6fd}
}
</style>
