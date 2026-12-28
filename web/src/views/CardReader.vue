<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { ElDialog } from 'element-plus'
import { apiFor, token } from '../api'
import { useHis } from '../store'
import { slotText } from '../appointments'
import { ticket } from '../utils'
import CardScanner from './CardScanner.vue'

interface Receipt {
  queueNo: number
  doctorId: number
}
interface Booking extends Receipt {
  id: number
  revision: number
  slotCode: string
  arrivalStatus: string
}
interface Verification {
  name: string
  number: string
  delegated: boolean
  remainingSeconds: number
  proof: string
  bookings: Booking[]
}
const h = useHis()
const session = token(),
  url = '/account/card/'
const open = ref(false),
  busy = ref(false),
  manual = ref(false),
  code = ref(''),
  name = ref(''),
  card = ref(''),
  checked = ref(false),
  arrived = ref(false),
  error = ref(''),
  verification = ref<Verification>(),
  receipt = ref<Receipt>(),
  selected = ref<number>(),
  left = ref(0)
const chosen = computed(() => verification.value?.bookings.find((b) => b.id === selected.value))
const available = (b: Booking) => ['OPEN', 'LATE'].includes(b.arrivalStatus)
let deadline = 0,
  timer = 0,
  alive = true
function clearInput() {
  name.value = card.value = code.value = error.value = ''
  checked.value = arrived.value = false
  selected.value = undefined
}
function mode(value: boolean) {
  clearInput()
  manual.value = value
}
function abandon() {
  clearInterval(timer)
  const proof = verification.value?.proof
  verification.value = undefined
  if (proof) apiFor(session, url + 'cancel', { proof }).catch(() => {})
}
function close() {
  if (busy.value) return
  abandon()
  clearInput()
  open.value = manual.value = false
  receipt.value = undefined
}
onBeforeUnmount(() => {
  alive = false
  abandon()
})
function tick() {
  left.value = Math.max(0, Math.ceil((deadline - Date.now()) / 1000))
  if (!left.value && !busy.value) {
    abandon()
    error.value = '本次核验已超时，请重新读卡。'
  }
}
async function read(scanned?: string) {
  if (busy.value || verification.value) return
  if (scanned) code.value = scanned
  if (!manual.value && !/^DRC-[A-Za-z0-9_-]{32}$/.test(code.value)) {
    error.value = '请核对完整的电子就诊码，或改用卡号和姓名核验。'
    return
  }
  busy.value = true
  error.value = ''
  try {
    const start = Date.now()
    verification.value = await apiFor<Verification>(
      session,
      url + 'read',
      manual.value
        ? { card: Number(card.value), name: name.value, confirmed: checked.value }
        : { code: code.value },
    )
    clearInput()
    if (!alive) return abandon()
    const bookings = verification.value.bookings.filter(available)
    if (bookings.length === 1) selected.value = bookings[0]?.id
    deadline = start + verification.value.remainingSeconds * 1000
    timer = window.setInterval(tick, 1000)
    tick()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
async function checkIn() {
  const visit = chosen.value
  if (!verification.value || !visit || busy.value || !left.value || !arrived.value) return
  busy.value = true
  error.value = ''
  try {
    receipt.value = await apiFor<Receipt>(session, url + 'check-in', {
      proof: verification.value.proof,
      visitId: visit.id,
      revision: visit.revision,
      confirmed: arrived.value,
    })
    verification.value = undefined
    clearInterval(timer)
    // The receipt already confirms arrival. Refreshing the queue must not lock the next card.
    if (alive) void h.refresh(h.today, true)
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <button
    type="button"
    class="secondary read-card"
    aria-haspopup="dialog"
    :disabled="h.offline"
    @click="open = true"
  >
    <I name="QrCode" :size="17" />读卡报到
  </button>
  <ElDialog
    v-if="open"
    :model-value="true"
    append-to-body
    align-center
    title="就诊卡核验与报到"
    width="min(492px, calc(100vw - 26px))"
    :close-on-click-modal="false"
    :before-close="close"
  >
    <div class="reader-body">
      <div v-if="receipt" class="arrival-receipt" role="status">
        <I name="CheckCircle2" :size="34" />
        <h3>报到成功 · {{ ticket(receipt.queueNo) }}</h3>
        <p>请前往 {{ h.doctor(receipt.doctorId)?.room || '对应诊室' }} 候诊，留意叫号。</p>
        <button class="primary" type="button" @click="close">完成</button>
      </div>
      <form v-else-if="verification" @submit.prevent="checkIn">
        <div class="verified-holder" role="status">
          <b>已核验 · {{ verification.name }}</b>
          <span>卡号 {{ verification.number }}</span>
          <span v-if="verification.delegated">家人代办</span>
        </div>
        <h3>
          今日待报到预约　<small role="timer">核验剩余 {{ left }} 秒</small>
        </h3>
        <p v-if="!verification.bookings.length">今天没有待报到的预约。请核对日期，或通过现场挂号办理。</p>
        <label class="booking-option" v-for="b in verification.bookings" :key="b.id">
          <input
            type="radio"
            name="appointment"
            v-model="selected"
            :value="b.id"
            :disabled="!available(b) || busy"
          />
          <span>
            <b
              >{{ ticket(b.queueNo) }}　{{ h.doctor(b.doctorId)?.department }} ·
              {{ h.doctor(b.doctorId)?.name }}</b
            >
            <small>{{ slotText(b.slotCode) }}　{{ h.doctor(b.doctorId)?.room }}</small>
            <small v-if="b.arrivalStatus === 'SUSPENDED'">临时停诊，请协助患者改约或退号</small>
            <small v-else-if="!available(b)">预约开始前 30 分钟可报到</small>
            <small v-else-if="b.arrivalStatus === 'LATE'">已过自助报到时间，请核对后补报到</small>
          </span>
        </label>
        <template v-if="verification.bookings.some(available)">
          <label class="check">
            <input type="checkbox" v-model="arrived" :disabled="busy" required />
            已核对就诊人及预约，并确认就诊人已到院
          </label>
          <button class="primary" type="submit" :disabled="busy || !chosen || !arrived || !left">
            {{ busy ? '正在报到…' : chosen?.arrivalStatus === 'LATE' ? '确认补报到' : '确认报到' }}
          </button>
        </template>
        <button type="button" class="link" :disabled="busy" @click="close">结束核验</button>
      </form>
      <form v-else @submit.prevent="read()">
        <div class="read-modes">
          <button type="button" :aria-pressed="!manual" :disabled="busy" @click="mode(false)">
            电子就诊码
          </button>
          <button type="button" :aria-pressed="manual" :disabled="busy" @click="mode(true)">
            卡号与姓名
          </button>
        </div>
        <template v-if="manual">
          <label
            >就诊卡号
            <input
              v-model.trim="card"
              inputmode="numeric"
              pattern="[1-9][0-9]{0,14}"
              maxlength="15"
              autocomplete="off"
              required
              :disabled="busy"
              placeholder="请输入卡面数字"
            />
          </label>
          <label
            >就诊人姓名
            <input
              v-model.trim="name"
              maxlength="30"
              autocomplete="off"
              required
              :disabled="busy"
              placeholder="请填写原卡姓名"
            />
          </label>
          <label class="check"
            ><input
              type="checkbox"
              required
              v-model="checked"
              :disabled="busy"
            />已当面核对就诊卡和姓名</label
          >
        </template>
        <template v-else>
          <p>请患者在电子就诊卡上选择「出示就诊码」。可用扫码枪输入，或粘贴电子码模拟读卡。</p>
          <label
            >电子码
            <input
              v-model.trim="code"
              required
              :disabled="busy"
              autocomplete="off"
              spellcheck="false"
              autocapitalize="off"
              placeholder="扫描或粘贴 DRC- 开头的电子码"
            />
          </label>
          <CardScanner v-if="!busy" @scan="read" />
        </template>
        <button class="primary" type="submit" :disabled="busy">
          {{ busy ? '正在核验…' : manual ? '核验就诊卡' : '读取电子码' }}
        </button>
      </form>
      <p v-if="error" role="alert">{{ error }}</p>
    </div>
  </ElDialog>
</template>
<style scoped>
.reader-body,
.reader-body form,
.reader-body label,
.arrival-receipt {
  display: grid;
  gap: 14px;
  min-width: 0;
  line-height: 1.7;
}
.reader-body label {
  gap: 6px;
}
.reader-body input:not([type]) {
  min-height: 45px;
  padding: 0 12px;
  border: 1px solid var(--night-edge, #cddbe0);
  min-width: 0;
  width: 100%;
  border-radius: 9px;
  font-size: 16px;
}
.reader-body input:focus-visible {
  outline: 2px solid var(--teal);
}
.reader-body button {
  min-height: 44px;
}
@media (max-width: 640px) {
  :global(.staff-console .title-row:has(.read-card) > :is(.primary, .secondary)) {
    min-height: 44px;
  }
}
@media (max-width: 360px) {
  .title-row .read-card svg {
    display: none;
  }
}
.read-modes {
  padding: 4px;
  border-radius: 10px;
  background: var(--paper);
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
}
.read-modes button[aria-pressed='true'] {
  background: var(--night-surface, white);
  border-radius: 7px;
  color: var(--teal-dark);
  font-weight: 650;
  box-shadow: var(--shadow);
}
.reader-body .check,
.reader-body .booking-option,
.verified-holder {
  display: flex;
  align-items: center;
  gap: 10px;
}
.verified-holder {
  background: var(--mint);
  flex-wrap: wrap;
  padding: 12px;
  border-radius: 10px;
}
.reader-body input:is([type='radio'], [type='checkbox']) {
  accent-color: var(--teal);
  flex-shrink: 0;
  margin: 0;
  width: 18px;
  height: 18px;
}
.booking-option {
  border: 1px solid var(--line);
  border-radius: 9px;
  padding: 11px;
}
.booking-option:has(:checked) {
  background: var(--night-well, #f1fbf9);
  border-color: var(--teal);
}
.booking-option small {
  display: block;
}
.reader-body p[role='alert'] {
  color: var(--red);
}
.arrival-receipt {
  text-align: center;
  justify-items: center;
}
.arrival-receipt svg {
  color: var(--teal);
}
@media print {
  .reader-body {
    display: none;
  }
}
</style>
