<script setup lang="ts">
import type { Paper, PaperRow } from '../paper'
import SavePdf from './SavePdf.vue'
import { usePatientBack } from '../patientBack'
import { computed, ref, onMounted, onBeforeUnmount, watch, nextTick, onActivated, onDeactivated } from 'vue'
import { useRouter } from 'vue-router'
import { ElDrawer } from 'element-plus'
import ChartDock from '../desk/ChartDock.vue'
import ChartContext from '../desk/ChartContext.vue'
import { guardEdit } from '../desk/workspace'
import { useHis } from '../store'
import { api, ApiFailure } from '../api'
import type { Detail } from '../types'
import { useNoteDraft } from '../useNoteDraft'
import VisitHistory from './VisitHistory.vue'
import PatientIntake from './PatientIntake.vue'
import ClinicalContext from './ClinicalContext.vue'
import ClinicalProgress from './ClinicalProgress.vue'
import { money, problem, ticket, vid, time, states, status, kinds, confirm } from '../utils'
import OrderForm from './OrderForm.vue'
import { unresolved } from './rx/stages'
import PresetChooser from './PresetChooser.vue'
import type { Preset } from '../templates'
import { success } from '../utils'
import OrderActions from './OrderActions.vue'
import OrderDocument from './OrderDocument.vue'
import ChartFieldsEditor from './clinical/ChartFieldsEditor.vue'
import ChartVersions from './clinical/ChartVersions.vue'
import FollowUp from './clinical/FollowUp.vue'
import AmendmentForm from './clinical/AmendmentForm.vue'
import ExamReservation from './clinical/ExamReservation.vue'
import VisitNursing from './nursing/VisitNursing.vue'
import VisitSteps from './VisitSteps.vue'
import PatientTextSize from './PatientTextSize.vue'
import PatientBill from './patient-bill/PatientBill.vue'
import { slotText, arrivalHint } from '../appointments'
import { channels } from '../payments'
const props = defineProps<{ dockId?: number; initialTab?: string }>()
const emit = defineEmits<{ dismiss: []; modified: [state:boolean] }>()
const dock=ref<InstanceType<typeof ChartDock>>()
const router = useRouter()
const h = useHis(),
  id = props.dockId || h.detailId
const identity = props.dockId ? h.visit(id) : undefined
const eligible = computed(() => {
  if (!props.dockId) return h.detailId === id
  const visit = h.visit(id)
  return !!identity && !!visit && h.role === 'DOCTOR' &&
    identity.doctorId === h.board.actor.doctorId && visit.doctorId === identity.doctorId && visit.patientId === identity.patientId
})
const front = ref(true)
const verifying = ref(!!props.dockId)
const detail = ref<Detail>(),
  editing = ref(false),
  failed = ref(false),
  compose = ref(false)
const tab = ref(props.dockId ? props.initialTab || 'note' : h.detailTab === 'intake' ? 'note' : h.detailTab || 'orders')
watch(tab,()=>{ if (props.dockId) nextTick(()=>dock.value?.top()) })
const canReport = computed(() => h.role === 'PATIENT' && detail.value &&
  ['BOOKED', 'WAITING', 'CALLED', 'IN_VISIT'].includes(detail.value.visit.visitState) &&
  !['SUSPENDED', 'EXPIRED'].includes(detail.value.visit.arrivalStatus || ''))
// When a patient opens one report, present that item first without changing the source or print order.
const focusOrder = h.role === 'PATIENT' ? h.detailOrderId : 0
const visibleOrders = computed(() => {
  const list = detail.value?.orders || []
  const match = focusOrder && list.find(o => o.id === focusOrder)
  return match ? [match, ...list.filter(o => o.id !== focusOrder)] : list
})
const base = '/visits/' + id
const {
  draft,
  dirty,
  revision: draftRevision,
  writing,
  error: draftError,
  conflict,
  status: draftStatus,
  synchronize,
  markDirty,
  flush,
  clearDraft,
  canClose,
} = useNoteDraft(base)
const v = computed(() => detail.value!.visit),
  doc = computed(() => h.doctor(v.value.doctorId))
const active = computed(() => v.value.visitState === 'IN_VISIT')
const editable = computed(() => active.value && h.can('DOCTOR'))
const patientLabel = () => {
  const visit=detail.value?.visit || identity
  return visit ? visit.realName+' · '+vid(visit.id) : vid(id)
}
if(props.dockId) {
  const changed=computed(()=>dirty.value || compose.value)
  watch(changed,x=>emit('modified',x))
  guardEdit({scope:'clinic',label:patientLabel,dirty:()=>changed.value})
}
const labels: Record<string, string> = {
  orders: '项目与报告',
  note: '门诊病历',
  fees: '费用明细',
  timeline: '就诊轨迹',
  history: '既往就诊',
}
function applyNote(p: Preset) {
  if (!editable.value || activeRx.value || !draft.value || p.kind !== 'NOTE') return
  let changes = 0
  for (const key of ['complaint', 'history', 'advice'] as const) {
    if (!draft.value[key]?.trim() && p.fields[key]) {
      draft.value[key] = p.fields[key]
      changes++
    }
  }
  if (changes) {
    markDirty()
    success('已填入 ' + changes + ' 项，请核实后保存')
  } else success('没有可填入的空白项，现有病历已保留')
}
const confirmed = computed(() => !!detail.value?.note?.confirmedAt)
const activeRx = computed(
  () =>
    confirmed.value &&
    detail.value?.orders.some((o) => o.kind === 'RX' && ['UNPAID', 'PAID', 'DONE'].includes(o.orderState)),
)
const openTech = computed(
  () =>
    detail.value?.orders.filter((o) => o.kind !== 'RX' && ['PAID', 'UNPAID'].includes(o.orderState)).length ||
    0,
)
const pendingCount = computed(
  () => detail.value?.orders.filter((o) => unresolved(o) || ['UNPAID', 'PAID'].includes(o.orderState)).length || 0,
)
const finishHint = computed(() =>
  dirty.value
    ? '请先保存病历'
    : pendingCount.value
      ? '待处理项目 ' + pendingCount.value + ' 项'
      : !confirmed.value
        ? '请核对病历并确认诊断'
        : '项目已处理完毕，可结诊',
)
const mode = computed(() => ['WAITING', 'CALLED'].includes(v.value.visitState))
let timer = 0,
  seq = 0
async function load(init = false) {
  if (!front.value || !eligible.value) return
  const n = ++seq
  try {
    const data = await api<Detail>(base)
    if (n !== seq || !front.value || !eligible.value) return
    if (data.visit.id !== id || (identity && (data.visit.patientId !== identity.patientId || data.visit.doctorId !== identity.doctorId)) || (h.role === 'PATIENT' && data.visit.patientId !== h.board?.actor.patientId)) {
      detail.value = undefined
      failed.value = true
      return
    }
    // Raw lines, PDF and the patient summary must describe the same visit.
    detail.value = {
      ...data,
      receipts: data.receipts.filter(r => r.registerId === id),
      orders: data.orders.filter(o => o.registerId === id),
    }
    failed.value = false
    synchronize(data, init)
    verifying.value = false
  } catch (e) {
    if (n !== seq) return
    if (e instanceof ApiFailure && [401, 403, 404].includes(e.status ?? 0)) detail.value = undefined
    failed.value = true
    if (init) problem(e)
  }
}
function syncIntake(item: NonNullable<Detail['intake']>) {
  if (detail.value && h.detailId === id && detail.value.visit.patientId === h.board.actor.patientId) {
    seq++
    detail.value.intake = item
    void h.refresh(h.day, true)
  }
}
async function checkIn() {
  if (await h.checkIn(v.value)) await load()
}
function changeBooking() {
  h.detailId = 0
  h.moveBooking(v.value)
}
async function step(action: string) {
  if (dirty.value) {
    problem(new Error('请先保存病历修改'))
    return
  }
  if (await h.transition(v.value, action, !props.dockId)) {
    await load()
    if (action === 'start') tab.value = 'note'
    if (['finish', 'cancel'].includes(action)) tab.value = 'timeline'
  }
}
async function save() {
  if (editing.value || h.busy || !dirty.value || conflict.value || activeRx.value) return
  editing.value = true
  seq++
  try {
    if (!(await flush())) return
    const ok = await h.act(
      base + '/note?draftRevision=' + draftRevision.value,
      draft.value,
      '病历已保存',
      'PUT',
    )
    await load(ok)
  } finally {
    editing.value = false
  }
}
async function confirmDiagnosis() {
  if (!draft.value || h.busy || dirty.value) return
  if (
    !(await confirm(
      patientLabel()+'，请核对本次医技结果和已保存的诊断「' + draft.value.diagnosis + '」。确认后可开立处方。',
      '确认诊断',
      '确认诊断',
    ))
  )
    return
  if (await h.act(base + '/diagnosis', { revision: draft.value.revision }, '诊断已确认')) {
    compose.value = false
    await load(true)
    tab.value = 'orders'
  }
}
watch(
  () => h.paymentRevision,
  () => load(),
)
watch(confirmed, () => {
  compose.value = false
})
function close() {
  if (props.dockId) {emit('dismiss');return}
  h.detailId = 0
}
async function before(done: () => void) {
  if (editing.value || h.busy) return
  if (compose.value && !(await confirm(patientLabel()+' 的开单内容尚未提交，确定放弃吗？','关闭就诊详情','放弃并关闭'))) return
  if (await canClose()) done()
}
function visitPaper(): Paper {
  const item = v.value
  return {
    title: '门诊挂号凭证',
    subtitle: '就诊号  ' + vid(item.id) + '    /    ' + states[item.visitState],
    rows: [
      ['就诊人', item.realName],
      ['就诊时间', item.visitDay + '  ' + slotText(item.slotCode)],
      ['就诊地点', [doc.value?.department, doc.value?.room].filter(Boolean).join('  ')],
      ['接诊医生', doc.value?.name || '待确认'],
      ['候诊号', ticket(item.queueNo)],
      ['挂号费', money(item.registrationFee)],
      ['就诊提示', '请留意就诊卡上的报到时间与地点。改约、退号后以最新状态为准。'],
    ],
  }
}
function feesPaper(): Paper {
  const d = detail.value!
  const rows: PaperRow[] = [
    ['就诊人', d.visit.realName],
    ['累计实收', money(d.receipts.reduce((n, r) => n + r.amount, 0))],
  ]
  for (const r of d.receipts) {
    const name =
      r.itemName || (r.orderId ? d.orders.find((i) => i.id === r.orderId)?.itemName : '挂号费') || '门诊项目'
    rows.push([
      r.method + '  #' + r.id,
      [
        name + '    ' + money(r.amount) + '    ' + channels[r.payChannel],
        r.createdAt.replace('T', ' ').slice(0, 19),
        '经办  ' + r.actor,
        r.sourceActor ? '原收款人  ' + r.sourceActor : '',
        r.tradeNo ? '商户单号  ' + r.tradeNo : '',
        r.bundleNo ? '合并付款单  ' + r.bundleNo : '',
        r.gatewayNo ? '渠道流水  ' + r.gatewayNo : '',
        r.originalNo ? '原收款单  ' + r.originalNo : '',
      ]
        .filter(Boolean)
        .join('\n'),
    ])
  }
  return {
    title: '门诊费用明细',
    subtitle: vid(d.visit.id) + '    /    就诊日  ' + d.visit.visitDay + '    /    模拟收退款流水',
    rows,
  }
}
function print() {
  window.print()
}
function startUpdates(init=false){
  front.value=true
  void load(init)
  clearInterval(timer)
  timer=window.setInterval(()=>{
    if (!h.busy && !editing.value && !document.hidden) void load()
  },5500)
}
function pause() {
  front.value=false
  seq++
  clearInterval(timer)
  if (props.dockId && detail.value) {
    detail.value.sharedHistory=undefined
    verifying.value=true
  }
}
onMounted(()=>startUpdates(true))
onDeactivated(pause)
onActivated(()=>{if(!front.value) startUpdates()})
onBeforeUnmount(pause)
watch(()=>h.offline,off=>{
  if (!props.dockId || !front.value) return
  if (off) {
    seq++
    if(detail.value) detail.value.sharedHistory=undefined
  } else void load()
})
async function revertDraft() {
  if (editing.value || h.busy) return
  const reload = conflict.value === 'draft'
  const label = reload ? '载入最新版本' : '清除草稿'
  const prompt = reload
    ? '将放弃本页修改，载入服务器上的最新病历和本工号草稿。'
    : '将清除本工号在本次就诊的草稿。已正式保存的病历会保留。'
  if (!(await confirm(prompt, label, label))) return
  editing.value = true
  seq++
  try {
    if (reload || (await clearDraft())) await load(true)
  } finally {
    editing.value = false
  }
}
function beginOrder() {
  tab.value = 'orders'
  compose.value = true
}
async function follow() {
  if (dirty.value || h.busy || compose.value) return
  const day = v.value.visitDay
  if (h.day !== day) await h.pickDay(day)
  if (h.day !== day || h.detailId !== id || !h.visit(id)) return
  h.traceId = id
  h.show = ''
  close()
  await router.push('/trace')
}
function finishOrder() {
  compose.value = false
  load()
}
if (!props.dockId) usePatientBack(10, close)
</script>
<template>
  <component
    :is="dockId ? ChartDock : ElDrawer"
    ref="dock"
    :model-value="true"
    v-bind="dockId?{blocked:verifying || failed || h.offline}:{}"
    :before-close="before"
    :close-on-click-modal="false"
    size="730px"
    append-to-body
    class="encounter"
    :class="{ 'patient-detail': h.role === 'PATIENT' }"
    title="就诊详情"
    @close="close"
  >
    <template #header="{ titleId, titleClass }">
      <span :id="titleId" :class="titleClass">就诊详情</span>
      <PatientTextSize v-if="h.role === 'PATIENT'" />
    </template>
    <p v-if="dockId && verifying && !failed" role="status" class="hint">正在同步本次就诊信息…</p>
    <p v-if="failed" class="warning">记录同步失败 <button class="link" @click="load()">重试</button></p>
    <template v-if="eligible && detail && draft && (h.role !== 'PATIENT' || detail.visit.patientId === h.board?.actor.patientId)">
      <div class="summary">
        <p v-if="dockId && (detail.note?.allergy || detail.intake?.allergy)" class="dock-allergy">
          <I name="ShieldAlert" :size="15" />{{detail.note?.allergy ? '过敏史':'自述过敏情况 · 待核实'}}　{{detail.note?.allergy || detail.intake?.allergy}}
        </p>
        <div class="patient-id">
          <span>{{ ticket(v.queueNo) }}</span>
          <h2>{{ v.realName }}</h2>
          {{ v.gender }} · {{ v.age }} 岁<span class="tag last" :class="v.visitState">{{
            h.offline && ['BOOKED', 'WAITING', 'CALLED'].includes(v.visitState) ? '待同步' : states[v.visitState]
          }}</span>
        </div>
        <div class="encounter-place">
          <span>{{ v.visitDay }} {{ slotText(v.slotCode) }}</span>
          <span>{{ doc?.department }}</span
          ><span>{{ doc?.name }}</span
          ><span>{{ doc?.room }}</span>
        </div>
        <div class="id-strip">
          <small>{{ vid(v.id) }}　就诊卡号 {{ v.patientId }}</small>
          <SavePdf
            v-if="
              (h.role === 'PATIENT' || h.role === 'REG') &&
              ['BOOKED', 'WAITING', 'CALLED'].includes(v.visitState) &&
              !['SUSPENDED', 'EXPIRED'].includes(v.arrivalStatus || '')
            "
            label="凭证"
            :paper="visitPaper"
          />
          <button
            v-if="h.role === 'ADMIN'"
            class="link"
            :disabled="dirty || compose || h.busy"
            @click="follow"
          >
            <I name="Activity" :size="16" />追踪此单
          </button>
        </div>
      </div>
      <template v-if="['BOOKED', 'NO_SHOW', 'EXPIRED'].includes(v.visitState)">
        <p class="infobar">{{ h.offline ? '就诊状态待同步，请以现场提示为准。' : arrivalHint(v) }}</p>
        <div
          class="buttonrow"
          v-if="
            h.can('REG') ||
            (h.role === 'PATIENT' && v.visitState === 'BOOKED' && v.arrivalStatus !== 'EXPIRED')
          "
        >
          <button
            v-if="v.arrivalStatus === 'OPEN' || (h.can('REG') && v.arrivalStatus === 'LATE')"
            :disabled="h.busy || h.offline"
            class="primary"
            @click="checkIn"
          >
            {{ v.arrivalStatus === 'LATE' ? '窗口补报到' : '到院报到' }}
          </button>
          <button
            v-if="v.visitState === 'BOOKED' && v.arrivalStatus !== 'EXPIRED'"
            class="secondary"
            :disabled="h.busy || h.offline"
            @click="changeBooking"
          >
            改约时间
          </button>
          <button class="link danger last" :disabled="h.busy || h.offline" @click="step('cancel')">退号退款</button>
        </div>
      </template>
      <div class="buttonrow" v-if="mode">
        <template v-if="h.can('DOCTOR') && v.visitDay === h.today">
          <button v-if="v.visitDay === h.today" class="secondary" @click="step('call')">
            <I name="Megaphone" />{{ v.visitState === 'CALLED' ? '再次叫号' : '叫号' }}
          </button>
          <button v-if="v.visitState === 'CALLED'" class="secondary" @click="step('skip')">过号</button>
          <button class="primary" @click="step('start')"><I name="Stethoscope" />开始接诊</button>
        </template>
        <button v-if="h.can('REG', 'PATIENT')" class="link danger last" :disabled="h.busy || h.offline" @click="step('cancel')">
          退号退款
        </button>
      </div>
      <VisitNursing v-if="detail.nursing && (tab==='note' || (!dockId && h.role==='PATIENT'))" :key="v.id" :visit="v" :data="detail.nursing" :locked="failed" @changed="load()" />
      <VisitSteps v-if="!dockId && h.can('DOCTOR', 'PATIENT')" :record="detail" />
      <div class="tabs">
        <button
          v-for="(label, k) in labels"
          v-show="
            (k !== 'fees' || h.can('PATIENT', 'REG')) &&
            (k !== 'note' || h.can('DOCTOR', 'PATIENT')) &&
            (k !== 'history' || h.can('DOCTOR'))
          "
          :key="k"
          :aria-label="label"
          :aria-pressed="tab === k"
          @click="tab = k"
          :class="{ on: tab === k }"
        >
          <span v-if="h.role === 'PATIENT'" class="patient-tab-short" aria-hidden="true">{{
            k === 'orders' ? '报告' : k === 'fees' ? '费用' : k === 'timeline' ? '轨迹' : '病历'
          }}</span>
          <span class="tab-full">{{ label }}</span
          >{{ k === 'note' && dirty ? ' *' : '' }}
        </button>
      </div>
      <PatientIntake v-if="tab === 'note' && canReport"
        :key="[v.id, v.patientId, v.doctorId, v.bookingRevision].join('-')"
        :record="detail" :unavailable="failed" @saved="syncIntake" @reload="load()" />
      <ClinicalContext v-if="!dockId && tab === 'note' && h.role === 'DOCTOR' && !failed && !h.offline"
        :record="detail" compact @history="tab = 'history'" />
      <h3 v-if="canReport && tab === 'note' && detail.note" class="intake-chart-title">医生填写的病历</h3>
      <form v-if="tab === 'note' && (!canReport || detail.note)" class="form note" @submit.prevent="save">
        <p class="hint">
          {{
            draft.revision
              ? '第 ' + draft.revision + ' 版 · ' + draft.updatedAt?.replace('T', ' ').slice(0, 16)
              : editable
                ? '录入主诉后，可先保存病历再开单。'
                : '暂无病历记录。'
          }}
        </p>
        <p v-if="confirmed" class="infobar">
          已确诊 · {{ detail.note?.confirmedAt?.replace('T', ' ').slice(0, 16) }}
          <span v-if="editable && activeRx"> · 有效处方关联的病历已锁定</span>
        </p>
        <div v-if="editable && (!activeRx || dirty)" class="chart-tools">
          <div :class="conflict || draftError ? 'warning' : 'draft-status'" role="status">
            {{ draftStatus }}
            <button
              v-if="draftError && !conflict"
              type="button"
              class="link"
              :disabled="writing || editing"
              @click="flush"
            >
              重试保存
            </button>
          </div>
          <details v-if="conflict && detail.note">
            <summary>比对正式病历 · 第 {{ detail.note.revision }} 版</summary>
            <p>主诉　{{ detail.note.complaint }}</p>
            <p>现病史　{{ detail.note.history || '未填写' }}</p>
            <p>过敏史　{{ detail.note.allergy || '未填写' }}</p>
            <p>诊断　{{ detail.note.diagnosis || '未填写' }}</p>
            <p>处理意见　{{ detail.note.advice || '未填写' }}</p>
          </details>
          <PresetChooser v-if="!conflict && !activeRx && !editing" kind="NOTE" @apply="applyNote" />
        </div>
        <fieldset :disabled="!editable || activeRx || editing || !!conflict" @input="markDirty">
          <label
            >主诉<textarea
              v-model="draft.complaint"
              maxlength="500"
              required
              rows="2"
              placeholder="本次就诊的主要问题"
            />
          </label>
          <label>现病史<textarea v-model="draft.history" maxlength="1000" rows="3" /></label>
          <label>过敏史<input v-model="draft.allergy" maxlength="250" /></label>
          <ChartFieldsEditor v-if="h.can('DOCTOR','PATIENT')" v-model="draft.details"
            :readonly="!editable || !!activeRx || !!conflict || editing" />
          <label
            >诊断<textarea
              placeholder="查看报告后填写，无需医技项目时可直接填写"
              v-model="draft.diagnosis"
              maxlength="500"
              rows="2"
            />
          </label>
          <label>处理意见<textarea v-model="draft.advice" maxlength="1000" rows="3" /></label>
        </fieldset>
        <div class="buttonrow" v-if="editable">
          <button v-if="!activeRx" class="primary" :disabled="h.busy || editing || !dirty || !!conflict">
            保存病历
          </button>
          <button
            v-if="!confirmed && !dirty && draft.revision && draft.diagnosis.trim()"
            type="button"
            class="primary"
            :disabled="h.busy || !!openTech"
            @click="confirmDiagnosis"
          >
            确认诊断
          </button>
          <button
            v-if="dirty"
            type="button"
            class="secondary"
            :disabled="editing || h.busy"
            @click="revertDraft"
          >
            {{ conflict === 'draft' ? '载入最新版本' : '清除草稿' }}
          </button>
          <button v-if="draft.revision && !dirty" type="button" class="secondary" @click="beginOrder()">
            {{ confirmed ? '开立处方' : '申请医技项目' }}
          </button>
        </div>
      </form>
      <template v-if="tab==='note' && detail.note && ['IN_VISIT','FINISHED'].includes(v.visitState)">
        <p class="infobar" v-for="add in detail.amendments?.filter(a=>!a.orderId)" :key="add.version">
          病历补记 第 {{ add.version }} 版 · {{add.publishedAt.slice(0,10)}}　{{add.text}}
        </p>
        <ChartVersions v-if="h.role==='DOCTOR'" :id="id" :revision="detail.note.revision" />
        <AmendmentForm v-if="v.visitState==='FINISHED' && h.role==='DOCTOR'" :visit-id="id" :source="detail.note.revision" :name="v.realName+' · 门诊病历'" />
        <FollowUp v-if="confirmed && h.role==='DOCTOR'" :visit="v" />
      </template>
      <section v-if="tab === 'orders' || compose" v-show="tab === 'orders'" class="lines">
        <div v-if="editable && detail.note" class="diagnosis-strip">
          <I :name="confirmed ? 'CheckCircle2' : openTech ? 'Clock3' : 'Stethoscope'" :size="18" />
          <span v-if="confirmed">已确诊 · {{ detail.note.diagnosis }}</span>
          <span v-else-if="openTech">还有 {{ openTech }} 项医技申请待处理，完成后可确认诊断。</span>
          <span v-else-if="dirty">病历有未保存的修改</span>
          <span v-else-if="detail.note.diagnosis">待确认 · {{ detail.note.diagnosis }}</span>
          <span v-else>请核对结果并补充诊断，无需检查时可直接填写。</span>
          <button
            class="link last"
            v-if="!confirmed && !openTech && !dirty && detail.note.diagnosis"
            :disabled="h.busy"
            @click="confirmDiagnosis"
          >
            确认诊断
          </button>
          <button class="link last" v-else-if="!confirmed && !openTech" @click="tab = 'note'">
            填写诊断
          </button>
        </div>
        <div v-if="editable" class="buttonrow">
          <button v-if="!detail.note || dirty" class="link" @click="tab = 'note'">
            请先保存病历再开单 <I name="ChevronRight" />
          </button>
          <button v-else class="secondary" @click="compose = !compose">
            <I :name="compose ? 'Minus' : 'Plus'" />{{
              compose ? '收起' : confirmed ? '开立处方' : '申请医技项目'
            }}
          </button>
        </div>
        <OrderForm
          v-if="compose && editable && detail.note" v-show="!dirty"
          :id="id"
          :confirmed="confirmed"
          :note-revision="detail.note.revision"
          :orders="detail.orders"
          :allergy="detail.note.allergy || (detail.intake?.allergy ? '患者自述，待核实 · ' + detail.intake.allergy : '')"
          @created="finishOrder()"
        />
        <div class="empty" v-if="!detail.orders.length && !compose">
          <I name="ClipboardList" :size="30" />本次就诊暂无检查或处方
        </div>
        <article v-for="o in visibleOrders" :key="o.id" :class="{ 'focused-order': o.id === focusOrder }">
          <div class="row">
            <small>{{ kinds[o.kind] }}</small
            ><b>{{ o.itemName }}</b
            ><span class="tag last" :class="o.orderState">{{ status(o) }}</span>
          </div>
          <div class="hint">
            {{ time(o.createdAt) }}　{{ money(o.unitPrice) }} × {{ o.quantity }}　合计
            {{ money(o.quantity * o.unitPrice) }}
          </div>
          <div v-if="o.instruction" class="hint">{{ o.instruction }}</div>
          <ClinicalProgress v-if="h.can('DOCTOR', 'PATIENT')" :order="o" />
          <OrderDocument v-if="h.can('DOCTOR', 'PATIENT')" :order="o" :visit="v" :doctor="doc" />
          <ExamReservation v-if="h.role==='PATIENT' && o.kind==='CHECK' && o.orderState==='PAID' && (!o.progress || o.progress.stage==='SCHEDULED') && active"
            :key="o.id+'-'+(o.progress?.revision||0)" :order="o" :visit="v" :locked="failed" @changed="load()"/>
          <p class="infobar" v-for="add in detail.amendments?.filter(a=>a.orderId===o.id)" :key="add.version">
            报告补记 第 {{add.version}} 版 · {{add.publishedAt.slice(0,10)}}　{{add.text}}
          </p>
          <div class="actions"><OrderActions :order="o" @changed="load()" /></div>
        </article>
      </section>
      <section v-if="tab === 'fees'" class="lines fee-sheet">
        <PatientBill
          v-if="h.role === 'PATIENT'"
          :key="`${v.patientId}-${v.id}`"
          :visit="v"
          :receipts="detail.receipts"
          :orders="detail.orders"
        />
        <div class="buttonrow" style="flex-wrap: wrap">
          <h3>
            <span class="receipt-brand">东软云医疗 · 模拟费用明细　</span>累计实收
            {{ money(detail.receipts.reduce((s, r) => s + r.amount, 0)) }}
          </h3>
          <SavePdf class="last" label="费用" :paper="feesPaper" />
          <button class="link" @click="print"><I name="Printer" />打印</button>
        </div>
        <article v-for="r in detail.receipts" :key="r.id">
          <div class="row">
            <b>{{ r.method }}</b>
            {{ r.orderId ? detail.orders.find((i) => i.id === r.orderId)?.itemName : r.itemName || '挂号费'
            }}<strong class="last">{{ money(r.amount) }}</strong>
          </div>
          <small
            >{{ r.createdAt.replace('T', ' ').slice(0, 19) }}　经办 {{ r.actor }}　流水 #{{ r.id }}</small
          >
          <p class="gateway-ref">{{ channels[r.payChannel] }} · 模拟交易</p>
          <p class="gateway-ref" v-if="r.tradeNo">商户单号　{{ r.tradeNo }}</p>
          <p class="gateway-ref" v-if="r.sourceActor">原收款人　{{ r.sourceActor }}</p>
          <p class="gateway-ref" v-if="r.bundleNo">合并付款单　{{ r.bundleNo }}</p>
          <p class="gateway-ref" v-if="r.gatewayNo">渠道流水　{{ r.gatewayNo }}</p>
          <p class="gateway-ref" v-if="r.originalNo">原收款单　{{ r.originalNo }}</p>
        </article>
      </section>
      <VisitHistory v-else-if="tab === 'history' && h.can('DOCTOR')" :key="id"
        :id="id" :records="detail.previous" :shared="failed || h.offline ? undefined : detail.sharedHistory"
        :shared-pending="!failed && !h.offline && detail.intake?.shareHistory === true && !active"
        :state="v.visitState" />
      <ol v-else-if="tab === 'timeline'" class="timeline">
        <li v-for="e in detail.events" :key="e.id">
          <b>{{ e.activity }}</b
          ><small>{{ e.createdAt.replace('T', ' ').slice(0, 19) }} · {{ e.actor }}</small>
        </li>
      </ol>
    </template>
    <div v-else-if="!failed" class="empty">正在载入就诊记录…</div>
    <template v-if="dockId && detail && eligible && !failed && !h.offline && !verifying" #context>
      <ChartContext :record="detail" :tab="tab" @go="tab=$event"/>
    </template>
    <template v-if="eligible && detail && editable" #footer>
      <div class="row">
        <span class="muted">{{ finishHint }}</span
        ><button
          class="primary last"
          :disabled="h.busy || dirty || compose || !confirmed || !!pendingCount"
          @click="step('finish')"
        >
          <I name="CheckCircle2" />完成结诊
        </button>
      </div>
    </template>
  </component>
</template>

<style>
@media print {
  body:has(.encounter .fee-sheet):not(:has(.cashier)) > #app,
  body:has(.encounter .fee-sheet):not(:has(.cashier)) .el-overlay:not(:has(.encounter .fee-sheet)),
  .encounter:has(.fee-sheet) .el-drawer__body > :not(.summary, .fee-sheet) {
    display: none !important;
  }
  .encounter:has(.fee-sheet) .el-drawer__body {
    padding: 0 !important;
    color: #121b20 !important;
  }
  .encounter .fee-sheet .gateway-ref {
    overflow-wrap: anywhere;
  }
  .encounter .fee-sheet .buttonrow {
    break-after: avoid;
  }
}
.encounter .chart-tools {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.encounter .chart-tools .warning,
.encounter .chart-tools details {
  width: 100%;
  margin: 0;
}
.encounter .chart-tools details {
  overflow-wrap: anywhere;
  white-space: pre-line;
  padding: 12px;
  border: 1px solid var(--line);
  border-radius: 8px;
}
.encounter .chart-tools summary {
  cursor: pointer;
  color: var(--teal-dark);
}
.encounter .draft-status {
  font-size: 13px;
  color: var(--teal-dark);
}
.encounter .encounter-place {
  display: flex;
  flex-wrap: wrap;
  gap: 2px 1em;
  overflow-wrap: anywhere;
}
.encounter .patient-tab-short {
  display: none;
}
.encounter.patient-detail .el-drawer__header {
  display: flex;
  align-items: center;
  gap: 12px;
}
.encounter.patient-detail .el-drawer__header .large-type {
  margin-left: auto;
}
@media screen and (max-width: 405px) {
  .encounter.patient-detail .tabs {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    width: 100%;
    margin-inline: 0;
    padding-inline: 0;
    gap: 3px;
  }
  .encounter.patient-detail .tabs button {
    display: flex;
    align-items: center;
    justify-content: center;
    margin: 0;
    width: 100%;
    min-height: 46px;
    padding-inline: 0;
    min-width: 0;
    font-size: 16px;
  }
  .encounter.patient-detail .tabs .tab-full {
    display: none;
  }
  .encounter.patient-detail .tabs .patient-tab-short {
    display: inline;
  }
}
</style>
