<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { usePatientBack } from '../patientBack'
import { ElDialog } from 'element-plus'
import { apiFor, token } from '../api'
import { useHis } from '../store'
import PayQr from './PayQr.vue'

defineProps<{ name: string; number: string; delegated: boolean }>()
const emit = defineEmits<{ close: [] }>()
type State = 'READY' | 'READ' | 'DONE' | 'ENDED'
const h = useHis()
const session = token(),
  url = '/account/card/'
const code = ref(''),
  state = ref<State>('ENDED'),
  left = ref(0),
  pending = ref(false),
  copying = ref(false),
  note = ref(''),
  error = ref('')
let alive = true,
  deadline = 0,
  timer = 0,
  checking = false,
  nextCheck = 0
const revoke = (value: string) => apiFor(session, url + 'revoke', { code: value })

async function issue() {
  if (pending.value) return
  pending.value = true
  error.value = note.value = ''
  copying.value = false
  try {
    const start = Date.now()
    const reply = await apiFor<{ code: string; remainingSeconds: number }>(session, url + 'issue', {})
    if (!alive) {
      await revoke(reply.code)
      return
    }
    code.value = reply.code
    state.value = 'READY'
    deadline = start + reply.remainingSeconds * 1000
    nextCheck = Date.now() + 3000
    left.value = Math.max(0, Math.ceil((deadline - Date.now()) / 1000))
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    pending.value = false
  }
}
async function tick() {
  const value = code.value
  if (!value || pending.value || state.value === 'DONE' || state.value === 'ENDED') return
  const now = Date.now()
  left.value = Math.max(0, Math.ceil((deadline - now) / 1000))
  if (checking || document.hidden || now < nextCheck) return
  checking = true
  nextCheck = now + 3000
  try {
    const data = await apiFor<{ state: State; remainingSeconds: number }>(session, url + 'status', {
      code: value,
    })
    if (!alive || code.value !== value || pending.value) return
    state.value = data.state
    deadline = Math.min(deadline, now + data.remainingSeconds * 1000)
    if (data.state === 'DONE') await h.refresh(h.day, true)
  } catch {
    if (alive && code.value === value) note.value = '暂时无法查询核验进度，请与窗口确认。'
  } finally {
    checking = false
  }
}
async function copy() {
  try {
    await navigator.clipboard.writeText(code.value)
    note.value = '已复制，请粘贴到挂号收费窗口的读卡框。'
  } catch {
    copying.value = true
    note.value = '请长按或选中下方电子码复制。'
  }
}
async function close() {
  if (pending.value) return
  if (code.value && state.value !== 'DONE' && state.value !== 'ENDED' && left.value) {
    pending.value = true
    try {
      await revoke(code.value)
    } catch {
      error.value = '撤销结果未知，请重试或等待本码到期。'
      return
    } finally {
      pending.value = false
    }
  }
  code.value = ''
  emit('close')
}
onMounted(() => {
  issue()
  timer = window.setInterval(tick, 1000)
  document.addEventListener('visibilitychange', tick)
})
onBeforeUnmount(() => {
  alive = false
  clearInterval(timer)
  document.removeEventListener('visibilitychange', tick)
  if (code.value) revoke(code.value).catch(() => {})
})
usePatientBack(25, close)
</script>
<template>
  <ElDialog
    :model-value="true"
    append-to-body
    align-center
    title="电子就诊码"
    class="visit-code"
    width="min(386px, calc(100vw - 26px))"
    :close-on-click-modal="false"
    :before-close="close"
  >
    <section class="visit-pass">
      <div class="pass-owner">
        <b>{{ name }}</b
        >　卡号 {{ number }}　{{ delegated ? '家人代办' : '本人' }}
      </div>
      <p v-if="pending" role="status">正在处理…</p>
      <template v-else-if="state === 'DONE'">
        <I name="CheckCircle2" :size="44" />
        <h3 role="status">已报到，请留意叫号</h3>
      </template>
      <template v-else-if="state === 'ENDED' || !left">
        <p role="status">{{ code ? '就诊码已失效。' : '暂未生成就诊码。' }}</p>
        <button class="primary" @click="issue">重新生成</button>
      </template>
      <template v-else>
        <template v-if="state === 'READY'">
          <PayQr :url="code" aria-label="本次挂号收费窗口核验的动态二维码" />
          <p>限挂号收费窗口核验一次。<br />关闭即撤销，请勿截图或转发。</p>
          <div class="pass-actions">
            <button class="secondary" @click="copy">复制电子码</button>
            <button class="link" @click="issue"><I name="RefreshCw" :size="16" />换码</button>
          </div>
          <p v-if="note" role="status">{{ note }}</p>
          <code v-if="copying">{{ code }}</code>
        </template>
        <template v-else>
          <I name="ShieldCheck" :size="42" />
          <h3 role="status">窗口已读卡</h3>
          <p>如需报到，请保持此页打开，等待挂号员确认。关闭会撤销本次核验。</p>
        </template>
        <b role="timer">剩余 {{ left }} 秒</b>
      </template>
      <p v-if="error" class="pass-error" role="alert">{{ error }}</p>
      <button class="link" :disabled="pending" @click="close">
        {{ left && ['READY', 'READ'].includes(state) ? '关闭并撤销' : '关闭' }}
      </button>
    </section>
  </ElDialog>
</template>
<style scoped>
.visit-pass {
  display: grid;
  justify-items: center;
  text-align: center;
  gap: 10px;
  line-height: 1.65;
  color: var(--text);
}
.pass-owner {
  background: var(--mint);
  color: var(--teal-dark);
  padding: 7px 12px;
  border-radius: 9px;
}
.visit-pass .pay-qr {
  width: min(222px, 100%);
  aspect-ratio: 1;
  height: auto;
}
.visit-pass b,
.visit-pass > svg {
  color: var(--teal-dark);
}
.visit-pass button {
  min-height: 44px;
}
.visit-pass code {
  word-break: break-all;
  user-select: all;
  -webkit-user-select: all;
}
.pass-actions {
  display: flex;
  gap: 22px;
}
.pass-error {
  color: var(--red);
}
:global(.care-large .visit-code .visit-pass),
:global(.care-large .visit-code button) {
  font-size: 17px;
}
@media print {
  .visit-pass {
    display: none;
  }
}
</style>
