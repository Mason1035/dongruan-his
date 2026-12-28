<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElDialog } from 'element-plus'
import { apiFor, token } from '../api'
import { stageLabels, type Task, type WorkflowCommand } from '../clinical'
import { useHis } from '../store'
import { confirm, kinds, success, vid } from '../utils'
import type { Item } from '../types'
import ExamTask from './ExamTask.vue'
import LabTask from './LabTask.vue'
import TreatmentTask from './TreatmentTask.vue'

const p = defineProps<{ order: Item }>()
const emit = defineEmits(['changed', 'close'])
const h = useHis()
const path = '/visits/' + p.order.registerId + '/orders/' + p.order.id + '/workflow'
const session = token()
const task = ref<Task>()
const busy = ref(false)
const error = ref('')
const stale = computed(() => !!task.value && (p.order.progress?.revision || 0) > task.value.revision)
const labels = {
  CHECK: ['预约检查', '提交报告', '独立审核'],
  LAB: ['标本条码', '采样登记', '检验报告'],
  TREAT: ['执行签到', '记录处置', '完成确认'],
  RX: [],
}
const stepIndex = computed(() => {
  const stage = task.value?.stage
  return !stage || stage === 'READY' ? 0 : ['REVIEW', 'COLLECTED', 'RECEIVED', 'RECORDED'].includes(stage) ? 2 : 1
})
const prompts = {
  rejectSample: '拒收并重新制码',
  approve: '审核通过并发布',
  labReport: '发布检验报告',
  complete: '确认完成处置',
}
async function read() {
  task.value = await apiFor<Task>(session, path)
}
async function load() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await read()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
async function submit(command: WorkflowCommand) {
  if (busy.value || stale.value || !task.value || session !== token()) return
  const revision = task.value.revision
  const prompt = prompts[command.action as keyof typeof prompts]
  const reject = command.action==='rejectSample'
  if (prompt && !(await confirm(
    h.visit(p.order.registerId)?.realName + ' · ' + p.order.itemName +
      (reject ? '\n原条码将作废，患者需重新采集。' : '\n确认后该项目完成执行，结果将同步给患者和接诊医生。'),
    prompt, prompt,
  ))) return
  if (busy.value || stale.value || session !== token() || revision !== task.value.revision) return
  busy.value = true
  error.value = ''
  try {
    await apiFor(session, path, { ...command, revision })
    if (session !== token()) return
    if (prompt && !reject) {
      success('执行完成，结果已同步')
      emit('close')
    } else {
      await read()
      if (task.value.stage !== 'READY') success(stageLabels[task.value.stage])
    }
    emit('changed')
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    if (session === token()) await h.refresh(h.day, true)
    busy.value = false
  }
}
onMounted(load)
</script>
<template>
  <ElDialog
    :model-value="true" append-to-body :title="kinds[order.kind] + '执行'" width="520px"
    class="workflow-dialog" :close-on-click-modal="false" :show-close="!busy"
    :close-on-press-escape="!busy" @close="emit('close')"
  >
    <header class="workflow-id">
      <b>{{ h.visit(order.registerId)?.realName }}　{{ order.itemName }}</b>
      <small>{{ vid(order.registerId) }}　项目 #{{ order.id }}</small>
      <p v-if="order.instruction">医嘱备注　{{ order.instruction }}</p>
    </header>
    <ol v-if="task" class="workflow-steps" aria-label="执行步骤">
      <li v-for="(label, i) in labels[order.kind]" :key="label"
        :class="{ past: i < stepIndex }" :aria-current="stepIndex === i ? 'step' : undefined">
        <span><I v-if="i < stepIndex" name="Check" :size="14" /><template v-else>{{ i + 1 }}</template></span>
        {{ label }}
      </li>
    </ol>
    <p v-if="error || stale" role="alert" class="warning">
      {{ stale ? '进度已变更，请重新载入并核对。' : error }}
      <button type="button" class="link" :disabled="busy" @click="load">重新载入</button>
    </p>
    <fieldset v-if="task" :key="task.revision" :disabled="busy || stale" class="workflow-content">
      <p v-if="task.stage === 'READY'" class="hint">开始后须按步骤完成，本项目将关闭快捷录入。</p>
      <ExamTask v-if="order.kind === 'CHECK'" :task="task" @submit="submit" />
      <LabTask v-else-if="order.kind === 'LAB'" :task="task" @submit="submit" />
      <TreatmentTask v-else-if="order.kind === 'TREAT'" :task="task" @submit="submit" />
    </fieldset>
    <p v-else-if="busy" role="status">正在读取执行记录…</p>
  </ElDialog>
</template>
<style scoped>
.workflow-id { display: grid; gap: 4px; overflow-wrap: anywhere; }
.workflow-id b { color: var(--ink); font-size: 16px; }
.workflow-id p { white-space: pre-line; }
.workflow-steps {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  list-style: none;
  font-size: 13px;
  margin: 16px 0;
  background: var(--paper);
  border-radius: 8px;
  padding: 8px;
}
.workflow-steps li { display: flex; align-items: center; justify-content: center; gap: 6px; color: var(--mid); }
.workflow-steps span {
  width: 22px;
  height: 22px;
  border-radius: 50%;
  background: var(--night-surface, white);
  display: grid;
  place-items: center;
}
.workflow-steps li[aria-current] { color: var(--teal-dark); font-weight: 600; }
.workflow-steps li[aria-current] span { background: var(--night-solid-brand, var(--teal)); color: white; }
.workflow-steps li.past span { color: var(--teal-dark); background: var(--mint); }
.workflow-content { display: grid; gap: 12px; min-width: 0; grid-template-columns: minmax(0, 1fr); }
.workflow-content :deep(.form) { min-width: 0; gap: 12px; }
.workflow-content :deep(.buttonrow) { margin: 0; gap: 8px; }
.workflow-content :deep(.infobar) { margin: 0; }
.workflow-content :deep(.step-copy) {
  white-space: pre-line;
  overflow-wrap: anywhere;
  padding: 12px;
  border: 1px solid var(--line);
  border-radius: 8px;
}
.workflow-content :deep(button) { min-height: 40px; }
@media (max-width: 420px) {
  .workflow-steps li { flex-direction: column; gap: 4px; }
  .workflow-content :deep(button) { min-height: 44px; }
}
</style>
