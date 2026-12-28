<script setup lang="ts">
import { computed } from 'vue'
import type { Detail } from '../types'
const props = defineProps<{ record: Detail; compact?: boolean }>()
const emit = defineEmits<{ history: [] }>()
const info = computed(() => props.record.intake)
const list = computed(() => props.record.previous || [])
const last = computed(() => list.value[0])
const shared = computed(() => props.record.sharedHistory || [])
const filled = computed(() => !!(info.value?.complaint || info.value?.history || info.value?.allergy))
const tag = computed(() => info.value?.source === 'SAMPLE' ? '教学样例' :
  info.value?.source === 'FAMILY' ? '家人代填' : '患者自述')
</script>
<template>
  <section class="clinical-context" :class="{ compact }" aria-label="本次病情与历史病历">
    <div class="cc-heading">
      <h3>本次病情</h3><span v-if="info && filled">{{ tag }}</span>
      <small v-if="info && filled">{{ info.updatedAt.replace('T', ' ').slice(5, 16) }}</small>
    </div>
    <template v-if="info && filled">
      <div class="cc-line"><span>主要不适</span><b>{{ info.complaint || '未说明' }}</b></div>
      <div v-if="info.history" class="cc-line"><span>病程补充</span><div>{{ info.history }}</div></div>
      <div class="cc-line"><span>过敏情况</span><div :class="{ caution: info.allergy }">{{ info.allergy || '未提供，请当面核实' }}</div></div>
      <p class="cc-help">以上信息仅供问诊核对，未自动写入医生病历。</p>
    </template>
    <p v-else class="cc-help">{{ record.note ? '未单独填写就诊自述，请核对本次门诊病历。' : '患者还没有填写病情。请当面询问主诉、现病史及过敏情况。' }}</p>
    <div class="cc-recent">
      <button type="button" class="cc-open" @click="emit('history')">
        <b>历史病历</b><span>本人接诊 {{ list.length }} 份</span>
        <span v-if="shared.length">授权摘要 {{ shared.length }} 份</span>
        <strong>{{ last || shared.length ? '查看记录' : '查看范围' }} <I name="ChevronRight" :size="15" /></strong>
      </button>
      <div v-if="last && !compact" class="cc-preview">
        <small>上次就诊　{{ last.visitDay }} · {{ last.department }}</small>
        <p>{{ last.reportedComplaint || last.complaint || '未记录主诉' }} · {{ last.diagnosis || '未记录诊断' }}</p>
      </div>
      <p v-else-if="!last && !shared.length && !compact" class="cc-help">
        尚无本人接诊的已结诊病历。{{ record.sharedHistory ? '患者已授权，暂无其他医生的摘要。' :
          '患者本人可在「填写病情」中授权，开始接诊后查看其他医生的摘要。' }}
      </p>
    </div>
  </section>
</template>
<style scoped>
.clinical-context { display:grid; gap:10px; min-width:0; padding:16px 18px; background:var(--night-well,#f4f9f8); border:1px solid var(--line); border-radius:12px; color:var(--ink); line-height:1.65; overflow-wrap:anywhere }
.clinical-context.compact { margin:15px 0 0; gap:7px; padding:12px 14px }
.cc-heading,.cc-open { display:flex; align-items:center; gap:7px 10px; flex-wrap:wrap }
.cc-heading h3 { font-size:16px; font-weight:680 }
.cc-heading span { color:var(--teal-dark); font-weight:570; font-size:13px; padding:1px 7px; border-radius:5px; background:var(--mint) }
.cc-heading small { margin-left:auto; color:var(--mid) }
.cc-line { display:grid; grid-template-columns:4em minmax(0,1fr); gap:14px; white-space:pre-wrap }
.cc-line>span,.cc-help,.cc-preview small{ color:var(--mid) }
.cc-help { font-size:13px }
.caution { color:var(--orange); font-weight:580 }
.cc-recent { border-top:1px solid var(--line); padding-top:4px }
.cc-open { padding:4px 0; font-size:14px; min-height:44px; width:100%; text-align:left; background:transparent; color:var(--ink); justify-content:flex-start; white-space:normal; line-height:1.5; border:none }
.cc-open span { color:var(--mid); font-weight:400 }
.cc-open strong { margin-left:auto; display:inline-flex; align-items:center; color:var(--teal-dark); gap:4px }
.cc-preview p { font-size:14px; line-height:1.6; margin:3px 0 }
@media (max-width:480px){ .clinical-context { padding:12px } .cc-line { gap:2px;grid-template-columns:minmax(0,1fr) } }
@media print { .clinical-context { display:none!important } }
</style>
