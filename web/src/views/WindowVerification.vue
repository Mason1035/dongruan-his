<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { api } from '../api'
import { readIdentity } from '../identity'
import { useHis } from '../store'
import IdentityNumber from './IdentityNumber.vue'
import MobileNumber from './MobileNumber.vue'

const h = useHis()
const props = defineProps<{ registrationOnly?: boolean }>()
const purposes = { register: '自助建卡', reset: '找回密码', bind: '绑定或更换手机号' }
const purpose = ref<keyof typeof purposes>('register')
const register = computed(() => purpose.value === 'register')
const blank = () => ({ name: '', card: '', idNumber: '', mobile: '', confirmed: false })
const form = ref(blank())
watch(() => [form.value.name, form.value.card, form.value.idNumber, form.value.mobile], () => {
  form.value.confirmed = false
})
const busy = ref(false)
const error = ref('')
const code = ref('')
const seconds = ref(0)
let timer = 0
let closed = false
function clear() {
  clearInterval(timer)
  code.value = error.value = ''
  form.value = blank()
}
onBeforeUnmount(() => {
  closed = true
  clear()
})
async function issue() {
  if (busy.value || code.value || !form.value.confirmed) return
  busy.value = true
  error.value = ''
  try {
    const f = form.value
    const details = register.value ? readIdentity(f.idNumber, h.today) : { card: Number(f.card) }
    if ('error' in details) throw new Error(details.error)
    if ('card' in details && (!Number.isSafeInteger(details.card) || details.card < 1))
      throw new Error('请核对就诊卡号')
    const started = Date.now()
    const result = await api<{ code: string; remainingSeconds: number }>('/account/window-code', {
      purpose: purpose.value, name: f.name, confirmed: f.confirmed, ...details,
      ...(f.mobile ? { mobile: f.mobile } : {}),
    })
    if (closed) return
    form.value = blank()
    code.value = result.code
    const tick = () => {
      seconds.value = result.remainingSeconds - Math.floor((Date.now() - started) / 1000)
      if (seconds.value <= 0) {
        clear()
        error.value = '核验码已过期，请重新核对本人资料。'
      }
    }
    timer = window.setInterval(tick, 1000)
    tick()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <section class="verify" aria-label="窗口核验">
    <div class="verify-main">
      <h2><I name="ShieldCheck" :size="21" />{{ purposes[purpose] }}核验</h2>
      <form v-if="!code" class="form" autocomplete="off" @submit.prevent="issue" @input="error = ''">
        <label v-if="!props.registrationOnly && h.hello?.phoneRecovery">办理事项
          <select v-model="purpose" :disabled="busy" @change="clear">
            <option v-for="(label, key) in purposes" :key="key" :value="key">{{ label }}</option>
          </select>
        </label>
        <label v-if="!register">原就诊卡号
          <input v-model.trim="form.card" required inputmode="numeric" pattern="[1-9][0-9]{0,15}"
            maxlength="16" placeholder="请填写原卡号" :disabled="busy" />
        </label>
        <label>就诊人姓名
          <input v-model.trim="form.name" required maxlength="30" placeholder="请核对模拟姓名" :disabled="busy" />
        </label>
        <IdentityNumber v-if="register" v-model="form.idNumber" />
        <MobileNumber v-if="h.hello?.phoneRecovery" :key="purpose" id="window-mobile" v-model="form.mobile"
          :optional="register" :disabled="busy" />
        <label class="agreement">
          <input type="checkbox" v-model="form.confirmed" required :disabled="busy" />
          已当面核对本人身份、办理事项和所填资料
        </label>
        <p v-if="error" role="alert" class="warn">{{ error }}</p>
        <button class="primary" :disabled="busy || !form.confirmed">{{ busy ? '签发中…' : '签发核验码' }}</button>
      </form>
      <div v-else class="delivery">
        <p role="status">核验码已签发，请当面交给就诊人本人。</p>
        <strong data-testid="window-code">{{ code }}</strong>
        <p>还剩 {{ Math.ceil(seconds / 60) }} 分钟有效，使用一次后失效。</p>
        <button class="primary" @click="clear">完成交接并隐藏</button>
      </div>
    </div>
    <aside>
      <h3>窗口办理指引</h3>
      <p v-if="register">请核对姓名和模拟证件。若同时绑号，请填写同一模拟手机号。患者在「自助建卡」输入相同资料和核验码，自行设置密码。</p>
      <p v-else-if="purpose === 'reset'">核对原卡、姓名和已绑定的模拟手机号。患者可在任意设备打开「忘记密码」，输入原号码和核验码，自行设置新密码。</p>
      <p v-else>请填写准备绑定的新号码。患者用本人就诊卡登录后，在「我的 → 账号安全」输入新号码、核验码和当前密码。</p>
      <p>核验码仅限本次办理，5 分钟内有效。不要拍照、转发或在备注中记录核验码。请勿索取患者密码。</p>
    </aside>
  </section>
</template>
<style scoped>
.verify {
  display: grid;
  grid-template-columns: minmax(0, 1.3fr) minmax(0, 1fr);
  align-items: start;
  max-width: 1000px;
  gap: clamp(20px, 4vw, 60px);
  padding: clamp(16px, 2.1vw, 26px);
}
.verify-main, .form { min-width: 0; }
h2, h3 { margin: 0; font-size: 18px; }
h2 { display: flex; gap: 9px; align-items: center; margin-bottom: 18px; }
h2 :deep(svg) { color: var(--teal); }
.form { gap: 15px; }
.form .agreement { display: flex; flex-direction: row; align-items: center; gap: 8px; font-weight: 500; }
.agreement input { width: 18px; height: 18px; flex-shrink: 0; accent-color: var(--teal); }
aside { background: var(--night-well, #f4f8fa); border-radius: 12px; padding: 20px; }
aside h3 { font-size: 16px; }
p { margin: 10px 0 0; line-height: 1.8; color: var(--mid); }
.delivery { display: grid; gap: 15px; }
.delivery strong {
  font-size: clamp(24px, 3vw, 36px);
  letter-spacing: .16em;
  font-variant-numeric: tabular-nums;
  color: var(--teal-dark);
}
@media (max-width: 780px) { .verify { grid-template-columns: minmax(0, 1fr); } }
@media print { .verify { display: none; } }
</style>
