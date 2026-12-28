<script setup lang="ts">
import { computed } from 'vue'
import type { Detail, Tracking } from '../types'
const props = defineProps<{ record: Detail | Tracking }>()
const steps = computed(() => {
  const { visit, note, orders } = props.record
  const start = ['IN_VISIT', 'FINISHED'].includes(visit.visitState)
  const confirmed = !!note?.confirmedAt || visit.visitState === 'FINISHED'
  const open = orders.filter((o) => !['VOID', 'REFUNDED', 'RETURNED'].includes(o.orderState))
  const tech = open.filter((o) => o.kind !== 'RX'),
    rx = open.filter((o) => o.kind === 'RX')
  const finished = visit.visitState === 'FINISHED'
  const returned = orders.some((o) => o.kind === 'RX' && o.orderState === 'RETURNED')
  const noTest = confirmed && tech.length === 0,
    noRx = finished && rx.length === 0 && !returned
  const actions = [
    ['挂号', true, false, '挂号收费员或患者'],
    ['报到', !['BOOKED', 'NO_SHOW'].includes(visit.visitState), false, '患者到院报到，进入诊室候诊队列'],
    ['接诊', start, false, '门诊医生接诊'],
    ['看诊', !!note, false, '门诊医生填写病历'],
    ['医技申请', tech.length > 0, noTest, '门诊医生申请项目或直接确认诊断'],
    [
      '收费',
      tech.length > 0 && !tech.some((o) => o.orderState === 'UNPAID'),
      noTest,
      '收费员或患者缴纳医技费用',
    ],
    [
      '医技执行',
      tech.length > 0 && tech.every((o) => o.orderState === 'DONE'),
      noTest,
      '检查、检验或处置医生提交结果',
    ],
    ['确诊处方', confirmed, false, '门诊医生核对报告并确认诊断'],
    [
      '药房发药',
      (rx.length > 0 || (finished && returned)) && rx.every((o) => o.orderState === 'DONE'),
      noRx,
      rx.some((o) => o.orderState === 'UNPAID')
        ? '收费员或患者缴纳处方费用'
        : rx.length
          ? '药房管理员核对处方并发药'
          : '门诊医生开立处方，或无处方直接结诊',
    ],
  ] as const
  const next = actions.findIndex(([, done, skip]) => !done && !skip)
  return {
    items: actions.map(([label, done, skip], i) => ({ label, done, skip, now: next === i })),
    detail: finished
      ? returned
        ? '本次就诊已完成，含退药退款记录'
        : '本次就诊已完成'
      : next === -1
        ? '下一步 · 门诊医生结诊'
        : '下一步 · ' + actions[next]![3],
  }
})
</script>
<template>
  <div v-if="!['CANCELLED', 'NO_SHOW', 'EXPIRED'].includes(record.visit.visitState)" class="visit-steps">
    <ol aria-label="就诊流程">
      <li
        v-for="(step, i) in steps.items"
        :key="step.label"
        :class="{ done: step.done, now: step.now, skip: step.skip }"
        :aria-current="step.now ? 'step' : undefined"
        :aria-label="step.label + (step.done ? '已完成' : step.skip ? '无需办理' : step.now ? '待办理' : '')"
      >
        <span
          ><I v-if="step.done" name="Check" :size="12" :weight="3" /><template v-else>{{
            step.skip ? '–' : i + 1
          }}</template></span
        >
        {{ step.label }}
      </li>
    </ol>
    <p>{{ steps.detail }}</p>
  </div>
</template>
<style scoped>
.visit-steps {
  padding: 19px 0 5px;
}
ol {
  display: grid;
  grid-template-columns: repeat(9, minmax(0,1fr));
  list-style: none;
  gap: 12px 0;
  padding: 0;
}
li {
  position: relative;
  font-size: 12px;
  color: var(--mid);
  display: grid;
  justify-items: center;
  gap: 6px;
}
li:not(:last-child)::after {
  position: absolute;
  top: 9px;
  left: calc(50% + 15px);
  width: calc(100% - 30px);
  height: 1px;
  background: var(--line);
  content: '';
}
li span {
  display: grid;
  place-items: center;
  width: 20px;
  height: 20px;
  background: var(--night-tint-blue, #eef3f6);
  border-radius: 50%;
  font-size: 11px;
  font-weight: 600;
}
.done,
.now {
  color: var(--teal);
}
.done span {
  background: var(--mint);
}
.done:not(:last-child)::after {
  background: var(--night-tint-mint, #ace3da);
}
.now span {
  background: var(--night-solid-brand, var(--teal));
  color: #fff;
  box-shadow: 0 0 0 4px var(--mint);
}
.now {
  font-weight: 600;
}
p {
  text-align: center;
  color: var(--teal-dark);
  font-size: 12.5px;
  margin-top: 11px;
}
@media (max-width: 570px) {
  ol {
    grid-template-columns: repeat(3, 1fr);
  }
  li:nth-child(3n)::after {
    display: none;
  }
}
</style>
