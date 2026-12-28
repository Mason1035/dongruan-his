<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElDialog } from 'element-plus'
import { useHis } from '../../store'
import { csv, money, requestKey } from '../../utils'
import { stamp } from '../../payments'
import { purchaseState, type Purchase } from './supply'

const props = defineProps<{ order: Purchase; active: boolean }>()
const emit = defineEmits<{ close: []; saved: [] }>()
const h = useHis()
const cancel = ref(false),
  verified = ref(false),
  reason = ref('')
const receiveKey = requestKey(),
  cancelKey = requestKey()
const pending = computed(() => props.order.state === 'PENDING')
const issue = computed(() => {
  if (props.order.approvalDecision !== 'APPROVED') return '请由运营管理员在「采购审批」核对批准后再验收。'
  if (!props.active) return '供应商已停用或暂不可用，请核对供应商档案。'
  if (!props.order.lines.length) return '未找到有效明细，无法入库。'
  if (props.order.lines.some((l) => l.expiresOn < h.today)) return '采购单含已过期的批次，不能验收入库。'
  return ''
})
function startCancellation() {
  cancel.value = true
  verified.value = false
}
async function save() {
  if (!pending.value || h.busy || (cancel.value ? !reason.value : !verified.value || !!issue.value)) return
  const ok = await h.act(
    '/stock/purchases/' + props.order.id + (cancel.value ? '/cancel' : '/receive'),
    cancel.value ? { requestKey: cancelKey, reason: reason.value } : { requestKey: receiveKey },
    cancel.value ? '采购单已作废' : '整单已按批次入库',
  )
  if (ok) emit('saved')
}
function download() {
  const p = props.order
  csv('东软云医疗-采购单-' + p.id, [
    [
      '采购单号',
      '送货单号',
      '供应商编码',
      '供应商名称',
      '状态',
      '药品编码',
      '药品名称',
      '规格',
      '单位',
      '批号',
      '有效期至',
      '采购数量',
      '采购单价（元）',
      '小计（元）',
      '流水号',
    ],
    ...p.lines.map((l) => [
      p.id,
      p.deliveryNo,
      p.supplierCode,
      p.supplierName,
      purchaseState(p),
      l.code,
      l.name,
      l.spec,
      l.unit,
      l.batchCode,
      l.expiresOn,
      l.quantity,
      (l.unitCostFen / 100).toFixed(2),
      ((l.quantity * l.unitCostFen) / 100).toFixed(2),
      l.movementId || '',
    ]),
  ])
}
</script>
<template>
  <ElDialog
    :model-value="true"
    :width="650"
    :close-on-click-modal="false"
    @close="emit('close')"
    :title="(pending ? (cancel ? '作废采购单' : '采购验收') : '采购单详情') + ' #' + order.id"
  >
    <form class="form" @submit.prevent="save">
      <div class="headline">
        <div>
          <b>{{ order.supplierName }}</b> · {{ order.supplierCode }}
          <p>送货单号 {{ order.deliveryNo }}　{{ purchaseState(order) }}</p>
        </div>
        <button class="link" type="button" @click="download"><I name="Download" :size="15" />导出明细</button>
      </div>
      <ul class="receipt">
        <li v-for="l in order.lines" :key="l.lineNo">
          <div>
            <b>{{ l.name }}</b> · {{ l.spec }} <span class="muted">{{ l.code }}</span>
            <p>
              批号 {{ l.batchCode }} ·
              <span :class="{ overdue: l.expiresOn < h.today }">有效期至 {{ l.expiresOn }}</span>
            </p>
            <p v-if="l.movementId">入库流水 #{{ l.movementId }}</p>
          </div>
          <div class="value">
            <b>{{ money(l.unitCostFen * l.quantity) }}</b>
            <p>{{ money(l.unitCostFen) }} × {{ l.quantity }} {{ l.unit }}</p>
          </div>
        </li>
      </ul>
      <div class="total">
        {{ order.lines.length }} 条明细 · 合计 <strong>{{ money(order.totalFen) }}</strong>
      </div>
      <div class="muted">
        <p>制单　{{ order.createdBy }}　{{ stamp(order.createdAt) }}</p>
        <p v-if="order.approvedBy">审批　{{ order.approvedBy }} · {{ order.approvedAt ? stamp(order.approvedAt) : '' }} · {{ order.approvalReason }}</p>
        <p v-if="order.remark">备注　{{ order.remark }}</p>
        <p v-if="order.finishedAt">
          {{ order.state === 'RECEIVED' ? '验收' : '作废' }}　{{ order.finishedBy }}　{{
            stamp(order.finishedAt)
          }}
        </p>
        <p v-if="order.cancelReason">作废原因　{{ order.cancelReason }}</p>
      </div>
      <template v-if="pending">
        <template v-if="cancel">
          <label
            >作废原因<input v-model.trim="reason" required maxlength="80" placeholder="说明无法验收的原因"
          /></label>
          <p class="muted">作废后该采购单不能再入库。同一供应商已登记的送货单号会保留。</p>
          <div class="controls">
            <button type="button" class="secondary" @click="cancel = false">返回核对</button>
            <button class="danger" :disabled="h.busy || !reason">确认作废</button>
          </div>
        </template>
        <template v-else>
          <p v-if="issue" class="warning" role="alert">{{ issue }}</p>
          <label v-else class="verify">
            <input
              type="checkbox"
              v-model="verified"
              required
            />已核对药品、批号、有效期和数量，与到货实物一致
          </label>
          <div class="controls">
            <button
              type="button"
              class="link danger"
              :disabled="h.busy"
              @click="startCancellation"
            >
              作废采购单
            </button>
            <button class="primary" :disabled="h.busy || !verified || !!issue">确认整单入库</button>
          </div>
        </template>
      </template>
      <button v-else type="button" class="secondary" @click="emit('close')">关闭详情</button>
    </form>
  </ElDialog>
</template>
<style scoped>
.form {
  overflow-wrap: anywhere;
  font-variant-numeric: tabular-nums;
}
.headline,
.receipt li,
.controls {
  display: flex;
  align-items: center;
  gap: 12px;
  justify-content: space-between;
}
.headline {
  background: var(--paper);
  border-radius: 10px;
  padding: 12px;
  flex-wrap: wrap;
}
.receipt {
  padding: 0;
  margin: 0;
  list-style: none;
}
.receipt li {
  padding: 12px 0;
  border-bottom: 1px solid var(--line);
}
.receipt p,
.headline p {
  margin-top: 4px;
  color: var(--mid);
  font-size: 13px;
}
.receipt b,
.headline b {
  color: var(--ink);
}
.overdue {
  color: var(--red);
}
.value {
  text-align: right;
  white-space: nowrap;
}
.total {
  text-align: right;
}
.total strong {
  color: var(--ink);
  font-size: 20px;
  margin-left: 6px;
}
label.verify {
  flex-direction: row;
  align-items: center;
  cursor: pointer;
  line-height: 1.6;
  min-height: 44px;
}
.verify input[type='checkbox'] {
  flex: none;
  width: 18px;
  min-height: 18px;
  accent-color: var(--teal);
}
.warning {
  margin: 0;
}
@media (max-width: 550px) {
  .receipt li {
    align-items: start;
    flex-direction: column;
    gap: 6px;
  }
  .value {
    display: flex;
    flex-wrap: wrap;
    gap: 4px 12px;
    flex-direction: row-reverse;
    align-items: baseline;
  }
  .value p {
    margin: 0;
  }
  .controls {
    flex-wrap: wrap;
  }
  .form button {
    min-height: 44px;
  }
}
</style>
