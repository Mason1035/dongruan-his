<script setup lang="ts">
import { ref } from 'vue'
import { api } from '../api'
import { confirm, requestKey } from '../utils'
import WindowVerification from './WindowVerification.vue'

const verify = ref(false)
const blank = () => ({ card: '', name: '', reason: '', password: '', confirmed: false, requestKey: requestKey() })
const form = ref(blank()),
  busy = ref(false),
  error = ref(''),
  repeated = ref('')
const result = ref<{ card: number }>()
function openVerification() {
  if (busy.value || verify.value) return
  form.value = blank()
  repeated.value = error.value = ''
  result.value = undefined
  verify.value = true
}
async function issue() {
  if (busy.value || result.value || !form.value.confirmed) return
  const request = { ...form.value, card: Number(form.value.card) }
  if (!Number.isSafeInteger(request.card) || request.card <= 0) {
    error.value = '请核对就诊卡号。'
    return
  }
  if (request.password !== repeated.value) {
    error.value = '两次输入的密码不一致，请本人重新输入。'
    return
  }
  busy.value = true
  error.value = ''
  try {
    if (
      !(await confirm(
        '将为 ' +
          request.name +
          '（就诊卡 ' +
          request.card +
          '）补发凭据。旧密码、原登录和双向家庭授权将失效，并解除手机号绑定。',
        '确认已当面核验身份',
        '确认补发',
      ))
    )
      return
    result.value = await api('/account/reissue', request)
    form.value = blank()
    repeated.value = ''
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <div class="tabs panel issue-tabs">
    <button type="button" :class="{ on: !verify }" :disabled="busy" @click="verify = false">补发就诊凭据</button>
    <button type="button" :class="{ on: verify }" :disabled="busy" @click="openVerification">窗口核验</button>
  </div>
  <WindowVerification v-if="verify" class="panel" />
  <div v-else class="card-issue">
    <section class="panel pad">
      <div class="row">
        <I name="WalletCards" />
        <h2>补发就诊凭据</h2>
      </div>
      <p class="muted">仅限窗口核验后办理，保留原卡号、预约、病历和缴费记录。</p>
      <form v-if="!result" class="form" autocomplete="off" @submit.prevent="issue">
        <label
          >原就诊卡号<input
            required
            inputmode="numeric"
            pattern="[1-9][0-9]{0,15}"
            maxlength="16"
            v-model.trim="form.card"
            placeholder="请输入完整卡号"
        /></label>
        <label
          >就诊人姓名<input required maxlength="30" v-model.trim="form.name" placeholder="须与建卡姓名一致"
        /></label>
        <label
          >补发原因<select v-model="form.reason" required>
            <option value="" disabled>请选择原因</option>
            <option>无法使用绑定手机号</option>
            <option>凭据疑似泄露</option>
            <option>窗口补卡</option>
          </select></label
        >
        <label>本人设置新密码
          <input v-model="form.password" type="password" required minlength="10" maxlength="72"
            autocomplete="new-password" placeholder="至少 10 位，含数字及其他字符" />
        </label>
        <label>确认新密码
          <input v-model="repeated" type="password" required minlength="10" maxlength="72"
            autocomplete="new-password" placeholder="请就诊人再次输入" />
        </label>
        <label class="ack"
          ><input
            v-model="form.confirmed"
            type="checkbox"
            required
          />已当面核验本人身份，并告知原登录、手机号绑定和家庭授权将失效</label
        >
        <p v-if="error" class="warn" role="alert">{{ error }}</p>
        <button
          class="primary"
          :disabled="busy || !form.confirmed || !form.card || !form.name || !form.reason"
        >
          {{ busy ? '核验中…' : '核对并补卡' }}
        </button>
      </form>
      <div v-else class="issued" role="status">
        <strong>凭据已补发 · 就诊卡 {{ result.card }}</strong>
        <p>请本人使用原就诊卡号和新密码登录，再按需绑定模拟手机号。</p>
        <button class="primary" @click="result = undefined">完成</button>
      </div>
    </section>
    <aside class="panel pad">
      <h2>交接指引</h2>
      <ol>
        <li>
          <b>保留原卡</b>
          <p>不要为同一人重复建卡。姓名或卡号有误时，先核对原始信息。</p>
        </li>
        <li>
          <b>患者自行设密</b>
          <p>请就诊人本人在窗口输入两次新密码。工作人员无需记录密码。</p>
        </li>
        <li>
          <b>重新授权</b>
          <p>如需家人代办，请患者重新发起邀请。补发原因和经办人可在「登录与审计」查看。</p>
        </li>
      </ol>
    </aside>
  </div>
</template>
<style scoped>
.issue-tabs { max-width: 1000px; margin-bottom: 16px; }
.card-issue > .pad {
  padding: clamp(16px, 2.1vw, 26px);
  min-width: 0;
}
.card-issue aside {
  background: linear-gradient(170deg, #fff 40%, #f8fbfe);
}
.card-issue section .row :deep(svg) {
  color: var(--teal);
}
.card-issue .form {
  gap: 15px;
}
.card-issue .form .primary {
  margin-top: 6px;
}
.card-issue .ack {
  font-weight: 500;
  color: var(--text);
}
.card-issue ol li:last-child p {
  margin-bottom: 0;
}
@media (max-width: 640px) {
  .card-issue button,
  .card-issue select,
  .card-issue input:not([type='checkbox']) {
    min-height: 44px;
  }
}

.card-issue {
  display: grid;
  grid-template-columns: minmax(0, 1.4fr) minmax(260px, 1fr);
  gap: 20px;
  max-width: 1000px;
  align-items: start;
}
.card-issue h2 {
  font-size: 18px;
  margin: 0;
}
.card-issue p {
  line-height: 1.75;
  margin: 10px 0 20px;
}
.card-issue ol {
  padding-left: 20px;
  margin-top: 24px;
}
.card-issue li {
  padding-left: 5px;
}
.card-issue li::marker {
  font-weight: 700;
  color: var(--night-copy-blue, #28768a);
}
.card-issue li p {
  color: var(--night-copy, #536778);
  font-size: 14px;
}
.card-issue .ack {
  display: flex;
  align-items: flex-start;
  line-height: 1.6;
  gap: 9px;
  flex-direction: row;
  cursor: pointer;
}
.card-issue .ack input {
  width: 18px;
  height: 18px;
  margin-top: 3px;
  flex-shrink: 0;
  accent-color: #046b6e;
}
.issued {
  margin-top: 20px;
}
@media (max-width: 790px) {
  .card-issue {
    grid-template-columns: minmax(0, 1fr);
  }
}
@media print {
  .issued {
    display: none;
  }
}
</style>
