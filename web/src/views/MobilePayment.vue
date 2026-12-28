<script setup lang="ts">
import { ref, onMounted, onBeforeUnmount, computed, watch } from 'vue'
import { useRoute } from 'vue-router'
import { api, ApiFailure } from '../api'
import { money } from '../utils'
import { channels, channelIcon, countdown, states, type Decision, type Wallet } from '../payments'
const route = useRoute()
const wallet = ref<Wallet>()
const error = ref('')
const busy = ref(false)
const left = ref(0)
const pending = computed(() => wallet.value?.state === 'PENDING')
let expires = 0,
  timer = 0,
  seq = 0,
  reading = false
async function request(result?: Decision) {
  if (busy.value || (reading && !result)) return
  const id = ++seq
  reading = true
  busy.value = !!result
  try {
    const data = await api<Wallet>('/simulator/' + (result ? 'submit' : 'inspect'), {
      token: route.params.token,
      result,
    })
    if (id !== seq) return
    wallet.value = data
    left.value = data.remainingSeconds
    expires = Date.now() + 1000 * left.value
    error.value = ''
  } catch (e) {
    if (id === seq) {
      if (e instanceof ApiFailure && e.status === 404) wallet.value = undefined
      error.value = e instanceof Error ? e.message : '无法查询支付单'
    }
  } finally {
    if (id === seq) busy.value = reading = false
  }
}
watch(
  () => route.params.token,
  () => {
    seq++
    busy.value = reading = false
    wallet.value = undefined
    error.value = ''
    request()
  },
  { immediate: true },
)
onMounted(() => {
  document.title = '模拟付款 · 东软云医疗'
  let ticks = 0
  timer = window.setInterval(() => {
    if (!pending.value) return
    left.value = Math.max(0, Math.ceil((expires - Date.now()) / 1000))
    if (!document.hidden && (++ticks % 4 === 0 || left.value === 0)) request()
  }, 1000)
})
onBeforeUnmount(() => {
  seq++
  window.clearInterval(timer)
})
</script>
<template>
  <main class="wallet-page">
    <div class="wallet-wrap">
      <div class="wallet-brand"><img src="/mark.svg" alt="" />东软云医疗 <span>模拟付款</span></div>
      <section class="panel">
        <div class="pay-notice"><I name="ShieldCheck" :size="16" />实训环境 · 不会发生真实扣款</div>
        <template v-if="wallet">
          <div class="pay-result">
            <span class="pay-icon" :class="{ stopped: !pending && wallet.state !== 'SUCCESS' }">
              <I
                :name="
                  pending
                    ? channelIcon[wallet.channel]
                    : wallet.state === 'SUCCESS'
                      ? 'CheckCircle2'
                      : 'CircleX'
                "
                :size="32"
              />
            </span>
            <h2>{{ pending ? '门诊模拟付款' : states[wallet.state] }}</h2>
            <strong>{{ money(wallet.amount) }}</strong>
            <p v-if="!pending">
              {{
                wallet.state === 'SUCCESS'
                  ? '结果已同步至收银台，可关闭此页。'
                  : '未收款，请返回原收银台处理。'
              }}
            </p>
          </div>
          <dl class="pay-details">
            <dt>模拟渠道</dt>
            <dd>{{ channels[wallet.channel] }}</dd>
            <dt>商户单号尾号</dt>
            <dd>{{ wallet.suffix }}</dd>
            <template v-if="pending"
              ><dt>剩余时间</dt>
              <dd>{{ countdown(left) }}</dd></template
            >
          </dl>
        </template>
        <p v-else-if="!error" class="empty">正在核对支付单…</p>
        <div v-if="error" class="warning" role="alert">
          {{ error }} <button class="link" @click="request()">重新查询</button>
        </div>
        <div class="wallet-actions" v-if="pending">
          <button class="primary" :disabled="busy || !left" @click="request('SUCCESS')">确认模拟付款</button>
          <button class="secondary" :disabled="busy || !left" @click="request('FAILED')">模拟支付失败</button>
        </div>
      </section>
      <p>本页仅用于演示支付结果回传，不收集银行卡、密码或验证码。</p>
    </div>
  </main>
</template>
