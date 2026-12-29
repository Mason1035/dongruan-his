<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useHis } from '../store'
import { api } from '../api'
import TrajectoryPanel from './analytics/TrajectoryPanel.vue'
import OperationsBoard from './analytics/OperationsBoard.vue'
import type { OperationsReport } from './analytics/types'
import DeskDateControls from '../desk/DeskDateControls.vue'
import { formatDateTime, formatFen, formatMinutes } from './analytics/format'

interface DayReport {
  day: string
  visits: number
  arrived: number
  completed: number
  cancelled: number
  noShows: number
  waiting: number
  avgWaitMinutes: number | null
  grossFen: number
  netFen: number
  refundFen: number
  audit: { business:number; identity:number; failedLogins:number }
  exceptions: {failed:number;expired:number;cancelled:number;pending:number;refunds:number;unmatchedRefunds:number}
  hourly: {hour:number;arrived:number;started:number;grossFen:number;refundFen:number;netFen:number}[]
}
const h = useHis()
const week = ref<OperationsReport>()
const daily = ref<DayReport>()
const showingDay = ref(false)
const showingRange = ref(false)
const loading = ref(false)
const error = ref('')
const stage = ref<HTMLElement>()
const calendar = ref<HTMLDetailsElement>()
function closeCalendar(event: FocusEvent | KeyboardEvent) {
  const menu = calendar.value
  if (!menu?.open) return
  if (event instanceof FocusEvent && menu.contains(event.relatedTarget as Node | null)) return
  if (event instanceof KeyboardEvent) menu.querySelector('summary')?.focus()
  menu.open = false
}
const full = ref(false)
const hours = computed(() => daily.value?.hourly.filter(row => row.arrived || row.started || row.refundFen || row.grossFen) || [])
let request = 0
async function load() {
  const version = ++request, day = h.day
  const fresh = day !== daily.value?.day
  if (fresh) week.value = daily.value = undefined
  loading.value = true
  error.value = ''
  try {
    const [board, [today]] = await Promise.all([
      api<OperationsReport>('/admin/operations/board?day=' + day),
      api<DayReport[]>('/admin/operations?day=' + day),
    ])
    if (version !== request) return
    if (board.periodEnd !== day || !today || today.day !== day) throw new Error('报表日期有变，请刷新核对。')
    daily.value = today
    week.value = board
  } catch(e) {
    if(version === request) error.value = e instanceof Error ? e.message : '报表暂时无法加载'
  } finally {
    if (version === request) loading.value = false
  }
}
watch(() => h.day, load, {immediate:true})
const timer = window.setInterval(() => {
  if (!showingRange.value && !document.hidden && !loading.value && h.data) void load()
}, 60_000)
function syncFull(){ full.value = document.fullscreenElement === stage.value }
document.addEventListener('fullscreenchange',syncFull)
async function fullscreen(){
  try {
    if(document.fullscreenElement) await document.exitFullscreen()
    else await stage.value?.requestFullscreen()
  } catch { error.value='当前环境无法进入全屏，请使用浏览器的全屏功能。' }
}
const canExpand = document.fullscreenEnabled
onBeforeUnmount(() => {
  request++
  window.clearInterval(timer)
  document.removeEventListener('fullscreenchange',syncFull)
})
</script>
<template>
  <section ref="stage" class="reports" :aria-busy="loading">
    <header class="board-head">
      <div class="head-title">
        <h1>{{ week?.title || '门诊运营分析' }}</h1>
        <div class="report-meta">
          <details v-if="!showingDay && !showingRange" ref="calendar" class="calendar"
            @focusout="closeCalendar" @keydown.esc="closeCalendar">
            <summary title="选择统计截止日期">
              {{ week ? week.periodStart.replaceAll('-', '.') + ' — ' + week.periodEnd.replaceAll('-', '.') : h.day }}
              <I name="ChevronDown" :size="15" />
            </summary>
            <div class="calendar-pop">
              <span>统计截止日期</span>
              <div class="day-tools"><DeskDateControls /></div>
            </div>
          </details>
          <div v-else class="day-tools"><DeskDateControls /></div>
          <span v-if="showingRange">可查询连续 1 至 31 天</span>
          <span v-else-if="week" class="updated" :class="{ stale: error }"
            :title="formatDateTime(week.generatedAt) + ' · 每分钟更新'">
            <i aria-hidden="true"></i>{{ error ? '上次更新' : '更新于' }} {{ formatDateTime(week.generatedAt).slice(-5) }}
          </span>
        </div>
      </div>
      <div class="controls">
        <div role="group" aria-label="统计范围">
          <button :aria-pressed="!showingRange && !showingDay" @click="showingRange=false; showingDay=false">近七日</button>
          <button :aria-pressed="!showingRange && showingDay" @click="showingRange=false; showingDay=true">当日明细</button>
          <button :aria-pressed="showingRange" @click="showingRange=true">区间分析</button>
        </div>
        <button v-if="!showingRange" class="tool" @click="load" :disabled="loading" aria-label="刷新报表" title="刷新报表">
          <I name="RefreshCw" :size="20" />
        </button>
        <button v-if="canExpand" class="tool" @click="fullscreen" :aria-label="full?'退出全屏':'全屏'" :title="full?'退出全屏':'全屏'">
          <I :name="full?'Minimize2':'Maximize2'" :size="20" />
        </button>
      </div>
    </header>
    <TrajectoryPanel v-if="showingRange" :day="h.day" />
    <p v-else-if="error" role="alert" class="warning">{{ error }} {{ week?'当前保留上次成功读取的数据。':'' }}</p>
    <p v-else-if="!week" role="status">正在汇总门诊与收退款流水…</p>
    <OperationsBoard v-if="week && !showingDay && !showingRange" :report="week" />
    <section v-if="daily && showingDay && !showingRange" class="daily">
      <h2>{{ daily.day }} 门诊与结算</h2>
      <div class="figures">
        <div><span>有效挂号</span><strong>{{ daily.visits }}</strong><small>到诊 {{ daily.arrived }} · 爽约 {{ daily.noShows }} · 另有退号 {{ daily.cancelled }}</small></div>
        <div><span>平均候诊</span><strong>{{ formatMinutes(daily.avgWaitMinutes) }}</strong><small>候诊 {{ daily.waiting }} · 已结诊 {{ daily.completed }}</small></div>
        <div><span>入账净额</span><strong>{{ formatFen(daily.netFen) }}</strong><small>收 {{ formatFen(daily.grossFen) }} · 退 {{ formatFen(daily.refundFen) }}</small></div>
        <div><span>业务操作</span><strong>{{ daily.audit.business }}</strong><small>身份事件 {{ daily.audit.identity }} · 登录失败 {{ daily.audit.failedLogins }}</small></div>
      </div>
      <article class="panel pad">
        <h3>模拟支付核对</h3>
        <p>待付 {{ daily.exceptions.pending }} 笔　支付失败 {{ daily.exceptions.failed }} 笔　超时 {{ daily.exceptions.expired }} 笔　主动取消 {{ daily.exceptions.cancelled }} 笔</p>
        <p :class="{warning:daily.exceptions.unmatchedRefunds}">退款 {{ daily.exceptions.refunds }} 笔，其中 {{ daily.exceptions.unmatchedRefunds }} 笔需核对原收款。</p>
      </article>
      <article class="panel pad">
        <h3>分时到诊与收款</h3>
        <p class="muted">仅列出发生业务的小时。到诊与接诊按就诊日统计，收退款按入账时间统计。</p>
        <div v-if="hours.length" class="time-table" tabindex="0">
          <table>
            <thead><tr><th>小时</th><th>到诊</th><th>接诊</th><th>收款</th><th>退款</th><th>净额</th></tr></thead>
            <tbody><tr v-for="row in hours" :key="row.hour"><th>{{ String(row.hour).padStart(2,'0') }}:00</th>
              <td>{{ row.arrived }}</td><td>{{ row.started }}</td><td>{{ formatFen(row.grossFen) }}</td><td>{{ formatFen(row.refundFen) }}</td><td>{{ formatFen(row.netFen) }}</td>
            </tr></tbody>
          </table>
        </div>
        <p v-else class="empty">所选日期还没有到诊或结算记录</p>
      </article>
    </section>
  </section>
</template>
<style scoped>
.reports, .daily {
  display: grid;
  gap: var(--board-gap);
  min-width: 0;
  grid-template-columns: minmax(0, 1fr);
  align-content: start;
}
.reports {
  container: reports / inline-size;
  --board-gap: clamp(14px, min(1.25vw, 1.95vh), 22px);
  --board-title: var(--night-title, #0d2942);
  --board-line: var(--night-edge, #dae3ec);
  --board-accent: var(--night-copy-mint, #007368);
  --board-fill: var(--night-tint-mint, #e4f6f1);
  --board-pad: clamp(16px, 1.5vw, 26px);
  font-variant-numeric: tabular-nums;
}
.reports:fullscreen { overflow: auto; padding: var(--board-gap); background: var(--paper) }
.board-head, .report-meta, .day-tools, .calendar summary, .updated, .controls, .controls [role=group] {
  display: flex;
  align-items: center;
}
.board-head {
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  padding: 2px 8px;
}
.head-title h1 { font-size: clamp(25px, 2.45cqi, 36px); font-weight: 720; color: var(--board-title); line-height: 1.3 }
.report-meta { margin-top: 5px; gap: 4px 20px; flex-wrap: wrap; color: var(--text); font-size: clamp(14px, 1.2cqi, 17px) }
.calendar { position: relative }
.calendar summary { cursor: pointer; list-style: none; gap: 5px; font-weight: 500; min-height: 26px }
.calendar summary::-webkit-details-marker { display: none }
.calendar summary:hover, .calendar[open] summary { color: var(--board-accent) }
.calendar-pop {
  position: absolute;
  inset: calc(100% + 6px) auto auto 0;
  z-index: 5;
  padding: 14px;
  border: 1px solid var(--board-line);
  border-radius: 10px;
  background: var(--surface);
  box-shadow: var(--menu-shadow);
  font-size: 14px;
}
.calendar-pop .day-tools { margin-top: 8px }
.day-tools { gap: 8px; white-space: nowrap }
.updated { gap: 9px; font-size: 0.95em }
.updated i { width: 8px; height: 8px; background: var(--success); border-radius: 50% }
.updated.stale i { background: var(--warning) }
.controls { gap: 12px }
.controls [role=group], .controls .tool {
  height: 44px;
  padding: 3px;
  background: var(--surface);
  border: 1px solid var(--board-line);
  border-radius: 8px;
}
.controls [role=group] { margin-right: 8px }
.controls [role=group] button {
  position: relative;
  height: 100%;
  min-width: 6.4em;
  border-radius: 5px;
  color: var(--ink);
  font-size: clamp(14px, 1.2cqi, 17px);
  font-weight: 600;
  white-space: nowrap;
}
.controls [aria-pressed=false] + [aria-pressed=false]::before {
  content: '';
  position: absolute;
  left: 0;
  height: 1.2em;
  border-left: 1px solid var(--board-line);
}
.controls .tool { width: 46px; color: var(--text) }
.controls button:enabled:hover { color: var(--board-accent); background: var(--board-fill) }
.controls [role=group] button[aria-pressed=true] { background: #007368; color: white }
.controls :focus-visible, .calendar summary:focus-visible { outline: 2px solid var(--action); outline-offset: 2px }
@media (min-width: 1000px) and (max-height: 960px) {
  .reports { --board-gap: 16px }
  .board-head { padding-block: 0 }
}
@media (min-width: 1000px) and (max-height: 850px) {
  .reports { --board-gap: clamp(8px, 5vh - 28px, 12px); --board-pad: 16px }
  .head-title h1 { font-size: 26px }
  .report-meta { margin-top: 2px }
}
@container reports (max-width: 890px) {
  .board-head { padding: 0 }
  .report-meta { column-gap: 10px }
  .controls { gap: 8px }
  .controls [role=group] { margin: 0 }
  .controls [role=group] button { min-width: 5.5em }
}
@container reports (max-width: 730px) {
  .controls { width: 100% }
  .controls [role=group] { flex: 1; height: 52px }
  .controls [role=group] button { min-width: 0; flex: 1 }
  .controls .tool { width: 44px }
}
@container reports (max-width: 365px) {
  .report-meta { font-size: 13px }
  .calendar-pop { padding: 10px }
  .controls { gap: 5px }
  .controls [role=group] button { font-size: 13px; min-width: fit-content; padding-inline: 2px }
}
.figures{display:grid;gap:14px;grid-template-columns:repeat(auto-fit,minmax(min(220px,100%),1fr))}
.figures>div{display:grid;gap:10px;padding:18px;background:var(--night-surface, white);border-radius:15px;border:1px solid var(--line)}
.figures strong{font-size:24px;overflow-wrap:anywhere;font-variant-numeric:tabular-nums}
.daily p{margin-block:10px;line-height:1.8}
.time-table{overflow:auto}
.time-table table{width:100%;white-space:nowrap}
.time-table :is(th,td){text-align:right;padding:12px;font-variant-numeric:tabular-nums}
</style>
