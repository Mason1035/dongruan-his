<script setup lang="ts">
import { rxLabels } from './rx/stages'
import { usableStock } from '../types'
import { computed, ref, watch, onMounted, onBeforeUnmount } from 'vue'
import { ElDialog } from 'element-plus'
import { useHis } from '../store'
import { api } from '../api'
import { slotText } from '../appointments'
import { confirm, roleIcon, roles, states, money, ticket, kinds, orderStates } from '../utils'
import { channels } from '../payments'
import type { Tracking, Visit, Role, Kind, Item } from '../types'
import { useRehearsal } from './rehearsal'
import Queue from './Queue.vue'
import VisitSteps from './VisitSteps.vue'

const h = useHis()
const data = ref<Tracking>(),
  picker = ref(false),
  failed = ref(false),
  loading = ref(false)
const stage = ref<HTMLDialogElement>(),
  presenting = ref(false)
const doctor = computed(() => data.value && h.doctor(data.value.visit.doctorId))
const mayRehearse = computed(() => h.role === 'ADMIN' && h.hello?.demo && h.hello.sample && h.day === h.today)
const blocked = computed(() => {
  const drug = h.drugs.find((d) => d.id === 1)
  const d = h.doctor(2)
  if (!d || !d.remaining) return '林敬文今日无余号，请先调整号源'
  if (!drug || !usableStock(drug)) return '演练所需药品缺货或已过期'
  return ''
})
const {
  state: lesson,
  begin,
  pause,
  next,
  halt,
} = useRehearsal(async (id) => {
  if (h.traceId !== id) {
    h.traceId = id
    await h.refresh(h.day, true)
  }
  if (!presenting.value || h.traceId !== id) return
  await requestProgress(true)
  if (failed.value) throw new Error('追踪中断，已停止后续操作')
})
async function rehearse() {
  if (!mayRehearse.value || blocked.value || lesson.active) return
  const accepted = await confirm(
    '当前 root 账号将模拟六个岗位，操作均记在本账号下。系统将自动办理一张新的模拟挂号单，依次提交病历、医技结果、收款、发药和退药退款。约 40 秒，可暂停和单步推进。已完成的操作会保留在当前数据库，退出展示即停止后续操作。',
    '本机六岗演练',
    '开始演练',
  )
  if (!accepted || !stage.value || !mayRehearse.value || blocked.value || lesson.active) return
  present()
  h.traceId = 0
  begin(h.today)
}
function dismiss() {
  const wasActive = lesson.active
  halt()
  presenting.value = false
  if (wasActive) void h.refresh(h.day, true)
}
const category = { ...kinds, REG: '挂号', OTHER: '项目' }
let timer = 0,
  seq = 0
function select(v: Visit) {
  picker.value = false
  h.traceId = v.id
}
function chooseDefault() {
  if (presenting.value || h.visit(h.traceId)) return
  h.traceId = h.visits[0]?.id || 0
}
watch([() => h.visits, presenting], chooseDefault, { immediate: true })
watch(
  () => h.traceId,
  () => {
    seq++
    data.value = undefined
    failed.value = false
    loading.value = false
    if (h.traceId && !lesson.working) update()
  },
  { immediate: true },
)
watch(
  () => h.detailId,
  (id) => {
    if (!id) update()
  },
)
function update() {
  if (!lesson.working && !document.hidden) void requestProgress(false)
}
async function requestProgress(force: boolean) {
  if (!h.traceId || (loading.value && !force)) return
  const n = ++seq
  loading.value = true
  try {
    const result = await api<Tracking>('/visits/' + h.traceId + '/tracking')
    if (n !== seq) return
    data.value = result
    failed.value = false
  } catch {
    if (n === seq) failed.value = true
  } finally {
    if (n === seq) loading.value = false
  }
}
function present() {
  stage.value?.showModal()
  presenting.value = true
}
onMounted(() => {
  timer = window.setInterval(update, 3000)
  document.addEventListener('visibilitychange', update)
})
onBeforeUnmount(() => {
  seq++
  halt()
  clearInterval(timer)
  document.removeEventListener('visibilitychange', update)
  stage.value?.close()
})

type Lane = { role: Role; text: string; label: string; tone: string }
const priority: Item['orderState'][] = ['PAID', 'UNPAID', 'DONE', 'RETURNED', 'REFUNDED', 'VOID']
function taskLane(info: Tracking, kind: Kind): Lane {
  const tasks = info.orders.filter((o) => o.kind === kind)
  const rx = kind === 'RX'
  const role = rx ? 'PHARMACY' : kind
  if (!tasks.length) {
    return { role, text: rx ? '暂无处方' : '暂无' + kinds[kind] + '申请', label: '未涉及', tone: '' }
  }
  const segments = new Map<string,number>()
  for (const state of priority) {
    for (const row of tasks.filter(item=>item.orderState===state)) {
      const name = rx && row.rxStage && (state==='PAID'||state==='REFUNDED')
        ? rxLabels[row.rxStage] : rx && state==='DONE' ? '已发药'
          : rx && state==='PAID' ? '待审方' : orderStates[state]
      segments.set(name,(segments.get(name)??0)+1)
    }
  }
  const lead=priority.find(state=>tasks.some(o=>o.orderState===state))
  return {
    role, text: Array.from(segments,([name,n])=>name+' '+n+' 项').join(' · '),
    label: segments.keys().next().value ?? '状态待同步', tone: lead ?? '',
  }
}
const lanes = computed<Lane[]>(() => {
  const info = data.value
  if (!info) return []
  const { visit, note, receipts, pending } = info
  const refunds = receipts.filter((r) => r.amount < 0).length
  const cancelled = visit.visitState === 'CANCELLED',
    finished = visit.visitState === 'FINISHED'
  const doctorState = ['BOOKED', 'NO_SHOW', 'EXPIRED'].includes(visit.visitState)
    ? states[visit.visitState]
    : cancelled
      ? '已退号'
      : finished
        ? '已结诊'
        : note?.confirmedAt
          ? '已确诊'
          : note
            ? '看诊中'
            : visit.visitState === 'IN_VISIT'
              ? '已接诊'
              : visit.visitState === 'CALLED'
                ? '已叫号'
                : '待接诊'
  return [
    {
      role: 'REG',
      text: '收款 ' + (receipts.length - refunds) + ' 笔 · 退款 ' + refunds + ' 笔',
      label: cancelled ? '已退号' : pending ? '待收费' : '已收齐',
      tone: cancelled ? 'REFUNDED' : pending ? 'UNPAID' : 'DONE',
    },
    {
      role: 'DOCTOR',
      text: note
        ? '病历第 ' + note.revision + ' 版 · ' + (note.confirmedAt ? '诊断已确认' : '诊断待确认')
        : cancelled
          ? '本次就诊已取消'
          : finished
            ? '历史就诊记录'
            : '尚未填写病历',
      label: doctorState,
      tone: cancelled ? '' : finished || note?.confirmedAt ? 'DONE' : 'PAID',
    },
    taskLane(info, 'CHECK'),
    taskLane(info, 'LAB'),
    taskLane(info, 'TREAT'),
    taskLane(info, 'RX'),
  ]
})
</script>

<template>
  <dialog ref="stage" id="trace-stage" aria-label="就诊追踪专注展示" @close="dismiss"></dialog>
  <Teleport to="#trace-stage" :disabled="!presenting">
    <section class="tracker">
      <div v-if="presenting" class="stagebar">
        <img src="/mark.svg" width="31" alt="" /><strong>东软云医疗</strong
        ><span v-if="!lesson.active">就诊追踪</span>
        <div v-if="lesson.active" class="cue">
          <b
            >{{
              lesson.error
                ? '演练中止'
                : lesson.running
                  ? lesson.paused
                    ? '已暂停'
                    : '六岗演练'
                  : '演练完成'
            }}
            {{ Math.min(lesson.total, lesson.index + (lesson.working ? 1 : 0)) }}/{{ lesson.total }}</b
          >
          {{ lesson.caption }}
        </div>
        <div class="play-controls last">
          <template v-if="lesson.running">
            <button class="secondary" @click="pause">
              <I :name="lesson.paused ? 'Play' : 'Pause'" :size="15" />{{
                lesson.paused ? '继续演练' : '暂停演练'
              }}
            </button>
            <button v-if="lesson.paused" class="secondary" @click="next" :disabled="lesson.working">
              <I name="StepForward" :size="16" />下一步
            </button>
          </template>
          <button class="secondary" @click="stage?.close()">
            <I name="Minimize2" :size="16" />{{ lesson.running ? '停止演练' : '退出展示' }}
          </button>
        </div>
      </div>
      <p v-if="presenting && lesson.error" class="warning" role="alert">
        {{ lesson.error }}。已提交的步骤已保留，请核对流水和岗位进度。
      </p>
      <template v-if="data">
        <section class="panel path-card">
          <div class="trace-top">
            <div class="trace-number">{{ ticket(data.visit.queueNo) }}</div>
            <div class="location">
              <h2>
                {{ doctor?.department
                }}<span class="tag" :class="data.visit.visitState">{{ states[data.visit.visitState] }}</span>
              </h2>
              <span>{{ data.visit.visitDay }} {{ slotText(data.visit.slotCode) }}　{{ doctor?.room }}</span>
            </div>
            <div class="sync last">
              <span v-if="failed" class="retry">同步中断</span>
              <span v-else class="live"><i></i>实时同步</span>
              <time :datetime="data.capturedAt">{{ data.capturedAt.slice(11, 19) }}</time>
              <button class="icon-btn" aria-label="刷新追踪" :disabled="loading" @click="update">
                <I name="RefreshCw" :size="16" />
              </button>
            </div>
            <div v-if="!presenting" class="trace-controls">
              <button
                v-if="mayRehearse"
                class="rehearse secondary"
                :disabled="!!blocked"
                :title="blocked || '仅在本机创建一张新的模拟就诊单'"
                @click="rehearse"
              >
                <I name="Play" :size="15" />六岗演练
              </button>
              <button class="secondary" @click="picker = true">
                <I name="ArrowLeftRight" :size="16" />切换就诊单
              </button>
              <button class="primary" @click="present"><I name="Maximize2" :size="16" />专注展示</button>
            </div>
          </div>
          <p v-if="!presenting && mayRehearse && blocked" class="hint">暂时无法演练 · {{ blocked }}</p>
          <p v-if="failed" class="warning">当前显示上次同步的记录，连接恢复后会自动更新。</p>
          <div v-if="data.visit.visitState === 'CANCELLED'" class="cancel-info">
            <I name="CircleX" />已退号，挂号费已按原模拟渠道退回，号源已释放。
          </div>
          <VisitSteps v-else :record="data" />
        </section>
        <div class="breakdown">
          <section class="panel">
            <div class="panel-title">
              <h2>岗位进度</h2>
              <button v-if="!presenting" class="link last" @click="h.view(h.traceId, 'timeline')">
                完整轨迹<I name="ChevronRight" :size="15" />
              </button>
            </div>
            <ul class="lanes">
              <li v-for="row in lanes" :key="row.role">
                <div class="symbol" :class="row.role"><I :name="roleIcon[row.role]" :size="19" /></div>
                <b>{{ roles[row.role] }}</b>
                <span class="work">{{ row.text }}</span>
                <span class="tag" :class="row.tone">{{ row.label }}</span>
              </li>
            </ul>
          </section>
          <section class="panel">
            <div class="panel-title">
              <h2>费用核对</h2>
              <button v-if="!presenting" class="link last" @click="h.view(h.traceId, 'fees')">
                费用明细<I name="ChevronRight" :size="15" />
              </button>
            </div>
            <div class="totals numeric">
              <div>
                本单净收<strong>{{ money(data.received - data.refunded) }}</strong>
              </div>
              <dl>
                <div>
                  <dt>已收</dt>
                  <dd>{{ money(data.received) }}</dd>
                </div>
                <div>
                  <dt>已退</dt>
                  <dd>{{ money(data.refunded) }}</dd>
                </div>
                <div>
                  <dt>待收</dt>
                  <dd :class="{ due: data.pending }">{{ money(data.pending) }}</dd>
                </div>
              </dl>
            </div>
            <ol class="postings numeric" aria-label="本单收退款">
              <li v-for="(p, i) in data.receipts" :key="i">
                <time :datetime="p.createdAt"
                  >{{ p.createdAt.slice(5, 10) }} {{ p.createdAt.slice(11, 16) }}</time
                >
                <span>{{ category[p.kind] }}{{ p.amount < 0 ? '退款' : '收款' }}</span>
                <span>{{ channels[p.payChannel] }}</span>
                <b :class="{ reverse: p.amount < 0 }"
                  >{{ p.amount < 0 ? '−' : '+' }}{{ money(Math.abs(p.amount)) }}</b
                >
              </li>
            </ol>
          </section>
        </div>
        <p class="safe-line"><I name="ShieldCheck" :size="15" />仅供内部教学展示 · 费用均为模拟交易</p>
      </template>
      <div v-else-if="!h.traceId && lesson.active" class="empty panel">
        {{ lesson.error ? '请退出展示后核对就诊记录' : '正在创建演练挂号单…' }}
      </div>
      <div v-else-if="!h.traceId" class="empty panel">
        <I name="Inbox" :size="34" />该日期暂无就诊单。可切换日期或办理现场挂号。
        <button v-if="mayRehearse" :disabled="!!blocked" class="secondary rehearse" @click="rehearse">
          <I name="Play" :size="15" />六岗演练
        </button>
        <span v-if="mayRehearse && blocked">{{ blocked }}</span>
      </div>
      <div v-else-if="failed" class="empty panel">
        <I name="CircleAlert" :size="34" />暂时无法获取该单进度
        <button class="secondary" @click="update">重新同步</button>
        <button v-if="!presenting" class="link" @click="picker = true">切换就诊单</button>
      </div>
      <div v-else class="empty panel">正在加载就诊进度…</div>
    </section>
  </Teleport>
  <ElDialog v-model="picker" title="选择就诊单" width="820" destroy-on-close>
    <Queue v-if="picker" search-only :choose="select" />
  </ElDialog>
</template>

<style scoped>
.tracker {
  --inner: 22px;
  max-width: 1550px;
  margin: auto;
  display: grid;
  gap: var(--gap);
  grid-template-columns: minmax(0, 1fr);
}
#trace-stage {
  position: fixed;
  inset: 0;
  max-width: none;
  max-height: none;
  width: 100%;
  height: 100%;
  padding: clamp(18px, 3vw, 52px);
  margin: 0;
  border: 0;
  background: var(--paper);
  color: var(--text);
  overflow: auto;
  overscroll-behavior: contain;
}
#trace-stage::backdrop {
  background: var(--paper);
}
:global(body:has(#trace-stage[open])) {
  overflow: hidden;
}
.stagebar,
.trace-top,
.trace-controls,
.sync,
.location h2,
.cancel-info,
.safe-line {
  display: flex;
  align-items: center;
  gap: 10px;
}
.stagebar strong {
  font-size: 21px;
  font-weight: 680;
  color: var(--night-title, #133b37);
}
.stagebar span {
  border-left: 1px solid var(--night-edge, #cbd7da);
  padding-left: 18px;
  margin-left: 8px;
  font-size: 18px;
}
.path-card {
  padding: var(--inner) var(--inner) 14px;
}
.trace-top {
  flex-wrap: wrap;
  gap: 14px;
  border-bottom: 1px solid var(--hair);
  padding-bottom: 18px;
}
.trace-number {
  display: grid;
  place-items: center;
  min-width: 95px;
  min-height: 60px;
  font-size: 26px;
  font-weight: 660;
  letter-spacing: 0.3px;
  color: white;
  border-radius: 12px;
  background: linear-gradient(115deg, #006e65, #08a090);
  padding: 0 11px;
}
.location h2 {
  font-size: 18px;
}
.location > span {
  display: block;
  margin-top: 4px;
  color: var(--mid);
  font-size: 13px;
}
.sync {
  gap: 8px;
  color: var(--mid);
  font-size: 12px;
}
.retry {
  color: var(--red);
}
.cancel-info {
  padding: 20px 0 6px;
  color: var(--mid);
}
.path-card :deep(.visit-steps p) {
  font-size: 14px;
  font-weight: 550;
  margin-top: 14px;
}
.path-card :deep(.visit-steps li) {
  font-size: 13px;
}
.breakdown {
  display: grid;
  grid-template-columns: minmax(0, 1.17fr) minmax(394px, 1fr);
  gap: var(--gap);
}
.lanes,
.postings {
  list-style: none;
  padding: 0;
  margin: 0 var(--inner);
}
.lanes {
  padding-bottom: 9px;
}
.lanes li {
  display: grid;
  grid-template-columns: 36px 96px 1fr auto;
  align-items: center;
  gap: 13px;
  border-top: 1px solid var(--hair);
  min-height: 60px;
  padding: 9px 0;
}
.work {
  color: var(--mid);
  font-size: 13px;
}
.symbol {
  width: 36px;
  height: 36px;
  display: grid;
  place-items: center;
  background: var(--night-tint-mint, #e5f7f0);
  color: var(--teal);
  border-radius: 11px;
}
.symbol.DOCTOR {
  color: var(--night-copy-blue, #316ed5);
  background: var(--night-tint-blue, #e9f3ff);
}
.symbol.CHECK {
  color: var(--night-copy-violet, #7556c4);
  background: var(--night-tint-violet, #f3eefc);
}
.symbol.LAB {
  color: var(--night-copy-blue, #318197);
  background: var(--night-tint-blue, #e4f5fa);
}
.symbol.TREAT {
  color: var(--night-copy-amber, #b06a20);
  background: var(--night-tint-amber, #fff2e0);
}
.symbol.PHARMACY {
  color: var(--night-subtle, #33865e);
  background: var(--night-tint-mint, #e9f6e9);
}
.totals {
  background: linear-gradient(108deg, #e1f6ef, #eff9f6);
  margin: 0 var(--inner) 10px;
  padding: 13px 18px 14px;
  border-radius: 11px;
  color: var(--night-copy, #375f5a);
}
.totals > div {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.totals strong {
  font-size: 25px;
  color: var(--teal-dark);
  font-weight: 670;
}
.totals dl {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  border-top: 1px solid var(--night-edge, #ceeae1);
  padding-top: 10px;
  margin-top: 8px;
}
.totals dt {
  font-size: 12px;
}
.totals dd {
  font-size: 15px;
  font-weight: 600;
  color: var(--ink);
}
.totals .due {
  color: var(--orange);
}
.postings {
  max-height: 219px;
  overflow: auto;
  margin-bottom: 12px;
}
.postings li {
  display: grid;
  grid-template-columns: 1.25fr 1fr 0.92fr 1fr;
  align-items: center;
  gap: 8px;
  min-height: 36px;
  font-size: 13px;
}
.postings li + li {
  border-top: 1px solid var(--hair);
}
.postings time,
.postings span + span {
  font-size: 12px;
  color: var(--mid);
}
.postings b {
  justify-self: end;
  color: var(--teal-dark);
}
.postings .reverse {
  color: var(--red);
}
.safe-line {
  color: var(--mid);
  font-size: 12px;
  justify-content: center;
  gap: 6px;
}
@media (min-width: 1150px) and (min-height: 810px) {
  #trace-stage .tracker {
    --inner: 26px;
  }
  #trace-stage .lanes li {
    min-height: clamp(63px, 7vh, 88px);
    grid-template-columns: 40px 105px 1fr auto;
    font-size: 16px;
  }
  #trace-stage .work,
  #trace-stage :deep(.visit-steps li),
  #trace-stage .postings li {
    font-size: 15px;
  }
  #trace-stage .postings li {
    min-height: clamp(39px, 4.3vh, 59px);
  }
  #trace-stage .postings {
    max-height: 35vh;
  }
  #trace-stage .tag,
  #trace-stage .postings time,
  #trace-stage .postings span + span {
    font-size: 14px;
  }
  #trace-stage .panel-title h2,
  #trace-stage :deep(.visit-steps p) {
    font-size: 19px;
  }
}
@media (max-width: 1130px) {
  .breakdown {
    grid-template-columns: 1fr;
  }
  .tracker {
    --inner: 18px;
  }
}
@media (max-width: 750px) {
  #trace-stage {
    padding: 12px;
  }
  .stagebar span {
    display: none;
  }
  .tracker {
    --inner: 15px;
  }
  .trace-top {
    gap: 12px;
  }
  .sync {
    margin-left: 0;
  }
  .trace-controls {
    flex-wrap: wrap;
    margin-left: auto;
  }
  .trace-controls button {
    padding: 0 10px;
    font-size: 13px;
  }
  .lanes li {
    grid-template-columns: 34px 1fr auto;
    gap: 2px 10px;
    min-height: 68px;
  }
  .lanes b {
    grid-column: 2;
  }
  .symbol {
    grid-row: span 2;
  }
  .lanes .tag {
    grid-column: 3;
    grid-row: 1/3;
  }
  .work {
    grid-row: 2;
    grid-column: 2;
    font-size: 12px;
  }
  .trace-number {
    font-size: 21px;
    min-width: 77px;
    min-height: 56px;
  }
  .path-card :deep(.visit-steps li) {
    font-size: 12px;
  }
}
@media (max-width: 545px) {
  .trace-controls {
    width: 100%;
    margin: 0;
  }
  .trace-controls button {
    flex: 1;
  }
  .trace-top {
    gap: 9px 12px;
    padding-bottom: 13px;
  }
  .sync {
    width: 100%;
    justify-content: flex-end;
  }
  .sync .live,
  .sync .retry {
    margin-right: auto;
  }
  .totals {
    padding: 10px 12px;
  }
  .totals dd {
    font-size: 13px;
    overflow-wrap: anywhere;
  }
  .postings {
    max-height: none;
    overflow: visible;
  }
  .postings li {
    grid-template-columns: 1fr auto;
    padding: 7px 0;
    gap: 2px 10px;
  }
  .postings li span:first-of-type {
    grid-column: 1;
    grid-row: 1;
  }
  .postings time {
    grid-column: 1;
    grid-row: 2;
  }
  .postings b {
    grid-column: 2;
    grid-row: 1;
  }
  .postings li span:last-of-type {
    grid-column: 2;
    grid-row: 2;
    justify-self: end;
  }
}
/* Keep the six desks and the six entries of the classroom case on one projector screen. */
@media (min-width: 880px) {
  #trace-stage .breakdown {
    grid-template-columns: minmax(0, 1.17fr) minmax(388px, 1fr);
  }
  #trace-stage .panel-title {
    padding-inline: var(--inner);
  }
}
@media (min-width: 880px) and (max-height: 890px) {
  #trace-stage {
    padding: clamp(12px, calc((100vh - 665px) * 0.16), 30px) 2.2vw;
  }
  #trace-stage .tracker {
    --gap: clamp(12px, 1.7vh, 16px);
  }
  #trace-stage .path-card {
    padding-block: 14px 10px;
  }
  #trace-stage .trace-top {
    padding-bottom: 12px;
  }
  #trace-stage .trace-number {
    min-height: 52px;
  }
  #trace-stage :deep(.visit-steps) {
    padding-top: 14px;
  }
  #trace-stage :deep(.visit-steps p) {
    margin-top: 10px;
  }
  #trace-stage .lanes li {
    min-height: clamp(46px, 7.7vh, 69px);
    padding-block: 5px;
  }
  #trace-stage .panel-title {
    min-height: clamp(44px, 7vh, 60px);
  }
  #trace-stage .totals {
    padding-block: 7px 9px;
  }
  #trace-stage .postings li {
    min-height: clamp(30px, 4.75vh, 41px);
  }
  #trace-stage .postings {
    max-height: 32vh;
  }
}
@media (min-width: 880px) and (max-height: 685px) {
  #trace-stage {
    padding: 8px 1.8vw;
  }
  #trace-stage .tracker {
    --gap: 9px;
  }
  #trace-stage .path-card {
    padding-block: 8px 5px;
  }
  #trace-stage .trace-number {
    min-height: 44px;
  }
  #trace-stage .trace-top {
    padding-bottom: 8px;
  }
  #trace-stage .totals dl {
    padding-top: 4px;
    margin-top: 5px;
  }
  #trace-stage .postings {
    margin-bottom: 6px;
  }
  #trace-stage .lanes li {
    min-height: 46px;
    padding-block: 4px;
  }
  #trace-stage :deep(.visit-steps) {
    padding-top: 9px;
  }
  #trace-stage :deep(.visit-steps p) {
    margin-top: 5px;
  }
}
.rehearse.secondary,
.cue b {
  color: var(--teal-dark);
  background: var(--mint);
  border-color: var(--night-edge, #cfede6);
}
.rehearse.secondary:hover:not(:disabled) {
  background: var(--night-tint-mint, #d2f1e7);
}
.cue,
.play-controls {
  display: flex;
  align-items: center;
  gap: 10px;
}
.cue {
  font-size: 16px;
  margin-left: 14px;
  font-weight: 550;
}
.cue b {
  display: inline-block;
  white-space: nowrap;
  font-size: 14px;
  border-radius: 8px;
  padding: 5px 10px;
  font-variant-numeric: tabular-nums;
}
.play-controls button {
  padding-inline: 12px;
}
@media (max-width: 1070px) {
  .stagebar {
    flex-wrap: wrap;
  }
  .stagebar:has(.cue) strong {
    display: none;
  }
  .cue {
    margin-left: 0;
    font-size: 14px;
  }
  .cue b {
    font-size: 13px;
  }
}
@media (max-width: 830px) {
  .stagebar .cue {
    width: 100%;
    order: 3;
  }
  .play-controls button {
    font-size: 13px;
    min-height: 34px;
    padding-inline: 8px;
    gap: 3px;
  }
  .play-controls {
    gap: 6px;
  }
}
@media (max-width: 550px) {
  .trace-controls button {
    padding-inline: 8px;
    gap: 4px;
  }
  .trace-controls .rehearse {
    flex-basis: 100%;
    order: 3;
  }
  .stagebar:has(.cue) img {
    display: none;
  }
  .stagebar:has(.cue) {
    position: sticky;
    top: 0;
    z-index: 1;
    background: var(--paper);
    padding: 6px 0;
  }
  .cue {
    font-size: 13px;
  }
}
</style>
