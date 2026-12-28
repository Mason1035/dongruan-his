<script setup lang="ts">
import { bars } from './scale'
import { computed, ref } from 'vue'
import type {
  AnomalySeverity,
  DrugConsumptionItem,
  RefundAnomalyItem,
  RefundSummary,
} from './types'
import { formatCount, formatDateTime, formatFen, formatRate } from './format'

const props = defineProps<{
  drugs: DrugConsumptionItem[]
  refunds: RefundSummary
  anomalies: RefundAnomalyItem[]
  totalTransactions: number
}>()

const severityFilter = ref<'ALL' | AnomalySeverity>('ALL')

const chart = computed(() => bars(props.drugs.map(d => d.netAmountFen)))

const sortedDrugs = computed(() =>
  [...props.drugs].sort((a, b) => b.netAmountFen - a.netAmountFen),
)

const filteredAnomalies = computed(() =>
  severityFilter.value === 'ALL'
    ? props.anomalies
    : props.anomalies.filter((a) => a.severity === severityFilter.value),
)

const severityLabel: Record<AnomalySeverity, string> = {
  HIGH: '高风险',
  MEDIUM: '中风险',
  LOW: '低风险',
}

const alertLabel = {
  LOW_STOCK: '低库存',
  EXPIRING_SOON: '近效期',
  EXPIRED: '已过期',
}
</script>

<template>
  <div class="dual-grid">
    <!-- 药品消耗面板 -->
    <section class="panel-card" aria-labelledby="drug-heading">
      <div class="card-head">
        <div>
          <h3 id="drug-heading">药品净消耗</h3>
          <p class="sub">按净消耗金额（元）排序，标注退药与库存预警</p>
        </div>
        <span class="chip teal">{{ sortedDrugs.length }} 个品种</span>
      </div>

      <div v-if="!sortedDrugs.length" class="empty-state" role="status">
        暂无药品消耗记录
      </div>

      <ul v-else class="drug-list">
        <li v-for="d in sortedDrugs" :key="d.drugId" class="drug-row">
          <div class="drug-top">
            <div class="drug-title">
              <strong :title="d.drugName">{{ d.drugName }}</strong>
              <small v-if="d.spec">{{ d.spec }}</small>
              <span v-if="d.stockAlert" class="alert-pill" :class="d.stockAlert">
                {{ alertLabel[d.stockAlert] }}
              </span>
            </div>
            <strong class="drug-amt">{{ formatFen(d.netAmountFen) }}</strong>
          </div>
          <svg class="bar-svg" viewBox="0 0 100 7" preserveAspectRatio="none" aria-hidden="true">
            <rect x="0" y="1" width="100" height="5" rx="2.5" fill="#e8eff3" />
            <rect
              :x="chart.x(d.netAmountFen)"
              y="1"
              :width="chart.width(d.netAmountFen)"
              height="5"
              rx="2.5"
              :fill="d.netAmountFen < 0 ? '#c55838' : '#0f8a61'"
            />
            <path v-if="chart.zero > 0" :d="'M'+chart.zero+' 0v7'" stroke="#657b84" stroke-width=".45" />
          </svg>
          <div class="drug-meta">
            <span>发放 {{ formatCount(d.dispensedQty) }} {{ d.unit }}</span>
            <span>退药 {{ formatCount(d.returnedQty) }} {{ d.unit }}</span>
            <span>净耗 {{ formatCount(d.netQty) }} {{ d.unit }}</span>
            <span v-if="d.availableQty !== undefined">可用 {{ formatCount(d.availableQty) }} {{ d.unit }}</span>
          </div>
        </li>
      </ul>
    </section>

    <!-- 退款异常面板 -->
    <section class="panel-card" aria-labelledby="refund-heading">
      <div class="card-head">
        <div>
          <h3 id="refund-heading">退款与异常监控</h3>
          <p class="sub">
            退款 {{ formatCount(refunds.refundCount) }} 笔 ·
            {{ formatFen(refunds.refundTotalFen) }} · 异常占总交易
            {{ formatRate(refunds.anomalyCount, totalTransactions) }}
          </p>
        </div>
        <div class="sev-filters" role="group" aria-label="按风险等级筛选">
          <button
            v-for="lv in (['ALL', 'HIGH', 'MEDIUM', 'LOW'] as const)"
            :key="lv"
            type="button"
            :aria-pressed="severityFilter === lv"
            :class="{ on: severityFilter === lv }"
            @click="severityFilter = lv"
          >
            {{ lv === 'ALL' ? '全部' : severityLabel[lv] }}
          </button>
        </div>
      </div>

      <div class="refund-summary">
        <div>
          <small>异常事件数</small>
          <strong>{{ formatCount(refunds.anomalyCount) }} 项</strong>
        </div>
        <div>
          <small>异常涉及金额</small>
          <strong class="warn-num">{{ formatFen(refunds.anomalyTotalFen) }}</strong>
        </div>
        <div>
          <small>异常占退款额</small>
          <strong>{{ formatRate(refunds.anomalyTotalFen, refunds.refundTotalFen) }}</strong>
        </div>
      </div>

      <div v-if="!anomalies.length" class="empty-ok" role="status">
        当前周期未发现退款异常
      </div>
      <div v-else-if="!filteredAnomalies.length" class="empty-state" role="status">
        当前筛选等级下无异常记录
      </div>
      <ul v-else class="anomaly-list">
        <li v-for="a in filteredAnomalies" :key="a.id" class="anomaly-row">
          <div class="anm-top">
            <span class="sev-tag" :class="a.severity">{{ severityLabel[a.severity] }}</span>
            <strong class="anm-title" :title="a.title">{{ a.title }}</strong>
            <strong class="anm-amt">{{ formatFen(a.amountFen) }}</strong>
          </div>
          <p class="anm-reason">{{ a.reason }}</p>
          <div class="anm-meta">
            <span>{{ a.unitName }}</span>
            <span>{{ formatCount(a.count) }} 笔</span>
            <span>{{ formatDateTime(a.occurredAt) }}</span>
          </div>
        </li>
      </ul>
    </section>
  </div>
</template>

<style scoped>
.dual-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}
.panel-card {
  background: var(--night-surface, #ffffff);
  border: 1px solid var(--night-edge, #dde6ec);
  border-radius: 16px;
  padding: 20px;
  display: grid;
  gap: 14px;
  align-content: start;
  min-width: 0;
}
.card-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 10px;
  flex-wrap: wrap;
}
h3 {
  margin: 0;
  font-size: 16px;
  color: var(--night-title, #142d43);
}
.sub {
  margin: 3px 0 0;
  font-size: 12.5px;
  color: var(--night-copy, #5c7080);
  line-height: 1.45;
}
.chip {
  font-size: 12px;
  font-weight: 600;
  padding: 3px 10px;
  border-radius: 999px;
  background: var(--night-tint-mint, #e1f5f0);
  color: var(--night-copy-mint, #0b6b50);
}
.drug-list,
.anomaly-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 12px;
}
.drug-row,
.anomaly-row {
  display: grid;
  gap: 6px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--night-edge, #eef2f6);
}
.drug-row:last-child,
.anomaly-row:last-child {
  border-bottom: 0;
  padding-bottom: 0;
}
.drug-top,
.anm-top {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  min-width: 0;
}
.drug-title {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px;
}
.drug-title strong,
.anm-title {
  color: var(--night-title, #142d43);
  overflow-wrap: break-word;
  line-height: 1.4;
}
.drug-title small {
  color: var(--night-subtle, #64748b);
  font-size: 12px;
}
.alert-pill {
  font-size: 11px;
  font-weight: 600;
  padding: 1px 6px;
  border-radius: 5px;
  white-space: nowrap;
}
.alert-pill.LOW_STOCK {
  background: var(--night-tint-amber, #fef3c7);
  color: var(--night-copy-amber, #92400e);
}
.alert-pill.EXPIRING_SOON {
  background: var(--night-tint-amber, #ffedd5);
  color: var(--night-copy-red, #9a3412);
}
.alert-pill.EXPIRED {
  background: var(--night-tint-red, #fee2e2);
  color: var(--night-copy-red, #b91c1c);
}
.drug-amt,
.anm-amt {
  margin-left: auto;
  flex: none;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
  color: var(--night-title, #0f2940);
}
.bar-svg {
  width: 100%;
  height: 7px;
  display: block;
}
.drug-meta,
.anm-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 14px;
  font-size: 12px;
  color: var(--night-copy, #5b7080);
  font-variant-numeric: tabular-nums;
}
.sev-filters {
  display: inline-flex;
  background: var(--night-tint-blue, #f1f5f9);
  padding: 3px;
  border-radius: 8px;
  gap: 2px;
}
.sev-filters button {
  min-height: 28px;
  padding: 0 8px;
  border-radius: 6px;
  font-size: 12px;
  color: var(--night-copy, #475569);
  white-space: nowrap;
}
.sev-filters button.on {
  background: var(--night-surface, #ffffff);
  color: var(--night-title, #0f2940);
  font-weight: 640;
  box-shadow: 0 1px 2px #0f172a18;
}
.refund-summary {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  padding: 12px;
  border-radius: 11px;
  background: var(--night-well, #f8fafc);
  border: 1px solid var(--night-edge, #e6edf2);
}
.refund-summary small {
  display: block;
  font-size: 12px;
  color: var(--night-subtle, #64748b);
}
.refund-summary strong {
  display: block;
  margin-top: 3px;
  font-size: 16px;
  font-variant-numeric: tabular-nums;
  color: var(--night-title, #142d43);
}
.refund-summary .warn-num {
  color: var(--night-copy-amber, #b45309);
}
.anm-title {
  flex: 1;
  min-width: 0;
  font-size: 13.5px;
}
.sev-tag {
  flex: none;
  font-size: 11px;
  font-weight: 650;
  padding: 2px 7px;
  border-radius: 5px;
  white-space: nowrap;
}
.sev-tag.HIGH {
  background: var(--night-tint-red, #fee2e2);
  color: var(--night-copy-red, #b91c1c);
}
.sev-tag.MEDIUM {
  background: var(--night-tint-amber, #fef3c7);
  color: var(--night-copy-amber, #92400e);
}
.sev-tag.LOW {
  background: var(--night-tint-blue, #e0f2fe);
  color: var(--night-copy-blue, #075985);
}
.anm-reason {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.5;
  color: var(--night-copy, #475569);
  overflow-wrap: break-word;
}
.empty-ok,
.empty-state {
  min-height: 120px;
  display: grid;
  place-items: center;
  border-radius: 12px;
  font-size: 13.5px;
}
.empty-ok {
  background: var(--night-well, #ecfdf5);
  color: var(--night-copy-mint, #065f46);
}
.empty-state {
  background: var(--night-well, #f8fafc);
  color: var(--night-subtle, #64748b);
}
@media (max-width: 980px) {
  .dual-grid {
    grid-template-columns: 1fr;
  }
}
@media (max-width: 480px) {
  .refund-summary {
    grid-template-columns: 1fr;
  }
}
</style>
