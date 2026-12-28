<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElDialog } from 'element-plus'
import type { Item } from '../types'
import { stageLabels, displayDate } from '../clinical'
import PhantomImage from './PhantomImage.vue'

const p = defineProps<{ order: Item; compact?: boolean }>()
const show = ref(false)
const progress = computed(() => p.order.progress)
const label = computed(() => {
  const t = progress.value
  if (!t) return ''
  if (t.stage !== 'COMPLETED') return stageLabels[t.stage]
  if (p.order.kind === 'CHECK') return '检查报告已审核'
  if (p.order.kind === 'LAB') return '检验报告已出'
  return '处置已确认'
})
</script>
<template>
  <div v-if="progress" class="clinical-progress" :class="{ compact }">
    <span class="progress-title">
      <I :name="progress.stage === 'COMPLETED' ? 'CheckCircle2' : 'Clock3'" :size="16" />{{ label }}
    </span>
    <template v-if="progress.stage !== 'CANCELLED'">
      <span v-if="progress.appointmentAt">预约 {{ displayDate(progress.appointmentAt) }}</span>
      <span v-if="progress.deviceName">{{ progress.deviceName }} · {{ progress.roomName }}</span>
      <span v-if="progress.briefing && order.orderState==='PAID' && !compact">{{progress.briefing}}</span>
      <span v-if="progress.barcode">{{ progress.sampleType }} · 条码 {{ progress.barcode }}</span>
      <span v-if="!compact && order.kind === 'TREAT'">签到 {{ displayDate(progress.startedAt) }}</span>
      <span v-if="!compact && progress.recordedAt">
        {{ order.kind === 'LAB' ? '采样' : '记录' }} {{ displayDate(progress.recordedAt) }}
      </span>
      <span v-if="!compact && progress.reviewer">
        {{ order.kind === 'CHECK' ? '审核' : '确认' }} {{ progress.reviewer }}
      </span>
      <template v-if="progress.stage === 'COMPLETED' && progress.imageCode">
        <button class="link" type="button" @click="show = true">
          <I name="ScanHeart" :size="16" />查看模拟影像
        </button>
        <ElDialog
          v-if="show"
          :model-value="true"
          append-to-body
          width="490px"
          title="检查附件 · 模拟影像"
          @close="show = false"
        >
          <p class="image-title">{{ order.itemName }}　项目 #{{ order.id }}</p>
          <PhantomImage :code="progress.imageCode" download />
        </ElDialog>
      </template>
    </template>
  </div>
</template>
<style scoped>
.clinical-progress {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 14px;
  color: var(--text);
  font-size: .94em;
  line-height: 1.65;
  overflow-wrap: anywhere;
  margin-top: 8px;
  padding: 10px 12px;
  background: var(--paper);
  border-radius: 8px;
}
.clinical-progress.compact { padding: 0; background: none; font-size: 13px; gap: 4px 10px; }
.progress-title { display: inline-flex; align-items: center; gap: 5px; color: var(--teal-dark); font-weight: 560; }
.image-title { overflow-wrap: anywhere; margin-bottom: 12px; }
.clinical-progress button { min-height: 36px; }
@media (max-width: 480px) {
  .clinical-progress button { min-height: 44px; }
}
</style>
