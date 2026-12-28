<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { api } from '../../api'
import { channels } from '../../payments'
import { formatFen, formatMinutes, formatRate, formatDateTime } from './format'
import { comparison, intervalError, previousDay, segmentNames, type TrajectoryReport } from './trajectory'

const props = defineProps<{ day: string }>()
const first = ref(''), last = ref(''), department = ref(0)
const busy = ref(false), error = ref(''), report = ref<TrajectoryReport>()
const departments = ref<TrajectoryReport['departments']>([])
const group = ref<'doctor' | 'day'>('doctor'), selected = ref('')
const validation = computed(() => intervalError(first.value, last.value))
const current = computed(() => {
  const r = report.value
  return r && r.departmentId === department.value && r.first === first.value && r.last === last.value ? r : undefined
})
const total = computed(() => current.value?.summary)
const scope = computed(() => departments.value.find(d => d.id === department.value)?.name || '全院')
const rows = computed(() => group.value === 'day'
  ? current.value?.daily.map(d => ({ id: d.day, title: d.day, department: scope.value, data: d.data })) ?? []
  : current.value?.doctors.map(d => ({ id: String(d.doctorId), title: d.name, department: d.department, data: d.data })) ?? [])
const detail = computed(() => rows.value.find(r => r.id === selected.value))
const measured = computed(() => detail.value?.data ?? total.value)
const periods = computed(() => current.value ? [
  { title: '上期', ref: current.value.previous }, { title: '去年同期', ref: current.value.lastYear },
] : [])
function channel(name: string) {
  return Object.hasOwn(channels, name) ? channels[name as keyof typeof channels] : '其他'
}
let request = 0
async function load() {
  if (validation.value) return
  const token = ++request
  const query = new URLSearchParams({ first: first.value, last: last.value, departmentId: String(department.value) })
  busy.value = true
  error.value = ''
  selected.value = ''
  try {
    const data = await api<TrajectoryReport>('/admin/operations/trajectory?' + query)
    if (request !== token) return
    if (data.first !== first.value || data.last !== last.value || data.departmentId !== department.value)
      throw new Error('筛选范围已变化，请重新查询。')
    report.value = data
    departments.value = data.departments
  } catch (e) {
    if (request !== token) return
    report.value = undefined
    error.value = e instanceof Error ? e.message : '报表未加载，请重试。'
  } finally {
    if (request === token) busy.value = false
  }
}
function interval(days: number) {
  last.value = props.day
  first.value = previousDay(props.day, days - 1)
  void load()
}
watch([first, last, department], () => {
  request++
  busy.value = false
  selected.value = error.value = ''
}, { flush: 'sync' })
watch(() => props.day, () => interval(7), { immediate: true })
onBeforeUnmount(() => request++)
</script>

<template>
  <section class="trajectory" aria-label="门诊区间分析" :aria-busy="busy">
    <form class="tx-filters" @submit.prevent="load">
      <label>开始日期<input v-model="first" type="date" required /></label>
      <label>结束日期<input v-model="last" type="date" required /></label>
      <label>就诊科室<select v-model.number="department" @change="load">
        <option :value="0">全院</option>
        <option v-for="d in departments" :key="d.id" :value="d.id">{{ d.name }}</option>
      </select></label>
      <button class="primary" :disabled="!!validation || busy">{{ busy ? '查询中…' : '查询' }}</button>
      <div class="tx-shortcuts">
        <button type="button" v-for="days in [7, 30]" :key="days" class="secondary"
          :aria-pressed="first === previousDay(day, days - 1) && last === day" @click="interval(days)">近 {{ days }} 天</button>
      </div>
    </form>
    <p v-if="validation || error" role="alert" class="warning">{{ validation || error }}</p>
    <p v-else-if="!current" role="status">{{ busy ? '正在汇总就诊与结算数据…' : '筛选条件已更改，点击查询查看本区间。' }}</p>
    <template v-if="current && total && measured">
      <header class="tx-head">
        <h2>{{ scope }} · 门诊运营</h2>
        <span>{{ current.first }} 至 {{ current.last }}　更新于 {{ formatDateTime(current.generatedAt) }}</span>
      </header>
      <div class="tx-kpis">
        <div><span>有效挂号</span><strong>{{ total.visits }} 人次</strong><small>到诊 {{ total.arrived }} · 结诊 {{ total.finished }} · 退号 {{ total.cancelled }}</small></div>
        <div><span>号源利用率</span><strong>{{ formatRate(total.slotsUsed, total.capacity) }}</strong><small>已用 {{ total.slotsUsed }} / 开放 {{ total.capacity }}</small></div>
        <div><span>候补转化率</span><strong>{{ formatRate(total.converted, total.requests) }}</strong><small>转挂号 {{ total.converted }} / 申请 {{ total.requests }}</small></div>
        <div><span>爽约率</span><strong>{{ formatRate(total.noShows, total.visits) }}</strong><small>爽约 {{ total.noShows }} / 有效挂号 {{ total.visits }}</small></div>
        <div><span>结算净额</span><strong>{{ formatFen(total.netFen) }}</strong><small>退款 {{ total.refundCount }} 笔 · {{ formatFen(total.refundFen) }}</small></div>
      </div>
      <div class="tx-panel">
        <header class="tx-head">
          <h3>分段耗时 <span>{{ detail ? detail.department + ' · ' + detail.title : scope + '汇总' }}</span></h3>
          <button v-if="detail" class="secondary" @click="selected = ''">返回汇总</button>
          <span v-else>按有效样本计算，诊疗时长包含检查、检验和取药</span>
        </header>
        <div class="tx-segments">
          <div v-for="[key, name, description] in segmentNames" :key="key">
            <b>{{ name }}</b><small>{{ description }}</small>
            <strong>{{ formatMinutes(measured[key].minutes, measured[key].samples) }}</strong>
            <small>{{ measured[key].samples }} {{ key==='journey' || key==='encounter' || key==='waitTime' ? '人次' : '项' }}</small>
          </div>
        </div>
        <p class="tx-note" aria-live="polite">当前候诊 {{ measured.waiting }} 人，候补已转挂号 {{ measured.converted }} 次、待确认 {{ measured.offers }} 次、已过期 {{ measured.expired }} 次。{{ measured.visits > measured.slotsUsed ? '有 ' + (measured.visits - measured.slotsUsed) + ' 人次缺少有效开放班次，未计入利用率。' : '' }}</p>
      </div>
      <div class="tx-panel">
        <header class="tx-head">
          <h3>工作量明细</h3>
          <div role="group" aria-label="明细维度">
            <button :aria-pressed="group==='doctor'" @click="group='doctor'; selected=''">按医生</button>
            <button :aria-pressed="group==='day'" @click="group='day'; selected=''">按日期</button>
          </div>
        </header>
        <p class="tx-note">选择{{ group==='day' ? '日期' : '医生' }}查看上方分段耗时，重复选择可返回汇总。</p>
        <div v-if="rows.length" class="tx-scroll" role="region" aria-label="门诊工作量，横向滚动可查看更多" tabindex="0">
          <table>
            <thead><tr><th scope="col">{{ group==='day' ? '日期' : '医生 / 科室' }}</th><th scope="col">挂号</th><th scope="col">到诊</th><th scope="col">结诊</th><th scope="col">爽约</th><th scope="col">已用 / 开放</th><th scope="col">转化 / 候补</th><th scope="col">平均全程</th><th scope="col">实收</th><th scope="col">退款</th><th scope="col">净额</th></tr></thead>
            <tbody><tr v-for="r in rows" :key="r.id" :class="{chosen: selected===r.id}">
              <th scope="row">
                <button :aria-pressed="r.id===selected" @click="selected = selected===r.id ? '' : r.id">
                  {{ r.title }}<small v-if="group==='doctor'">{{ r.department }}</small>
                </button>
              </th>
              <td>{{ r.data.visits }}</td><td>{{ r.data.arrived }}</td><td>{{ r.data.finished }}</td><td>{{ r.data.noShows }}</td>
              <td>{{ r.data.slotsUsed }} / {{ r.data.capacity }}</td><td>{{ r.data.converted }} / {{ r.data.requests }}</td>
              <td>{{ formatMinutes(r.data.journey.minutes,r.data.journey.samples) }}</td>
              <td>{{ formatFen(r.data.grossFen) }}</td><td>{{ formatFen(r.data.refundFen) }}</td><td>{{ formatFen(r.data.netFen) }}</td>
            </tr></tbody>
          </table>
        </div>
        <p v-else class="tx-note">所选区间没有工作量或排班记录。</p>
      </div>
      <div class="tx-bottom">
        <div class="tx-panel">
          <h3>收退渠道 <span>按实际结算时间</span></h3>
          <div class="tx-scroll" tabindex="0" role="region" aria-label="收退渠道">
            <table>
              <thead><tr><th scope="col">渠道</th><th scope="col">实收</th><th scope="col">退款笔数</th><th scope="col">退款</th><th scope="col">净额</th></tr></thead>
              <tbody>
                <tr v-for="item in current.channels" :key="item.name"><th scope="row">{{ channel(item.name) }}</th><td>{{ formatFen(item.grossFen) }}</td><td>{{ item.refundCount }}</td><td>{{ formatFen(item.refundFen) }}</td><td>{{ formatFen(item.grossFen-item.refundFen) }}</td></tr>
                <tr><th scope="row">合计</th><td>{{ formatFen(total.grossFen) }}</td><td>{{ total.refundCount }}</td><td>{{ formatFen(total.refundFen) }}</td><td>{{ formatFen(total.netFen) }}</td></tr>
              </tbody>
            </table>
          </div>
        </div>
        <div class="tx-panel">
          <h3>同期对比 <span>基数为零或负数时不计算增幅</span></h3>
          <div class="tx-scroll" tabindex="0" role="region" aria-label="同期对比">
            <table>
              <thead><tr><th scope="col">对比区间</th><th scope="col">有效挂号</th><th scope="col">本期增幅</th><th scope="col">净额</th><th scope="col">本期增幅</th></tr></thead>
              <tbody>
                <tr v-for="period in periods" :key="period.title">
                  <th scope="row">{{ period.title }}<small>{{ period.ref.first }} 至 {{ period.ref.last }}</small></th>
                  <td>{{ period.ref.visits }}</td><td>{{ comparison(total.visits, period.ref.visits) }}</td>
                  <td>{{ period.ref.settlements ? formatFen(period.ref.netFen) : '—' }}</td>
                  <td>{{ comparison(total.netFen,period.ref.netFen) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>
      </div>
      <details class="tx-panel">
        <summary>统计口径与数据来源</summary>
        <p>挂号、报到、医嘱、候补按就诊日归集。挂号不含退号，爽约只计已标记爽约的挂号。候补分母为全部申请，分子为已成功转挂号的申请。</p>
        <p>号源按开放排班统计，剔除停诊和零限额。今天及以后在岗医生未配置排班时按系统默认 36 号计算。历史排班缺失时，挂号与号源均不计入利用率。</p>
        <p>计时只纳入起止时间齐全且顺序有效的记录。检查、检验和取药按已付款的医嘱逐项统计，取药以首次发药出库为准。退药保留实际发药耗时。各阶段可重叠，不能相加。</p>
        <p>结算按成功流水发生日统计，合并支付逐项计入。退款按实际退款日计入，金额以正数列出，净额为实收减退款。科室和医生按当前挂号归属统计。上期为紧邻的等天数区间，去年同期按起止日各向前一年。</p>
      </details>
    </template>
  </section>
</template>

<style scoped>
.trajectory{--tx-bg:var(--night-surface,#fff);--tx-soft:var(--night-well,#f5f7fa);--tx-muted:var(--night-copy,#52657a);--tx-accent:var(--night-link,#1d4ed8);display:grid;gap:14px;grid-template-columns:minmax(0,1fr);font-size:14px;font-variant-numeric:tabular-nums;min-width:0;container-type:inline-size}
.tx-head,.tx-filters,.tx-shortcuts,.tx-head div{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.tx-head{justify-content:space-between}
.tx-filters{align-items:end}
.tx-filters label{display:grid;gap:5px;font-size:13px;color:var(--tx-muted);min-width:0}
.trajectory :is(button,select,input){min-height:36px;min-width:0;border-radius:6px}
.tx-filters :is(input,select){padding:6px 10px;border:1px solid var(--line);max-width:100%;background:var(--tx-bg);color:inherit}
.trajectory :is(.tx-kpis,.tx-panel){background:var(--tx-bg);border:1px solid var(--line);border-radius:10px;min-width:0}
.tx-panel{padding:16px;display:grid;gap:12px;align-content:start;grid-template-columns:minmax(0,1fr)}
.tx-panel details,.trajectory details{display:block}
.trajectory summary{cursor:pointer;font-weight:600;line-height:24px}
.trajectory details p{font-size:13px;line-height:1.8;margin-top:8px}
.trajectory h2,.trajectory h3{margin:0;display:flex;align-items:baseline;gap:10px;flex-wrap:wrap;font-size:17px}
.trajectory h2{font-size:21px}
.trajectory small,.trajectory span,.tx-note{font-size:13px;color:var(--tx-muted);font-weight:400;line-height:1.6}
.trajectory small{display:block}
.tx-kpis,.tx-segments,.tx-bottom{display:grid;gap:12px;min-width:0}
.tx-kpis{grid-template-columns:repeat(5,minmax(0,1fr));padding:16px 0;gap:0}
.tx-kpis>div{padding:0 16px;border-inline-start:1px solid var(--line);display:grid;align-content:start;gap:4px}
.tx-kpis>div:first-child{border:none}
.trajectory strong{font-size:24px;font-weight:600;overflow-wrap:anywhere;line-height:1.4}
.tx-kpis>div:first-child strong{color:var(--tx-accent)}
.tx-segments{grid-template-columns:repeat(6,minmax(0,1fr));gap:8px}
.tx-segments>div{padding:12px;background:var(--tx-soft);border-radius:6px}
.tx-segments strong{display:block;font-size:18px;margin-top:4px}
.tx-head div{gap:4px;background:var(--tx-soft);border-radius:8px;padding:3px}
.tx-head button,.tx-filters button{padding:7px 12px}
.tx-head div button[aria-pressed=true],.tx-shortcuts button[aria-pressed=true]{background:var(--tx-bg);color:var(--tx-accent);font-weight:600;box-shadow:0 0 0 1px var(--line)}
.tx-scroll{min-width:0;overflow:auto;max-height:420px}
.tx-scroll table{border-collapse:separate;border-spacing:0;min-width:100%;width:auto;white-space:nowrap}
.tx-scroll :is(th,td){text-align:right;padding:9px 11px;border-bottom:1px solid var(--line);font-size:13px;background:var(--tx-bg)}
.tx-scroll th:first-child{text-align:left;position:sticky;left:0;z-index:1}
.tx-scroll thead th{position:sticky;top:0;z-index:2;background:var(--tx-soft);font-weight:600}
.tx-scroll thead th:first-child{z-index:3}
.tx-scroll tr.chosen>*{background:var(--tx-soft);font-weight:600}
.tx-scroll tr.chosen th{box-shadow:inset 3px 0 0 var(--tx-accent)}
.tx-scroll button{color:var(--tx-accent);text-align:left;padding:0 6px;font-weight:600}
.tx-scroll button:hover{text-decoration:underline}
.tx-scroll small{font-size:12px}
.tx-bottom{grid-template-columns:repeat(2,minmax(0,1fr))}
@container(max-width:1050px){.tx-bottom{grid-template-columns:1fr}.tx-kpis{grid-template-columns:repeat(3,minmax(0,1fr));row-gap:16px}.tx-kpis>div{border:none}.tx-segments{grid-template-columns:repeat(3,minmax(0,1fr))}}
@container(max-width:630px){.tx-kpis,.tx-segments{grid-template-columns:repeat(2,minmax(0,1fr))}.trajectory strong{font-size:18px}.tx-kpis>div:last-child{grid-column:1/-1}.tx-panel{padding:12px}.tx-segments>div,.tx-kpis>div{padding-inline:10px}.trajectory :is(button,select,input){min-height:44px}.tx-filters label{flex:auto}.tx-scroll th:first-child{position:static}.tx-scroll thead th:first-child{position:sticky;left:auto}.tx-kpis small{font-size:12px}}
</style>
