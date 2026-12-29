<script setup lang="ts">
import { bars } from './scale'
import { computed, ref } from 'vue'
import DoctorWorkloadPanel from './DoctorWorkloadPanel.vue'
import type { DepartmentMetric, DoctorWorkload } from './types'
import { formatCount, formatFen, formatMinutes, formatRate } from './format'

type SortKey = 'visits' | 'netRevenueFen' | 'avgWaitMinutes'

const props = defineProps<{
  departments: DepartmentMetric[]
  doctors: DoctorWorkload[]
}>()

const showDoctors = ref(false)
const expanded = ref<DepartmentMetric['departmentId']>()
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
  if (sortBy.value === 'visits') return formatCount(d.visits)
  if (sortBy.value === 'netRevenueFen') return formatFen(d.netRevenueFen)
  return formatMinutes(d.avgWaitMinutes)
}

const barColor = computed(() =>
  sortBy.value === 'visits' ? 'var(--board-accent)' : sortBy.value === 'netRevenueFen' ? 'var(--night-copy-blue, #1d4ed8)' : 'var(--night-copy-amber, #b45309)',
)
</script>

<template>
  <section class="rank-panel" aria-label="科室与医生运营数据">
    <div class="rank-head">
      <div class="rank-tabs" role="group" aria-label="切换排名视图">
        <button type="button" :aria-pressed="!showDoctors" @click="showDoctors = false">科室排名</button>
        <button type="button" :aria-pressed="showDoctors" @click="showDoctors = true">医生工作量</button>
      </div>
      <select v-if="!showDoctors" v-model="sortBy" aria-label="切换科室排名维度">
        <option value="visits">按人次</option>
        <option value="netRevenueFen">按净收</option>
        <option value="avgWaitMinutes">按候诊</option>
      </select>
      <span v-else>{{ doctors.length }} 位医生</span>
    </div>

    <DoctorWorkloadPanel v-show="showDoctors" :doctors="doctors" />
    <template v-if="!showDoctors">
      <div v-if="!sorted.length" class="empty-state" role="status">暂无科室统计数据</div>
      <div v-else class="rank-scroll" role="region" aria-label="科室排名明细" tabindex="0">
        <table class="rank-table" aria-label="科室排名">
          <thead>
            <tr>
              <th scope="col">科室</th>
              <th scope="col" aria-sort="descending">{{ sortBy === 'visits' ? '门诊人次' : sortBy === 'netRevenueFen' ? '净收金额' : '平均候诊' }}</th>
              <th scope="col">到诊率</th>
              <th scope="col">{{ sortBy === 'avgWaitMinutes' ? '门诊人次' : '平均候诊' }}</th>
            </tr>
          </thead>
          <tbody>
            <template v-for="d in sorted" :key="d.departmentId">
              <tr>
                <th scope="row">
                  <button type="button" class="department" :aria-expanded="expanded === d.departmentId"
                    :title="d.departmentName + ' · 查看明细'"
                    @click="expanded = expanded === d.departmentId ? undefined : d.departmentId">
                    {{ d.departmentName }}<I :name="expanded === d.departmentId ? 'ChevronDown' : 'ChevronRight'" :size="13" />
                  </button>
                </th>
                <td class="metric-cell">
                  <div class="metric" :class="sortBy">
                    <span class="track" aria-hidden="true">
                      <i :style="{ left: chart.x(d[sortBy]) + '%', width: chart.width(d[sortBy]) + '%',
                        background: (d[sortBy] ?? 0) < 0 ? 'var(--red)' : barColor }"></i>
                      <i v-if="chart.zero > 0" class="origin" :style="{ left: chart.zero + '%' }"></i>
                    </span>
                    <strong>{{ primaryText(d) }}</strong>
                  </div>
                </td>
                <td>{{ formatRate(d.arrivedVisits, d.scheduledVisits) }}</td>
                <td>{{ sortBy === 'avgWaitMinutes' ? formatCount(d.visits) : formatMinutes(d.avgWaitMinutes) }}</td>
              </tr>
              <tr v-if="expanded === d.departmentId" class="rank-extra">
                <td colspan="4">
                  <div>
                    <span>爽约率 {{ formatRate(d.noShowVisits, d.scheduledVisits) }}</span>
                    <span v-if="sortBy !== 'netRevenueFen'">净收 {{ formatFen(d.netRevenueFen) }}</span>
                    <span v-else>门诊 {{ formatCount(d.visits) }} 人次</span>
                  </div>
                </td>
              </tr>
            </template>
          </tbody>
        </table>
      </div>
    </template>
  </section>
</template>

<style scoped>
.rank-panel {
  container: ranking / inline-size;
  --rank-row: clamp(42px, min(3.05vw, 4.85vh), 52px);
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.rank-head, .rank-tabs, .metric { display: flex; align-items: center }
.rank-head { justify-content: space-between; gap: 5px; flex-wrap: wrap }
.rank-tabs { gap: clamp(16px, 6cqi, 36px) }
.rank-tabs button {
  min-height: 38px;
  font-size: calc(var(--panel-title) - 2px);
  font-weight: 570;
  color: var(--text);
  border-bottom: 3px solid transparent;
}
.rank-tabs button[aria-pressed=true] {
  font-size: var(--panel-title);
  font-weight: 680;
  border-color: var(--board-accent);
  color: var(--board-title);
}
.rank-tabs button:hover, .department:hover, .department[aria-expanded=true] { color: var(--board-accent) }
.rank-head select {
  min-height: 32px;
  min-width: 5.6em;
  padding: 2px 6px;
  border: 1px solid var(--board-line);
  color: var(--ink);
  background: var(--well);
  font-size: calc(var(--panel-copy) - 1px);
  font-weight: 520;
  cursor: pointer;
  width: auto;
}
.empty-state { display: grid; place-items: center; flex: 1; min-height: 140px }
.rank-scroll { overflow: auto; max-height: calc(39px + 6 * var(--rank-row)); scrollbar-width: thin }
.rank-table :is(th,td) {
  font-size: clamp(13px, 3.1cqi, 17px);
  text-align: right;
  padding: 0 clamp(5px, 1.6cqi, 12px);
  color: var(--ink);
  background: transparent;
  border-bottom: 1px solid var(--line);
  height: var(--rank-row);
}
.rank-table th:first-child { text-align: left; padding-left: 0 }
.rank-table :is(td,th):last-child { padding-right: 0 }
.rank-table thead th {
  position: sticky;
  top: 0;
  z-index: 1;
  height: 38px;
  background: var(--surface);
  color: var(--text);
  font-size: clamp(13px, 2.9cqi, 16px);
  font-weight: 550;
  box-shadow: 0 1px var(--board-line);
}
.rank-table tbody tr:last-child > * { border-bottom: 0 }
.rank-table tbody tr:hover > :is(th,td) { background: var(--well) }
.department {
  text-align: left;
  gap: 2px;
  color: var(--board-title);
  min-height: calc(var(--rank-row) - 1px);
  font-weight: 650;
  max-width: 8em;
  white-space: normal;
  overflow-wrap: anywhere;
}
.department svg { color: var(--mid); flex: none }
.metric-cell { width: 43% }
.metric { gap: 10px; justify-content: flex-end }
.metric strong { font-weight: 680; color: var(--board-title) }
.visits strong { min-width: 4.5ch }
.avgWaitMinutes strong { min-width: 5.5em }
.netRevenueFen strong { min-width: 11ch }
.track {
  position: relative;
  flex: 1;
  height: 7px;
  background: var(--night-edge, #e9eef3);
  border-radius: 6px;
}
.track i { position: absolute; inset-block: 0; border-radius: inherit }
.track .origin { border-left: 1px solid var(--mid); inset-block: -2px }
.rank-extra td { padding: 8px; background: var(--well); font-size: 14px; white-space: normal }
.rank-extra div { display: flex; flex-wrap: wrap; gap: 4px 18px }
@container ranking (max-width: 414px) {
  .rank-tabs { gap: 15px }
  .rank-tabs button { font-size: 15px }
  .rank-tabs button[aria-pressed=true] { font-size: 16px }
  .rank-table :is(th,td) { font-size: 13px; padding-inline: 4px }
  .metric-cell { width: 35% }
  .metric { gap: 5px }
  .visits strong { min-width: 3.5ch }
  .netRevenueFen .track { display: none }
  .rank-head select { padding: 0 3px }
}
@container ranking (max-width: 349px) {
  .track { display: none }
  .metric-cell { width: auto }
  .metric strong { min-width: 0 }
  .rank-table :is(th,td) { font-size: 12px; padding-inline: 3px }
  .rank-tabs { gap: 10px }
  .rank-head select { font-size: 12px }
}
@media (max-width: 768px) {
  .rank-head select, .rank-tabs button { min-height: 44px }
  .rank-panel { --rank-row: 46px }
}
@media (min-width: 1000px) and (max-height: 960px) {
  .rank-panel { --rank-row: 4.5vh; gap: 8px }
}
@media (min-width: 1000px) and (max-height: 850px) {
  .rank-panel { --rank-row: clamp(34px, 5.6vh - 8px, 37px); gap: 5px }
}
</style>
