<script setup lang="ts">
import EditorDialog from '../desk/EditorDialog.vue'
import { computed, ref, watch } from 'vue'
import WeekSchedule from './WeekSchedule.vue'
import { useHis } from '../store'
import { money, confirm } from '../utils'
import { ElDialog } from 'element-plus'
import type { Doctor } from '../types'
const h = useHis(),
  edit = ref<Doctor>(),
  quota = ref(0)
const clinic = ref<Doctor>(), substitute = ref(0), reason = ref('')
const peers = computed(()=>h.board.doctors.filter(d=> d.id!==clinic.value?.id && d.department===clinic.value?.department && !d.temporaryClosure && d.quota>0))
function manageClinic(d: Doctor) {
  reason.value = ''
  substitute.value = 0
  clinic.value = d
}
async function changeClinic(){
  const d=clinic.value
  if (!d || h.busy) return
  const off=!d.temporaryClosure
  if (off && !reason.value.trim()) return
  const command = {day:h.day,doctorId:d.id,reason:reason.value,substituteId:substitute.value||null,revision:d.closureRevision||0,suspended:off}
  if (!(await confirm(h.day+' · '+d.name+'医生'+(off?'停诊。未接诊患者将收到改约或退款通知，候补同时结束。':'恢复出诊，患者可按预约报到。'),off?'确认临时停诊':'确认复诊安排',off?'停诊并通知':'恢复出诊'))) return
  if(await h.act('/appointments/closure',command,off?'已停诊并通知受影响患者':'已恢复出诊','PUT'))
    clinic.value=undefined
}
const weekly = ref(false)
const split = ref(false),
  morning = ref(0),
  afternoon = ref(0)
const total = computed(() => (split.value ? morning.value + afternoon.value : quota.value))
const pmBooked = computed(() => (edit.value ? edit.value.booked - edit.value.morningBooked : 0))
const valid = computed(
  () =>
    !!edit.value &&
    Number.isInteger(total.value) &&
    total.value <= 150 &&
    total.value >= edit.value.booked &&
    (!split.value ||
      (Number.isInteger(morning.value) &&
        Number.isInteger(afternoon.value) &&
        morning.value >= edit.value.morningBooked &&
        afternoon.value >= pmBooked.value)),
)
const stale = computed(
  () =>
    edit.value &&
    edit.value.scheduleRevision !== h.board.doctors.find((d) => d.id === edit.value?.id)?.scheduleRevision,
)
function divide() {
  if (!split.value) {
    const am = Math.min(
      total.value - pmBooked.value,
      Math.max(edit.value?.morningBooked || 0, Math.ceil(total.value / 2)),
    )
    morning.value = am
    afternoon.value = total.value - am
  } else quota.value = total.value
  split.value = !split.value
}

watch(
  () => h.day,
  () => {
    weekly.value = false
    clinic.value = undefined
    edit.value = undefined
  },
)
function book(d: Doctor) {
  h.openRegistration(d.id, h.day)
}
async function save() {
  if (!valid.value || !edit.value || stale.value || h.busy) return
  if (
    await h.act(
      '/schedule',
      {
        id: edit.value.id,
        day: h.day,
        quota: total.value,
        morningQuota: split.value ? morning.value : null,
        previousRevision: edit.value.scheduleRevision,
      },
      '号源已更新',
      'PUT',
    )
  )
    edit.value = undefined
}
function selectDoctor(d: Doctor) {
  edit.value = d
  quota.value = d.quota
  split.value = d.morningQuota != null
  morning.value = d.morningQuota ?? 0
  afternoon.value = d.quota - morning.value
}
</script>
<template>
  <section class="panel" :class="{ 'manage-shifts': h.can('MANAGER') }">
    <div class="tabs">
      <button :class="{ on: !weekly }" :aria-pressed="!weekly" @click="weekly = false">当日号源</button>
      <button :class="{ on: weekly }" :aria-pressed="weekly" @click="weekly = true">七日号源</button>
      <span v-if="!weekly" class="last muted schedule-info">共 {{ h.available.length }} 位医生可挂号</span>
    </div>
    <ElDialog v-if="clinic" append-to-body :model-value="true" :width="450" :title="clinic.temporaryClosure?'恢复出诊':'临时停诊'" @close="clinic=undefined">
      <div class="form">
        <h3>{{clinic.department}} · {{clinic.name}}　{{h.day}}</h3>
        <template v-if="!clinic.temporaryClosure">
          <p>原排班保留。未接诊患者可改约或全额退号，已报到者需重新报到。停诊当日结束后仍未处理的预约将自动退款。已经接诊的就诊不受影响。</p>
          <label>停诊原因（仅内部留存）<input v-model.trim="reason" maxlength="80" placeholder="请填写排班调整原因"/></label>
          <label>推荐同科替诊医生<select v-model.number="substitute"><option :value="0">由患者自行选择</option>
            <option v-for="p in peers" :key="p.id" :value="p.id">{{p.name}} · {{money(p.fee)}} · 余 {{p.remaining}} 号</option>
          </select></label>
        </template>
        <p v-else>恢复原排班，保留此号的患者将收到恢复出诊通知。已取消的预约和候补不会自动恢复。</p>
      </div>
      <template #footer>
        <button class="secondary" @click="clinic=undefined">返回</button>
        <button class="primary" :disabled="h.busy || (!clinic.temporaryClosure && !reason)" @click="changeClinic">{{clinic.temporaryClosure?'恢复出诊':'停诊并通知'}}</button>
      </template>
    </ElDialog>
    <WeekSchedule v-if="weekly" />
    <div v-else class="scroll" tabindex="0" role="region" aria-label="当日号源排班列表">
      <table class="staff-table staff-schedule">
        <thead>
          <tr>
            <th>科室</th>
            <th>医生</th>
            <th>诊室</th>
            <th>挂号费</th>
            <th>已挂 / 限额</th>
            <th>剩余</th>
            <th class="end">操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="d in h.board.doctors" :key="d.id" class="staff-card">
            <td data-label="科室">{{ d.department }}</td>
            <td class="cell-head">
              <b>{{ d.name }}</b
              ><small>{{ d.title }}</small>
            </td>
            <td data-label="诊室">{{ d.room }}</td>
            <td class="cell-amount" data-label="挂号费">{{ money(d.fee) }}</td>
            <td class="cell-full" data-label="已挂 / 限额">
              {{ d.booked }} / {{ d.quota
              }}<progress :max="Math.max(1, d.quota)" :value="d.booked"></progress>
            </td>
            <td class="cell-status">
              {{ d.temporaryClosure ? '临时停诊' : d.quota === 0 ? '停诊' : h.day < h.today ? '已结束' : '余 ' + d.remaining }}
              <small v-if="d.reserved">候补保留 {{ d.reserved }} 号</small>
              <small v-if="d.morningQuota != null && d.quota"
                >上午 {{ d.morningBooked }}/{{ d.morningQuota }} · 下午 {{ d.booked - d.morningBooked }}/{{
                  d.quota - d.morningQuota
                }}</small
              >
            </td>
            <td class="cell-actions">
              <div class="actions">
                <button
                  class="link"
                  v-if="h.can('MANAGER')"
                  :disabled="h.day < h.today || h.restricted('SCHEDULE')"
                  @click="selectDoctor(d)"
                >
                  调整限额</button
                ><button v-if="h.can('MANAGER')" class="link" :class="{danger:!d.temporaryClosure}" :disabled="h.restricted('CLOSURE') || h.day<h.today || (!d.quota && !d.temporaryClosure)" @click="manageClinic(d)">
                  {{ d.temporaryClosure ? '恢复出诊' : '临时停诊' }}</button
                ><button
                  v-if="h.can('REG')"
                  class="link"
                  :disabled="!d.remaining || h.day < h.today"
                  @click="book(d)"
                >
                  挂号</button
                ><RouterLink
                  v-if="h.can('REG', 'DOCTOR')"
                  class="link"
                  :to="{ path: '/queue', query: { dept: d.department } }"
                  >科室队列</RouterLink
                >
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
  <EditorDialog scope="schedule" :saving="h.busy" v-slot="{ edited }" :model-value="!!edit" title="调整出诊限额" width="410" @close="edit = undefined">
    <form class="form" @submit.prevent="save">
      <p>{{ h.day }} · {{ edit?.department }} {{ edit?.name }}</p>
      <div class="switchbar" aria-label="限额方式">
        <button type="button" :class="{ picked: !split }" :aria-pressed="!split" @click="split && (divide(), edited())">
          全天共享
        </button>
        <button type="button" :class="{ picked: split }" :aria-pressed="split" @click="!split && (divide(), edited())">
          上下午分开
        </button>
      </div>
      <template v-if="split">
        <label
          >上午限额（已挂 {{ edit?.morningBooked }}）<input
            type="number"
            inputmode="numeric"
            required
            v-model.number="morning"
            :min="edit?.morningBooked"
            max="150"
            aria-label="上午限额"
        /></label>
        <label
          >下午限额（已挂 {{ pmBooked }}）<input
            type="number"
            inputmode="numeric"
            required
            v-model.number="afternoon"
            :min="pmBooked"
            max="150"
            aria-label="下午限额"
        /></label>
        <p class="hint">全天共 {{ total }} 号，按半小时分配。某半天设为 0 即停诊，该半天不再提供现场号。</p>
      </template>
      <label v-else
        >当日限额<input v-model.number="quota" type="number" :min="edit?.booked" :max="150" required
      /></label>
      <p v-if="!split" class="hint">已挂 {{ edit?.booked }} 人。未挂号时可设为 0 暂停出诊。</p>
      <p class="hint" v-if="edit && edit.booked > 0 && valid && total < edit.quota">调低限额后，已挂号的时段保留原预约。退号后若该时段仍满，候补会继续等待。</p>
      <p class="warn" role="alert" v-if="stale">排班已更改，请关闭后重新核对。</p>
      <p class="warn" role="alert" v-else-if="!valid">限额须覆盖已挂人数，全天最多 150 号。</p>
      <button class="primary" :disabled="h.busy || !valid || !!stale || h.restricted('SCHEDULE')">保存限额</button>
    </form>
  </EditorDialog>
</template>

<style scoped>
@media (max-width: 850px) {
  .manage-shifts .staff-schedule {
    width: 100%;
    display: block;
    min-width: 0;
    white-space: normal;
  }
  .manage-shifts .staff-schedule thead {
    position: absolute;
    width: 1px;
    height: 1px;
    overflow: hidden;
    clip-path: inset(50%);
  }
  .manage-shifts .staff-schedule tbody {
    display: block;
  }
  .manage-shifts .staff-card {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    align-items: center;
    gap: 10px 8px;
    padding: 16px;
    border-bottom: 1px solid var(--line);
  }
  .manage-shifts .staff-card:last-child {
    border-bottom: 0;
  }
  .manage-shifts .staff-card td {
    display: block;
    padding: 0;
    min-width: 0;
    border: 0;
    margin: 0;
    height: auto;
    white-space: normal;
    overflow-wrap: anywhere;
    text-align: left;
  }
  .manage-shifts .staff-card .cell-head {
    grid-row: 1;
    grid-column: 1;
    font-size: 16px;
  }
  .manage-shifts .staff-card .cell-head small {
    display: inline;
    margin-left: 8px;
  }
  .manage-shifts .staff-card .cell-status {
    grid-column: 2;
    grid-row: 1;
    color: var(--teal-dark);
    font-weight: 650;
  }
  .manage-shifts .staff-card .cell-status small {
    font-weight: 400;
    display: block;
  }
  .manage-shifts .staff-card td:nth-child(3),
  .manage-shifts .staff-card .cell-status {
    text-align: right;
  }
  .manage-shifts .staff-card td:nth-child(3) {
    grid-column: 2;
    grid-row: 2;
  }
  .manage-shifts .staff-card .cell-amount::before {
    content: '挂号费  ';
    color: var(--mid);
  }
  .manage-shifts .staff-card .cell-full {
    grid-column: 1/-1;
  }
  .manage-shifts .staff-card .cell-full::before {
    content: '已挂 / 限额　';
    color: var(--mid);
  }
  .manage-shifts .staff-card .cell-actions {
    grid-column: 1/-1;
  }
  .manage-shifts .staff-card .actions {
    display: flex;
    gap: 8px;
    flex-wrap: wrap;
    justify-content: flex-start;
  }
  .manage-shifts .staff-card .actions .link {
    display: flex;
    justify-content: center;
    align-items: center;
    flex: 1 0 76px;
    color: var(--teal-dark);
    min-height: 44px;
    border: 1px solid var(--night-edge, #c1e4de);
    border-radius: 8px;
    background: var(--night-well, #f5fbfa);
    font-weight: 600;
  }
}

.schedule-info {
  align-self: center;
  white-space: nowrap;
  font-size: 13px;
}
@media (max-width: 480px) {
  .schedule-info {
    display: none;
  }
}
</style>
