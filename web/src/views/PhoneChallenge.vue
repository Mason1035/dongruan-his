<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { api } from '../api'

const props = defineProps<{ purpose: 'bind' | 'login'; disabled: boolean }>()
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
  cooldown = ref(0)
const number = ref<HTMLInputElement>(),
  entry = ref<HTMLInputElement>()
let alive = true,
  timer = 0,
  expires = 0,
  resend = 0
function tick() {
  const now = Date.now()
  cooldown.value = Math.max(0, Math.ceil((resend - now) / 1000))
  if (now >= expires) {
    if (message.value) error.value = '模拟验证码已过期，请重新获取。'
    message.value = undefined
    clearInterval(timer)
  }
}
onBeforeUnmount(() => {
  alive = false
  clearInterval(timer)
})
watch(mobile, () => {
  message.value = undefined
  error.value = code.value = ''
  emit('clear')
})
async function send() {
  if (busy.value || cooldown.value || !number.value?.reportValidity()) return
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
    entry.value?.focus()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
function credentials() {
  if (busy.value) throw new Error('正在获取模拟验证码，请稍候')
  if (!message.value || Date.now() >= expires) throw new Error('请先获取有效的模拟验证码')
  return { mobile: mobile.value, code: code.value, challenge: message.value.challenge }
}
defineExpose({ credentials })
</script>
<template>
  <div class="phone-challenge">
    <label :for="purpose + '-mobile'">模拟手机号</label>
    <div class="phone-send">
      <input
        :id="purpose + '-mobile'"
        ref="number"
        v-model.trim="mobile"
        type="tel"
        inputmode="numeric"
        maxlength="11"
        pattern="1[3-9][0-9]{9}"
        title="请输入 11 位模拟手机号"
        required
        autocomplete="off"
        placeholder="11 位虚构号码"
        :disabled="busy || disabled"
      />
      <button type="button" class="secondary" :disabled="busy || disabled || !!cooldown" @click="send">
        {{ busy ? '获取中…' : cooldown ? cooldown + ' 秒后重发' : '获取验证码' }}
      </button>
    </div>
    <p class="phone-tip" role="status">
      <template v-if="message"
        >本机模拟短信　<b>{{ message.demoCode }}</b
        >　2 分钟内有效</template
      >
      <template v-else>仅限本机实训，不会发送真实短信。请勿填写真实号码。</template>
    </p>
    <p v-if="error" class="phone-error" role="alert">{{ error }}</p>
    <label :for="purpose + '-otp'">短信验证码</label>
    <input
      :id="purpose + '-otp'"
      ref="entry"
      v-model.trim="code"
      inputmode="numeric"
      pattern="[0-9]{6}"
      title="请输入 6 位数字"
      autocomplete="one-time-code"
      required
      maxlength="6"
      placeholder="6 位模拟验证码"
      :disabled="disabled"
      @input="emit('clear')"
    />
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
  font-size: 13px;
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
