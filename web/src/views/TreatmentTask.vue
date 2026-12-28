<script setup lang="ts">
import { ref } from 'vue'
import { displayDate, type Task, type WorkflowCommand } from '../clinical'

const p = defineProps<{ task: Task }>()
const emit = defineEmits<{ submit: [command: WorkflowCommand] }>()
const text = ref(p.task.draftText || '')
const editing = ref(false)
</script>
<template>
  <section v-if="task.stage === 'READY'" class="form">
    <p class="infobar">请核对就诊人、处置项目及医嘱。签到即开始执行，该项目将不能退费。</p>
    <button type="button" class="primary" @click="emit('submit', { action: 'signIn' })">确认执行签到</button>
  </section>
  <template v-else>
    <p class="infobar">已签到　{{ displayDate(task.startedAt) }} · {{ task.startedBy }}</p>
    <form
      v-if="task.stage === 'SIGNED_IN' || editing" class="form"
      @submit.prevent="emit('submit', { action: 'record', text })"
    >
      <label>处置记录<textarea v-model="text" maxlength="1000" rows="5" required placeholder="填写模拟处置过程和结果" /></label>
      <p class="hint">记录后仍可修改。确认完成后，患者和接诊医生即可查看。</p>
      <div class="buttonrow">
        <button v-if="editing" type="button" class="secondary" @click="editing = false">取消修改</button>
        <button class="primary last" :disabled="!text.trim()">保存处置记录</button>
      </div>
    </form>
    <section v-else-if="task.stage === 'RECORDED'" class="form">
      <p>记录人　{{ task.recordedBy }}　{{ displayDate(task.recordedAt) }}</p>
      <p class="step-copy">{{ task.draftText }}</p>
      <div class="buttonrow">
        <button type="button" class="secondary" @click="editing = true">修改记录</button>
        <button type="button" class="primary last" @click="emit('submit', { action: 'complete' })">确认完成处置</button>
      </div>
    </section>
  </template>
</template>
