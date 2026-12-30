<script setup lang="ts">
import { ref, watch } from 'vue'
import MobileNumber from './MobileNumber.vue'

const props = defineProps<{ purpose: 'bind' | 'register' | 'reset'; disabled: boolean; hideMobile?: boolean }>()
const emit = defineEmits<{ clear: [] }>()
const code = ref('')
const mobile = ref('')
const labels = { register: '建卡核验码', reset: '重置核验码', bind: '绑号核验码' }
watch(mobile, () => {
  code.value = ''
  emit('clear')
})
function credentials() {
  const number = props.hideMobile ? '' : mobile.value
  if ((props.purpose !== 'register' || number) && !/^1[3-9][0-9]{9}$/.test(number))
    throw new Error('请输入 11 位中国大陆手机号，以 13 至 19 开头')
  if (!/^[0-9]{8}$/.test(code.value)) throw new Error('请填写窗口签发的 8 位核验码')
  return { ...(number ? { mobile: number } : {}), code: code.value }
}
defineExpose({ credentials })
</script>
<template>
  <div class="phone-challenge">
    <MobileNumber v-if="!hideMobile" v-model="mobile" :id="purpose + '-mobile'"
      :optional="purpose === 'register'" :disabled="disabled" />
    <label :for="purpose + '-otp'">{{ labels[purpose] }}</label>
    <input
      :id="purpose + '-otp'" v-model="code" inputmode="numeric" pattern="[0-9]{8}" maxlength="8"
      required autocomplete="one-time-code" placeholder="窗口签发的 8 位数字" title="请输入 8 位数字"
      :aria-describedby="purpose + '-tip'" :disabled="disabled" @input="emit('clear')"
    />
    <p :id="purpose + '-tip'">核验码 5 分钟内有效，只能用一次。系统不发送短信。</p>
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
input:not(:focus) { -webkit-text-security: disc; }
input:focus-visible { border-color: var(--teal); box-shadow: 0 0 0 2px var(--mint); }
p { margin: 0; line-height: 1.6; color: var(--mid); font-size: max(13px, .9em); }
</style>
