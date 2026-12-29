<script setup lang="ts">
import { trendScale } from './scale'
import { computed, ref, useId, watch } from 'vue'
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

const gradient = useId()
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

// SVG 和交互层共用同一百分比坐标系，标签和圆点不随图形拉伸。
const xAt = (i: number) => props.points.length <= 1 ? 50 : i * 100 / (props.points.length - 1)
const yAt = (v: number) => (1 - scale.value.fraction(v)) * 100
const primaryColor = computed(() =>
  metric.value === 'visits' ? 'var(--board-accent)' : metric.value === 'revenue' ? 'var(--night-copy-blue, #1d4ed8)' : 'var(--night-copy-amber, #b45309)',
)

const paths = computed(() => scale.value.segments.map(({ start, values: pts }) => {
  const line = pts.map((v, i) => (i === 0 ? 'M' : 'L') + xAt(start + i).toFixed(3) + ' ' + yAt(v).toFixed(3)).join(' ')
  const zero = yAt(0).toFixed(3)
  const area = line + ' L' + xAt(start + pts.length - 1) + ' ' + zero + ' L' + xAt(start) + ' ' + zero + ' Z'
  return {line,area}
}))
const linePath = computed(() => paths.value.map(p => p.line).join(' '))
const areaPath = computed(() => paths.value.map(p => p.area).join(' '))
const ticks = computed(() => scale.value.ticks.map(value => ({
  value, y: yAt(value),
  label: metric.value === 'revenue' ? (value < 0 ? '-¥' : '¥') + Math.abs(value).toLocaleString('zh-CN', {maximumFractionDigits:2, notation: Math.abs(value) >= 100000 ? 'compact' : 'standard'})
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
const activeValue = computed(() => {
  const point = activePoint.value
  if (!point) return '—'
  if (metric.value === 'revenue') return formatFen(point.netRevenueFen)
  if (metric.value === 'wait') return formatMinutes(point.avgWaitMinutes)
  return formatCount(point.visits) + ' 人次'
})
const axisWidth = computed(() => Math.max(3, ...ticks.value.map(t => t.label.length)) + 1 + 'ch')
</script>

<template>
  <section class="trend-panel" :data-metric="metric" aria-labelledby="trend-heading">
    <div class="trend-head">
      <h3 id="trend-heading">每日运行趋势</h3>
      <div class="metric-tabs" role="group" aria-label="切换趋势指标">
        <button type="button" :aria-pressed="metric === 'visits'" @click="metric = 'visits'">门诊人次</button>
        <button type="button" :aria-pressed="metric === 'revenue'" @click="metric = 'revenue'">净收金额</button>
        <button type="button" :aria-pressed="metric === 'wait'" @click="metric = 'wait'">候诊时长</button>
      </div>
    </div>

    <div v-if="!hasPoints" class="empty-state" role="status">
      {{ metric === 'wait' ? '本期还没有已接诊的候诊样本' : '当前周期暂无每日运行数据' }}
    </div>
    <template v-else>
      <div
        class="chart-stage"
        :style="{ '--series': primaryColor, marginLeft: axisWidth }"
        role="slider" tabindex="0"
        aria-label="逐日查看运营趋势，按左右方向键切换日期"
        :aria-valuemin="1"
        :aria-valuemax="points.length"
        :aria-valuenow="Math.max(1, activeIdx + 1)"
        :aria-valuetext="activeSummary"
        @pointermove="handlePointer"
        @pointerdown="handlePointer"
        @keydown.left.prevent="stepKey(-1)"
        @keydown.right.prevent="stepKey(1)"
        @keydown.home.prevent="activeIdx = 0"
        @keydown.end.prevent="activeIdx = points.length - 1"
      >
        <div v-for="tick in ticks" :key="tick.value" class="guide" :class="{ zero: tick.value === 0 }"
          :style="{ top: tick.y + '%' }" aria-hidden="true">
          <span>{{ tick.label }}</span>
        </div>
        <svg viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true">
          <defs>
            <linearGradient :id="gradient" x1="0" y1="0" x2="0" y2="1">
              <stop offset="0%" stop-color="var(--shade, var(--series))" stop-opacity=".22" />
              <stop offset="100%" stop-color="var(--shade, var(--series))" stop-opacity=".025" />
            </linearGradient>
          </defs>
          <path :d="areaPath" :fill="'url(#' + gradient + ')'" />
          <path :d="linePath" fill="none" stroke="var(--series)" stroke-width="3" vector-effect="non-scaling-stroke"
            stroke-linecap="round" stroke-linejoin="round" />
        </svg>
        <div v-for="(p, i) in points" :key="p.day" class="mark" :class="{ active: i === activeIdx }"
          :style="{ '--x': xAt(i) + '%', '--y': (values[i] == null ? 50 : yAt(values[i] ?? 0)) + '%' }" aria-hidden="true">
          <i v-if="values[i] != null" class="point"></i>
          <span v-if="i === activeIdx" class="readout">{{ activeValue }}</span>
          <span v-if="points.length <= 10 || i % Math.ceil(points.length / 8) === 0 || i === points.length - 1"
            class="day-label" :class="{ alternate: i % 2 && i !== points.length - 1 }">{{ shortDay(p.day) }}</span>
        </div>
      </div>

      <div v-if="activePoint" class="detail-strip" aria-live="polite">
        <time :datetime="activePoint.day">{{ shortDay(activePoint.day).replace('/', ' 月 ') }} 日</time>
        <span v-if="metric !== 'visits'">门诊 <b>{{ formatCount(activePoint.visits) }}</b></span>
        <span>实到 <b>{{ formatCount(activePoint.arrivedVisits) }}</b></span>
        <span>爽约 <b>{{ formatCount(activePoint.noShowVisits) }}</b></span>
        <span v-if="metric !== 'revenue'">净收 <b>{{ formatFen(activePoint.netRevenueFen) }}</b></span>
        <span v-if="metric !== 'wait'">候诊 <b>{{ formatMinutes(activePoint.avgWaitMinutes) }}</b></span>
      </div>
    </template>
  </section>
</template>

<style scoped>
.trend-panel {
  container: trend / inline-size;
  display: flex;
  flex-direction: column;
  --tooltip: var(--night-well, #0b2a44);
}
.trend-panel[data-metric=visits] { --shade: var(--night-copy-mint, #19c7aa) }
.trend-head, .metric-tabs, .detail-strip { display: flex; align-items: center }
.trend-head { justify-content: space-between; gap: 8px; flex-wrap: wrap }
.trend-head h3 { color: var(--board-title); font-weight: 680; font-size: var(--panel-title) }
.metric-tabs { gap: clamp(16px, 4cqi, 36px) }
.metric-tabs button {
  min-height: 38px;
  border-bottom: 3px solid transparent;
  color: var(--text);
  font-size: var(--panel-copy);
  font-weight: 540;
}
.metric-tabs button:hover, .metric-tabs [aria-pressed=true] { color: var(--board-accent) }
.metric-tabs [aria-pressed=true] { border-color: currentColor; font-weight: 680 }
.empty-state { flex: 1; display: grid; place-items: center; min-height: 210px }
.chart-stage {
  flex: 1;
  min-height: 190px;
  margin: 57px max(24px, 4.4%) 46px 0;
  position: relative;
  font-size: clamp(12px, 2.45cqi, 16px);
  color: var(--text);
  cursor: crosshair;
  user-select: none;
  touch-action: pan-y;
}
.chart-stage:focus-visible { outline: 2px solid var(--board-accent); outline-offset: 7px }
.chart-stage > * { position: absolute; pointer-events: none }
.chart-stage svg { inset: 0; width: 100%; height: 100%; overflow: visible }
.guide { width: 100%; border-top: 1px dashed var(--board-line) }
.guide.zero { border-top: 1px solid var(--night-edge, #c2cfdb) }
.guide span { position: absolute; right: calc(100% + 9px); transform: translateY(-50%); white-space: nowrap }
.mark { left: var(--x); top: 0; height: 100% }
.mark.active { z-index: 1; --tip-top: var(--y) }
.mark.active::before {
  content: '';
  position: absolute;
  height: 100%;
  border-left: 1px dashed var(--series);
  opacity: .75;
}
.point {
  position: absolute;
  top: var(--y);
  transform: translate(-50%, -50%);
  border-radius: 50%;
  width: 10px;
  height: 10px;
  background: var(--series);
}
.active .point { width: 18px; height: 18px; border: 4px solid var(--series); background: var(--surface) }
.readout {
  position: absolute;
  top: var(--tip-top);
  transform: translate(clamp(10px - 100%, -1 * var(--x), -8px), calc(-100% - 21px));
  padding: 4px 12px;
  color: white;
  background: var(--tooltip);
  border-radius: 6px;
  font-weight: 640;
  white-space: nowrap;
}
.mark.active::after {
  content: '';
  position: absolute;
  top: var(--tip-top);
  transform: translate(-50%, -21px);
  border: 6px solid transparent;
  border-top-color: var(--tooltip);
}
.day-label { position: absolute; top: calc(100% + 8px); transform: translateX(-50%); white-space: nowrap }
.active .day-label { color: var(--board-title); font-weight: 720 }
.detail-strip {
  flex-wrap: wrap;
  gap: 6px 12px;
  border-top: 1px solid var(--line);
  padding-top: 12px;
  justify-content: space-between;
  font-size: clamp(13px, 2.3cqi, 16px);
}
.detail-strip time { background: var(--board-fill); color: var(--board-accent); padding: 4px 12px; border-radius: 7px; font-weight: 650 }
.detail-strip b { color: var(--board-title); font-weight: 650; white-space: nowrap }
@container trend (max-width: 460px) {
  .trend-head { align-items: start; flex-direction: column; gap: 3px }
  .metric-tabs { width: 100%; justify-content: space-between }
  .metric-tabs button { min-height: 44px }
  .mark.active { --tip-top: 0% }
  .chart-stage { margin-top: 55px; min-height: 165px; margin-bottom: 38px }
  .point { width: 8px; height: 8px }
  .active .point { width: 14px; height: 14px; border-width: 3px }
  .detail-strip { display: grid; grid-template-columns: auto auto; column-gap: 6px; font-size: 13px }
  .detail-strip time { grid-column: 1 / -1; justify-self: start }
}
@container trend (max-width: 357px) {
  .day-label.alternate { visibility: hidden }
}
@media (min-width: 1000px) and (max-height: 960px) {
  .chart-stage { min-height: 166px; margin-block: 54px 40px }
  .detail-strip { padding-top: 10px }
}
@media (min-width: 1000px) and (max-height: 850px) {
  .chart-stage { min-height: clamp(124px, 36vh - 144px, 144px); margin-block: 49px 36px }
  .detail-strip { padding-top: 8px }
}
</style>
