<script setup lang="ts">
import ThemeToggle from './ThemeToggle.vue'
import { ref, computed, nextTick, onMounted, onUnmounted } from 'vue'
import { useHis } from '../store'
import { maskLoginNumber, readIdentity } from '../identity'
import IdentityNumber from './IdentityNumber.vue'
import { api, portal } from '../api'
import PhoneChallenge from './PhoneChallenge.vue'
import Register from './Register.vue'
import PatientTextSize from './PatientTextSize.vue'
import { dateText, slotText, type Choice, type ScheduleDay } from '../appointments'
import { readGuestSlot, saveGuestSlot } from '../guestSlot'
import { useRouter } from 'vue-router'
const installed = import.meta.env.MODE === 'patient-app'
const h = useHis(),
  router = useRouter()
const entries = [
  {
    path: 'patient',
    title: '患者服务',
    icon: 'FileHeart',
    subtitle: '预约挂号、缴费与报告',
    name: '身份证号 / 手机号 / 就诊卡号',
  },
  ...(installed ? [] : [{
    path: 'workbench',
    title: '医护工作台',
    icon: 'Stethoscope',
    subtitle: '挂号收费、诊疗与药房',
    name: '员工工号',
  },
  {
    path: 'admin',
    title: '管理中心',
    icon: 'ShieldCheck',
    subtitle: '运营、排班与权限管理',
    name: '管理工号',
  }]),
]
const restored = ref(portal === 'patient' ? readGuestSlot() : undefined)
const browsing = ref(restored.value?.stage === 'picker')
const restoring = ref(restored.value?.stage === 'login')
const notice = ref('')
function discardChoice() {
  restored.value = undefined
  choice.value = undefined
  browsing.value = false
  saveGuestSlot()
}
const visiblePassword = ref(false)
const choice = ref<Choice>()
function pick(value: Choice) {
  choice.value = value
  restored.value = undefined
  browsing.value = false
  saveGuestSlot(value)
}
function openSelection() {
  const value = choice.value
  if (portal === 'patient') saveGuestSlot()
  if (value) h.openRegistration(value.doctorId, value.day, value.slot)
}
// Keep only the guide's own parameters. Shell still checks the signed-in role.
// A slot chosen before login takes priority over the map.
function prepareLanding() {
  const { path, query } = router.currentRoute.value
  if (path === '/guide' && !choice.value) {
    return router.replace({ path: '/guide', query: { clinic: query.clinic, to: query.to } })
  }
  return router.replace('/')
}
async function enterCard() {
  if (pending.value) return
  pending.value = true
  try {
    await prepareLanding()
    await h.login(account.value, password.value)
    openSelection()
  } catch (e) {
    change('login')
    error.value = (e as Error).message
  } finally {
    pending.value = false
  }
}
const current = entries.find((i) => i.path === portal)
const patient = portal === 'patient'
const mode = ref<'login' | 'register' | 'recover'>('login')
const phone = ref<InstanceType<typeof PhoneChallenge>>()
const form = ref({ name: '', idNumber: '', confirmed: false })
const account = ref(''),
  password = ref(''),
  repeated = ref(''),
  error = ref(''),
  pending = ref(false)
const accountField = ref<HTMLInputElement>()
const editingAccount = ref(false)
// Keep the submitted account separate from the display text, including on Enter and after a failed login.
const displayAccount = computed({
  get: () => patient && !editingAccount.value ? maskLoginNumber(account.value) : account.value,
  set: (value: string) => { account.value = value },
})
async function editAccount() {
  const masked = displayAccount.value !== account.value
  editingAccount.value = true
  if (masked) {
    await nextTick()
    if (editingAccount.value) accountField.value?.select()
  }
}
function finishAccount() {
  if (patient) account.value = account.value.trim().toUpperCase()
  editingAccount.value = false
}
type CardResult = { card: number; masked?: string }
const card = ref<CardResult & { simulated: boolean }>()
const title = computed(() =>
  mode.value === 'login' ? current?.title : mode.value === 'register' ? '自助建卡' : '找回密码',
)
const canReset = computed(() => patient && h.hello?.phoneRecovery)
type SampleCard = {
  profile: { name: string; idNumber: string; gender: string; age: number }
  code: string
  remainingSeconds: number
}
const sample = ref<SampleCard>()
const generating = ref(false)
const sampleError = ref('')
const samplePanel = ref<HTMLElement>()
const secondsLeft = ref(0)
let expiresAt = 0
let timer: number | undefined
function clearSample() {
  window.clearInterval(timer)
  sample.value = undefined
  sampleError.value = ''
  secondsLeft.value = 0
}
function countdown() {
  secondsLeft.value = Math.max(0, Math.ceil((expiresAt - Date.now()) / 1000))
  if (!secondsLeft.value) window.clearInterval(timer)
}
onUnmounted(clearSample)
async function getSampleCode() {
  if (pending.value || generating.value) return
  generating.value = true
  error.value = sampleError.value = ''
  try {
    // This action never submits the patient's manually entered data.
    const started = Date.now()
    const issued = await api<SampleCard>('/account/sample-card-code', {})
    if (mode.value !== 'register' || card.value) return
    if (!/^[0-9]{8}$/.test(issued.code) || !issued.profile?.idNumber || !(issued.remainingSeconds > 0))
      throw new Error('未能获取模拟验证码，请重试')
    clearSample()
    sample.value = issued
    expiresAt = started + issued.remainingSeconds * 1000
    timer = window.setInterval(countdown, 1000)
    countdown()
    form.value = { name: '', idNumber: '', confirmed: false }
    password.value = ''
    visiblePassword.value = false
    await nextTick()
    samplePanel.value?.focus()
  } catch (e) {
    sampleError.value = (e as Error).message
  } finally {
    generating.value = false
  }
}
onMounted(async () => {
  const slot = restored.value
  if (!slot || !restoring.value) return
  try {
    const plans = await api<ScheduleDay[]>('/appointments/week')
    if (restored.value !== slot) return
    const doctor = plans.find((p) => p.day === slot.day)?.doctors.find((d) => d.id === slot.doctorId)
    if (doctor?.slots.some((s) => s.code === slot.slot && !s.elapsed && s.remaining > 0)) {
      choice.value = { ...slot, doctorName: doctor.name, department: doctor.department }
    } else {
      discardChoice()
      error.value = '刚才选择的号源已不可用，请重新选时段。'
    }
  } catch {
    error.value = '暂时无法恢复刚才的选择，请重新查看号源。'
  } finally {
    restoring.value = false
  }
})
function change(m: typeof mode.value) {
  clearSample()
  notice.value = ''
  visiblePassword.value = false
  form.value = { name: '', idNumber: '', confirmed: false }
  if (mode.value === 'login') account.value = ''
  editingAccount.value = false
  mode.value = m
  error.value = ''
  password.value = ''
  repeated.value = ''
  card.value = undefined
}
function backToLogin() {
  if (pending.value || restoring.value || generating.value) return true
  if (mode.value === 'login') return false
  change('login')
  return true
}
defineExpose({ backToLogin })
async function submit() {
  if (pending.value || restoring.value || generating.value) return
  pending.value = true
  error.value = ''
  try {
    if (mode.value === 'login') {
      const input = account.value.trim()
      if (patient && !/^[1-9][0-9]{0,15}$/.test(input)) {
        if (input.length !== 18) throw new Error('请输入身份证号、已绑定的手机号或就诊卡号')
        const id = readIdentity(input, h.today)
        if ('error' in id) throw new Error(id.error)
      }
      await prepareLanding()
      await h.login(patient ? input.toUpperCase() : input, password.value)
      openSelection()
    } else if (mode.value === 'register') {
      let details
      if (sample.value) {
        countdown()
        if (!secondsLeft.value) throw new Error('模拟验证码已过期，请重新获取')
        details = { ...sample.value.profile, simulated: true, code: sample.value.code }
      } else {
        const id = readIdentity(form.value.idNumber, h.today)
        if ('error' in id) throw new Error(id.error)
        if (!phone.value) throw new Error('请填写窗口签发的建卡核验码')
        details = { name: form.value.name, ...id, ...phone.value.credentials() }
      }
      const created = await api<CardResult>('/account/register',
        { ...details, confirmed: form.value.confirmed, password: password.value })
      card.value = { ...created, simulated: !!sample.value }
      clearSample()
      form.value = { name: '', idNumber: '', confirmed: false }
      account.value = String(created.card)
    } else if (canReset.value && phone.value) {
      const proof = phone.value.credentials()
      if (password.value !== repeated.value) throw new Error('两次输入的新密码不一致，请重新核对')
      const newPassword = password.value.trim()
      if (newPassword.length < 10 || !/[0-9]/.test(newPassword) || !/[^0-9]/.test(newPassword)
        || new TextEncoder().encode(newPassword).length > 72)
        throw new Error('新密码至少 10 位，需含数字和其他字符，最长 72 字节')
      const result = await api<CardResult>('/account/phone/reset-password', {
        ...proof, password: password.value,
      })
      change('login')
      account.value = String(result.card)
      notice.value = '密码已重置，请用新密码登录。'
    }
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <div class="entry" :class="portal || 'lobby'">
    <header>
      <template v-if="installed">
        <div class="entry-name"><img src="/mark.svg" alt="" />东软云医院</div>
        <ThemeToggle />
      </template>
      <template v-else>
        <a href="/" class="entry-name"><img src="/mark.svg" alt="" />东软云医疗</a>
        <a v-if="current" class="entry-back" href="/"><I name="ArrowLeftRight" :size="15" />切换入口</a>
        <a v-else class="entry-back" href="/#/screen" target="_blank" rel="noopener"><I name="MonitorPlay" />候诊大屏</a>
      </template>
    </header>
    <main>
      <div class="entry-campus" aria-hidden="true"></div>
      <div v-if="!installed && !current" class="entry-list">
        <h1>门诊服务大厅</h1>
        <p>请选择您的身份，进入相应服务</p>
        <a v-for="e of entries" :key="e.path" :href="'/' + e.path">
          <i><I :name="e.icon" :size="25" /></i>
          <div>
            <h2>{{ e.title }}</h2>
            <span>{{ e.subtitle }}</span>
          </div>
          <I name="ChevronRight" class="last" :size="21" />
        </a>
      </div>
      <form v-else-if="!card" class="entry-form" @submit.prevent="submit">
        <div class="entry-heading">
          <h1>{{ title }}</h1>
          <PatientTextSize v-if="patient" />
        </div>
        <p v-if="mode !== 'register' || !h.hello?.sampleEnrollment">
          {{
            mode === 'register'
              ? '请先到挂号窗口核验，再填写与窗口一致的虚构资料。'
              : mode === 'recover'
                ? canReset
                  ? '请先到服务窗口核验本人身份。凭已绑定的模拟手机号和重置核验码，可在任意设备设置新密码。'
                  : '当前环境无法使用模拟手机号，请本人到服务窗口核验后重置密码。'
                : patient
                  ? '手机号需先绑定，三种方式共用就诊卡密码。'
                  : '请使用本人' + current?.name + '登录'
          }}
        </p>
        <div v-if="notice" class="reset-success" role="status"><I name="CheckCircle2" />{{ notice }}</div>
        <button
          v-if="patient && mode === 'login' && !choice && !restoring"
          type="button"
          class="preview-slots"
          @click="browsing = true"
        >
          <I name="CalendarDays" /><span>先看号源 <small>免登录</small></span
          ><I name="ChevronRight" class="last" :size="17" />
        </button>
        <div v-if="restoring" role="status">正在核对上次所选号源…</div>
        <div v-if="choice" class="selection-hint">
          <b>{{ choice.department }} · {{ choice.doctorName }}</b
          ><br />{{ dateText(choice.day) }} · {{ slotText(choice.slot)
          }}<br />登录后继续确认预约，当前未占号。
          <button type="button" class="link" @click="discardChoice">取消选择</button>
        </div>
        <section v-if="mode === 'register' && h.hello?.sampleEnrollment" class="sample-box"
          ref="samplePanel" tabindex="-1" aria-label="模拟建卡">
          <template v-if="!sample">
            <button type="button" class="sample-action" :disabled="pending || generating" @click="getSampleCode">
              <I name="Sparkles" :size="19" />
              {{ generating ? '正在生成…' : '获取模拟验证码' }}
              <I name="ChevronRight" class="last" :size="18" />
            </button>
            <div>自动生成虚构资料，不使用下方填写的信息，不绑定手机号。</div>
          </template>
          <template v-else>
            <div class="sample-title">
              <strong>{{ sample.profile.name }} · {{ sample.profile.gender }} · {{ sample.profile.age }} 岁</strong>
              <button type="button" :disabled="pending || generating" @click="change('register')">改用窗口核验</button>
            </div>
            <div>虚构证件　{{ maskLoginNumber(sample.profile.idNumber) }}</div>
            <div class="sample-proof" v-if="secondsLeft">
              <span>模拟验证码</span>
              <strong role="status" aria-label="模拟验证码">{{ sample.code }}</strong>
              <span>已自动填入 · {{ Math.floor(secondsLeft / 60) }}:{{ String(secondsLeft % 60).padStart(2, '0') }} 后失效</span>
            </div>
            <template v-else>
              <div role="status">模拟验证码已过期，请重新生成资料和验证码。</div>
              <button type="button" class="sample-action" :disabled="pending || generating" @click="getSampleCode">重新获取模拟验证码</button>
            </template>
          </template>
          <div v-if="sampleError" role="alert" class="danger">{{ sampleError }}</div>
        </section>
        <template v-if="mode === 'register' && !sample">
          <div v-if="h.hello?.sampleEnrollment" class="window-hint">已有窗口核验码？请填写与窗口一致的资料。</div>
          <label
            >就诊人姓名<input v-model.trim="form.name" required maxlength="30" placeholder="填写模拟姓名"
          /></label>
          <IdentityNumber v-model="form.idNumber" @update:model-value="error = ''" />
        </template>
        <label v-else-if="mode === 'login'"
          >{{ current?.name
          }}<input
            id="entry-account"
            ref="accountField"
            v-model="displayAccount"
            autocomplete="username"
            inputmode="text"
            autocapitalize="off"
            :spellcheck="false"
            required
            maxlength="24"
            :placeholder="patient ? '请输入任一号码' : '请输入' + current?.name"
            @focus="editAccount"
            @blur="finishAccount"
            @input="error = ''"
        /></label>
        <PhoneChallenge
          v-if="(mode === 'register' && !sample) || (mode === 'recover' && canReset)"
          :hide-mobile="!canReset"
          :key="mode"
          ref="phone"
          :purpose="mode === 'register' ? 'register' : 'reset'"
          :disabled="pending"
          @clear="error = ''"
        />
        <template v-if="mode !== 'recover' || canReset">
          <label for="entry-password" class="secret-label">{{
            mode === 'login' ? '密码' : mode === 'recover' ? '新密码' : '设置密码'
          }}</label>
          <div class="entry-password" :class="{ 'with-rules': mode !== 'login' }">
            <input
              id="entry-password"
              v-model="password"
              required
              :type="visiblePassword ? 'text' : 'password'"
              autocapitalize="off"
              spellcheck="false"
              :autocomplete="mode === 'login' ? 'current-password' : 'new-password'"
              maxlength="72"
              :minlength="mode === 'login' ? undefined : 10"
              :aria-describedby="mode === 'login' ? undefined : 'entry-password-rules'"
              :placeholder="
                mode === 'login'
                  ? patient
                    ? '密码或窗口取卡码'
                    : '请输入密码'
                  : mode === 'register' ? '请设置密码' : '请输入新密码'
              "
            />
            <button
              type="button"
              @click="visiblePassword = !visiblePassword"
              aria-controls="entry-password"
              :aria-label="visiblePassword ? '隐藏密码' : '显示密码'"
            >
              {{ visiblePassword ? '隐藏' : '显示' }}
            </button>
          </div>
          <div v-if="mode !== 'login'" id="entry-password-rules" class="reset-tip">
            至少 10 位，需包含数字和其他字符。
          </div>
          <template v-if="mode === 'recover'">
            <label>确认新密码
              <input
                v-model="repeated"
                type="password"
                autocomplete="new-password"
                minlength="10"
                maxlength="72"
                placeholder="请再次输入新密码"
                required
                @input="error = ''"
              />
            </label>
            <div class="reset-tip">重置后将退出原登录并撤回家庭授权。未绑定或无法验证，请到窗口核验。</div>
          </template>
          <label v-if="mode === 'register'" class="consent"
            ><input
              type="checkbox"
              required
              v-model="form.confirmed"
            />{{ sample ? '确认使用以上虚构资料生成模拟就诊卡' : '确认资料与窗口核验一致，生成本人电子就诊卡' }}</label
          >
          <p role="alert" v-if="error" class="danger">{{ error }}</p>
          <button type="submit" class="primary" :disabled="pending || restoring || generating || (!!sample && !secondsLeft)">
            {{
              pending
                ? '正在处理…'
                : mode === 'login'
                  ? '登录'
                  : mode === 'register'
                    ? '确认建卡'
                    : '重置密码'
            }}<I name="ArrowRight" />
          </button>
        </template>
        <div v-if="patient" class="entry-actions">
          <template v-if="mode === 'login'">
            <button type="button" :disabled="pending" @click="change('register')">自助建卡</button>
            <button type="button" :disabled="pending" @click="change('recover')">忘记密码</button>
          </template>
          <button v-else type="button" :disabled="pending || generating" @click="change('login')">
            返回登录
          </button>
        </div>
        <small v-if="h.hello?.demo && mode === 'login'">本机实训 · 请使用演示指南中的独立账号</small>
      </form>
      <section v-else class="entry-form">
        <div class="entry-heading">
          <h1>建卡成功</h1>
          <PatientTextSize />
        </div>
        <p v-if="card.simulated">模拟建卡成功，请记好就诊卡号。下次用卡号和刚设置的密码登录。</p>
        <p v-else>请记好就诊卡号。下次可用卡号或登记的身份证号和密码登录。</p>
        <div class="card-keys" role="status">
          就诊卡号<b>{{ card.card }}</b>
        </div>
        <div v-if="card.masked" class="reset-tip">已绑定 {{ card.masked }}，可用该号码和密码登录，也可找回密码。</div>
        <div v-else-if="canReset" class="reset-tip">可在「我的 → 账号安全」绑定手机号，用于登录和找回密码。</div>
        <button class="primary" :disabled="pending" @click="enterCard">
          {{ pending ? '正在登录…' : '进入患者服务' }}
        </button>
        <button class="link" :disabled="pending" @click="change('login')">返回登录页</button>
      </section>
    </main>
    <Register v-if="browsing" guest :initial="restored" @close="discardChoice" @login="pick" />
    <footer>
      <span v-if="installed" class="entry-source">院景来源 · 成都中医药大学附属医院</span>
      <template v-else>
        <span>东软云医疗 · 门诊信息系统</span>
        <a href="https://www.sctcm120.cn/" target="_blank" rel="noopener noreferrer" class="entry-source">院景来源 · 成都中医药大学附属医院</a>
        <ThemeToggle v-if="portal" />
      </template>
      <span>教学环境　仅使用模拟数据</span>
    </footer>
  </div>
</template>

<style scoped>
.sample-box {
  display: grid;
  gap: 8px;
  margin: 16px 0;
  padding: 14px;
  background: var(--night-tint-mint, #e8f7f3);
  color: var(--night-copy-mint, #285f5a);
  font-size: max(14px, .92em);
  line-height: 1.55;
  border-radius: 12px;
  overflow-wrap: anywhere;
  outline: none;
}
.sample-action, .sample-title {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.sample-action, .sample-title button {
  min-height: 44px;
  font-weight: 650;
  color: var(--night-copy-mint, #00675e);
}
.sample-title { justify-content: space-between; }
.sample-action { font-size: max(17px, 1.1em); }
.sample-action .last { margin-left: auto; }
.sample-proof {
  display: grid;
  justify-items: center;
  padding: 12px 0 2px;
  border-top: 1px solid var(--night-edge, #badfd7);
  font-variant-numeric: tabular-nums;
}
.sample-proof strong {
  font-size: clamp(25px, 7.6vw, 32px);
  letter-spacing: .1em;
  color: var(--night-copy-mint, #00675e);
}
.window-hint { margin-bottom: 14px; color: var(--muted); font-size: max(14px, .92em); line-height: 1.5; }
.entry-form .preview-slots,
.selection-hint {
  background: var(--night-tint-mint, #e5f6f1);
  color: var(--night-copy-mint, #00665c);
  padding: 13px 17px;
  border-radius: 12px;
  text-align: left;
  line-height: 1.6;
}
.entry-form .preview-slots {
  display: flex;
  align-items: center;
  width: 100%;
  gap: 11px;
  font-size: 16px;
  font-weight: 620;
  min-height: 55px;
  margin: 0 0 8px;
}
.entry-form .preview-slots small {
  color: var(--night-copy, #39726d);
  font-size: 13px;
  font-weight: 460;
  margin: 0 0 0 5px;
  display: inline;
}
.selection-hint {
  margin-bottom: 12px;
}
.entry-form .selection-hint button {
  margin-left: 5px;
}
.entry-form > .link {
  min-height: 42px;
  margin-top: 8px;
}

.entry {
  --ink: var(--night-title, #113e40);
  --muted: var(--night-copy, #546f71);
  --tint: #007968;
  --ground: var(--night-tint-mint, #ecf7f5);
  --campus-pad: clamp(24px, calc(30vh - 220px), 6vw);
  --entry-width: clamp(348px, calc(42vh + 30px), 450px);
  min-height: 100svh;
  display: flex;
  flex-direction: column;
  color: var(--ink);
  background: var(--surface);
}
.entry.workbench {
  --ground: var(--night-tint-blue, #edf4fa);
  --ink: var(--night-copy-blue, #173657);
  --tint: #255fa7;
}
.entry.lobby,
.entry.admin {
  --ground: var(--night-well, #edf4fb);
  --ink: var(--night-title, #142944);
  --muted: var(--night-copy, #4e6279);
  --tint: var(--action);
}
.entry header,
.entry footer,
.entry main {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 16px var(--campus-pad);
}
.entry main {
  position: relative;
  isolation: isolate;
  flex: 1;
  justify-content: flex-end;
  background: var(--ground);
  padding-block: clamp(32px, 5vh, 64px);
}
/* The same photograph sits behind all four entry points, never under the form text. */
.entry-campus {
  position: absolute;
  inset: 0;
  z-index: -1;
  pointer-events: none;
  background: url('/sctcm-campus.jpg') right center / cover no-repeat;
  opacity: .94;
}
:global(html.dr-night .entry-campus) {opacity:.76}
.entry-source { color:inherit;text-underline-offset:3px }
.entry-source:hover { text-decoration:underline }
.entry :is(.entry-list,.entry-form) {
  width: min(var(--entry-width), 100%);
  min-width: 0;
  padding: clamp(24px, 3vh, 34px);
  border: 1px solid var(--line);
  border-radius: 12px;
  box-shadow: 0 6px 24px #11273f1f;
  background: var(--surface);
}
.entry-form :is(.primary,input:not([type='checkbox']),select) {border-radius:6px}
@media (min-width:1024px) and (max-width:1200px) {
  .entry {--campus-pad:20px; --entry-width:348px}
  .entry :is(.entry-list,.entry-form) {padding:24px}
}
.entry .entry-list a {
  display:flex;
  align-items:center;
  background:var(--night-surface,#fff);
  color:inherit;
  border:1px solid var(--line);
  border-radius:8px;
  padding:16px;
  gap:16px;
  border-color:var(--line);
  margin-top:12px;
  transition:border-color .15s,background .15s;
}
.entry .entry-list a:is(:hover,:focus-visible) {
  transform:none;
  background:var(--wash);
  border-color:var(--brand);
}
.entry-list a .last {color:var(--mid)}
.entry-list a:hover .last {color:var(--action)}
.entry .entry-list i {width:44px;height:44px;border-radius:8px;flex:none}
.entry .entry-list h2 {font-size:16px;font-weight:600}
.entry :is(.entry-list,.entry-form) h1 {font-size:24px;letter-spacing:0;font-weight:600}
.entry :is(.entry-list,.entry-form) > p:not(.danger) {font-size:14px;margin:8px 0 24px}
.entry-list a>div {flex:1;min-width:0}
.entry .entry-back {min-height:40px;padding:0 12px;background:var(--surface);border:1px solid var(--line);border-radius:6px}
.entry .entry-back:hover {color:var(--action);border-color:var(--brand)}
.entry-name,
.entry-back {
  display: flex;
  align-items: center;
  gap: 9px;
  color: inherit;
}
.entry-name {
  font-size: 21px;
  font-weight: 710;
}
.entry-name img {
  width: 38px;
}
.entry-back {
  font-size: 14px;
}
.entry-list h1,
.entry-form h1 {
  color: inherit;
  line-height: 1.3;
}
.entry-list p,
.entry-form p {
  margin: 9px 0 26px;
  color: var(--muted);
}
.entry-list i {
  display: grid;
  place-items: center;
  background: var(--night-tint-mint, #dff6f0);
  color: var(--night-copy-mint, #087861);
}
.entry-list a:nth-of-type(2) i {
  background: var(--night-tint-blue, #e7effc);
  color: var(--night-copy-blue, #3866b4);
}
.entry-list a:nth-of-type(3) i {
  background: var(--night-tint-blue, #e7ecf1);
  color: var(--night-copy, #364c65);
}
.entry-list h2 {
  margin-bottom: 2px;
}
.entry-list span {
  font-size: 13px;
  color: var(--muted);
}
.entry-form {
  color: var(--night-title, #152e40);
  --muted: var(--night-copy, #5e7381);
}
.entry-form label {
  display: grid;
  gap: 7px;
  margin-bottom: 17px;
  color: var(--night-copy, #364d5a);
  font-weight: 550;
}
.entry-form :is(input:not([type='checkbox']), select) {
  width: 100%;
  height: 45px;
  border: 1px solid var(--night-edge, #d5dfe4);
  padding: 0 14px;
  border-radius: 9px;
  font-size: 15px;
  background: var(--night-surface, white);
  min-width: 0;
}
.entry-form .primary {
  width: 100%;
  height: 46px;
  background: var(--night-solid-brand, var(--tint));
  font-size: 16px;
  margin-top: 8px;
}
.entry-actions,
.form-pair,
.entry-form .consent {
  display: flex;
  align-items: center;
  gap: 14px;
  justify-content: space-between;
}
.entry-form .phone-challenge {
  margin-bottom: 16px;
}
.entry-form .identity-number + .phone-challenge { margin-top: 16px; }
.entry-actions {
  flex-wrap: wrap;
  margin-top: 18px;
  color: var(--tint);
}
.form-pair label {
  flex: 1;
  min-width: 0;
}
.entry-form .consent {
  justify-content: start;
  gap: 6px;
  font-size: 13px;
}
.entry-form p.danger {
  color: var(--night-copy-red, #b2373c);
  margin: 0 0 8px;
  display: block;
  white-space: normal;
  overflow-wrap: anywhere;
  border: 0;
  padding: 0;
  box-shadow: none;
  min-height: 0;
}
.entry-form small {
  display: block;
  margin-top: 20px;
  color: var(--muted);
  text-align: center;
}
.card-keys, .reset-success {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 16px;
  padding: 14px;
  margin-bottom: 16px;
  border-radius: 8px;
  background: var(--night-tint-mint, #e9f6f3);
  color: var(--night-copy-mint, #005f54);
}
.reset-success { flex-wrap: nowrap; gap: 8px; line-height: 1.6; font-weight: 550; }
.reset-success :deep(svg) { flex: none; }
.entry-form > .link { min-height: 44px; }
.card-keys b {
  font-size: 24px;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
  user-select: all;
  -webkit-user-select: all;
}
.reset-tip { font-size: max(13px, .9em); color: var(--muted); line-height: 1.6; margin-bottom: 10px; }
.entry footer {
  min-height: 56px;
  color: var(--muted);
  font-size: 12px;
  gap: 10px;
  flex-wrap: wrap;
}
@media (max-width: 1023px), (max-aspect-ratio: 5/4) {
  .entry {
    --campus-pad: clamp(12px, 4vw, 24px);
    --photo-height: clamp(210px, 58vw, 370px);
    --entry-width: 422px;
    background: var(--ground);
  }
  /* Leave space for the card number, password and primary action on a small phone. */
  .entry.patient, .entry.workbench {
    --photo-height: clamp(86px, min(46vw, 22svh), 300px);
  }
  .entry .entry-campus {
    inset: 0 0 auto;
    height: var(--photo-height);
    background-position: 58% center;
  }
  .entry header {padding-block:12px; background:var(--surface)}
  .entry main {
    display: block;
    padding-block: calc(var(--photo-height) - 26px) 10px;
  }
  .entry :is(.entry-list,.entry-form) {margin:auto; padding:20px}
  .entry .entry-list a {gap:10px;padding:12px}
  .entry .entry-list i {width:40px;height:40px}
  .entry .entry-back {min-height:44px;font-size:13px;padding:0 8px}
  .entry-name {font-size:18px}
  .entry-name img {width:32px}
  .entry footer {
    padding-block: 12px max(14px, env(safe-area-inset-bottom));
    row-gap: 4px;
    justify-content: center;
    font-size: 11px;
  }
  .entry footer > span:first-child {display:none}
  .entry footer > span:last-child {width:100%;text-align:center;order:-1}
  .entry footer .entry-source {padding:5px 0}
}
@media (max-width: 480px) {
  .entry:is(.patient,.workbench) .entry-form {padding:16px}
  .entry .entry-form > p:not(.danger) {margin-block:6px 14px}
  .entry-form .preview-slots {min-height:48px; padding:10px 12px}
  .entry-form label, .entry-form .entry-password {margin-bottom:12px}
  .entry-actions {margin-top:8px}
}
.entry-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
}
.entry-form label.secret-label {
  margin: 0 0 7px;
}
.entry-password {
  position: relative;
  margin-bottom: 17px;
}
.entry-form .entry-password.with-rules { margin-bottom: 6px; }
.entry-form > .phone-challenge { margin-bottom: 14px; }
.entry-form .entry-password #entry-password {
  padding-right: 64px;
}
.entry-password button {
  position: absolute;
  right: 0;
  inset-block: 0;
  min-width: 58px;
  color: var(--tint);
  font-weight: 600;
}
.entry-actions button,
.selection-hint .link {
  min-height: 44px;
}
@media (max-width: 800px) {
  .entry-form :is(input:not([type='checkbox']), select) {
    font-size: 16px;
  }
  .entry-form .consent input {
    flex-shrink: 0;
    width: 19px;
    height: 19px;
    accent-color: var(--tint);
  }
}
</style>
