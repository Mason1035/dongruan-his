<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { useHis } from '../store'
import { displayDate, images, type ImageCode, type Task, type WorkflowCommand } from '../clinical'
import PhantomImage from './PhantomImage.vue'

const p = defineProps<{ task: Task }>()
const emit = defineEmits<{ submit: [command: WorkflowCommand] }>()
const h = useHis()
const appointment = ref('')
const rescheduling = ref(false)
const text = ref(p.task.draftText || '')
const imageCode = ref<ImageCode | ''>(p.task.imageCode || '')
const reason = ref('')
const returning = ref(false)
const now = ref(Date.now())
const timer = window.setInterval(() => (now.value = Date.now()), 10000)
onBeforeUnmount(() => clearInterval(timer))
const early = computed(() => !!p.task.appointmentAt && Date.parse(p.task.appointmentAt + '+08:00') > now.value)
const own = computed(() => h.board.actor.account === p.task.authorAccount)
function submit() {
  if (!text.value.trim()) return
  emit('submit', { action: 'submit', text: text.value, imageCode: imageCode.value || undefined })
}
</script>
<template>
  <template v-if="task.stage === 'READY' || task.stage === 'SCHEDULED'">
    <div v-if="task.appointmentAt" class="infobar">
      <b>检查预约　{{ displayDate(task.appointmentAt) }}</b>
      <button type="button" class="link" @click="rescheduling = !rescheduling">
        {{ rescheduling ? '取消改约' : '改约时间' }}
      </button>
    </div>
    <form
      v-if="task.stage === 'READY' || rescheduling"
      class="form"
      @submit.prevent="emit('submit', { action: 'schedule', appointmentAt: appointment })"
    >
      <label>检查时间（北京时间）
        <input v-model="appointment" type="datetime-local" required />
      </label>
      <p class="hint">可约未来 30 天内的时间。已经到达检查区可安排当前时段。</p>
      <div class="buttonrow">
        <button type="button" class="secondary" @click="emit('submit', { action: 'scheduleNow' })">
          安排现在检查
        </button>
        <button type="submit" class="primary last" :disabled="!appointment">
          {{ rescheduling ? '确认改约' : '确认预约' }}
        </button>
      </div>
    </form>
    <p v-else-if="early" class="hint">尚未到预约时间。到时可继续登记检查结果。</p>
  </template>
  <section v-if="!rescheduling && ['SCHEDULED','CHECKED_IN','EXAM_CALLED'].includes(task.stage)" class="infobar">
    <span>{{task.roomName}}　{{task.deviceName}}</span>
    <button v-if="task.stage==='SCHEDULED'" type="button" class="secondary" @click="emit('submit',{action:'examArrival'})">登记检查签到</button>
    <button v-else type="button" class="secondary" @click="emit('submit',{action:'examCall'})">{{task.stage==='EXAM_CALLED'?'再次叫号':'检查叫号'}}</button>
  </section>
  <form
    v-if="(['SCHEDULED','CHECKED_IN','EXAM_CALLED'].includes(task.stage) && !early && !rescheduling) || task.stage === 'REWORK'"
    class="form" @submit.prevent="submit"
  >
    <p v-if="task.returnReason" class="warning">退回原因　{{ task.returnReason }}（{{ task.reviewer }}）</p>
    <label>检查结果
      <textarea v-model="text" required maxlength="1000" rows="4" placeholder="填写模拟检查结果" />
    </label>
    <label>模拟影像附件
      <select v-model="imageCode">
        <option value="">不附加影像</option>
        <option v-for="(name, code) in images" :key="code" :value="code">{{ name }}</option>
      </select>
    </label>
    <PhantomImage v-if="imageCode" :code="imageCode" />
    <p class="hint">提交后由另一检查工号审核。审核前患者和门诊医生只能看到进度，不能办理退费。</p>
    <button class="primary" :disabled="!text.trim()">提交报告审核</button>
  </form>
  <section v-else-if="task.stage === 'REVIEW'" class="form">
    <p class="hint">提交人　{{ task.recordedBy }}　{{ displayDate(task.recordedAt) }}</p>
    <p class="step-copy">{{ task.draftText }}</p>
    <PhantomImage v-if="task.imageCode" :code="task.imageCode" />
    <p v-if="own" class="infobar">
      本人提交的报告须由另一检查工号审核。<span v-if="h.hello?.demo">演示可使用
        {{ h.board.actor.account === 'C002' ? 'C001' : 'C002' }} 登录复核。</span>
    </p>
    <template v-else>
      <div class="buttonrow">
        <button type="button" class="secondary" @click="returning = !returning">
          {{ returning ? '取消退回' : '退回修改' }}
        </button>
        <button v-if="!returning" type="button" class="primary last" @click="emit('submit', { action: 'approve' })">
          审核通过并发布
        </button>
      </div>
      <form v-if="returning" class="form" @submit.prevent="emit('submit', { action: 'reject', text: reason })">
        <label>退回原因<textarea v-model="reason" maxlength="160" rows="2" required /></label>
        <button class="primary" :disabled="!reason.trim()">确认退回</button>
      </form>
    </template>
  </section>
</template>
<style scoped>
.infobar button { margin-left: 12px; }
input[type='datetime-local'] { width: 100%; min-width: 0; }
</style>
