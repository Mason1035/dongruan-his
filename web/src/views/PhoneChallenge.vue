<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { api } from '../api'

const props = defineProps<{ purpose: 'bind' | 'register' | 'reset'; disabled: boolean }>()
const emit = defineEmits<{ clear: [] }>()
interface Message {
  challenge: string
  demoCode: string
  remainingSeconds: number
  resendSeconds: number
}
const mobile = ref(''),
  code = ref(''),
  message = ref<Message>(),
  busy = ref(false),
  error = ref(''),
  cooldown = ref(0),
  touched = ref(false),
  editing = ref(false)
const optional = props.purpose === 'register'
const valid = computed(() => /^1[3-9][0-9]{9}$/.test(mobile.value))
// Only the active editor shows the entered number. Submit the original digits, never the mask.
const masked = computed(() => valid.value && !editing.value)
const displayNumber = computed(() => masked.value
  ? mobile.value.slice(0, 3) + '****' + mobile.value.slice(-4)
  : mobile.value,
)
const invalid = computed(() =>
  !valid.value && (touched.value || mobile.value.length >= 11) && (!optional || !!mobile.value),
)
const number = ref<HTMLInputElement>(),
  entry = ref<HTMLInputElement>()
let alive = true,
  timer = 0,
  expires = 0,
  resend = 0
async function beginEdit() {
  const reveal = masked.value
  editing.value = true
  if (reveal) {
    // Restoring the digits moves the cursor to the end. Select after Vue updates the input.
    await nextTick()
    if (editing.value) number.value?.select()
  }
}
function tick() {
  const now = Date.now()
  cooldown.value = Math.max(0, Math.ceil((resend - now) / 1000))
  if (now >= expires) {
    if (message.value) error.value = '模拟验证码已过期，请重新获取。'
    message.value = undefined
    code.value = ''
    clearInterval(timer)
  }
}
onBeforeUnmount(() => {
  alive = false
  clearInterval(timer)
})
watch(mobile, () => {
  clearInterval(timer)
  cooldown.value = 0
  message.value = undefined
  error.value = code.value = ''
  emit('clear')
})
async function send() {
  if (busy.value || props.disabled || cooldown.value) return
  touched.value = true
  if (!valid.value) {
    if (!mobile.value) error.value = '请先填写模拟手机号。'
    number.value?.focus()
    return
  }
  busy.value = true
  error.value = ''
  emit('clear')
  try {
    const started = Date.now()
    const msg = await api<Message>('/account/phone/' + props.purpose + '-code', { mobile: mobile.value })
    if (!alive) return
    message.value = msg
    code.value = ''
    expires = started + msg.remainingSeconds * 1000
    resend = started + msg.resendSeconds * 1000
    clearInterval(timer)
    timer = window.setInterval(tick, 1000)
    tick()
    await nextTick()
    entry.value?.focus()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
function credentials() {
  if (busy.value) throw new Error('正在获取模拟验证码，请稍候')
  if (optional && !mobile.value) return {}
  if (!valid.value) throw new Error('请输入 11 位中国大陆手机号，以 13 至 19 开头')
  if (!message.value || Date.now() >= expires) throw new Error('请先获取有效的模拟验证码')
  if (!/^[0-9]{6}$/.test(code.value)) throw new Error('请输入 6 位数字验证码')
  return { mobile: mobile.value, code: code.value, challenge: message.value.challenge }
}
defineExpose({ credentials })
</script>
<template>
  <div class="phone-challenge">
    <label :for="purpose + '-mobile'">模拟手机号<span v-if="optional">（选填）</span></label>
    <div class="phone-send">
      <input
        :id="purpose + '-mobile'"
        ref="number"
        :value="displayNumber"
        @input="mobile = ($event.target as HTMLInputElement).value"
        @focus="beginEdit"
        type="tel"
        inputmode="numeric"
        :pattern="masked ? undefined : '1[3-9][0-9]{9}'"
        :aria-invalid="invalid"
        :aria-describedby="purpose + '-tip'"
        @blur="editing = false; touched = true"
        title="请输入 11 位模拟手机号"
        :required="!optional"
        autocomplete="off"
        placeholder="11 位虚构号码"
        :disabled="busy || disabled"
      />
      <button type="button" class="secondary" :disabled="busy || disabled || !!cooldown" @click="send">
        {{ busy ? '获取中…' : cooldown ? cooldown + ' 秒后重发' : '获取验证码' }}
      </button>
    </div>
    <p :id="purpose + '-tip'" class="phone-tip" role="status">
      <template v-if="message">
        <span>模拟验证码 <b>{{ message.demoCode }}</b></span>
        <span>2 分钟内有效</span>
      </template>
      <template v-else-if="optional">仅用虚构号码。任何设备都能用该号码获取模拟验证码并重置密码。</template>
      <template v-else>验证码在本页显示，不发送短信，也不能用于登录。</template>
    </p>
    <p v-if="invalid" class="phone-error" role="alert">请输入 11 位中国大陆手机号，以 13 至 19 开头。</p>
    <p v-else-if="error" class="phone-error" role="alert">{{ error }}</p>
    <template v-if="message">
      <label :for="purpose + '-otp'">短信验证码</label>
      <input
        :id="purpose + '-otp'"
        ref="entry"
        v-model="code"
        inputmode="numeric"
        pattern="[0-9]{6}"
        title="请输入 6 位数字"
        autocomplete="one-time-code"
        required
        placeholder="6 位模拟验证码"
        :disabled="disabled"
        @input="emit('clear')"
      />
    </template>
  </div>
</template>
<style scoped>
.phone-challenge {
  display: grid;
  gap: 8px;
  min-width: 0;
}
.phone-challenge label {
  font-weight: 550;
  color: var(--text);
}
.phone-challenge label span {
  font-weight: 400;
  color: var(--mid);
}
.phone-challenge input[aria-invalid='true'] {
  border-color: var(--red);
}
.phone-send {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: 8px;
}
.phone-send button {
  padding: 0 12px;
  min-height: 44px;
  color: var(--teal-dark);
  background: var(--mint);
  border: 0;
}
.phone-challenge input {
  padding: 0 12px;
  min-width: 0;
  font-variant-numeric: tabular-nums;
  min-height: 45px;
  border: 1px solid var(--night-edge, #cedbe0);
  border-radius: 9px;
  font-size: 16px;
}
.phone-challenge input:focus-visible {
  border-color: var(--teal);
  box-shadow: 0 0 0 2px var(--mint);
}
.phone-tip,
.phone-error {
  line-height: 1.6;
  color: var(--mid);
  font-size: max(13px, .9em);
}
.phone-tip {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 0 12px;
}
.phone-tip span { white-space: nowrap; }
.phone-send button:disabled {
  opacity: 1;
  background: var(--night-well, #f0f5f6);
  color: var(--night-subtle, #475569);
}
.phone-tip b {
  font-variant-numeric: tabular-nums;
  color: var(--teal-dark);
  font-size: 18px;
  letter-spacing: 2px;
  user-select: all;
}
.phone-error {
  color: var(--red);
}
@media (max-width: 360px) {
  .phone-send {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
