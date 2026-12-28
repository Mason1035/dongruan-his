<script setup lang="ts">
import { useGrid } from '../desk/grid'
import GridPick from '../desk/GridPick.vue'
import GridHead from '../desk/GridHead.vue'
import GridTools from '../desk/GridTools.vue'

import { computed, ref, watch, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { useHis } from '../store'
import { states, ticket, time, vid, matches } from '../utils'
import { slotText } from '../appointments'
import type { Visit } from '../types'
const props = defineProps<{ compact?: boolean; searchOnly?: boolean; choose?: (visit: Visit) => void }>()
const route = useRoute(),
  h = useHis()
const filter = ref('all'),
  q = ref(''),
  dept = ref(props.compact || props.searchOnly ? '' : String(route.query.dept || '')),
  doctor = ref(0),
  page = ref(1)
const input = ref<HTMLInputElement>()
onMounted(() => {
  if (props.searchOnly) setTimeout(() => input.value?.focus(), 200)
})
const source = computed(() =>
  h.visits.filter(
    (v) =>
      (!dept.value || h.doctor(v.doctorId)?.department === dept.value) &&
      (!doctor.value || v.doctorId === doctor.value) &&
      matches(v, q.value),
  ),
)
function keep(v: Visit, f: string) {
  if (f === 'active') return !['FINISHED', 'CANCELLED', 'BOOKED', 'NO_SHOW', 'EXPIRED'].includes(v.visitState)
  return f === 'all' || v.visitState === f
}
const tabs = computed(() =>
  Object.entries({ all: '全部', active: '在诊队列', ...states }).map(([key, label]) => ({
    key,
    label,
    count: source.value.filter((v) => keep(v, key)).length,
  })),
)
const matching = computed(() => {
  const r = source.value.filter((v) => keep(v, filter.value))
  return filter.value === 'WAITING' ? r.sort((a, b) => a.queueRank - b.queueRank) : r
})
const { rows: rows,grid,sort,descending,only,picked,visible }=useGrid('Queue-'+h.role,matching,{
  ticket: {label:'候诊号', value:v=>v.queueNo},
  name: {label:'患者姓名', value:v=>v.realName},
  id: {label:'就诊号', value:v=>v.id},
  dept: {label:'就诊科室', value:v=>h.doctor(v.doctorId)?.department, optional:true},
  doctor: {label:'接诊医生', value:v=>h.doctor(v.doctorId)?.name, optional:true},
  slot: {label:'就诊时段 / 挂号时间', value:v=>v.slotCode || v.arrivedAt, optional:true},
  state: {label:'状态', value:v=>states[v.visitState]}
},()=>[q.value,dept.value,doctor.value,filter.value,h.day])
watch(()=>route.query.dept, next=>{
  if (full && route.params.page==='queue' && next) {dept.value=String(next);doctor.value=0; q.value=''; filter.value='all'}
})
const full=!props.compact && !props.searchOnly
const size = props.compact ? 6 : props.searchOnly ? 6 : 12
const current=computed(()=>rows.value.slice((page.value-1)*size,page.value*size))
const max = computed(() => Math.max(1, Math.ceil(rows.value.length / size)))
watch([filter,q,dept,doctor,sort,descending,only,()=>h.day], () => (page.value = 1))
watch(max, (n) => (page.value = Math.min(page.value, n)))
function open(v: Visit) {
  if (props.choose) return props.choose(v)
  h.show = ''
  h.view(v.id)
}
</script>
<template>
  <section :class="{ panel: !searchOnly, 'quick-queue': compact }" class="queue">
    <div v-if="compact" class="panel-title">
      <h2>门诊队列</h2>
      <span v-if="h.day === h.today && !h.offline" class="live"><i></i>实时</span>
      <RouterLink class="all" to="/queue">查看全部<I name="ChevronRight" :size="15" /></RouterLink>
    </div>
    <div v-else class="toolbar">
      <label class="finder"
        ><I name="Search" :size="17" /><input
          v-model="q"
          ref="input"
          type="search"
          aria-label="搜索当日患者"
          placeholder="姓名、候诊号、就诊号或卡号"
      /></label>
      <select
        v-if="!searchOnly && h.role !== 'DOCTOR'"
        v-model="dept"
        aria-label="选择科室"
        @change="doctor = 0"
      >
        <option value="">全部科室</option>
        <option v-for="d in h.departments" :key="d">{{ d }}</option>
      </select>
      <select v-if="!searchOnly && h.role !== 'DOCTOR'" v-model.number="doctor" aria-label="选择医生">
        <option :value="0">全部医生</option>
        <option
          v-for="d in h.board.doctors.filter((d) => !dept || d.department === dept)"
          :value="d.id"
          :key="d.id"
        >
          {{ d.name }}
        </option>
      </select>
      <span v-else class="muted">{{ h.day }} · {{ rows.length }} 条记录</span>
      <button v-if="!searchOnly && (dept||doctor||q||filter!=='all')" type="button" class="link" @click="dept=q='';doctor=0;filter='all'">清除筛选</button>
      <GridTools v-if="full" :grid="grid"><span>候诊 {{picked.filter(v=>v.visitState==='WAITING').length}} 人 · 接诊中 {{picked.filter(v=>v.visitState==='IN_VISIT').length}} 人</span></GridTools>
      <button v-if="!searchOnly" class="icon-btn last" title="刷新队列" @click="h.pickDay(h.day)">
        <I name="RefreshCw" :size="16" />
      </button>
    </div>
    <div class="tabs" v-if="!compact && !searchOnly">
      <button
        v-for="tab in tabs"
        :key="tab.key"
        :class="{ on: tab.key === filter }"
        :aria-pressed="tab.key===filter" @click="filter = tab.key"
      >
        {{ tab.label }}<small>{{ tab.count }}</small>
      </button>
    </div>
    <div class="scroll" role="region" tabindex="0" aria-label="就诊记录列表">
      <table :class="{tight:!full,'grid-data':full,'grid-fixed':full && grid.fixed}">
        <thead>
          <tr>
            <GridHead :grid="grid" field="ticket" label="候诊号" :page="current" :plain="!full"/>
            <GridHead :grid="grid" field="name" label="患者姓名" :plain="!full"/>
            <GridHead v-if="!compact && !searchOnly" :grid="grid" field="id" label="就诊号" :plain="!full"/>
            <GridHead :grid="grid" field="dept" label="就诊科室" :plain="!full"/>
            <GridHead v-if="!searchOnly" :grid="grid" field="doctor" label="接诊医生" :plain="!full"/>
            <GridHead :grid="grid" field="slot" label="就诊时段 / 挂号时间" :plain="!full"/>
            <GridHead :grid="grid" field="state" label="状态" :plain="!full"/>
            <th class="end">操作</th>
          </tr>
        </thead>
        <tbody>
          <tr
            v-for="v in current"
            :key="v.id"
            @click="open(v)"
            class="hot"
          >
            <td class="ticket"><GridPick v-if="full" :grid="grid" :id="v.id" :label="v.realName+vid(v.id)"/>{{ ticket(v.queueNo) }}</td>
            <td>
              <b>{{ v.realName }}</b
              ><small v-if="!compact && !searchOnly"> {{ v.gender }} · {{ v.age }} 岁</small>
            </td>
            <td v-if="!compact && !searchOnly" class="muted">{{ vid(v.id) }}</td>
            <td v-if="!full || visible('dept')">{{ h.doctor(v.doctorId)?.department }}</td>
            <td v-if="!searchOnly && (!full || visible('doctor'))">{{ h.doctor(v.doctorId)?.name }}</td>
            <td v-if="!full || visible('slot')" class="numeric">
              <b v-if="v.slotCode">{{ slotText(v.slotCode) }}</b>
              <br v-if="v.slotCode" />
              {{ v.arrivedAt.slice(0, 10) === h.day ? '' : v.arrivedAt.slice(5, 10) + ' '
              }}{{ time(v.arrivedAt) }}
            </td>
            <td>
              <span class="tag" :class="v.visitState">{{ states[v.visitState] }}</span>
            </td>
            <td class="end">
              <div class="actions" @click.stop>
                <button
                  v-if="
                    !compact &&
                    !searchOnly &&
                    h.can('REG') &&
                    v.visitState === 'BOOKED' &&
                    (v.arrivalStatus === 'OPEN' || v.arrivalStatus === 'LATE')
                  "
                  class="link"
                  :disabled="h.busy || h.offline"
                  @click="h.checkIn(v)"
                >
                  {{ v.arrivalStatus === 'LATE' ? '补报到' : '报到' }}
                </button>
                <template v-if="!compact && !searchOnly && h.can('DOCTOR') && h.day === h.today">
                  <template v-if="['WAITING', 'CALLED'].includes(v.visitState)">
                    <button v-if="h.day === h.today" class="link" @click="h.transition(v, 'call')">
                      {{ v.visitState === 'WAITING' ? '叫号' : '重呼' }}
                    </button>
                    <button v-if="v.visitState === 'CALLED'" class="link" @click="h.transition(v, 'skip')">
                      过号
                    </button>
                    <button class="link" @click="h.transition(v, 'start')">接诊</button>
                  </template>
                </template>
                <button class="link" @click="open(v)">
                  {{ props.choose ? '选中跟踪' : '详情' }}<I v-if="compact" name="ChevronRight" :size="13" />
                </button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <div class="empty" v-if="!rows.length"><I name="Inbox" :size="30" />没有匹配的就诊记录</div>
    <div class="pager" v-if="!compact && rows.length">
      <span>共 {{ rows.length }} 人</span
      ><button class="icon-btn" :disabled="page === 1" @click="page--" aria-label="上一页">
        <I name="ChevronLeft" /></button
      >{{ page }} / {{ max
      }}<button class="icon-btn" :disabled="page >= max" @click="page++" aria-label="下一页">
        <I name="ChevronRight" />
      </button>
    </div>
  </section>
</template>
