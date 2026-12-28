<script setup lang="ts">
import { computed, ref, watch, onMounted, onBeforeUnmount } from 'vue'
import { api } from '../api'
import { useHis } from '../store'
import type { Doctor } from '../types'
import { money } from '../utils'
type Workday = { day: string; doctors: Doctor[] }
const h = useHis()
const week = ref<Workday[]>([])
const dept = ref(''),
  query = ref(''),
  loading = ref(false),
  message = ref('')
const options = computed(() => Array.from(new Set(h.board.doctors.map((d) => d.department))))
const calendar = computed(() =>
  week.value.map((d) => ({ ...d, byId: new Map(d.doctors.map((doc) => [doc.id, doc])) })),
)
const rows = computed(() =>
  h.board.doctors
    .filter(
      (d) =>
        (!dept.value || dept.value === d.department) &&
        [d.name, d.department, d.room].join(' ').includes(query.value.trim()),
    )
    .map((doc) => ({
      ...doc,
      days: calendar.value.map((day) => {
        const d = day.byId.get(doc.id)
        return { day: day.day, qty: d?.remaining || 0, quota: d?.temporaryClosure ? 0 : d?.quota || 0 }
      }),
    })),
)
let seq = 0,
  timer = 0
async function refresh() {
  const now = ++seq
  loading.value = true
  try {
    const data = await api<Workday[]>('/doctors/week')
    if (now === seq) {
      week.value = data
      message.value = ''
    }
  } catch (e) {
    if (now === seq) message.value = e instanceof Error ? e.message : '无法获取排班，请重试'
  } finally {
    if (now === seq) loading.value = false
  }
}
watch(() => h.paymentRevision, refresh)
onMounted(() => {
  refresh()
  timer = window.setInterval(() => {
    if (!document.hidden && !loading.value && !h.checkout) refresh()
  }, 12000)
})
onBeforeUnmount(() => {
  seq++
  clearInterval(timer)
})
function weekday(day: string) {
  if (day === h.today) return '今天'
  return '周' + '日一二三四五六'[new Date(day + 'T12:00').getDay()]
}
</script>
<template>
  <div class="toolbar">
    <label class="finder"
      ><I name="Search" :size="17" /><input
        v-model.trim="query"
        placeholder="搜索医生、科室或诊室"
        type="search"
        aria-label="搜索出诊医生"
    /></label>
    <select v-model="dept" aria-label="按科室筛选">
      <option value="">全部科室</option>
      <option v-for="name in options" :key="name">{{ name }}</option>
    </select>
    <span class="muted">{{ h.can('REG') ? '点选余号可直接挂号' : '表中数字为可预约余号' }}</span>
    <button class="icon-btn last" aria-label="刷新七日号源" :disabled="loading" @click="refresh">
      <I name="RefreshCw" :size="16" />
    </button>
  </div>
  <p v-if="message" class="warning" role="alert">{{ message }}</p>
  <div v-if="week.length" class="scroll">
    <table class="week">
      <thead>
        <tr>
          <th>科室 / 医生</th>
          <th v-for="d in week" :key="d.day" :class="{ today: d.day === h.today }">
            {{ weekday(d.day) }}<b>{{ d.day.slice(5).replace('-', '/') }}</b>
          </th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="doc in rows" :key="doc.id">
          <td>
            <b>{{ doc.name }}</b
            >　{{ doc.department }}<small>{{ doc.room }} · {{ money(doc.fee) }}</small>
          </td>
          <td v-for="d in doc.days" :key="d.day" :class="{ today: d.day === h.today }">
            <button
              class="slot"
              :class="{ few: d.qty <= 5, none: !d.qty }"
              :title="doc.name + '　' + d.day + '　剩余 ' + d.qty + ' / ' + d.quota"
              :aria-label="doc.name + ' ' + d.day + ' 余号 ' + d.qty"
              :disabled="!h.can('REG') || !d.qty || !!message"
              @click="h.openRegistration(doc.id, d.day)"
            >
              {{ d.qty ? '余 ' + d.qty : d.quota ? '已满' : '停诊' }}
            </button>
          </td>
        </tr>
      </tbody>
    </table>
  </div>
  <p class="empty" v-if="!week.length && !message">正在查询排班…</p>
  <p class="empty" v-else-if="!rows.length">没有匹配的出诊医生</p>
  <div class="legend">
    <i />余号充足<i />余号 1 至 5 个<i />已满或停诊<span class="last">可预约今天起七天内的号源</span>
  </div>
</template>
<style scoped>
.week th:not(:first-child),
.week td:not(:first-child) {
  text-align: center;
  padding: 9px 7px;
}
.week th:not(:first-child) b {
  display: block;
  margin-top: 3px;
}
.week .today {
  background: var(--night-well, #f3fbf9);
  color: var(--teal-dark);
}
.week tr > :first-child {
  position: sticky;
  left: 0;
  background: var(--night-surface, white);
  z-index: 1;
  border-right: 1px solid var(--hair);
  min-width: 165px;
  width: 20%;
}
.week tr > th:first-child {
  background: var(--night-well, #f7f9fb);
}
.week td:first-child {
  padding-block: 8px;
}
.week td small {
  display: block;
  margin-top: 3px;
}
.slot {
  color: var(--teal-dark);
  background: var(--night-tint-mint, #e4f6ef);
  min-width: 72px;
  width: 90%;
  min-height: 36px;
  border: 1px solid transparent;
  border-radius: 8px;
  font-size: 13px;
  font-weight: 560;
  font-variant-numeric: tabular-nums;
  opacity: 1;
}
.slot:not(:disabled):hover {
  border-color: var(--teal);
}
.slot.few {
  background: var(--night-tint-amber, #fff1dc);
  color: var(--night-copy-amber, #9c5804);
}
.slot.none {
  background: var(--night-tint-blue, #f0f3f6);
  color: var(--light);
  font-weight: 450;
}
.legend {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  padding: 18px 22px;
  color: var(--mid);
  font-size: 12px;
}
.legend i {
  height: 10px;
  width: 10px;
  border-radius: 3px;
  background: var(--night-tint-mint, #97d9bd);
}
.legend i:nth-child(2) {
  background: var(--night-tint-amber, #f5c16f);
  margin-left: 8px;
}
.legend i:nth-child(3) {
  background: var(--night-tint-blue, #dfe6ec);
  margin-left: 8px;
}
@media (max-width: 600px) {
  .week tr > :first-child {
    padding-left: 13px;
    padding-right: 10px;
    min-width: 120px;
    font-size: 12px;
  }
  .week .slot {
    min-width: 58px;
  }
  .legend .last {
    margin: 0;
    flex-basis: 100%;
  }
}
</style>
