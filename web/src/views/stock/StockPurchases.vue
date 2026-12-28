<script setup lang="ts">
import { computed, ref } from 'vue'
import { useHis } from '../../store'
import { money } from '../../utils'
import { stamp } from '../../payments'
import { useRecords } from '../../records'
import ListPager from '../ListPager.vue'
import { states, purchaseState, useStockPage, type Purchase, type Supplier } from './supply'
import StockPurchaseForm from './StockPurchaseForm.vue'
import StockReceipt from './StockReceipt.vue'

const props = defineProps<{ supplierId?: number }>()
const emit = defineEmits<{ suppliers: [] }>()
const h = useHis(),
  state = ref('')
const { q, rows, total, page, pages, busy, error, refresh } = useStockPage<Purchase>(
  '/stock/purchases',
  () => ({ state: state.value }),
)
const {
  records,
  error: supplierError,
  busy: loadingSuppliers,
  refresh: loadSuppliers,
} = useRecords<Supplier>(() => '/stock/suppliers')
const enabled = computed(() => records.value.filter((s) => s.enabled))
const formFor = ref<number | undefined>(props.supplierId)
const selected = ref<Purchase>()
const detail = computed(() => rows.value.find((p) => p.id === selected.value?.id) || selected.value)
function reload() {
  void refresh()
  void loadSuppliers()
}
function saved() {
  if (formFor.value !== undefined) {
    q.value = state.value = ''
    page.value = 1
    formFor.value = undefined
  }
  selected.value = undefined
  reload()
}
</script>
<template>
  <div class="toolbar">
    <label class="finder"
      ><I name="Search" :size="17" />
      <input
        type="search"
        v-model="q"
        maxlength="64"
        aria-label="检索采购单"
        placeholder="送货单号、供应商、药品或批号"
      />
    </label>
    <select v-model="state" aria-label="采购单状态">
      <option value="">全部状态</option>
      <option v-for="(v, k) in states" :key="k" :value="k">{{ v }}</option>
    </select>
    <button class="icon-btn" aria-label="刷新采购单" :disabled="busy || loadingSuppliers" @click="reload">
      <I name="RefreshCw" :size="16" />
    </button>
    <button
      class="primary last"
      @click="formFor = 0"
      :disabled="h.restricted('PURCHASE') || !enabled.length || !h.drugs.length || !!supplierError"
    >
      <I name="Plus" :size="17" />新建采购单
    </button>
  </div>
  <p v-if="error || supplierError" role="alert" class="warning">
    {{ error || supplierError }} <button class="link" @click="reload">重试</button>
  </p>
  <div v-else-if="!loadingSuppliers && !enabled.length" class="setup">
    <I name="UsersRound" :size="18" />请先添加或启用供应商。
    <button class="link" @click="emit('suppliers')">前往供应商管理 <I name="ArrowRight" :size="14" /></button>
  </div>
  <div class="scroll" tabindex="0" role="region" aria-label="采购单列表">
    <table class="staff-table">
      <thead>
        <tr>
          <th>采购单 / 送货单号</th>
          <th>供应商</th>
          <th>制单时间 / 经办人</th>
          <th>明细 / 金额</th>
          <th>状态</th>
          <th class="end">操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="p in rows" :key="p.id" class="staff-card">
          <td class="cell-head wrap">
            <b>采购单 #{{ p.id }}</b
            ><small>{{ p.deliveryNo }}</small>
          </td>
          <td data-label="供应商" class="cell-full wrap">
            {{ p.supplierName }}<small>{{ p.supplierCode }}</small>
          </td>
          <td data-label="制单时间 / 经办人" class="cell-full">
            {{ stamp(p.createdAt) }}<small>{{ p.createdBy }}</small>
          </td>
          <td data-label="明细 / 金额">
            <b>{{ money(p.totalFen) }}</b
            ><small>{{ p.lines.length }} 条明细</small>
          </td>
          <td class="cell-status">
            <span class="tag" :class="{ green: p.state === 'RECEIVED', orange: p.state === 'PENDING' }">{{
              purchaseState(p)
            }}</span>
          </td>
          <td class="cell-actions">
            <div class="actions">
              <button class="link" @click="selected = p">
                {{ p.state === 'PENDING' && p.approvalDecision === 'APPROVED' ? '验收入库' : '查看详情' }}
              </button>
            </div>
          </td>
        </tr>
      </tbody>
    </table>
  </div>
  <div v-if="!rows.length && !error" class="empty" role="status">
    <I name="PackageOpen" :size="30" />
    {{ busy ? '正在查询…' : q || state ? '没有匹配的采购单' : '暂无采购单，验收后药品将按批号入库。' }}
  </div>
  <ListPager v-model="page" :total="total" :pages="pages" />
  <StockPurchaseForm
    v-if="formFor !== undefined && records.length"
    :supplier-id="formFor"
    :suppliers="enabled"
    @close="formFor = undefined"
    @saved="saved"
  />
  <StockReceipt
    v-if="detail"
    :order="detail"
    :active="!supplierError && enabled.some((s) => s.id === detail?.supplierId)"
    @close="selected = undefined"
    @saved="saved"
  />
</template>
<style scoped>
.setup {
  margin: 0 22px 16px;
  display: flex;
  gap: 8px;
  padding: 12px 16px;
  align-items: center;
  flex-wrap: wrap;
  background: var(--paper);
  color: var(--text);
  border-radius: 10px;
}
@media (max-width: 768px) {
  .setup {
    margin: 0 14px 12px;
  }
}
</style>
