<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import type { Detail, Intake } from '../types'
import { api, ApiFailure } from '../api'
import { useHis } from '../store'

const props = defineProps<{ record: Detail; unavailable: boolean }>()
const emit = defineEmits<{ saved: [value: Intake]; reload: [] }>()
const h = useHis()
const visit = computed(() => props.record.visit)
const self = computed(() => h.board?.actor.ownerId === visit.value.patientId)
const doctor = computed(() => h.doctor(visit.value.doctorId))
const complaint = ref(''), history = ref(''), allergy = ref(''), share = ref(false)
const base = ref(0), working = ref(false), change = ref(false), error = ref(''), message = ref('')
const stale = computed(() => base.value !== (props.record.intake?.revision || 0))
const blocked = computed(() => working.value || props.unavailable || h.busy || h.offline ||
  h.role !== 'PATIENT' || visit.value.patientId !== h.board?.actor.patientId ||
  h.detailId !== visit.value.id || !doctor.value)
let left = false
onBeforeUnmount(() => { left = true })
function restore() {
  const item = props.record.intake
  complaint.value = item?.complaint || ''
  history.value = item?.history || ''
  allergy.value = item?.allergy || ''
  share.value = !!item?.shareHistory
  base.value = item?.revision || 0
  change.value = false
  error.value = ''
  message.value = ''
}
watch(() => props.record.intake?.revision, () => {
  if (!change.value && !working.value && base.value !== props.record.intake?.revision) restore()
}, { immediate: true })
function edited() {
  change.value = true
  error.value = message.value = ''
}
async function submit() {
  if (blocked.value || stale.value || !change.value) return
  const { id, patientId, doctorId, bookingRevision } = visit.value
  const ownerId = h.board.actor.ownerId
  const current = () => !left && h.detailId === id && h.board?.actor.ownerId === ownerId &&
    h.board?.actor.patientId === patientId && visit.value.bookingRevision === bookingRevision
  working.value = true
  error.value = message.value = ''
  try {
    const data = await api<Intake>('/visits/' + id + '/intake', {
      patientId, doctorId, bookingRevision, revision: base.value,
      complaint: complaint.value.trim(), history: history.value.trim(), allergy: allergy.value.trim(),
      ...(self.value ? { shareHistory: share.value } : {}),
    })
    if (!current()) return
    base.value = data.revision
    change.value = false
    emit('saved', data)
    message.value = (visit.value.visitState === 'BOOKED' ? '已保存，报到后本次医生可查看。' :
      '已保存，本次医生可查看。') + (self.value && !data.shareHistory ? '其他医生的病历摘要未共享。' : '')
  } catch (e) {
    if (!current()) return
    error.value = (e as Error).message || '保存失败，请重试'
    if (e instanceof ApiFailure && [403, 404, 409].includes(e.status || 0)) emit('reload')
  } finally {
    working.value = false
  }
}
</script>

<template>
  <form class="patient-intake" aria-label="填写本次病情" @submit.prevent="submit">
    <div class="pi-heading">
      <b>本次病情</b><span v-if="record.intake?.source === 'SAMPLE'">教学样例</span>
      <span v-else-if="record.intake">{{ record.intake.source === 'FAMILY' ? '家人代填' : '本人填写' }}</span>
      <span v-else>选填</span>
    </div>
    <p>{{ visit.realName }} · {{ doctor?.department }} · {{ doctor?.name || '待确认医生' }}</p>
    <p class="pi-note">报到后供本次医生问诊参考。可以直接当面说明，未填写也能正常就诊。</p>
    <fieldset :disabled="blocked || stale" @input="edited">
      <label>哪里不舒服？持续多久了？
        <textarea v-model="complaint" rows="2" maxlength="500" placeholder="例如，嗓子发痒两天" />
      </label>
      <label>病程和以往情况
        <textarea v-model="history" rows="2" maxlength="1000" placeholder="何时开始、有什么变化，以前是否出现过" />
      </label>
      <label>过敏情况
        <textarea v-model="allergy" rows="2" maxlength="250" placeholder="如有，请写明药物或其他过敏情况。不确定可写不清楚" />
      </label>
      <label v-if="self" class="pi-share">
        <input type="checkbox" v-model="share" @change="edited" />
        <span>允许{{ doctor?.name || '本次医生' }}医生在本次接诊中查看其他医生的病历摘要
          <small>仅含最近 12 次已结诊的日期、科室、医生、主诉和诊断。取消勾选并保存即可撤回，改约或结诊自动失效。</small>
        </span>
      </label>
      <p v-else class="pi-note">正在代家人填写。既往病历摘要只能由就诊人本人决定是否共享。</p>
    </fieldset>
    <p v-if="h.offline || unavailable" class="warning">状态待同步，请联网刷新后再保存。</p>
    <p v-if="error" role="alert" class="warning">{{ error }}</p>
    <p v-if="stale" role="alert">这份资料有新版本。<button type="button" class="link" @click="restore">放弃本页修改，载入最新内容</button></p>
    <p v-if="message" class="pi-ok" role="status">{{ message }}</p>
    <button type="submit" class="primary" :disabled="blocked || stale || !change">
      {{ working ? '保存中…' : '保存病情' }}
    </button>
  </form>
</template>

<style scoped>
.patient-intake { margin:16px 0; padding:16px; display:grid; gap:12px; min-width:0; border:1px solid var(--line); border-radius:14px; background:var(--paper); overflow-wrap:anywhere; color:var(--ink); line-height:1.62 }
.pi-heading { display:flex; align-items:center; justify-content:space-between; gap:8px; flex-wrap:wrap }
.pi-heading b { font-size:18px }
.pi-heading span { border-radius:6px; font-size:13px; color:var(--teal-dark); background:var(--mint); padding:3px 9px }
.patient-intake fieldset { border:0; padding:0; display:grid; min-width:0; gap:12px; margin:0 }
.patient-intake label { display:grid; gap:6px; min-width:0; color:var(--ink); font-weight:550 }
.patient-intake textarea { width:100%; min-height:62px; line-height:1.55; font-size:16px; font-weight:400; resize:vertical; padding:9px 11px; scroll-margin:85px 0 120px }
.patient-intake .pi-share { display:flex; align-items:flex-start; gap:10px; cursor:pointer; padding:12px 0 2px; border-top:1px solid var(--line) }
.pi-share input { width:20px; height:20px; flex:0 0 20px; margin-top:3px; accent-color:var(--teal) }
.pi-share small, .pi-note { display:block; color:var(--mid); font-size:14px; font-weight:400; margin-top:3px }
.pi-ok { color:var(--teal-dark); font-weight:600 }
.patient-intake button { min-height:44px; white-space:normal }
:global(html.care-large .patient-intake), :global(html.care-large .patient-intake textarea),
:global(html.care-large .patient-intake label), :global(html.care-large .patient-intake button) { font-size:18px }
:global(html.care-large .patient-intake small), :global(html.care-large .patient-intake .pi-note) { font-size:16px }
@media(max-width:420px){ .patient-intake{ padding:12px; gap:9px } }
@media print { .patient-intake { display:none!important } }
</style>
