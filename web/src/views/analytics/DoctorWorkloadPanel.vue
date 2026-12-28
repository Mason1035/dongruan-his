<script setup lang="ts">
import { computed, ref } from 'vue'
import type { DoctorWorkload } from './types'
import { formatCount, formatFen, formatMinutes, formatRate } from './format'

type ColKey = 'visits' | 'finishedVisits' | 'noShowVisits' | 'avgWaitMinutes' | 'netRevenueFen'

const props = defineProps<{
  doctors: DoctorWorkload[]
}>()

const sortKey = ref<ColKey>('visits')
const sortDesc = ref(true)

function toggleSort(key: ColKey) {
  if (sortKey.value === key) {
    sortDesc.value = !sortDesc.value
  } else {
    sortKey.value = key
    sortDesc.value = true
  }
}

const rows = computed(() => {
  return [...props.doctors].sort((a, b) => {
    const va = a[sortKey.value] ?? -1
    const vb = b[sortKey.value] ?? -1
    return sortDesc.value ? vb - va : va - vb
  })
})
</script>

<template>
  <section class="panel-card" aria-labelledby="doc-heading">
    <div class="card-head">
      <div>
        <h3 id="doc-heading">医生工作量明细</h3>
        <p class="sub">点击表头切换升序/降序，窄屏可左右滑动查看完整列</p>
      </div>
      <span class="count-chip">{{ rows.length }} 位医生</span>
    </div>

    <div v-if="!rows.length" class="empty-state" role="status">
      暂无医生工作量记录
    </div>

    <div v-else class="table-wrap" tabindex="0" role="region" aria-label="医生工作量明细表">
      <table class="workload-table">
        <caption>医生接诊量、完诊率、爽约、候诊时长与净收</caption>
        <thead>
          <tr>
            <th scope="col">医生</th>
            <th scope="col">所属科室</th>
            <th scope="col" class="num">
              <button type="button" class="sort-btn" @click="toggleSort('visits')">
                门诊人次
                <span aria-hidden="true">{{ sortKey === 'visits' ? (sortDesc ? '↓' : '↑') : '' }}</span>
              </button>
            </th>
            <th scope="col" class="num">
              <button type="button" class="sort-btn" @click="toggleSort('finishedVisits')">
                完诊率
                <span aria-hidden="true">{{
                  sortKey === 'finishedVisits' ? (sortDesc ? '↓' : '↑') : ''
                }}</span>
              </button>
            </th>
            <th scope="col" class="num">
              <button type="button" class="sort-btn" @click="toggleSort('noShowVisits')">
                爽约
                <span aria-hidden="true">{{
                  sortKey === 'noShowVisits' ? (sortDesc ? '↓' : '↑') : ''
                }}</span>
              </button>
            </th>
            <th scope="col" class="num">
              <button type="button" class="sort-btn" @click="toggleSort('avgWaitMinutes')">
                平均候诊
                <span aria-hidden="true">{{
                  sortKey === 'avgWaitMinutes' ? (sortDesc ? '↓' : '↑') : ''
                }}</span>
              </button>
            </th>
            <th scope="col" class="num">
              <button type="button" class="sort-btn" @click="toggleSort('netRevenueFen')">
                关联净收
                <span aria-hidden="true">{{
                  sortKey === 'netRevenueFen' ? (sortDesc ? '↓' : '↑') : ''
                }}</span>
              </button>
            </th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="doc in rows" :key="doc.doctorId">
            <td class="doc-cell">
              <strong>{{ doc.doctorName }}</strong>
              <small v-if="doc.title">{{ doc.title }}</small>
            </td>
            <td class="dept-cell" :title="doc.departmentName">{{ doc.departmentName }}</td>
            <td class="num">{{ formatCount(doc.visits) }}</td>
            <td class="num">
              {{ formatRate(doc.finishedVisits, doc.scheduledVisits) }}
              <small class="ratio">{{ doc.finishedVisits }}/{{ doc.scheduledVisits }}</small>
            </td>
            <td class="num">{{ formatCount(doc.noShowVisits) }}</td>
            <td class="num">{{ formatMinutes(doc.avgWaitMinutes) }}</td>
            <td class="num strong">{{ formatFen(doc.netRevenueFen) }}</td>
          </tr>
        </tbody>
      </table>
    </div>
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
.count-chip {
  font-size: 12px;
  font-weight: 600;
  padding: 3px 10px;
  border-radius: 999px;
  background: var(--night-well, #eff6ff);
  color: var(--night-copy-blue, #1e40af);
}
.table-wrap {
  width: 100%;
  overflow-x: auto;
  border-radius: 10px;
  border: 1px solid var(--night-edge, #e6edf2);
}
.workload-table {
  width: 100%;
  min-width: 620px;
  border-collapse: collapse;
  font-size: 13.5px;
}
caption {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
}
th,
td {
  padding: 11px 12px;
  border-bottom: 1px solid var(--night-edge, #eef2f6);
  text-align: left;
  vertical-align: middle;
}
th {
  background: var(--night-well, #f5f8fb);
  color: var(--night-copy, #425a6e);
  font-weight: 600;
  font-size: 12.5px;
  white-space: nowrap;
}
.num {
  text-align: right;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.sort-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-weight: 600;
  color: inherit;
  min-height: 28px;
}
.sort-btn:hover {
  color: var(--night-copy-mint, #0f766e);
}
.doc-cell {
  white-space: nowrap;
}
.doc-cell strong {
  color: var(--night-title, #142d43);
  margin-right: 6px;
}
.doc-cell small {
  color: var(--night-subtle, #64748b);
  font-size: 12px;
}
.dept-cell {
  max-width: 240px;
  white-space: normal;
  overflow-wrap: break-word;
  line-height: 1.4;
  color: var(--night-copy, #334e60);
}
.ratio {
  display: block;
  font-size: 11px;
  color: var(--night-subtle, #64748b);
}
td.strong {
  font-weight: 640;
  color: var(--night-title, #0f2940);
}
tbody tr:last-child td {
  border-bottom: 0;
}
tbody tr:hover {
  background: var(--night-well, #f7fbfa);
}
.empty-state {
  min-height: 140px;
  display: grid;
  place-items: center;
  color: var(--night-subtle, #64748b);
  background: var(--night-well, #f8fafc);
  border-radius: 12px;
  font-size: 14px;
}
</style>
