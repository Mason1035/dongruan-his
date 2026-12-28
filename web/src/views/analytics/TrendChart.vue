<script setup lang="ts">
import { trendScale } from './scale'
import { computed, ref, watch } from 'vue'
import type { DailyOperationPoint } from './types'
import { formatCount, formatFen, formatMinutes, shortDay } from './format'

type Metric = 'visits' | 'revenue' | 'wait'

const props = defineProps<{
  points: DailyOperationPoint[]
}>()

const metric = ref<Metric>('visits')
const activeIdx = ref(-1)

watch(
  () => props.points.length,
  (len) => {
    activeIdx.value = len > 0 ? len - 1 : -1
  },
  { immediate: true },
)

const width = 640
const height = 220
const pad = { top: 20, right: 20, bottom: 32, left: 76 }
const innerW = width - pad.left - pad.right
const innerH = height - pad.top - pad.bottom

const values = computed(() =>
  props.points.map((p) => {
    if (metric.value === 'visits') return Math.max(0, p.visits)
    if (metric.value === 'revenue') return p.netRevenueFen / 100
    return p.avgWaitMinutes !== null && Number.isFinite(p.avgWaitMinutes) ? Math.max(0, p.avgWaitMinutes) : null
  }),
)

const secondaryValues = computed(() =>
  props.points.map((p) => (metric.value === 'visits' ? Math.max(0, p.arrivedVisits) : 0)),
)

const scale = computed(() => trendScale(values.value, secondaryValues.value, metric.value === 'visits'))
const hasPoints = computed(() => scale.value.segments.length > 0)

const xAt = (i: number) => {
  const n = props.points.length
  if (n <= 1) return pad.left + innerW / 2
  return pad.left + (i / (n - 1)) * innerW
}

const yAt = (v: number) => pad.top + innerH - scale.value.fraction(v) * innerH

const primaryColor = computed(() =>
  metric.value === 'visits' ? '#0f766e' : metric.value === 'revenue' ? '#1d4ed8' : '#b45309',
)

const paths = computed(() => scale.value.segments.map(({ start, values: pts }) => {
  const line = pts.map((v, i) => (i === 0 ? 'M' : 'L') + xAt(start + i).toFixed(1) + ' ' + yAt(v).toFixed(1)).join(' ')
  const zero = yAt(0).toFixed(1)
  const area = line + ' L' + xAt(start + pts.length - 1) + ' ' + zero + ' L' + xAt(start) + ' ' + zero + ' Z'
  return {line,area}
}))
const linePath = computed(() => paths.value.map(p => p.line).join(' '))
const areaPath = computed(() => paths.value.map(p => p.area).join(' '))
const ticks = computed(() => scale.value.ticks.map(value => ({
  value, y: yAt(value),
  label: metric.value === 'revenue' ? '¥' + value.toLocaleString('zh-CN', {maximumFractionDigits:2, notation: Math.abs(value) >= 100000 ? 'compact' : 'standard'})
    : metric.value === 'wait' ? value + '分' : String(value),
})))

const activePoint = computed(() => (activeIdx.value >= 0 ? props.points[activeIdx.value] : undefined))

function stepKey(delta: number) {
  if (!props.points.length) return
  const next = activeIdx.value < 0 ? 0 : activeIdx.value + delta
  activeIdx.value = Math.max(0, Math.min(props.points.length - 1, next))
}

function handlePointer(e: PointerEvent) {
  if (!props.points.length) return
  const el = e.currentTarget as HTMLElement
  const rect = el.getBoundingClientRect()
  if (rect.width <= 0) return
  const ratio = Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width))
  activeIdx.value = Math.round(ratio * (props.points.length - 1))
}

const activeSummary = computed(() => {
  const p = activePoint.value
  if (!p) return '暂无趋势数据'
  return `${p.day}：门诊 ${formatCount(p.visits)} 人次，实到 ${formatCount(p.arrivedVisits)} 人次，爽约 ${formatCount(p.noShowVisits)} 人次，净收 ${formatFen(p.netRevenueFen)}，平均候诊 ${formatMinutes(p.avgWaitMinutes)}`
})
</script>

<template>
  <section class="panel-card" aria-labelledby="trend-heading">
    <div class="card-head">
      <div>
        <h3 id="trend-heading">每日运行趋势</h3>
        <p class="sub">使用方向键或悬停查看逐日指标</p>
      </div>
      <div class="metric-tabs" role="group" aria-label="切换趋势指标">
        <button
          type="button"
          :aria-pressed="metric === 'visits'"
          :class="{ on: metric === 'visits' }"
          @click="metric = 'visits'"
        >
          门诊人次
        </button>
        <button
          type="button"
          :aria-pressed="metric === 'revenue'"
          :class="{ on: metric === 'revenue' }"
          @click="metric = 'revenue'"
        >
          净收金额
        </button>
        <button
          type="button"
          :aria-pressed="metric === 'wait'"
          :class="{ on: metric === 'wait' }"
          @click="metric = 'wait'"
        >
          候诊时长
        </button>
      </div>
    </div>

    <div v-if="!hasPoints" class="empty-state" role="status">
      {{ metric === 'wait' ? '本期还没有已接诊的候诊样本' : '当前周期暂无每日运行数据' }}
    </div>

    <template v-else>
      <div
        class="chart-stage"
        role="slider"
        tabindex="0"
        aria-label="逐日查看运营趋势，按左右方向键切换日期"
        :aria-valuemin="1"
        :aria-valuemax="points.length"
        :aria-valuenow="Math.max(1, activeIdx + 1)"
        :aria-valuetext="activeSummary"
        @pointermove="handlePointer"
        @pointerdown="handlePointer"
        @keydown.left.prevent="stepKey(-1)"
        @keydown.right.prevent="stepKey(1)"
      >
        <svg :viewBox="`0 0 ${width} ${height}`" class="trend-svg" role="img" :aria-label="activeSummary">
          <!-- Grid & Y labels -->
          <g v-for="t in ticks" :key="t.y">
            <line
              :x1="pad.left"
              :x2="width - pad.right"
              :y1="t.y"
              :y2="t.y"
               :stroke="t.value === 0 ? '#82979e' : '#e2e8f0'"
              :stroke-dasharray="t.value === 0 ? 'none' : '3 4'" 
            />
            <text :x="pad.left - 8" :y="t.y + 4" text-anchor="end" class="axis-label">
              {{ t.label }}
            </text>
          </g>

          <!-- Arrived bars in visits mode -->
          <g v-if="metric === 'visits'">
            <rect
              v-for="(p, i) in points"
              :key="`bar-${p.day}`"
              :x="xAt(i) - 8"
              :y="yAt(p.arrivedVisits)"
              width="16"
              :height="Math.max(0, pad.top + innerH - yAt(p.arrivedVisits))"
              rx="3"
              fill="#99f6e4"
              opacity="0.7"
            />
          </g>

          <!-- Area + primary line -->
          <path :d="areaPath" :fill="primaryColor" opacity="0.1" />
          <path
            :d="linePath"
            fill="none"
            :stroke="primaryColor"
            stroke-width="2.6"
            stroke-linecap="round"
            stroke-linejoin="round"
          />

          <!-- Active guideline -->
          <line
            v-if="activeIdx >= 0"
            :x1="xAt(activeIdx)"
            :x2="xAt(activeIdx)"
            :y1="pad.top"
            :y2="pad.top + innerH"
            :stroke="primaryColor"
            stroke-dasharray="4 3"
            opacity="0.55"
          />

          <!-- Points & X labels -->
          <g v-for="(p, i) in points" :key="p.day">
            <circle v-if="values[i] != null"
              :cx="xAt(i)"
              :cy="yAt(values[i] ?? 0)"
              :r="i === activeIdx ? 6 : 3.6"
              :fill="i === activeIdx ? '#ffffff' : primaryColor"
              :stroke="primaryColor"
              :stroke-width="i === activeIdx ? 3 : 1.5"
            />
            <text
              v-if="points.length <= 10 || i % Math.ceil(points.length / 8) === 0 || i === points.length - 1"
              :x="xAt(i)"
              :y="height - 10"
              text-anchor="middle"
              class="axis-label"
              :class="{ bold: i === activeIdx }"
            >
              {{ shortDay(p.day) }}
            </text>
          </g>
        </svg>
      </div>

      <div v-if="activePoint" class="detail-strip" aria-live="polite">
        <span class="day-pill">{{ activePoint.day }}</span>
        <span>门诊 <b>{{ formatCount(activePoint.visits) }}</b></span>
        <span>实到 <b>{{ formatCount(activePoint.arrivedVisits) }}</b></span>
        <span>爽约 <b>{{ formatCount(activePoint.noShowVisits) }}</b></span>
        <span>净收 <b>{{ formatFen(activePoint.netRevenueFen) }}</b></span>
        <span>均候诊 <b>{{ formatMinutes(activePoint.avgWaitMinutes) }}</b></span>
      </div>
    </template>
  </section>
</template>

<style scoped>
.panel-card {
  background: var(--night-surface, #ffffff);
  border: 1px solid var(--night-edge, #dde6ec);
  border-radius: 16px;
  padding: 20px;
  display: grid;
  gap: 14px;
  min-width: 0;
}
.card-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
  flex-wrap: wrap;
}
h3 {
  margin: 0;
  font-size: 16px;
  color: var(--night-title, #142d43);
}
.sub {
  margin: 3px 0 0;
  font-size: 12.5px;
  color: var(--night-copy, #5c7080);
}
.metric-tabs {
  display: inline-flex;
  background: var(--night-tint-blue, #f1f5f9);
  border-radius: 9px;
  padding: 3px;
  gap: 2px;
  flex-wrap: wrap;
}
.metric-tabs button {
  min-height: 30px;
  padding: 0 11px;
  border-radius: 7px;
  font-size: 12.5px;
  color: var(--night-copy, #475569);
  font-weight: 540;
  white-space: nowrap;
}
.metric-tabs button.on {
  background: var(--night-surface, #ffffff);
  color: var(--night-copy-mint, #0f766e);
  font-weight: 640;
  box-shadow: 0 1px 2px #0f172a18;
}
.chart-stage {
  border-radius: 10px;
  outline-offset: 4px;
}
.trend-svg {
  display: block;
  width: 100%;
  height: auto;
  max-height: 280px;
}
.axis-label {
  font-size: 11px;
  fill: #64748b;
  font-variant-numeric: tabular-nums;
}
.axis-label.bold {
  fill: #0f172a;
  font-weight: 700;
}
.detail-strip {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  align-items: center;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--night-well, #f4f8fa);
  font-size: 13px;
  color: var(--night-copy, #334e60);
  font-variant-numeric: tabular-nums;
}
.day-pill {
  font-weight: 660;
  color: var(--night-copy-mint, #0f766e);
  background: var(--night-tint-mint, #e1f5f2);
  padding: 2px 8px;
  border-radius: 6px;
}
.empty-state {
  min-height: 180px;
  display: grid;
  place-items: center;
  color: var(--night-subtle, #64748b);
  background: var(--night-well, #f8fafc);
  border-radius: 12px;
  font-size: 14px;
}
@media (pointer: coarse) {
  .metric-tabs button {
    min-height: 40px;
  }
}
</style>
