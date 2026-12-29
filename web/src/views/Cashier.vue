<script setup lang="ts">
const installed = import.meta.env.MODE === 'patient-app'
import { usePatientBack } from "../patientBack"
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElDialog } from 'element-plus'
import { useHis } from '../store'
import { useRoute } from 'vue-router'
import { api, ApiFailure } from '../api'
import { channelIcon, channels, states, countdown, pendingKey } from '../payments'
import type { Channel, Decision, Checkout } from '../payments'
import type { Ticket } from '../types'
import { money, requestKey, vid } from '../utils'
import { slotText } from '../appointments'
import PaymentSlip from './PaymentSlip.vue'
import PatientTextSize from './PatientTextSize.vue'
import PayQr from './PayQr.vue'

const h = useHis()
const route = useRoute()
const intent = h.checkout!
const chosen = ref(intent.choices?.slice(0, 20).map((o) => o.id) || [])
const amount = computed(() =>
  intent.choices
    ? intent.choices.reduce((n, o) => n + (chosen.value.includes(o.id) ? o.quantity * o.unitPrice : 0), 0)
    : intent.amount,
)
const methods: Channel[] = h.role === 'PATIENT' ? ['WECHAT', 'ALIPAY'] : ['WECHAT', 'ALIPAY', 'CASH']
const selected = ref<Channel>('WECHAT')
const account = ref<Checkout>()
const paper = ref<Ticket>()
const qrVisible = ref(false)
const issued = computed(() => paper.value && (h.visit(paper.value.visit.id) || paper.value.visit))
async function arrive() {
  if (!issued.value || busy.value) return
  if (await h.checkIn(issued.value)) finish()
}
const error = ref('')
const busy = ref(false)
const unavailable = ref(false)
const remaining = ref(0)
const trade = computed(() => account.value?.trade)
const state = computed(() => trade.value?.payState)
const paid = computed(() => state.value === 'SUCCESS')
const pending = computed(() => !unavailable.value && state.value === 'PENDING')
const reg = computed(() => (trade.value ? trade.value.orderId === 0 : !!(intent.registration || intent.exchange)))
// The active card is established by the server, including after a reload.
// Only the authenticated cashier sees these details. They never enter the QR link.
const patient = h.role === 'PATIENT'
const proxy = computed(() => patient && h.board.actor.ownerId !== h.board.actor.patientId)
const recipient = computed(() => {
  if (patient) return h.board.profile
  if (intent.registration) return { id: intent.registration.cardId, realName: intent.registration.realName }
  const id = intent.registerId || trade.value?.registerId
  const visit = id ? h.visit(id) : undefined
  if (visit) return { id: visit.patientId, realName: visit.realName }
})
const exchanging = computed(() => !!intent.exchange || trade.value?.method === '改约补差')
const timing = computed(() => account.value?.bookingTime || intent.registration || intent.exchange)
const title = computed(() => (paid.value && reg.value ? exchanging.value ? '改约成功' : '挂号成功' : paid.value ? '缴费成功' : '模拟收银台'))
const channel = computed(() => trade.value?.payChannel || selected.value)
const isLocal = ['127.0.0.1', 'localhost', '[::1]'].includes(window.location.hostname)
const url = computed(() =>
  account.value?.scanKey ? window.location.origin + '/#/pay/' + account.value.scanKey : '',
)
let idempotencyKey = requestKey(),
  timer = 0,
  deadline = 0,
  version = 0,
  checking = false,
  done = false,
  alive = true
let submitting = false
const no = computed(() => trade.value?.tradeNo || intent.resume || '')
function finish() {
  if (busy.value || pending.value) return
  if (paid.value || intent.resume || unavailable.value) h.show = ''
  if (unavailable.value) h.refresh(h.day, true)
  sessionStorage.removeItem(pendingKey)
  h.checkout = undefined
}
function retry() {
  if (busy.value || pending.value || paid.value || intent.resume) return
  sessionStorage.removeItem(pendingKey)
  version++
  account.value = undefined
  error.value = ''
  idempotencyKey = requestKey()
}
async function retrieve() {
  if (!trade.value || !reg.value || paper.value) return
  paper.value = await api<Ticket>('/payments/' + no.value + '/ticket', {})
}
async function sync(result: Checkout) {
  if (!alive) return
  account.value = result
  remaining.value = result.remainingSeconds
  deadline = Date.now() + result.remainingSeconds * 1000
  if (pending.value) {
    sessionStorage.setItem(pendingKey, no.value)
    return
  }
  if (!paid.value) {
    sessionStorage.removeItem(pendingKey)
    return
  }
  if (!done) {
    done = true
    h.show = ''
    h.paymentRevision++
    const date = timing.value?.day
    const goDay = date && h.role !== 'PATIENT' && !(date > h.today && route.path === '/home') ? date : h.day
    await h.refresh(goDay, true)
    if (
      alive &&
      reg.value &&
      h.role === 'ADMIN' &&
      route.path === '/trace' &&
      h.visit(result.trade.registerId)
    )
      h.traceId = result.trade.registerId
  }
  if (alive && reg.value) await retrieve()
  if (alive) sessionStorage.removeItem(pendingKey)
}
function warn(e: unknown) {
  if (!alive) return
  if (no.value && e instanceof ApiFailure && e.status === 404 && !paid.value) {
    unavailable.value = true
    sessionStorage.removeItem(pendingKey)
  }
  error.value = e instanceof Error ? e.message : '连接失败，请先核对交易状态'
}
async function send(action: 'open' | 'cancel' | Decision) {
  if (submitting || busy.value) return
  submitting = true
  busy.value = true
  error.value = ''
  const seq = ++version
  try {
    let result: Checkout
    if (action === 'open') {
      result = await api<Checkout>('/payments', {
        requestKey: idempotencyKey,
        channel: selected.value,
        registration: intent.registration,
        exchange: intent.exchange,
        registerId: intent.registerId,
        orderId: intent.orderId,
        orderIds: intent.choices ? chosen.value : undefined,
      })
    } else {
      const base = '/payments/' + no.value
      result =
        action === 'cancel'
          ? await api<Checkout>(base + '/cancel', {})
          : await api<Checkout>(base + '/simulate', { result: action })
    }
    if (seq === version) await sync(result)
  } catch (e) {
    warn(e)
  } finally {
    busy.value = false
    submitting = false
  }
}
async function query(manual = false) {
  if (!no.value || busy.value || checking || !alive) return
  checking = true
  if (manual) busy.value = true
  const seq = ++version
  try {
    const result = await api<Checkout>('/payments/' + no.value)
    if (seq !== version || !alive) return
    error.value = ''
    if (result.trade.payState === 'SUCCESS') busy.value = true
    await sync(result)
  } catch (e) {
    if (seq === version) warn(e)
  } finally {
    if (seq === version) busy.value = false
    checking = false
  }
}
onMounted(() => {
  if (intent.resume) query(true)
  let ticks = 0
  timer = window.setInterval(() => {
    if (!pending.value) return
    remaining.value = Math.max(0, Math.ceil((deadline - Date.now()) / 1000))
    if (!document.hidden && (++ticks % 2 === 0 || remaining.value === 0)) query()
  }, 1000)
})
onBeforeUnmount(() => {
  alive = false
  version++
  clearInterval(timer)
})
function printTicket() {
  window.print()
}
usePatientBack(40, () => {
  if (pending.value) {
    error.value='支付等待中。请先选择取消支付或确认付款。'
    return
  }
  if (busy.value || (paid.value && reg.value && !paper.value)) return
  finish()
})
</script>
<template>
  <ElDialog
    :model-value="true"
    append-to-body
    class="cashier"
    :class="{ 'pay-awaiting': pending, 'patient-checkout': patient }"
    :width="pending && url ? 586 : 494"
    :title="title"
    :close-on-click-modal="false"
    :close-on-press-escape="!pending && !busy && !paid"
    :show-close="!pending && !busy && !paid"
    @close="finish"
  >
    <template #header="{ titleId, titleClass }">
      <div class="cashier-title">
        <span :id="titleId" :class="titleClass">{{ title }}</span>
        <PatientTextSize v-if="patient" />
      </div>
    </template>
    <div class="pay-content">
      <div class="pay-notice"><I name="ShieldCheck" :size="16" /> 仅供教学演示，不会扣款或转账</div>
      <section
        v-if="recipient && !unavailable && !paid && (!intent.resume || account)"
        class="pay-person"
        :class="{ proxy }"
        aria-label="核对就诊人"
      >
        <div>
          <span v-if="proxy">家人代办</span><span v-else>就诊人</span
          ><strong>{{ recipient.realName }}</strong>
          <b>{{ recipient.id ? '卡号 ' + recipient.id : '初诊建卡' }}</b>
        </div>
        <div v-if="timing && pending">{{ timing.day }}　{{ slotText(timing.slot) }}</div>
      </section>
      <div v-if="unavailable" class="pay-result">
        <span class="pay-icon stopped"><I name="Clock3" :size="30" /></span>
        <h2>本次收银已关闭</h2>
        <p>请先核对费用明细或支付记录，避免重复缴费。</p>
        <small>商户单号尾号 {{ no.slice(-8) }}</small>
      </div>
      <template v-else-if="!account && intent.resume">
        <p class="empty" v-if="!error">正在查询支付结果…</p>
      </template>
      <template v-else-if="!account">
        <div class="pay-amount">
          <small>本次应付</small><strong aria-live="polite">{{ money(amount) }}</strong>
          <p>
            {{ intent.label }}<template v-if="intent.choices"> · 已选 {{ chosen.length }} 项</template>
          </p>
          <small v-if="intent.registration"
            >{{ intent.registration.day }} {{ slotText(intent.registration.slot) }}</small
          >
          <small v-else-if="intent.exchange">{{ intent.exchange.day }} {{ slotText(intent.exchange.slot) }} · 原预约在改约成功前保留</small>
          <small v-else-if="intent.registerId">就诊号 {{ vid(intent.registerId) }}</small>
        </div>
        <div class="merged-lines" v-if="intent.choices">
          <h3 class="pay-subhead">核对待缴项目</h3>
          <p v-if="intent.choices.length > 20">每次最多选 20 项，可分开支付。</p>
          <label v-for="o in intent.choices" :key="o.id">
            <input
              type="checkbox"
              v-model="chosen"
              :value="o.id"
              :disabled="busy || (chosen.length >= 20 && !chosen.includes(o.id))"
              @change="idempotencyKey = requestKey()"
            />
            <span>{{ o.itemName }} × {{ o.quantity }}</span
            ><strong>{{ money(o.unitPrice * o.quantity) }}</strong>
          </label>
        </div>
        <h3 class="pay-subhead">选择模拟支付方式</h3>
        <div class="pay-choices">
          <button
            v-for="key in methods"
            :key="key"
            :aria-pressed="selected === key"
            :disabled="busy"
            @click="selected = key"
          >
            <span class="pay-symbol" :class="key"><I :name="channelIcon[key]" :size="19" /></span>
            <b>{{ channels[key] }}</b>
            <span class="radio-dot"><I v-if="selected === key" name="Check" :size="13" :weight="3" /></span>
          </button>
        </div>
      </template>
      <template v-else-if="trade && pending">
        <div class="pay-wait" :class="{ physical: !url }">
          <div class="pay-scan" v-if="url" :class="{ expanded: qrVisible }">
            <button class="link qr-toggle" :aria-expanded="qrVisible" @click="qrVisible = !qrVisible">
              {{ qrVisible ? '收起付款码' : '显示模拟付款码' }}
            </button>
            <PayQr :url="url" />
            <a v-if="!installed" :href="url" target="_blank" rel="noopener noreferrer" class="pay-open"
              >打开模拟付款页 <I name="ExternalLink" :size="14"
            /></a>
          </div>
          <div class="pay-instructions">
            <div class="row">
              <span class="pay-symbol" :class="channel"><I :name="channelIcon[channel]" /></span
              ><b>{{ channels[channel] }} · 模拟</b>
            </div>
            <strong>{{ money(trade.amount) }}</strong>
            <p>{{ trade.label }}</p>
            <div class="pay-countdown"><I name="Clock3" :size="14" />等待付款 {{ countdown(remaining) }}</div>
            <small>{{
              !url
                ? '核对模拟现金金额后确认收款。'
                : isLocal
                  ? '本机演示请点击下方按钮，或打开独立付款页。'
                  : '用手机相机扫码，或在本页选择模拟结果。'
            }}</small>
          </div>
        </div>
        <p class="pay-ref">
          商户单号 <span>{{ trade.tradeNo }}</span
          ><button class="link" :disabled="busy" @click="query(true)">
            <I name="RefreshCw" :size="14" />查询
          </button>
        </p>
      </template>
      <template v-else-if="trade && paid">
        <PaymentSlip :trade="trade" :paper="paper" :reg="reg" :reused="!!intent.registration?.cardId" />
      </template>
      <div v-else-if="trade" class="pay-result">
        <span class="pay-icon stopped"
          ><I :name="trade.payState === 'EXPIRED' ? 'Clock3' : 'CircleX'" :size="30"
        /></span>
        <h2>{{ states[trade.payState] }}</h2>
        <p>{{ trade.reason || '没有产生收款记录。' }}</p>
        <p v-if="exchanging" class="no-charge">本次未收款，未变更原预约。请返回核对最新号源。</p>
        <p v-else-if="reg" class="no-charge">本次未收款，也未占号。重试时会重新核对余号和挂号费。</p>
        <b>{{ trade.label }} · {{ money(trade.amount) }}</b>
        <small>商户单号尾号 {{ trade.tradeNo.slice(-8) }}</small>
      </div>
      <p v-if="error && !unavailable" role="alert" class="warning">
        {{ error }}
        <button v-if="no" class="link" @click="query(true)" :disabled="busy">重新查询</button>
      </p>
    </div>
    <template #footer>
      <button v-if="unavailable" class="secondary" @click="finish" :disabled="busy">
        {{ patient ? '返回患者服务' : '返回工作台' }}
      </button>
      <template v-else-if="!account && !intent.resume">
        <button class="secondary" @click="finish" :disabled="busy">返回</button>
        <button class="primary" @click="send('open')" :disabled="busy || !amount">
          {{ busy ? '创建中…' : '创建支付单' }} <I name="ArrowRight" :size="16" />
        </button>
      </template>
      <template v-else-if="pending">
        <button class="link" @click="send('cancel')" :disabled="busy">取消支付</button>
        <button class="secondary last" @click="send('FAILED')" :disabled="busy || remaining <= 0">
          模拟失败
        </button>
        <button class="primary" @click="send('SUCCESS')" :disabled="busy || remaining <= 0">
          {{ busy ? '处理中…' : url ? '模拟付款成功' : '确认模拟收现' }}
        </button>
      </template>
      <template v-else>
        <button v-if="!installed && paid && (!reg || paper)" class="secondary" @click="printTicket">
          <I name="Printer" :size="16" />打印凭证
        </button>
        <button class="secondary" @click="finish" :disabled="busy">{{ paid ? '完成' : '返回' }}</button>
        <button
          v-if="paid && issued?.arrivalStatus === 'OPEN'"
          class="primary"
          :disabled="busy || h.busy || h.offline"
          @click="arrive"
        >
          到院报到
        </button>
        <button v-if="!paid && !intent.resume" class="primary" @click="retry">重新支付</button>
      </template>
    </template>
  </ElDialog>
</template>

<style scoped>
.merged-lines label {
  display: flex;
  gap: 10px;
  align-items: center;
  min-height: 48px;
  padding: 9px 0;
  cursor: pointer;
  border-bottom: 1px solid var(--line);
  font-size: 15px;
}
.merged-lines input {
  flex: none;
  width: 20px;
  height: 20px;
  accent-color: var(--teal);
}
.merged-lines strong {
  margin-left: auto;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.merged-lines span {
  overflow-wrap: anywhere;
}
</style>
