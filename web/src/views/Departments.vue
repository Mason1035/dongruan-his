<script setup lang="ts">
import { computed, ref } from 'vue'
import { useHis } from '../store'
const h = useHis()
const palette = ['#069e8b', '#5693ef', '#79d5c3', '#ffb661', '#9290df', '#87bbd8']
const highlight = ref(-1)
const list = computed(() => {
  const items = h.visits.filter((v) => v.visitState !== 'CANCELLED')
  let offset = 0
  return h.departments
    .map((title) => ({
      title,
      count: items.filter((v) => h.doctor(v.doctorId)?.department === title).length,
    }))
    .sort((a, b) => b.count - a.count)
    .map((d, i) => {
      const pct = items.length ? (100 * d.count) / items.length : 0
      let res = { ...d, color: palette[i % palette.length], start: offset, pct }
      offset += pct
      return res
    })
})
const sum = computed(() => list.value.reduce((a, b) => a + b.count, 0))
</script>
<template>
  <section class="panel dept">
    <div class="panel-title">
      <h2>科室分布</h2>
      <span class="muted">按挂号人次</span>
    </div>
    <div class="dept-body">
      <div class="donut">
        <svg viewBox="0 0 100 100" aria-hidden="true">
          <circle v-if="!sum" cx="50" cy="50" r="40" fill="none" stroke="#edf3f4" stroke-width="12" />
          <circle
            v-for="(d, i) in list"
            :key="d.title"
            cx="50"
            cy="50"
            r="40"
            fill="none"
            pathLength="100"
            transform="rotate(-90 50 50)"
            :stroke="d.color"
            :stroke-width="highlight === i ? 16 : 12.5"
            :opacity="highlight < 0 || highlight === i ? 1 : 0.36"
            :stroke-dasharray="Math.max(0, d.pct - 0.65) + ' 100'"
            :stroke-dashoffset="-d.start"
            @pointerenter="highlight = i"
            @pointerleave="highlight = -1"
          />
        </svg>
        <div>
          <strong>{{ list[highlight]?.count ?? sum }}</strong
          ><span>{{ list[highlight]?.title || '总挂号人次' }}</span>
        </div>
      </div>
      <div class="depts">
        <RouterLink
          v-for="(d, i) in list"
          :key="d.title"
          :to="{ path: '/queue', query: { dept: d.title } }"
          @focus="highlight = i"
          @blur="highlight = -1"
          @pointerenter="highlight = i"
          @pointerleave="highlight = -1"
          ><i :style="{ background: d.color }"></i>{{ d.title }}<b>{{ d.count }}</b
          ><span>{{ d.pct.toFixed(1) }}%</span></RouterLink
        >
      </div>
    </div>
  </section>
</template>
