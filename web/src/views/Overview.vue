<script setup lang="ts">
import { computed } from 'vue'
import { useHis } from '../store'
import { dateLabel, addDay, num, csv, success } from '../utils'
import ActivityChart from './ActivityChart.vue'
import Departments from './Departments.vue'
import Queue from './Queue.vue'
import Events from './Events.vue'
const h = useHis()
defineEmits(['register'])
const series = computed(() =>
  Array.from({ length: 28 }, (_, i) => {
    let d = addDay(h.day, i - 27),
      t = h.board.trend?.find((r) => r.visitDay === d)
    return {
      day: d,
      arrived: t?.visits || 0,
      done: t?.completed || 0,
      cash: (h.board.revenue?.find((r) => r.payDay === d)?.total || 0) / 100,
    }
  }),
)
function change(values: number[]) {
  let a = values.at(-1)!,
    b = values.at(-2)!
  if (b === 0) return a ? '新增' : '持平'
  if (a === b) return '持平'
  return Math.abs(((a - b) / b) * 100).toFixed(1) + '%'
}
const stats = computed(() => {
  const t = series.value
  const cnt = t.map((d) => d.arrived),
    complete = t.map((d) => d.done),
    cash = t.map((d) => d.cash)
  const waiting = h.live.filter((v) => ['WAITING', 'CALLED'].includes(v.visitState))
  const max = waiting.length
    ? Math.max(
        0,
        Math.floor(
          (Date.now() -
            Math.min(...waiting.map((v) => new Date((v.checkedInAt || v.arrivedAt) + '+08:00').getTime()))) /
            60000,
        ),
      )
    : 0
  const rows = [
    {
      text: h.day === h.today ? '今日挂号' : '当日挂号',
      icon: 'CalendarPlus',
      values: cnt,
      unit: '人',
      desc: '较昨日',
      detail: change(cnt),
      tone: 'brand',
    },
    {
      text: '候诊人数',
      icon: 'UsersRound',
      values: [waiting.length],
      unit: '人',
      desc: '已叫号',
      detail: waiting.filter((v) => v.visitState === 'CALLED').length + ' 人',
      tone: 'orange',
    },
    {
      text: '已结诊',
      icon: 'ClipboardCheck',
      values: complete,
      unit: '人',
      desc: '较昨日',
      detail: change(complete),
      tone: 'blue',
    },
  ]
  if (h.can('REG'))
    rows.push({
      text: h.day === h.today ? '今日收入' : '当日收入',
      icon: 'Wallet',
      values: cash,
      unit: '元',
      desc: '较昨日',
      detail: change(cash),
      tone: 'green',
    })
  else
    rows.push({
      text: '接诊中',
      icon: 'Stethoscope',
      values: [h.live.length - waiting.length],
      unit: '人',
      desc: '最长候诊',
      detail: max + ' 分钟',
      tone: 'green',
    })
  return rows
})
function spark(arr: number[]) {
  const vals = arr.slice(-9),
    min = Math.min(...vals),
    diff = Math.max(1, Math.max(...vals) - min)
  return vals
    .map((v, i) => [i * 12, 30 - ((v - min) * 24) / diff])
    .reduce(
      (path, [x, y], i) =>
        i
          ? path +
            ' C ' +
            (x! - 6) +
            ' ' +
            (30 - ((vals[i - 1]! - min) * 24) / diff) +
            ', ' +
            (x! - 6) +
            ' ' +
            y +
            ', ' +
            x +
            ' ' +
            y
          : 'M0 ' + y,
      '',
    )
}
function report() {
  csv('东软云医疗-门诊日报-' + h.day, [
    ['日期', '科室', '医生', '挂号人数', '候诊人数', '接诊人数', '已结诊', '退号人数'],
    ...h.board.doctors.map((d) => {
      let a = h.visits.filter((v) => v.doctorId === d.id)
      let n = (s: string) => a.filter((v) => v.visitState === s).length
      return [
        h.day,
        d.department,
        d.name,
        a.length - n('CANCELLED'),
        n('WAITING') + n('CALLED'),
        n('IN_VISIT'),
        n('FINISHED'),
        n('CANCELLED'),
      ]
    }),
    [],
    ['日期', '有效挂号', '结诊', ...(h.can('REG') ? ['实收净额（元）'] : [])],
    ...series.value.map((d) => [d.day, d.arrived, d.done, ...(h.can('REG') ? [d.cash.toFixed(2)] : [])]),
  ])
  success('已导出门诊日报')
}
</script>
<template>
  <div class="title-row">
    <h1>门诊总览</h1>
    <label class="date-display"
      ><I name="CalendarDays" :size="16" />{{ dateLabel(h.day) }}<I name="ChevronDown" :size="14" />
      <input
        type="date"
        :max="h.today"
        aria-label="选择总览日期"
        :value="h.day"
        @change="h.pickDay(($event.target as HTMLInputElement).value)"
      />
    </label>
    <button v-if="h.day !== h.today" class="link" @click="h.pickDay(h.today)">今天</button>
    <div class="stretch"></div>
    <button class="secondary export" aria-label="导出日报" @click="report">
      <I name="Download" :size="16" />导出日报
    </button>
    <button v-if="h.can('REG')" class="primary" @click="$emit('register')">
      <I name="Plus" :size="18" />现场挂号
    </button>
    <RouterLink v-else class="primary" to="/clinic"><I name="Stethoscope" />进入诊室</RouterLink>
  </div>
  <div class="kpis">
    <section v-for="(s, i) in stats" :key="i" class="panel kpi" :class="'k-' + s.tone">
      <img v-if="!i" src="/campus.svg" class="campus" alt="" />
      <div class="klabel"><I :name="s.icon" :size="17" :weight="2" />{{ s.text }}</div>
      <div class="stat">
        <strong>{{
          s.unit === '元'
            ? s.values.at(-1)!.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
            : num(s.values.at(-1)!)
        }}</strong
        ><span>{{ s.unit }}</span>
      </div>
      <div class="change">
        {{ s.desc }}
        <b :class="{ down: s.values.at(-1)! < s.values.at(-2)! }"
          ><I
            v-if="s.detail.endsWith('%')"
            :name="s.values.at(-1)! > s.values.at(-2)! ? 'ArrowUpRight' : 'ArrowDownRight'"
            :size="14"
            :weight="2.4"
          />{{ s.detail }}</b
        >
      </div>
      <svg v-if="i > 0 && s.values.length > 1" class="spark" viewBox="0 0 96 40" aria-hidden="true">
        <defs>
          <linearGradient :id="'sp' + i" x1="0" x2="0" y1="0" y2="1">
            <stop stop-color="currentColor" stop-opacity=".25" />
            <stop offset="1" stop-color="currentColor" stop-opacity="0" />
          </linearGradient>
        </defs>
        <path :d="spark(s.values) + ' L96 40 H0 Z'" :fill="'url(#sp' + i + ')'" />
        <path
          :d="spark(s.values)"
          stroke="currentColor"
          fill="none"
          stroke-width="2.2"
          stroke-linecap="round"
        />
      </svg>
      <div v-else-if="i" class="people-bars" :title="'各诊室' + s.text">
        <span
          v-for="d in h.board.doctors"
          :key="d.id"
          :style="{
            height:
              Math.min(
                100,
                12 +
                  h.live.filter(
                    (v) =>
                      v.doctorId === d.id &&
                      (i === 1 ? v.visitState !== 'IN_VISIT' : v.visitState === 'IN_VISIT'),
                  ).length *
                    30,
              ) + '%',
          }"
        ></span>
      </div>
    </section>
  </div>
  <div class="overview-grid">
    <ActivityChart :series="series" />
    <Departments />
    <Queue compact />
    <Events compact />
  </div>
</template>
