<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { api, ApiFailure } from '../api'
import { readIdentity } from '../identity'
import MobileNumber from './MobileNumber.vue'

const props = defineProps<{
  purpose: 'bind' | 'register' | 'reset'
  disabled: boolean
  hideMobile?: boolean
  enrollment?: { name: string; idNumber: string; today: string }
}>()
const emit = defineEmits<{ clear: [] }>()
const code = ref('')
const mobile = ref('')
const labels = { register: '建卡核验码', reset: '重置核验码', bind: '绑号核验码' }
const selfService = computed(() => props.purpose === 'register' && !!props.enrollment && !props.hideMobile)
const generating = ref(false)
const issueError = ref('')
const remaining = ref(0)
const cooldown = ref(0)
const input = ref<HTMLInputElement>()
let expiresAt = 0
let retryAt = 0
let timer: number | undefined
let revision = 0
function clearProof() {
  window.clearInterval(timer)
  remaining.value = cooldown.value = 0
  expiresAt = retryAt = 0
  code.value = ''
  issueError.value = ''
}
watch([mobile, () => props.enrollment?.name, () => props.enrollment?.idNumber, selfService], () => {
  revision++
  const wasIssued = remaining.value > 0 || generating.value
  clearProof()
  if (wasIssued) issueError.value = '资料已变更，请重新获取模拟验证码。'
  emit('clear')
})
onUnmounted(() => {
  revision++
  window.clearInterval(timer)
})
function tick() {
  const now = Date.now()
  remaining.value = Math.max(0, Math.ceil((expiresAt - now) / 1000))
  cooldown.value = Math.max(0, Math.ceil((retryAt - now) / 1000))
  // A throttled request may have a retry deadline without a code (e.g. a lost response).
  if (expiresAt && !remaining.value) {
    code.value = ''
    expiresAt = 0
    issueError.value = '模拟验证码已过期，请重新获取。'
  }
  if (!remaining.value && !cooldown.value) window.clearInterval(timer)
}
function startCooldown(seconds: number) {
  retryAt = Date.now() + seconds * 1000
  window.clearInterval(timer)
  timer = window.setInterval(tick, 1000)
  tick()
}
async function getSampleCode(event: MouseEvent) {
  if (!selfService.value || !props.enrollment || props.disabled || generating.value || cooldown.value) return
  // Defer blur validation until click so inline errors cannot move the button out from under a tap.
  if (event.currentTarget instanceof HTMLButtonElement) event.currentTarget.focus({ preventScroll: true })
  const current = revision
  const { name, idNumber, today } = props.enrollment
  issueError.value = ''
  emit('clear')
  try {
    if (!name.trim()) throw new Error('请先填写就诊人姓名')
    const id = readIdentity(idNumber, today)
    if ('error' in id) throw new Error(id.error)
    if (!/^1[3-9][0-9]{9}$/.test(mobile.value)) throw new Error('请先填写有效的 11 位模拟手机号')
    generating.value = true
    const started = Date.now()
    const result = await api<{ code: string; remainingSeconds: number }>('/account/sample-card-code', {
      name: name.trim(), ...id, mobile: mobile.value,
    })
    if (current !== revision) return
    if (!/^[0-9]{8}$/.test(result.code) || !(result.remainingSeconds > 0))
      throw new Error('未能获取模拟验证码，请重试')
    clearProof()
    code.value = result.code
    expiresAt = started + result.remainingSeconds * 1000
    startCooldown(30)
  } catch (e) {
    if (current !== revision) return
    if (e instanceof ApiFailure && e.status === 429) {
      startCooldown(e.retryAfterSeconds ?? 60)
    } else {
      issueError.value = (e as Error).message
    }
  } finally {
    generating.value = false
  }
}
function useWindowCode() {
  clearProof()
  emit('clear')
  input.value?.focus()
}
function credentials() {
  const number = props.hideMobile ? '' : mobile.value
  if ((props.purpose !== 'register' || number) && !/^1[3-9][0-9]{9}$/.test(number))
    throw new Error('请输入 11 位中国大陆手机号，以 13 至 19 开头')
  if (remaining.value && Date.now() >= expiresAt) {
    tick()
    throw new Error(issueError.value)
  }
  if (!/^[0-9]{8}$/.test(code.value)) throw new Error(selfService.value ? '请先获取模拟验证码或填写窗口核验码' : '请填写窗口签发的 8 位核验码')
  return { ...(number ? { mobile: number } : {}), code: code.value, ...(remaining.value ? { simulated: true } : {}) }
}
defineExpose({ credentials, generating })
</script>
<template>
  <div class="phone-challenge">
    <MobileNumber v-if="!hideMobile" v-model="mobile" :id="purpose + '-mobile'"
      :optional="purpose === 'register'" :optional-hint="selfService ? '窗口核验可选填' : undefined" :disabled="disabled" />
    <div class="proof-row">
      <label :for="purpose + '-otp'">{{ labels[purpose] }}</label>
      <button v-if="selfService" type="button" class="get-proof"
        :disabled="disabled || generating || cooldown > 0" @mousedown.prevent @click="getSampleCode">
        {{ generating ? '正在获取…' : cooldown ? cooldown + (remaining ? ' 秒后重发' : ' 秒后重试') : remaining ? '重新获取' : '获取模拟验证码' }}
      </button>
    </div>
    <input
      ref="input" :class="{ issued: remaining }" :readonly="!!remaining"
      :id="purpose + '-otp'" v-model="code" inputmode="numeric" pattern="[0-9]{8}" maxlength="8"
      required :autocomplete="remaining ? 'off' : 'one-time-code'"
      :placeholder="selfService ? '点击获取或填写 8 位窗口码' : '窗口签发的 8 位数字'" title="请输入 8 位数字"
      :aria-describedby="purpose + '-tip'" :disabled="disabled || generating" @input="issueError = ''; emit('clear')"
    />
    <div v-if="issueError" role="alert" class="issue-error">{{ issueError }}</div>
    <div v-if="remaining" class="proof-status" :id="purpose + '-tip'">
      <span><span role="status">模拟验证码已填入</span> · {{ Math.floor(remaining / 60) }}:{{ String(remaining % 60).padStart(2, '0') }} 后失效</span>
      <button type="button" :disabled="disabled || generating" @click="useWindowCode">改用窗口码</button>
    </div>
    <p v-else-if="cooldown" :id="purpose + '-tip'" role="status">请求较多，已保留填写的资料。倒计时结束后可再次获取，也可以直接填写窗口码。</p>
    <p v-else :id="purpose + '-tip'">{{ selfService ? '模拟验证码会自动填入，5 分钟内有效。系统不发送短信。' : '核验码 5 分钟内有效，只能用一次。系统不发送短信。' }}</p>
  </div>
</template>
<style scoped>
.phone-challenge { display: grid; gap: 8px; min-width: 0; }
.mobile-number { margin-bottom: 8px; }
label { color: var(--text); font-weight: 550; }
input {
  min-width: 0;
  width: 100%;
  min-height: 45px;
  padding: 0 12px;
  font-size: 16px;
  font-variant-numeric: tabular-nums;
  border: 1px solid var(--night-edge, #cedbe0);
  border-radius: 9px;
}
input:not(:focus):not(.issued) { -webkit-text-security: disc; }
.proof-row, .proof-status {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 4px 8px;
}
.get-proof {
  flex-shrink: 0;
  min-height: 44px;
  padding: 0 12px;
  background: var(--night-solid-brand, #00796b);
  color: #fff;
  border-radius: 9px;
  font-size: max(14px, .9em);
  font-weight: 600;
}
.get-proof:disabled { background: var(--night-tint-mint, #e6f5f2); color: var(--night-copy-mint, #28635c); opacity: 1; transition: none; }
.phone-challenge > input.issued {
  background: var(--night-tint-mint, #e9f8f4);
  border-color: var(--night-edge, #9bcfc5);
  color: var(--night-copy-mint, #005f53);
  font-size: 23px;
  font-weight: 650;
  letter-spacing: .14em;
}
.proof-status, .issue-error { font-size: max(13px, .9em); line-height: 1.5; }
.proof-status { color: var(--night-copy-mint, #126457); }
.proof-status button { min-height: 44px; text-decoration: underline; text-underline-offset: 3px; }
.issue-error { color: var(--night-copy-red, #b2373c); }
input:focus-visible { border-color: var(--teal); box-shadow: 0 0 0 2px var(--mint); }
p { margin: 0; line-height: 1.6; color: var(--mid); font-size: max(13px, .9em); }
</style>
