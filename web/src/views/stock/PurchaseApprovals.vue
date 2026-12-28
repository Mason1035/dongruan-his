<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElDialog } from 'element-plus'
import { useHis } from '../../store'
import { money, requestKey, confirm } from '../../utils'
import { stamp } from '../../payments'
import ListPager from '../ListPager.vue'
import { purchaseState, useStockPage, type Purchase } from './supply'

const h = useHis()
const state = ref('AWAITING')
const { q, rows, total, page, pages, busy, error, refresh } =
  useStockPage<Purchase>('/stock/approvals', () => ({ state: state.value }))
const currentId = ref<number>()
const order = computed(() => rows.value.find(row => row.id === currentId.value))
const reason = ref('')
const reviewing = ref(false)
function show(id: number) {
  currentId.value = id
  reason.value = ''
}
async function decide(approve: boolean) {
  const p = order.value
  if (!p || reviewing.value || h.busy || !reason.value.trim() || p.approvalDecision || p.state !== 'PENDING') return
  reviewing.value = true
  try {
    const label = approve ? '确认批准' : '驳回并作废'
    if (!await confirm(p.supplierName + ' · ' + p.deliveryNo + ' · ' + money(p.totalFen) +
        (approve ? '，批准后由药库另行验收入库。' : '，驳回后药库须重新建单。'), '采购审批', label)) return
    if (order.value?.id !== p.id || order.value.approvalDecision || h.offline) return
    if (await h.act('/stock/approvals/' + p.id, { requestKey: requestKey(), reason: reason.value,
      decision: approve ? 'APPROVED' : 'DECLINED' }, approve ? '已批准，待药库验收' : '采购单已驳回')) currentId.value = undefined
    await refresh()
  } finally {
    reviewing.value = false
  }
}
</script>
<template>
  <section class="panel approvals">
    <div class="toolbar">
      <label class="finder"><I name="Search" /><input type="search" v-model="q" maxlength="64"
        aria-label="检索审批单" placeholder="供应商、送货单号、药品或批号" /></label>
      <select v-model="state" aria-label="审批状态">
        <option value="AWAITING">待审批</option><option value="APPROVED">已批准</option>
        <option value="DECLINED">已驳回</option>
      </select>
      <button class="icon-btn last" :disabled="busy" @click="refresh" aria-label="刷新审批单"><I name="RefreshCw"/></button>
    </div>
    <p class="hint">审批人与制单人须使用不同工号。批准后由药库核对实物，验收时才增加库存。</p>
    <p v-if="error" role="alert" class="warning">{{ error }}</p>
    <div v-else-if="!rows.length" class="empty" role="status">{{ busy ? '正在读取…' : '暂无匹配的采购单' }}</div>
    <div v-else class="scroll" tabindex="0">
      <table><thead><tr><th>送货单号</th><th>供应商</th><th>制单人 / 时间</th><th>条目 / 金额</th><th>当前状态</th><th>操作</th></tr></thead>
        <tbody><tr v-for="p in rows" :key="p.id">
          <td>{{ p.deliveryNo }}</td><td>{{ p.supplierName }}</td>
          <td>{{ p.createdBy }}<small>{{ stamp(p.createdAt) }}</small></td>
          <td>{{ p.lines.length }} 项 · {{ money(p.totalFen) }}</td><td>{{ purchaseState(p) }}</td>
          <td><button class="link" @click="show(p.id)">{{ p.approvalDecision ? '查看审批' : '审核明细' }}</button></td>
        </tr></tbody>
      </table>
    </div>
    <ListPager v-model="page" :pages="pages" :total="total" />
    <ElDialog v-if="order" :model-value="true" append-to-body width="690px" title="采购审批"
      :close-on-click-modal="false" @close="currentId=undefined">
      <b>{{ order.supplierName }} · {{ order.deliveryNo }}</b>
      <p class="hint">{{ order.createdBy }} · {{ stamp(order.createdAt) }} · {{ order.remark || '无备注' }}</p>
      <div class="approval-lines">
        <div v-for="l in order.lines" :key="l.lineNo">
          <div><b>{{ l.name }} · {{ l.spec }}</b><small>{{ l.code }} · 批号 {{ l.batchCode }} · 有效期至 {{ l.expiresOn }}</small></div>
          <div>{{ money(l.unitCostFen) }} × {{ l.quantity }} {{ l.unit }} · <b>{{ money(l.unitCostFen*l.quantity) }}</b></div>
        </div>
      </div>
      <p>采购合计　<strong>{{ money(order.totalFen) }}</strong></p>
      <div v-if="order.approvalDecision">
        {{ order.approvalDecision==='APPROVED' ? '已批准' : '已驳回' }} · {{ order.approvedBy }} · {{ stamp(order.approvedAt!) }}
        <p>{{ order.approvalReason }}</p>
      </div>
      <div class="form" v-else>
        <label>审批意见<textarea v-model.trim="reason" rows="2" maxlength="80" required placeholder="请说明核验结果或退回原因" /></label>
        <div class="buttonrow">
          <button class="secondary danger" :disabled="h.restricted('PURCHASE_REVIEW') || !reason || h.offline || h.busy || reviewing" @click="decide(false)">驳回</button>
          <button class="primary last" :disabled="h.restricted('PURCHASE_REVIEW') || !reason || h.offline || h.busy || reviewing" @click="decide(true)">批准采购</button>
        </div>
      </div>
    </ElDialog>
  </section>
</template>
<style scoped>
.approvals > p { margin: 0 16px 16px; }
.approvals td, .approval-lines { overflow-wrap: anywhere; }
.approvals small, .approval-lines small { display:block; color:var(--mid); margin-top:4px; }
.approval-lines { max-height: 40vh; overflow:auto; }
.approval-lines > div { display:flex; justify-content:space-between; align-items:center; gap:12px; padding:12px 0; border-bottom:1px solid var(--hair); flex-wrap:wrap; }
</style>
