<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useHis } from '../store'
import { csv } from '../utils'
import { stamp } from '../payments'
import { useRecords, usePages } from '../records'
import type { Movement } from '../types'
import ListPager from './ListPager.vue'

const h = useHis()
interface History extends Movement {
  drugCode?: string
  drugName?: string
  drugUnit?: string
  purchaseId: number | null
  supplierName: string | null
  deliveryNo: string | null
  countId: number | null
  bookQty: number | null
  countedQty: number | null
}
const { records, refresh, error, busy } = useRecords<History>(() => '/movements')
const q = ref(''),
  direction = ref(''),
  source = ref('')
const drugs = computed(() => new Map(h.drugs.map((d) => [d.id, d])))
function lotLine(r: Movement) {
  return r.batches
    .map((p) => p.code + ' · ' + p.expiry + ' · ' + (p.delta > 0 ? '+' : '') + p.delta)
    .join(' / ')
}
const list = computed(() =>
  records.value
    .map((r) => ({ ...r, drug: drugs.value.get(r.drugId) ??
      { code: r.drugCode, name: r.drugName, unit: r.drugUnit } }))
    .filter((r) => {
      if ((direction.value === 'in' && r.delta <= 0) || (direction.value === 'out' && r.delta >= 0))
        return false
      if (
        source.value &&
        source.value !== (r.orderId ? 'rx' : r.purchaseId ? 'purchase' : r.countId ? 'count' : 'other')
      )
        return false
      return [
        '流水 #' + r.id,
        r.supplierName,
        r.deliveryNo,
        r.purchaseId ? '采购单 #' + r.purchaseId : '',
        r.countId ? '盘点 #' + r.countId : '',
        r.drug?.code,
        r.drug?.name,
        r.actor,
        r.reason,
        lotLine(r),
        r.orderId ? '处方 #' + r.orderId : '',
      ]
        .join(' ')
        .toUpperCase()
        .includes(q.value.trim().toUpperCase())
    }),
)
const { page, pages, total, current, reset } = usePages(list)
watch([q, direction, source], reset)
function download() {
  csv('东软云医疗-药品流转-' + h.today, [
    [
      '流水编号',
      '时间',
      '药品编码',
      '药品名称',
      '处方编号',
      '采购单编号',
      '供应商',
      '送货单号',
      '盘点编号',
      '账面数量',
      '实盘数量',
      '变动数量',
      '单位',
      '原因',
      '经办人',
      '批号 / 有效期 / 数量变化',
    ],
    ...list.value.map((r) => [
      r.id,
      stamp(r.createdAt),
      r.drug?.code || '',
      r.drug?.name || '药品 #' + r.drugId,
      r.orderId || '',
      r.purchaseId ?? '',
      r.supplierName ?? '',
      r.deliveryNo ?? '',
      r.countId ?? '',
      r.bookQty ?? '',
      r.countedQty ?? '',
      r.delta,
      r.drug?.unit || '',
      r.reason,
      r.actor,
      lotLine(r),
    ]),
  ])
}
function update() {
  h.pickDay(h.day)
  refresh()
}
</script>
<template>
  <div class="toolbar staff-toolbar-moves">
    <label class="finder"
      ><I name="Search" /><input
        type="search"
        v-model="q"
        placeholder="药品、批号、供应商、单号或经办人"
        aria-label="检索出入库记录"
    /></label>
    <select v-model="direction" aria-label="库存变化方向">
      <option value="">全部方向</option>
      <option value="in">仅入库</option>
      <option value="out">仅出库</option>
    </select>
    <select v-model="source" aria-label="出入库来源">
      <option value="">全部来源</option>
      <option value="rx">处方发退药</option>
      <option value="purchase">采购入库</option>
      <option value="count">批次盘点</option>
      <option value="other">建档和其他调整</option>
    </select>
    <button class="secondary" :disabled="!list.length || !!error" @click="download">
      <I name="Download" :size="15" />导出出入库记录
    </button>
    <span class="muted">跨日期查询最近 500 笔</span>
    <button class="icon-btn last" :disabled="busy" @click="update" aria-label="刷新出入库记录">
      <I name="RefreshCw" :size="16" />
    </button>
  </div>
  <div v-if="error" role="alert" class="warning">{{ error }}</div>
  <div class="scroll" tabindex="0" role="region" aria-label="出入库记录列表">
    <table class="staff-table staff-movements">
      <thead>
        <tr>
          <th>操作时间</th>
          <th>药品名称</th>
          <th>数量变化</th>
          <th>变动原因</th>
          <th>关联单据</th>
          <th>经办人</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="r in current" :key="r.id" class="staff-card">
          <td data-label="操作时间">
            {{ stamp(r.createdAt) }}<small>流水 #{{ r.id }}</small>
          </td>
          <td class="cell-head wrap">
            <b>{{ r.drug?.name || '药品 #' + r.drugId }}</b
            ><small>{{ r.drug?.code }}</small>
          </td>
          <td class="cell-status">
            <strong class="tag" :class="r.delta > 0 ? 'DONE' : 'UNPAID'"
              >{{ r.delta > 0 ? '+' : '' }}{{ r.delta }} {{ r.drug?.unit }}</strong
            >
          </td>
          <td class="cell-full" data-label="变动原因">
            <div class="breakdown">
              {{ r.reason
              }}<small v-for="p in r.batches" :key="p.code"
                >{{ p.code }} · {{ p.expiry }} · {{ p.delta > 0 ? '+' : '' }}{{ p.delta }}</small
              >
            </div>
          </td>
          <td data-label="关联单据" class="wrap">
            <template v-if="r.orderId">处方 #{{ r.orderId }}</template>
            <template v-else-if="r.purchaseId">
              采购单 #{{ r.purchaseId }}<small>{{ r.supplierName }}</small
              ><small>送货单号 {{ r.deliveryNo }}</small>
            </template>
            <template v-else-if="r.countId">
              盘点 #{{ r.countId }}<small>账面 {{ r.bookQty }} → 实盘 {{ r.countedQty }}</small>
            </template>
            <template v-else>—</template>
          </td>
          <td data-label="经办人">{{ r.actor }}</td>
        </tr>
      </tbody>
    </table>
  </div>
  <div v-if="!total && !error" class="empty">{{ busy ? '正在查询…' : '暂无匹配的出入库记录' }}</div>
  <ListPager v-model="page" :pages="pages" :total="total" />
</template>
<style scoped>
.staff-movements td small {
  display: block;
  margin: 3px 0 0;
  overflow-wrap: anywhere;
  white-space: normal;
}
.breakdown {
  overflow-wrap: anywhere;
  white-space: normal;
}
@media (min-width: 769px) {
  .breakdown {
    min-width: 12em;
  }
  .staff-movements td.wrap {
    min-width: 6em;
  }
}
</style>
