<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useHis } from '../store'
import { api } from '../api'
import TrajectoryPanel from './analytics/TrajectoryPanel.vue'
import OperationsBoard from './analytics/OperationsBoard.vue'
import type { OperationsReport } from './analytics/types'
import { formatFen, formatMinutes } from './analytics/format'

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
    <div class="controls">
      <div role="group" aria-label="统计范围">
        <button :aria-pressed="!showingRange && !showingDay" @click="showingRange=false; showingDay=false">近七日</button>
        <button :aria-pressed="!showingRange && showingDay" @click="showingRange=false; showingDay=true">当日明细</button>
        <button :aria-pressed="showingRange" @click="showingRange=true">区间分析</button>
      </div>
      <small v-if="showingRange">可查询连续 1 至 31 天</small>
      <small v-else>{{ showingDay?'统计日':'截至' }} {{ h.day }} · 每分钟更新</small>
      <button v-if="!showingRange" class="secondary" @click="load" :disabled="loading" aria-label="刷新报表"><I name="RefreshCw" :size="16" />刷新</button>
      <button v-if="canExpand" class="secondary" @click="fullscreen">
        <I :name="full?'Minimize2':'Maximize2'" :size="16" />{{ full?'退出全屏':'全屏' }}
      </button>
    </div>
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
.reports,.daily{display:grid;gap:16px;min-width:0;grid-template-columns:minmax(0,1fr);align-content:start}
.reports:fullscreen{overflow:auto;padding:20px;background:var(--bg,#f2f7f7)}
.controls{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.controls div{display:flex;background:var(--night-well, #e3edec);padding:4px;border-radius:12px}
.controls div button{font-weight:600;border-radius:9px;padding:9px 16px;color:var(--night-copy, #536b70)}
.controls div button[aria-pressed=true]{background:var(--night-surface, white);color:var(--teal);box-shadow:0 1px 4px #11365515}
.controls small{margin-right:auto}
.figures{display:grid;gap:14px;grid-template-columns:repeat(auto-fit,minmax(min(220px,100%),1fr))}
.figures>div{display:grid;gap:10px;padding:18px;background:var(--night-surface, white);border-radius:15px;border:1px solid var(--line)}
.figures strong{font-size:24px;overflow-wrap:anywhere;font-variant-numeric:tabular-nums}
.daily p{margin-block:10px;line-height:1.8}
.time-table{overflow:auto}
.time-table table{width:100%;white-space:nowrap}
.time-table :is(th,td){text-align:right;padding:12px;font-variant-numeric:tabular-nums}
@media(max-width:650px){.controls small{order:4;flex-basis:100%}.controls div{margin-right:auto}.controls div{max-width:100%;flex-wrap:wrap}.controls div button{padding:8px;min-height:44px}.controls>.secondary{padding:8px}.controls{gap:6px}}
</style>
