<script setup lang="ts">
import { computed, ref, onMounted } from 'vue'
import { api } from '../api'
import { useHis } from '../store'
import { vid, kinds, status } from '../utils'
import type { Detail, PreviousVisit, SharedSummary } from '../types'
import ClinicalProgress from './ClinicalProgress.vue'

const props = defineProps<{
  id: number
  state: string
  records?: PreviousVisit[]
  shared?: SharedSummary[]
  sharedPending?: boolean
}>()
const h = useHis()
const fallback = ref<PreviousVisit[]>()
const previous = computed(() => props.records || fallback.value)
const historyError = ref('')
const open = ref(0)
const detail = ref<Detail>()
const failed = ref('')
async function loadHistory() {
  historyError.value = ''
  try {
    fallback.value = await api<PreviousVisit[]>('/visits/' + props.id + '/history')
  } catch (e) {
    historyError.value = (e as Error).message
  }
}
async function show(id: number) {
  open.value = id
  detail.value = undefined
  failed.value = ''
  if (!id) return
  try {
    const data = await api<Detail>('/visits/' + id)
    if (id === open.value) detail.value = data
  } catch (e) {
    if (id === open.value) failed.value = (e as Error).message
  }
}
onMounted(() => { if (!props.records) void loadHistory() })
</script>
<template>
  <section class="visit-history" aria-label="历史病历时间轴">
    <h3>历史病历</h3>
    <section v-if="h.role === 'DOCTOR' && shared" class="shared-summary">
      <b>本人授权 · 其他医生的已结诊摘要</b>
      <p class="hint">只在本次接诊中可见，不能打开其他医生的完整病历。</p>
      <div v-for="(s, i) in shared" :key="i" class="shared-row">
        <strong>{{ s.visitDay }} · {{ s.department }} · {{ s.doctor }}</strong>
        <p>主诉　{{ s.complaint || '未填写' }}</p>
        <p>诊断　{{ s.diagnosis || '未填写' }}</p>
      </div>
      <p v-if="!shared.length">暂无其他医生的已结诊记录。</p>
    </section>
    <p v-else-if="h.role === 'DOCTOR' && ['WAITING', 'CALLED', 'IN_VISIT'].includes(state)" class="hint">
      {{ sharedPending ? '患者已授权，开始接诊后可查看其他医生的病历摘要。' :
        '其他医生的摘要仅在患者本人通过「填写病情」授权后，供本次医生在接诊中查看。' }}
    </p>
    <p class="hint">同一张就诊卡下，{{ h.role === 'DOCTOR' ? '由本人接诊的' : '' }}最近 12 次已结诊记录</p>
    <p v-if="historyError" role="alert" class="warning">
      {{ historyError }} <button class="link" @click="loadHistory">重试</button>
    </p>
    <p v-else-if="!previous" role="status" class="muted">正在读取既往记录…</p>
    <p v-else-if="!previous.length" class="empty"><I name="FolderClock" :size="30" />{{ h.role === 'DOCTOR' ? '暂无由您接诊的既往病历' : '没有既往结诊记录' }}</p>
    <ol v-else class="timeline">
      <li v-for="record in previous" :key="record.id">
        <div class="history-title">
          <b>{{ record.visitDay }}</b><span>{{ record.department }} · {{ record.doctor }}</span>
          <small>{{ vid(record.id) }}</small>
        </div>
        <p v-if="record.reportedComplaint">{{ record.intakeSource === 'SAMPLE' ? '教学样例' :
          record.intakeSource === 'FAMILY' ? '家人代填' : '患者自述' }}　{{ record.reportedComplaint }}</p>
        <p>主诉　{{ record.complaint }}</p>
        <p v-if="record.history && open !== record.id">现病史　{{ record.history }}</p>
        <p v-if="record.allergy && open !== record.id">过敏史　{{ record.allergy }}</p>
        <p>诊断　{{ record.diagnosis || '未填写' }}</p>
        <p v-if="record.advice">处理意见　{{ record.advice }}</p>
        <button
          class="link"
          :aria-expanded="open === record.id"
          @click="show(open === record.id ? 0 : record.id)"
        >
          {{ open === record.id ? '收起详情' : '病历及医嘱详情' }}
          <I :name="open === record.id ? 'ChevronUp' : 'ChevronDown'" :size="16" />
        </button>
        <div v-if="open === record.id" class="history-body">
          <p v-if="failed" role="alert" class="warning">
            {{ failed }} <button class="link" @click="show(record.id)">重试</button>
          </p>
          <p v-else-if="!detail" role="status">正在读取病历…</p>
          <template v-else>
            <p v-if="detail.intake?.history">当次病程补充　{{ detail.intake.history }}</p>
            <p v-if="detail.intake?.allergy">当次自述过敏情况　{{ detail.intake.allergy }}</p>
            <p>现病史　{{ detail.note?.history || '未填写' }}</p>
            <p>过敏史　{{ detail.note?.allergy || '未填写' }}</p>
            <p v-if="!detail.orders.length" class="hint">本次未开立项目。</p>
            <section v-for="o in detail.orders" :key="o.id" class="prior-order">
              <b>{{ kinds[o.kind] }} · {{ o.itemName }} × {{ o.quantity }}</b>　{{ status(o) }}
              <ClinicalProgress :order="o" compact />
              <p v-if="o.report">{{ o.report }}</p>
              <p v-if="o.document?.usage">{{ o.document.usage.route }} · {{ o.document.usage.dose }} ·
                {{ o.document.usage.frequency }} · {{ o.document.usage.days }} 天</p>
              <p v-for="r in o.document?.readings" :key="r.name">
                {{ r.name }}　{{ r.value }} {{ r.unit }}　参考 {{ r.low }} – {{ r.high }}
              </p>
            </section>
          </template>
        </div>
      </li>
    </ol>
  </section>
</template>
<style scoped>
.visit-history { padding-top: 12px; line-height: 1.75; overflow-wrap:anywhere }
.shared-summary { padding:14px; margin:12px 0 17px; background:var(--paper); border:1px solid var(--line); border-radius:10px }
.shared-row { margin-top:10px; padding-top:10px; border-top:1px solid var(--line) }
.shared-row strong { color:var(--teal-dark); font-size:14px }
.visit-history .hint { margin-top:8px }

.visit-history .timeline { margin: 20px 4px; }
.history-title { display: flex; flex-wrap: wrap; gap: 4px 12px; align-items: baseline; }
.history-title b { color: var(--teal-dark); }
.history-title small { margin-left: auto; }
.visit-history .link { align-self: flex-start; min-height: 40px; }
.history-body { padding: 12px; background: var(--paper); border-radius: 8px; }
.prior-order { margin-top: 12px; padding-top: 10px; border-top: 1px solid var(--line); }
.visit-history p { white-space: pre-line; }
</style>
