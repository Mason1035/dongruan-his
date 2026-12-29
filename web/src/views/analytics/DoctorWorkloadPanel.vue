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
const sortDirection = computed(() => sortDesc.value ? 'descending' : 'ascending')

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
  <section class="workload" aria-label="医生工作量明细">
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
            <th scope="col" class="num" :aria-sort="sortKey === 'visits' ? sortDirection : undefined">
              <button type="button" class="sort-btn" @click="toggleSort('visits')">
                门诊人次
                <span aria-hidden="true">{{ sortKey === 'visits' ? (sortDesc ? '↓' : '↑') : '' }}</span>
              </button>
            </th>
            <th scope="col" class="num" :aria-sort="sortKey === 'finishedVisits' ? sortDirection : undefined">
              <button type="button" class="sort-btn" @click="toggleSort('finishedVisits')">
                完诊率
                <span aria-hidden="true">{{
                  sortKey === 'finishedVisits' ? (sortDesc ? '↓' : '↑') : ''
                }}</span>
              </button>
            </th>
            <th scope="col" class="num" :aria-sort="sortKey === 'noShowVisits' ? sortDirection : undefined">
              <button type="button" class="sort-btn" @click="toggleSort('noShowVisits')">
                爽约
                <span aria-hidden="true">{{
                  sortKey === 'noShowVisits' ? (sortDesc ? '↓' : '↑') : ''
                }}</span>
              </button>
            </th>
            <th scope="col" class="num" :aria-sort="sortKey === 'avgWaitMinutes' ? sortDirection : undefined">
              <button type="button" class="sort-btn" @click="toggleSort('avgWaitMinutes')">
                平均候诊
                <span aria-hidden="true">{{
                  sortKey === 'avgWaitMinutes' ? (sortDesc ? '↓' : '↑') : ''
                }}</span>
              </button>
            </th>
            <th scope="col" class="num" :aria-sort="sortKey === 'netRevenueFen' ? sortDirection : undefined">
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
.workload { min-width: 0 }
.workload .sort-btn:focus-visible { outline-offset: -1px }
.table-wrap {
  overflow: auto;
  max-height: calc(39px + 6 * var(--rank-row));
  scrollbar-width: thin;
}
.workload-table { min-width: 400px; width: 100% }
.workload-table :is(th, td) {
  text-align: left;
  padding: 1px 4px;
  line-height: 1.2;
  height: var(--rank-row);
  border-bottom: 1px solid var(--line);
}
.workload-table th {
  position: sticky;
  top: 0;
  z-index: 2;
  height: 38px;
  background: var(--surface);
  font-weight: 600;
  padding-block: 4px;
}
.workload-table :is(th,td):first-child {
  position: sticky;
  left: 0;
  padding-left: 0;
  background: var(--surface);
  box-shadow: 1px 0 var(--line);
}
.workload-table th:first-child { z-index: 3 }
.workload-table :is(th,td):last-child { padding-right: 0 }
.workload-table td small { display: block; margin-left: 0; line-height: 1.2 }
@container ranking (max-width: 490px) {
  .workload-table :is(th,td) { font-size: 12px; padding-inline: 3px }
}
.workload-table .num { text-align: right; white-space: nowrap }
caption {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
}
.sort-btn {
  display: inline-flex;
  align-items: center;
  gap: 2px;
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
  display: block;
}
.doc-cell small {
  color: var(--night-subtle, #64748b);
  font-size: 12px;
}
.dept-cell {
  min-width: 4.7em;
  white-space: normal;
  overflow-wrap: break-word;
  line-height: 1.4;
  color: var(--night-copy, #334e60);
}
.ratio {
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
