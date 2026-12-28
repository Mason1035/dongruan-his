<script setup lang="ts">
import { computed } from 'vue'
import type { OperationsReport } from './types'
import {
  formatCount,
  formatDateTime,
  formatDelta,
  formatFen,
  formatMinutes,
  formatRate,
} from './format'
import TrendChart from './TrendChart.vue'
import DepartmentRankPanel from './DepartmentRankPanel.vue'
import DoctorWorkloadPanel from './DoctorWorkloadPanel.vue'
import DrugAndRefundPanel from './DrugAndRefundPanel.vue'

const props = defineProps<{ report: OperationsReport }>()

const s = computed(() => props.report.summary)
const w = computed(() => props.report.waitTime)

const maxBucketCount = computed(() =>
  Math.max(1, ...(w.value.buckets?.map((b) => b.count) ?? [0])),
)

const arrivalRate = computed(() => formatRate(s.value.arrivedVisits, s.value.scheduledVisits))
const noShowRate = computed(() => formatRate(s.value.noShowVisits, s.value.scheduledVisits))
const finishRate = computed(() => formatRate(s.value.finishedVisits, s.value.scheduledVisits))
</script>

<template>
  <article class="ops-board" aria-label="门诊运营大屏">
    <header class="board-head">
      <div class="head-title">
        <h2>{{ report.title || '门诊运营分析大屏' }}</h2>
        <p class="period">
          统计周期：<span>{{ report.periodStart }} 至 {{ report.periodEnd }}</span>
          <span class="dot" aria-hidden="true">·</span>
          更新于 {{ formatDateTime(report.generatedAt) }}
        </p>
      </div>
      <span v-if="report.scopeLabel" class="scope-badge">{{ report.scopeLabel }}</span>
    </header>

    <!-- 核心 KPI 指标带 -->
    <section class="kpi-grid" aria-label="核心运营指标">
      <div class="kpi-card primary">
        <div class="kpi-label">门诊人次</div>
        <strong class="kpi-value">{{ formatCount(s.totalVisits) }}</strong>
        <div class="kpi-foot">
          <span>结诊 {{ formatCount(s.finishedVisits) }}（{{ finishRate }}）</span>
          <span>{{ formatDelta(s.visitDeltaPct) }}</span>
        </div>
      </div>

      <div class="kpi-card">
        <div class="kpi-label">净收金额</div>
        <strong class="kpi-value">{{ formatFen(s.netRevenueFen) }}</strong>
        <div class="kpi-foot">
          <span>收款 {{ formatFen(s.grossRevenueFen) }}</span>
          <span>退款 {{ formatFen(s.refundTotalFen) }}</span>
        </div>
      </div>

      <div class="kpi-card">
        <div class="kpi-label">到诊率</div>
        <strong class="kpi-value">{{ arrivalRate }}</strong>
        <div class="kpi-foot">
          <span>实到 {{ formatCount(s.arrivedVisits) }} / 应到 {{ formatCount(s.scheduledVisits) }}</span>
          <span>退号 {{ formatCount(s.cancelledVisits) }}</span>
        </div>
      </div>

      <div class="kpi-card">
        <div class="kpi-label">爽约率</div>
        <strong class="kpi-value" :class="{ warn: s.noShowVisits > 0 }">{{ noShowRate }}</strong>
        <div class="kpi-foot">
          <span>爽约 {{ formatCount(s.noShowVisits) }} / 应到 {{ formatCount(s.scheduledVisits) }}</span>
          <span>分母 0 时显示 —</span>
        </div>
      </div>

      <div class="kpi-card">
        <div class="kpi-label">平均候诊时长</div>
        <strong class="kpi-value">{{ formatMinutes(w.avgMinutes, w.sampleCount) }}</strong>
        <div class="kpi-foot">
          <span>P90：{{ formatMinutes(w.p90Minutes, w.sampleCount) }}</span>
          <span>样本 {{ formatCount(w.sampleCount) }}</span>
        </div>
      </div>

      <div class="kpi-card">
        <div class="kpi-label">退款异常</div>
        <strong class="kpi-value" :class="{ danger: report.refunds.anomalyCount > 0 }">
          {{ formatCount(report.refunds.anomalyCount) }} 项
        </strong>
        <div class="kpi-foot">
          <span>金额 {{ formatFen(report.refunds.anomalyTotalFen) }}</span>
          <span>总退款 {{ formatCount(report.refunds.refundCount) }} 笔</span>
        </div>
      </div>
    </section>

    <!-- 趋势 + 科室排名 -->
    <div class="main-grid">
      <div class="trend-col">
        <TrendChart :points="report.dailyTrend" />

        <!-- 候诊时长分布（仅在传入 buckets 时展示） -->
        <section v-if="w.buckets && w.buckets.length" class="bucket-card" aria-labelledby="bucket-heading">
          <div class="bucket-head">
            <h3 id="bucket-heading">候诊时长分布</h3>
            <small>样本量 {{ formatCount(w.sampleCount) }}</small>
          </div>
          <div class="bucket-list">
            <div v-for="b in w.buckets" :key="b.label" class="bucket-row">
              <span class="b-label">{{ b.label }}</span>
              <svg class="b-svg" viewBox="0 0 100 10" preserveAspectRatio="none" aria-hidden="true">
                <rect x="0" y="1" width="100" height="8" rx="4" fill="#eef2f6" />
                <rect
                  x="0"
                  y="1"
                  :width="b.count > 0 ? Math.max(3, (b.count / maxBucketCount) * 100) : 0"
                  height="8"
                  rx="4"
                  fill="#0ea5e9"
                />
              </svg>
              <strong class="b-count">{{ formatCount(b.count) }}</strong>
            </div>
          </div>
        </section>
      </div>

      <DepartmentRankPanel :departments="report.departments" />
    </div>

    <!-- 医生工作量 -->
    <DoctorWorkloadPanel :doctors="report.doctors" />

    <!-- 药品消耗与退款异常 -->
    <DrugAndRefundPanel
      :drugs="report.drugs"
      :refunds="report.refunds"
      :anomalies="report.refundAnomalies"
      :total-transactions="s.totalTransactions"
    />
  </article>
</template>

<style scoped>
.ops-board {
  display: grid;
  gap: 18px;
  color: var(--night-title, #1e3547);
  width: 100%;
  min-width: 0;
  container: opsboard / inline-size;
}
.board-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
  flex-wrap: wrap;
  padding: 20px 24px;
  border-radius: 16px;
  background: linear-gradient(120deg, #102a43, #174463);
  color: #f0f9ff;
}
.head-title h2 {
  margin: 0;
  font-size: clamp(19px, 2vw, 26px);
  color: #ffffff;
  letter-spacing: 0.3px;
}
.period {
  margin: 6px 0 0;
  font-size: 13px;
  color: #c6dfed;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
  font-variant-numeric: tabular-nums;
}
.scope-badge {
  font-size: 12px;
  font-weight: 560;
  padding: 5px 12px;
  border-radius: 999px;
  background: #ffffff1f;
  color: #e0f2fe;
  border: 1px solid #ffffff30;
}
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 12px;
}
.kpi-card {
  background: var(--night-surface, #ffffff);
  border: 1px solid var(--night-edge, #dde6ec);
  border-radius: 14px;
  padding: 16px;
  display: grid;
  gap: 6px;
  min-width: 0;
}
.kpi-card.primary {
  background: linear-gradient(135deg, #0b5d56, #0f766e);
  border-color: #0b5d56;
  color: #ecfdf5;
}
.kpi-card.primary .kpi-label,
.kpi-card.primary .kpi-foot {
  color: #ccfbf1;
}
.kpi-card.primary .kpi-value {
  color: #ffffff;
}
.kpi-label {
  font-size: 13px;
  color: var(--night-copy, #526878);
  font-weight: 560;
}
.kpi-value {
  font-size: clamp(20px, 1.8vw, 28px);
  line-height: 1.2;
  color: var(--night-title, #102a43);
  font-variant-numeric: tabular-nums;
  overflow-wrap: break-word;
}
.kpi-value.warn {
  color: var(--night-copy-amber, #b45309);
}
.kpi-value.danger {
  color: var(--night-copy-red, #b91c1c);
}
.kpi-foot {
  display: flex;
  flex-wrap: wrap;
  gap: 2px 10px;
  font-size: 11.5px;
  color: var(--night-copy, #5c7080);
  font-variant-numeric: tabular-nums;
}
.main-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(320px, 1fr);
  gap: 16px;
  align-items: start;
}
.trend-col {
  display: grid;
  gap: 16px;
  min-width: 0;
}
.bucket-card {
  background: var(--night-surface, #ffffff);
  border: 1px solid var(--night-edge, #dde6ec);
  border-radius: 16px;
  padding: 18px 20px;
  display: grid;
  gap: 12px;
}
.bucket-head {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 8px;
}
.bucket-head h3 {
  margin: 0;
  font-size: 15px;
  color: var(--night-title, #142d43);
}
.bucket-head small {
  color: var(--night-subtle, #64748b);
  font-size: 12px;
}
.bucket-list {
  display: grid;
  gap: 9px;
}
.bucket-row {
  display: grid;
  grid-template-columns: minmax(90px, 118px) minmax(0, 1fr) 52px;
  gap: 10px;
  align-items: center;
  font-size: 13px;
}
.b-label {
  color: var(--night-copy, #334e60);
}
.b-svg {
  width: 100%;
  height: 10px;
  display: block;
}
.b-count {
  text-align: right;
  font-variant-numeric: tabular-nums;
  color: var(--night-title, #102a43);
}

@container opsboard (max-width: 1260px) {
  .kpi-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
@container opsboard (max-width: 960px) {
  .main-grid {
    grid-template-columns: 1fr;
  }
}
@container opsboard (max-width: 600px) {
  .kpi-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .board-head {
    padding: 16px;
  }
}
@container opsboard (max-width: 380px) {
  .kpi-grid {
    grid-template-columns: 1fr;
  }
}

@media (prefers-reduced-motion: reduce) {
  .ops-board * {
    transition-duration: 0.01s !important;
    animation-duration: 0.01s !important;
  }
}
</style>
