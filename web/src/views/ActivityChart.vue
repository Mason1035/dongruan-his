<script setup lang="ts">
import { ref, computed } from 'vue'
const props = defineProps<{ series: { day: string; arrived: number; done: number }[] }>()
const range = ref(7),
  hover = ref(-1)
const data = computed(() =>
  props.series
    .slice(-range.value)
    .map((d, i) => ({ ...d, previous: props.series.at(i - 2 * range.value)?.arrived || 0 })),
)
const keys = [
  { key: 'arrived', title: '本期挂号', color: '#009d8a' },
  { key: 'previous', title: '上期挂号', color: '#7199f5' },
] as const
const step = computed(
  () =>
    Math.max(1, Math.ceil(Math.max(0, ...data.value.map((v) => Math.max(v.arrived, v.previous))) / 20)) * 5,
)
const point = (i: number) => (i * 600) / (range.value - 1)
const y = (v: number) => 168 - (168 * v) / (4 * step.value)
function path(k: 'arrived' | 'previous') {
  const a = data.value.map((d) => y(d[k]))
  const dx = 600 / (range.value - 1)
  const slope = a.map((v, i) => {
    let left = v - (a[i - 1] ?? v),
      right = (a[i + 1] ?? v) - v
    return i === 0
      ? right
      : i === a.length - 1
        ? left
        : left * right <= 0
          ? 0
          : (2 * left * right) / (left + right)
  })
  return a.reduce(
    (s, v, i) =>
      i
        ? s +
          ' C ' +
          (point(i - 1) + dx / 3) +
          ' ' +
          (a[i - 1]! + slope[i - 1]! / 3) +
          ' ' +
          (point(i) - dx / 3) +
          ' ' +
          (v - slope[i]! / 3) +
          ' ' +
          point(i) +
          ' ' +
          v
        : 'M 0 ' + v,
    '',
  )
}
function move(e: PointerEvent) {
  let rect = (e.currentTarget as HTMLElement).getBoundingClientRect()
  hover.value = Math.max(
    0,
    Math.min(range.value - 1, Math.round(((e.clientX - rect.left) / rect.width) * (range.value - 1))),
  )
}
function chooseRange(n: number) {
  range.value = n
  hover.value = -1
}
</script>
<template>
  <section class="panel trend">
    <div class="panel-title">
      <h2>门诊趋势</h2>
      <div class="legend">
        <span v-for="l in keys" :key="l.key"><i :style="{ background: l.color }"></i>{{ l.title }}</span>
      </div>
      <div class="switchbar">
        <button
          v-for="n in [7, 14]"
          :key="n"
          :aria-pressed="range === n"
          :class="{ picked: n === range }"
          @click="chooseRange(n)"
        >
          近{{ n }}天
        </button>
      </div>
    </div>
    <div class="chart-box">
      <div
        class="plot"
        role="slider"
        tabindex="0"
        aria-label="按左右方向键逐日查看门诊趋势"
        :aria-valuemin="1"
        :aria-valuemax="range"
        :aria-valuenow="Math.max(1, hover + 1)"
        :aria-valuetext="
          data[hover]
            ? data[hover]!.day + ' 本期挂号' + data[hover]!.arrived + ' 上期挂号' + data[hover]!.previous
            : '查看门诊趋势'
        "
        @pointermove="move"
        @pointerdown="move"
        @pointerleave="hover = -1"
        @focus="hover = Math.max(0, hover)"
        @blur="hover = -1"
        @keydown.right.prevent="hover = Math.min(range - 1, hover + 1)"
        @keydown.left.prevent="hover = Math.max(0, hover - 1)"
      >
        <div v-for="j in 5" :key="j" class="grid-line" :style="{ top: (j - 1) * 25 + '%' }">
          <span>{{ (5 - j) * step }}</span>
        </div>
        <svg viewBox="0 0 600 168" preserveAspectRatio="none" aria-hidden="true">
          <g v-for="l in keys" :key="l.key">
            <defs>
              <linearGradient :id="l.key" x1="0" y1="0" x2="0" y2="1">
                <stop :stop-color="l.color" stop-opacity=".18" />
                <stop offset="1" :stop-color="l.color" stop-opacity=".006" />
              </linearGradient>
            </defs>
            <path :d="path(l.key) + ' L600 168 H0Z'" :fill="'url(#' + l.key + ')'" />
            <path
              :d="path(l.key)"
              :stroke="l.color"
              :stroke-dasharray="l.key === 'previous' ? '5 5' : ''"
              stroke-width="2.4"
              fill="none"
              stroke-linecap="round"
              vector-effect="non-scaling-stroke"
            />
          </g>
        </svg>
        <div
          v-for="(p, i) in data"
          :key="p.day"
          class="point"
          :class="{ active: hover === i }"
          :style="{ left: point(i) / 6 + '%' }"
        >
          <span v-if="range < 14 || i % 2 === 1">{{ p.day.slice(5).replace('-', '/') }}</span>
          <i
            v-for="l in keys"
            v-show="hover === i || ((i === data.length - 1 || range === 7) && l.key === 'arrived')"
            :key="l.key"
            :style="{ top: y(p[l.key]) / 1.68 + '%', borderColor: l.color }"
          ></i>
          <div v-if="hover === i" class="charttip" :class="{ flip: i >= data.length / 2 }">
            <strong>{{ p.day }}</strong>
            <div v-for="l in keys" :key="l.key">
              {{ l.title }}<b>{{ p[l.key] }}</b>
            </div>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>
