<script setup lang="ts">
import { bars } from './scale'
import { computed, ref } from 'vue'
import type { DepartmentMetric } from './types'
import { formatCount, formatFen, formatMinutes, formatRate } from './format'

type SortKey = 'visits' | 'netRevenueFen' | 'avgWaitMinutes'

const props = defineProps<{
  departments: DepartmentMetric[]
}>()

const sortBy = ref<SortKey>('visits')

const sorted = computed(() => {
  return [...props.departments].sort((a, b) => {
    const va = a[sortBy.value] ?? -1
    const vb = b[sortBy.value] ?? -1
    return vb - va
  })
})

const chart = computed(() => bars(sorted.value.map(d => d[sortBy.value])))

function primaryText(d: DepartmentMetric): string {
  if (sortBy.value === 'visits') return `${formatCount(d.visits)} 人次`
  if (sortBy.value === 'netRevenueFen') return formatFen(d.netRevenueFen)
  return formatMinutes(d.avgWaitMinutes)
}

const barColor = computed(() =>
  sortBy.value === 'visits' ? '#0f766e' : sortBy.value === 'netRevenueFen' ? '#1d4ed8' : '#b45309',
)
</script>

<template>
  <section class="panel-card" aria-labelledby="dept-heading">
    <div class="card-head">
      <div>
        <h3 id="dept-heading">科室排名与效率</h3>
        <p class="sub">分母为零时到诊率与爽约率显示「—」</p>
      </div>
      <div class="sort-group" role="group" aria-label="切换科室排名维度">
        <button
          type="button"
          :aria-pressed="sortBy === 'visits'"
          :class="{ on: sortBy === 'visits' }"
          @click="sortBy = 'visits'"
        >
          按人次
        </button>
        <button
          type="button"
          :aria-pressed="sortBy === 'netRevenueFen'"
          :class="{ on: sortBy === 'netRevenueFen' }"
          @click="sortBy = 'netRevenueFen'"
        >
          按净收
        </button>
        <button
          type="button"
          :aria-pressed="sortBy === 'avgWaitMinutes'"
          :class="{ on: sortBy === 'avgWaitMinutes' }"
          @click="sortBy = 'avgWaitMinutes'"
        >
          按候诊
        </button>
      </div>
    </div>

    <div v-if="!sorted.length" class="empty-state" role="status">
      暂无科室统计数据
    </div>

    <ol v-else class="rank-list">
      <li v-for="(d, idx) in sorted" :key="d.departmentId" class="rank-row">
        <div class="rank-top">
          <span class="rank-num" :class="{ top: idx < 3 }">{{ idx + 1 }}</span>
          <span class="dept-name" :title="d.departmentName">{{ d.departmentName }}</span>
          <strong class="dept-val">{{ primaryText(d) }}</strong>
        </div>

        <svg class="bar-svg" viewBox="0 0 100 8" preserveAspectRatio="none" aria-hidden="true">
          <rect x="0" y="1" width="100" height="6" rx="3" fill="#e8eff3" />
          <rect :x="chart.x(d[sortBy])" y="1" :width="chart.width(d[sortBy])" height="6" rx="1" :fill="(d[sortBy] ?? 0) < 0 ? '#c55838' : barColor" />
          <path v-if="chart.zero > 0" :d="'M'+chart.zero+' 0v8'" stroke="#657b84" stroke-width=".45" />
        </svg>

        <div class="rank-meta">
          <span>到诊 {{ formatRate(d.arrivedVisits, d.scheduledVisits) }}</span>
          <span>爽约 {{ formatRate(d.noShowVisits, d.scheduledVisits) }}</span>
          <span>候诊 {{ formatMinutes(d.avgWaitMinutes) }}</span>
          <span>净收 {{ formatFen(d.netRevenueFen) }}</span>
        </div>
      </li>
    </ol>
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
  gap: 10px;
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
.sort-group {
  display: inline-flex;
  background: var(--night-tint-blue, #f1f5f9);
  border-radius: 9px;
  padding: 3px;
  gap: 2px;
}
.sort-group button {
  min-height: 30px;
  padding: 0 10px;
  border-radius: 7px;
  font-size: 12.5px;
  color: var(--night-copy, #475569);
  white-space: nowrap;
}
.sort-group button.on {
  background: var(--night-surface, #ffffff);
  color: var(--night-copy-mint, #0f766e);
  font-weight: 640;
  box-shadow: 0 1px 2px #0f172a18;
}
.rank-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 12px;
}
.rank-row {
  display: grid;
  gap: 6px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--night-edge, #eef2f6);
}
.rank-row:last-child {
  border-bottom: 0;
  padding-bottom: 0;
}
.rank-top {
  display: flex;
  align-items: flex-start;
  gap: 9px;
  min-width: 0;
}
.rank-num {
  flex: none;
  width: 22px;
  height: 22px;
  display: grid;
  place-items: center;
  border-radius: 6px;
  font-size: 12px;
  font-weight: 700;
  background: var(--night-tint-blue, #f1f5f9);
  color: var(--night-copy, #475569);
  font-variant-numeric: tabular-nums;
}
.rank-num.top {
  background: #0f766e;
  color: #ffffff;
}
.dept-name {
  flex: 1;
  min-width: 0;
  font-weight: 580;
  color: var(--night-title, #163042);
  overflow-wrap: break-word;
  line-height: 1.4;
}
.dept-val {
  flex: none;
  white-space: nowrap;
  font-size: 14px;
  color: var(--night-title, #0f2940);
  font-variant-numeric: tabular-nums;
}
.bar-svg {
  width: 100%;
  height: 8px;
  display: block;
}
.rank-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 14px;
  font-size: 12px;
  color: var(--night-copy, #5b7080);
  font-variant-numeric: tabular-nums;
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
</style>
