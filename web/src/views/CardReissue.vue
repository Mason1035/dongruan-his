<script setup lang="ts">
import { ref } from 'vue'
import { api } from '../api'
import { confirm, requestKey } from '../utils'

const blank = () => ({ card: '', name: '', reason: '', confirmed: false, requestKey: requestKey() })
const form = ref(blank()),
  busy = ref(false),
  error = ref(''),
  hint = ref('')
const result = ref<{ card: number; code: string }>()
async function issue() {
  if (busy.value || result.value || !form.value.confirmed) return
  const request = { ...form.value, card: Number(form.value.card) }
  if (!Number.isSafeInteger(request.card) || request.card <= 0) {
    error.value = '请核对就诊卡号。'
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
          '）补发凭据。旧密码、恢复码、登录和双向家庭授权将失效。',
        '确认已当面核验身份',
        '确认补发',
      ))
    )
      return
    result.value = await api('/account/reissue', request)
    form.value = blank()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
async function copy() {
  if (!result.value) return
  try {
    await navigator.clipboard.writeText(result.value.code)
    hint.value = '已复制，请当面交给就诊人，勿转发。'
  } catch {
    hint.value = '请选中上方恢复码手动复制。'
  }
}
function finish() {
  result.value = undefined
  hint.value = ''
}
</script>
<template>
  <div class="card-issue">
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
            <option>恢复码遗失</option>
            <option>凭据疑似泄露</option>
            <option>窗口补卡</option>
          </select></label
        >
        <label class="ack"
          ><input
            v-model="form.confirmed"
            type="checkbox"
            required
          />已当面核验本人身份，并告知原登录和家庭授权将失效</label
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
        <p>一次性恢复码仅在此显示，离开页面后无法找回。</p>
        <code>{{ result.code }}</code>
        <button class="secondary" @click="copy">复制恢复码</button>
        <p>{{ hint }}</p>
        <button class="primary" @click="finish">已交给本人，清除显示</button>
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
          <p>请本人打开患者端，选择「忘记密码」，输入原卡号和本次恢复码，设置新密码、另存新的恢复码。</p>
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
.issued code {
  display: block;
  background: var(--night-well, #f0f7f9);
  user-select: all;
  font-size: 18px;
  overflow-wrap: anywhere;
  padding: 18px;
  margin-bottom: 12px;
  border-radius: 10px;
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
