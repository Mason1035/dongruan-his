<script setup lang="ts">
import { leavePatientDrawer, usePatientBack } from '../patientBack'
import { computed, ref, nextTick, onMounted, onBeforeUnmount, watch } from 'vue'
import type { AssistantReply } from '../assistant'
import { ElDrawer } from 'element-plus'
import type { Availability } from '../appointments'
import { useRouter, type RouteLocationRaw } from 'vue-router'
import { api, ApiFailure } from '../api'
import { useHis } from '../store'
import PatientTextSize from './PatientTextSize.vue'
import AssistantVote from './AssistantVote.vue'
import { resolveTurn, related } from './journey/dialogue'
import PatientQuestions from './journey/PatientQuestions.vue'
import { guideLink, links, nextStep, openVisits, type PatientLink } from './journey/patientGuide'

const router = useRouter()
const h = useHis()
const q = ref('')
const busy = ref(false)
const useModel = ref(false)
const modelAvailable = ref(false)
const feed = ref<HTMLElement>()
const input = ref<HTMLInputElement>()
const patient = computed(() => h.data?.actor.role === 'PATIENT')
const blocked = computed(() => busy.value || h.offline || h.busy || !!h.checkout)
const session = h.sessionNumber
const card = h.data?.actor.patientId
const selected = ref<number>()
const visits = computed(() => patient.value && !h.offline ? openVisits(h.visits,h.orders,card) : [])
const active = computed(() => visits.value.find(v => v.id === selected.value) || visits.value[0])
const step = computed(() => nextStep(h.data, active.value?.id, h.offline))
const live = () => h.sessionNumber === session && h.data?.actor.patientId === card
const close = () => { if (h.show === 'assistant') h.show = '' }
let turnId = 0
const history = ref<(AssistantReply & {
  turnId: number
  question: string
  destination?: string
  day?: string
  slots?: Availability[]
  target?: PatientLink
  local?: boolean
  context?: string
})[]>([])
const prompts = [
  h.can('REG', 'DOCTOR') ? '明天呼吸内科还有号吗？' : '怎样预约挂号？',
  '门诊药房怎么走？',
  h.role === 'PHARMACY' ? '药库预留是什么意思？' : '如何扫码模拟付款？',
  '已缴费还可以退费吗？',
  h.role === 'REG' ? '日结怎么核对现金？' : '在哪里看检查报告？',
]
let generation = 0
let mounted = true
function resetConversation() {
  generation++
  busy.value = false
  q.value = ''
  history.value = []
}
watch(() => [h.sessionNumber, h.data?.actor.patientId], () => {
  if (!live()) { resetConversation(); useModel.value = false; close() }
}, { flush: 'sync' })
watch(() => active.value?.id, resetConversation)
watch(() => visits.value.find(v => v.visitState === 'CALLED')?.id, called => {
  if (called) selected.value = called
})
function navigate(route: RouteLocationRaw) {
  if (!live() || blocked.value || !navigator.onLine) return
  leavePatientDrawer(close, () => {
    if (live() && !h.offline && !h.show && navigator.onLine) void router.push(route)
  })
}
function guide(name: string) {
  navigate({ path: '/guide', query: { to: name } })
}
function jump(target: PatientLink) {
  if (!live() || !patient.value || blocked.value || !navigator.onLine) return
  if (target === 'booking') h.openRegistration()
  else if (target === 'home') {
    if (router.currentRoute.value.path === '/patient') close()
    else navigate('/patient')
  }
  else if (target === 'profile' || target === 'inbox') navigate('/' + target)
  else if (target === 'map') navigate('/guide')
  else if (target === 'dispensary') guide('1F · 门诊药房')
  else navigate({ path: '/records', query: { section: target } })
}
async function showAnswer() {
  await nextTick()
  const el = feed.value
  const last = el?.querySelector<HTMLElement>('.conversation:last-child')
  // Start long answers at the question, never at the end of an unseen paragraph.
  if (el && last) el.scrollTop += last.getBoundingClientRect().top - el.getBoundingClientRect().top - 8
}
function questionList() {
  if (!feed.value) return
  feed.value.querySelector<HTMLElement>('.pg-steps [aria-pressed=true]')?.focus({ preventScroll: true })
  feed.value.scrollTop = 0
}
async function send(text: string, healthConsent = false) {
  const question = text.trim()
  if (!live() || blocked.value || !navigator.onLine || !question) return
  const stamp = ++generation
  const last = history.value.at(-1)
  if (healthConsent && (!patient.value || !last || last.question !== question ||
    !['健康问答确认', '知识库未命中', '健康问答暂不可用'].includes(last.mode))) return
  const context = last?.local ? step.value?.target ?? undefined : last?.target
  const turn = !healthConsent && patient.value && step.value ? resolveTurn(question,context) : { question }
  if (healthConsent && last) {
    // Keep one exchange and never replace the consented text with a later draft or a follow-up.
    last.answer = '正在等待 DeepSeek 回答…'
    last.mode = ''
    last.feedbackTicket = null
  } else {
    history.value.push({ turnId:++turnId, question, answer: '', sources: [], references: [], mode: '' })
    if (history.value.length > 20) history.value.shift()
    q.value = ''
  }
  const chat = history.value.at(-1)!
  if (matchMedia('(pointer:coarse)').matches) input.value?.blur()
  if (turn.target) {
    chat.target = turn.target
    chat.mode = '上条回答的服务入口 · 仅本机查看'
    chat.answer = '可从下方进入「' + links[turn.target] + '」。打开后请核对就诊人和本次记录。'
    void showAnswer()
    return
  }
  if (turn.current) {
    chat.local = true
    chat.mode = '当前就诊进度 · 仅本机查看'
    void showAnswer()
    return
  }
  busy.value = true
  void showAnswer()
  try {
    if (turn.question && turn.question !== question) chat.context = turn.question
    const reply = await api<AssistantReply>('/help', healthConsent
      ? { question, useModel: false, healthConsent: true }
      : { question: turn.question || question, useModel: modelAvailable.value && useModel.value })
    if (!mounted || !live() || generation !== stamp) return
    Object.assign(chat,reply)
    if (patient.value && reply.references?.length) chat.target = guideLink(reply.references[0]?.title)
  } catch (e) {
    if (!mounted || !live() || generation !== stamp) return
    if (healthConsent) chat.mode = '健康问答暂不可用'
    chat.answer = e instanceof ApiFailure && e.status === 429
      ? '提问较频繁，请稍后再试。就诊进度仍可在首页查看。'
      : '这次未能连接服务，请联网后重试。'
  } finally {
    if (mounted && generation === stamp) {
      busy.value = false
      void showAnswer()
    }
  }
}
onMounted(async () => {
  if (!patient.value && matchMedia('(pointer:fine)').matches) setTimeout(() => input.value?.focus(), 300)
  try { modelAvailable.value = (await api<{ai: boolean}>('/hello')).ai }
  catch { modelAvailable.value = false }
})
onBeforeUnmount(() => { mounted = false; generation++ })
usePatientBack(15, close)
</script>
<template>
  <ElDrawer :model-value="true" title="云医助手" size="440px" class="assistant" :class="{ 'patient-guide': patient }" @close="close">
    <template #header="{ titleId }">
      <div class="assistant-title">
        <I name="Sparkles" :size="19" />
        <strong :id="titleId">云医助手</strong>
        <PatientTextSize v-if="patient" />
      </div>
    </template>
    <div ref="feed" class="feed">
      <PatientQuestions v-if="patient && step" :step="step" :visits="visits" :active="active"
        :disabled="blocked" @jump="jump" @ask="send" @pick="selected = $event">
        <button class="health-example" :disabled="blocked" @click="send('最近总是睡不好，白天乏力，可能有哪些原因？')">
          <I name="HeartPulse" :size="20" />
          <span><b>问身体不适</b><small>试问「睡不好、白天乏力，可能有哪些原因？」</small></span>
          <I name="ArrowUpRight" :size="16" />
        </button>
      </PatientQuestions>
      <template v-if="!patient">
        <h2>有什么可以帮你？</h2>
        <p>可以查号源、问路，也能核对缴费和取药步骤。</p>
        <button v-for="s in prompts" :key="s" class="question" :disabled="blocked" @click="send(s)">
          {{ s }}<I name="ArrowUpRight" :size="16" />
        </button>
      </template>
      <label v-if="modelAvailable" class="model-choice">
        <input type="checkbox" v-model="useModel" :disabled="busy" />
        <span>使用 DeepSeek 整理办事说明<small>办事问题只发送获准的说明片段。健康问题会单独征求你的同意。</small></span>
      </label>
      <div v-for="(chat, i) in history" :key="chat.turnId" class="conversation">
        <p>{{ chat.question }}</p>
        <small v-if="chat.context">接着上条回答，查找「{{ chat.context }}」</small>
        <div aria-live="polite">
          <template v-if="chat.local">{{ step?.title }} {{ step?.detail }}</template>
          <template v-else>{{ chat.answer || '正在查阅服务手册…' }}</template>
        </div>
        <section v-if="patient && i === history.length - 1 && !busy && (chat.mode === '健康问答确认'
          || chat.mode === '健康问答暂不可用' || (chat.mode === '知识库未命中' && modelAvailable && !chat.context))"
          class="health-consent" aria-label="单次健康问答">
          <small v-if="chat.mode !== '健康问答确认'">如果要咨询健康问题，确认后将仅向 DeepSeek 发送上面这条问题。请勿包含个人信息。</small>
          <button class="primary" type="button" :disabled="blocked" @click="send(chat.question, true)">
            <I name="Sparkles" :size="16" />同意并请 DeepSeek 解答
          </button>
          <small>仅供健康科普。遇到紧急情况请立即拨打 120。</small>
        </section>
        <button v-if="chat.local && step?.target" class="link" :disabled="blocked" @click="jump(step.target)">
          {{ links[step.target] }}<I name="ArrowRight" :size="16" />
        </button>
        <button v-else-if="chat.target" class="link" :disabled="blocked" @click="jump(chat.target)">
          {{ links[chat.target] }}<I name="ArrowRight" :size="16" />
        </button>
        <section v-if="chat.slots?.length && !h.offline" class="reply-choices">
          <div v-for="slot of chat.slots" :key="slot.id">
            <span
              ><b>{{ slot.name }}</b
              >　{{ slot.department
              }}<small
                >{{ slot.room }} ·
                {{
                  slot.remaining > 0 ? '余 ' + slot.remaining + ' 号' : !slot.suspended ? '已满' : '停诊'
                }}</small
              ></span
            >
            <button
              v-if="h.can('REG', 'PATIENT')"
              :disabled="blocked || slot.remaining === 0 || slot.suspended"
              class="link last"
              @click="h.openRegistration(slot.id, chat.day)"
            >
              去挂号<I name="ChevronRight" :size="15" />
            </button>
          </div>
        </section>
        <button v-if="chat.destination" class="link" :disabled="blocked" @click="guide(chat.destination)">
          <I name="MapPin" :size="15" />定位到{{ chat.destination }}
        </button>
        <small>{{ chat.mode }}<template v-if="!chat.references?.length && chat.sources.length"> · {{ chat.sources.join('、') }}</template></small>
        <details v-if="chat.references?.length" class="sources">
          <summary>查看依据 · {{ chat.references[0]?.title }}{{ chat.references.length > 1 ? ' 等 ' + chat.references.length + ' 条' : '' }}</summary>
          <section v-for="r in chat.references" :key="r.title">
            <b>{{ r.title }}</b>
            <small>{{ r.source }}{{ r.revision ? ' v' + r.revision : '' }} · 第 {{ r.section }} 段</small>
            <span>{{ r.excerpt }}</span>
          </section>
        </details>
        <AssistantVote v-if="chat.feedbackTicket" :ticket="chat.feedbackTicket" :disabled="blocked" />
        <div v-if="patient && i === history.length - 1 && !busy && related(chat.target).length" class="follow-ups" role="group" aria-label="继续提问">
          <button v-for="[label] of related(chat.target)" :key="label" :disabled="blocked" @click="send(label)">{{label}}</button>
        </div>
        <button v-if="patient && i === history.length - 1 && !busy" class="other-questions" @click="questionList">
          <I name="ChevronUp" :size="16" />返回常见问题
        </button>
      </div>
    </div>
    <form @submit.prevent="send(q)">
      <input
        ref="input"
        v-model="q"
        autocomplete="off" enterkeyhint="send"
        :placeholder="patient ? '描述不适或询问就诊流程…' : '输入就诊流程问题…'"
        :aria-label="patient ? '输入就诊流程问题或健康问题' : '输入就诊流程问题'"
        maxlength="240"
      /><button class="primary" :disabled="blocked || !q.trim()" aria-label="发送">
        <I name="SendHorizontal" />
      </button>
    </form>
    <small>{{ h.offline ? '连接已中断，请联网后重试。' : patient ? '请勿输入姓名、证件号或病历。急症请拨打 120。' : '仅作流程指引，请勿输入病历或个人信息。' }}</small>
  </ElDrawer>
</template>
<style scoped>
.follow-ups {display:flex;gap:6px;flex-wrap:wrap}
.follow-ups button {min-height:44px;white-space:normal;line-height:1.4;border-radius:8px;border:1px solid var(--line);padding:5px 9px;background:var(--night-well,#fff);color:var(--night-copy-mint,#006853)}
.follow-ups button:focus-visible {outline:2px solid currentColor}
.feed { min-height: 0; overflow-wrap: anywhere }
.feed .question, .assistant form button, .assistant form input { min-height:44px }
.model-choice { display:flex; align-items:flex-start;gap:10px;margin:0 0 16px;padding:12px;background:var(--mint);border-radius:12px;cursor:pointer }
.model-choice small { display:block;line-height:1.6;margin-top:4px;color:var(--mid) }
.model-choice input { width:18px; height:18px;flex:none;accent-color:var(--teal);margin-top:2px }
.sources { border-top:1px solid var(--line);line-height:1.7; font-size:14px }
.sources summary { cursor:pointer; min-height:44px; padding:10px 0;color:var(--night-copy-mint,var(--teal-dark));font-weight:580 }
.sources section { margin-bottom:12px; border-left:3px solid var(--teal);padding:4px 0 4px 12px }
.sources section small { margin:2px 0 6px;color:var(--mid) }
.sources span { display:block;white-space:pre-line;color:var(--text) }
:global(html.care-large .assistant .sources) {font-size:17px}
:global(html.care-large .assistant .sources small) {font-size:15px}
@media(max-width:640px){.feed {padding-top:8px}.assistant form input {font-size:16px}}
.assistant-title { display:flex;align-items:center;gap:8px;flex:1;min-width:0;color:var(--night-copy-mint,#006853) }
.assistant-title strong {font-size:18px;margin-right:auto;color:var(--text)}
.assistant-title button {margin-right:8px}
:global(.patient-guide.el-drawer .el-drawer__header) {padding-block:8px}
:global(.patient-guide.el-drawer .el-drawer__close-btn) {min-width:44px;min-height:44px}
:global(.patient-guide.el-drawer .el-drawer__body) {padding-bottom:max(13px,env(safe-area-inset-bottom))}
.patient-guide .feed {padding-top:14px;overscroll-behavior:contain}
.conversation .link, .other-questions {min-height:44px; color:var(--night-copy-mint,#006853);white-space:normal;text-align:left}
.other-questions {display:flex;align-items:center;justify-content:center;gap:4px;margin:9px auto 0}
.conversation small {color:var(--mid);line-height:1.6}
:global(html.care-large .assistant .conversation), :global(html.care-large .assistant form input) {font-size:18px}
:global(html.care-large .assistant .conversation button),:global(html.care-large .assistant .model-choice) {font-size:17px}
:global(html.care-large .assistant small) {font-size:15px;line-height:1.5}
@media(max-height:470px) {
  :global(.patient-guide.el-drawer .el-drawer__header) {padding-block:2px}
  :global(.patient-guide.el-drawer .el-drawer__body) {gap:5px;padding-bottom:max(5px,env(safe-area-inset-bottom))}
  .patient-guide .feed {padding-block:6px}
}
.health-example {
  display:flex; align-items:center; gap:10px; width:100%; min-height:56px; padding:10px 12px;
  background:var(--night-well,#f3f8ff); color:var(--night-copy-blue,#1d4ed8);
  border:1px solid var(--night-edge,#d9e7fc); border-radius:9px; text-align:left; white-space:normal;
}
.health-example span { flex:1; min-width:0; line-height:1.5 }
.health-example small { display:block; color:var(--mid); line-height:1.5 }
.health-consent { display:grid; gap:6px; margin-top:12px; }
.health-consent button { min-height:44px; height:auto; padding:10px 8px; white-space:normal; line-height:1.4 }
.conversation > div[aria-live] { white-space:pre-line; overflow-wrap:anywhere }
</style>
