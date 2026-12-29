<script setup lang="ts">
import { computed } from 'vue'
import type { OperationsReport } from './types'
import { formatCount, formatDateTime, formatDelta, formatFen, formatMinutes, formatRate } from './format'
import TrendChart from './TrendChart.vue'
import DepartmentRankPanel from './DepartmentRankPanel.vue'
import DrugAndRefundPanel from './DrugAndRefundPanel.vue'

const props = defineProps<{ report: OperationsReport }>()
const s = computed(() => props.report.summary)
const w = computed(() => props.report.waitTime)
const arrivalRate = computed(() => formatRate(s.value.arrivedVisits, s.value.scheduledVisits))
const noShowRate = computed(() => formatRate(s.value.noShowVisits, s.value.scheduledVisits))
const finishRate = computed(() => formatRate(s.value.finishedVisits, s.value.scheduledVisits))
const revenue = computed(() => formatFen(s.value.netRevenueFen))
const average = computed(() => formatMinutes(w.value.avgMinutes, w.value.sampleCount))

// 仅合并报表已给出的两个相邻区间。分段口径变化时仍展示原始分布。
const underThirty = computed(() => {
  const [first, second] = w.value.buckets ?? []
  if (first?.label !== '不足 15 分钟' || second?.label !== '15 至不足 30 分钟') return null
  return formatRate(first.count + second.count, w.value.sampleCount)
})
const buckets = computed(() => (w.value.buckets ?? []).map(b => ({
  ...b,
  percent: formatRate(b.count, w.value.sampleCount).replace('.0%', '%'),
  share: w.value.sampleCount > 0 ? b.count / w.value.sampleCount : 0,
})))
</script>

<template>
  <article class="ops-board" aria-label="门诊运营大屏">
    <section class="board-panel kpi-grid" aria-label="核心运营指标">
      <div class="kpi">
        <span>门诊人次</span>
        <strong class="kpi-value">{{ formatCount(s.totalVisits) }}</strong>
        <small>结诊 {{ formatCount(s.finishedVisits) }} 人次</small>
      </div>
      <div class="kpi revenue">
        <span>净收金额</span>
        <strong class="kpi-value"><span :style="{ '--chars': revenue.length }">{{ revenue }}</span></strong>
        <small>退款 {{ formatFen(s.refundTotalFen) }}</small>
      </div>
      <div class="kpi">
        <span>到诊率</span>
        <strong class="kpi-value">{{ arrivalRate }}</strong>
        <small>实到 {{ formatCount(s.arrivedVisits) }} 人</small>
      </div>
      <div class="kpi">
        <span>爽约率</span>
        <strong class="kpi-value" :class="{ warn: s.noShowVisits > 0 }">{{ noShowRate }}</strong>
        <small>爽约 {{ formatCount(s.noShowVisits) }} 人</small>
      </div>
      <div class="kpi">
        <span>平均候诊时长</span>
        <strong class="kpi-value">{{ average.replace(' 分钟', '') }}<span v-if="average !== '—'"> 分钟</span></strong>
        <small>P90 {{ formatMinutes(w.p90Minutes, w.sampleCount) }}</small>
      </div>
      <div class="kpi">
        <span>退款异常</span>
        <strong class="kpi-value" :class="{ alert: report.refunds.anomalyCount > 0 }">
          {{ formatCount(report.refunds.anomalyCount) }} <span>项</span>
        </strong>
        <small>共退款 {{ formatCount(report.refunds.refundCount) }} 笔</small>
      </div>
    </section>

    <div class="main-grid">
      <TrendChart class="board-panel" :points="report.dailyTrend" />
      <DepartmentRankPanel class="board-panel" :departments="report.departments" :doctors="report.doctors" />
    </div>

    <section v-if="buckets.length" class="board-panel bucket-card" aria-labelledby="bucket-heading">
      <div class="bucket-head">
        <h3 id="bucket-heading">候诊时长分布</h3>
        <span>样本量 {{ formatCount(w.sampleCount) }}</span>
      </div>
      <div class="distribution">
        <div v-if="underThirty !== null" class="wait-highlight">
          <strong>{{ underThirty }}</strong>
          <span>候诊不足 30 分钟</span>
        </div>
        <div class="distribution-chart">
          <div class="segments" aria-hidden="true">
            <div v-for="b in buckets" :key="b.label" class="segment" :class="{ sliver: b.share < 0.01 }"
              :style="{width: b.share * 100 + '%'}" :title="b.label + ' · ' + formatCount(b.count) + ' 人次 · ' + b.percent">
              <span v-if="b.share >= 0.08">{{ b.percent }}</span>
            </div>
          </div>
          <ul class="bucket-legend">
            <li v-for="b in buckets" :key="b.label">
              <i aria-hidden="true"></i>
              <span>{{ b.label }}</span>
              <b>{{ formatCount(b.count) }}</b>
              <small :class="{ 'on-bar': b.share >= 0.08 }">{{ b.percent }}</small>
            </li>
          </ul>
        </div>
      </div>
    </section>

    <details class="more">
      <summary>统计口径与明细 <span>{{ report.scopeLabel }}</span></summary>
      <div>
        <span>结诊率 {{ finishRate }}</span>
        <span>门诊人次 {{ formatDelta(s.visitDeltaPct) }}</span>
        <span>应到 {{ formatCount(s.scheduledVisits) }} 人</span>
        <span>退号 {{ formatCount(s.cancelledVisits) }} 人次</span>
        <span>收款 {{ formatFen(s.grossRevenueFen) }}</span>
        <span>异常退款 {{ formatFen(report.refunds.anomalyTotalFen) }}</span>
        <span>候诊样本 {{ formatCount(w.sampleCount) }} 人次</span>
        <span>更新于 {{ formatDateTime(report.generatedAt) }} · 每分钟更新</span>
        <span>分母为零时比率显示为「—」</span>
      </div>
    </details>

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
  grid-template-columns: minmax(0, 1fr);
  gap: var(--board-gap);
  color: var(--text);
  min-width: 0;
  container: opsboard / inline-size;
  --panel-title: clamp(18px, 1.45vw, 23px);
  --panel-copy: clamp(14px, 1.05vw, 17px);
}
.board-panel {
  min-width: 0;
  background: var(--surface);
  border: 1px solid var(--board-line);
  border-radius: 15px;
  padding: 18px var(--board-pad);
}
.kpi-grid {
  display: grid;
  grid-template-columns: 1fr 1.55fr 1.22fr 1.13fr 1.4fr 1.2fr;
  padding: clamp(16px, 1.3cqi, 22px) 0;
}
.kpi {
  min-width: 0;
  padding: 0 clamp(16px, 2.1cqi, 38px);
  position: relative;
  display: grid;
  align-content: start;
  gap: 6px;
  color: var(--ink);
  font-size: var(--panel-copy);
  font-weight: 570;
  overflow-wrap: anywhere;
}
.kpi + .kpi::before {
  content: '';
  position: absolute;
  inset: 6px auto 6px 0;
  border-left: 1px solid var(--board-line);
}
.kpi-value {
  font-size: clamp(26px, 2.7cqi, 42px);
  line-height: 1.22;
  color: var(--board-title);
  font-weight: 720;
  letter-spacing: -.025em;
}
.kpi-value span { font-size: .68em; letter-spacing: 0; white-space: nowrap }
.kpi:first-child .kpi-value, .wait-highlight strong { color: var(--board-accent) }
.kpi:first-child .kpi-value { font-weight: 760 }
/* 较长金额按这列的可用宽度缩放，保留负号和两位小数。 */
.revenue .kpi-value {
  container-type: inline-size;
  display: flex;
  align-items: center;
  min-height: 1.32em;
  font-size: clamp(24px, 2.5cqi, 40px);
  line-height: 1.2;
}
.revenue .kpi-value span { font-size: min(1em, 164cqi / var(--chars)); letter-spacing: inherit }
.kpi-value.warn { color: var(--night-copy-amber, #b45309) }
.kpi-value.alert { color: var(--red) }
.kpi small { color: var(--text); font-size: .94em; font-weight: 450 }
.main-grid { display: grid; grid-template-columns: minmax(0, 1.32fr) minmax(0, 1fr); gap: var(--board-gap) }
.bucket-card { font-size: var(--panel-copy) }
.bucket-head, .distribution, .bucket-legend, .bucket-legend li { display: flex; align-items: center }
.bucket-head { justify-content: space-between; gap: 6px; flex-wrap: wrap }
.bucket-head h3 { font-size: var(--panel-title); font-weight: 680; color: var(--board-title); line-height: 1.35 }
.distribution { gap: 2.3cqi; margin-top: 10px }
.wait-highlight {
  flex: 0 0 17.5%;
  min-width: max-content;
  padding-right: 1.5cqi;
  border-right: 1px solid var(--board-line);
  display: grid;
  gap: 4px;
}
.wait-highlight strong { font-weight: 720; font-size: clamp(32px, 3.25cqi, 50px); line-height: 1.18; letter-spacing: -.03em }
.distribution-chart { min-width: 0; flex: 1 }
.segments { display: flex; height: 30px; border-radius: 8px; overflow: hidden; background: var(--well) }
.segment, .bucket-legend li { --bucket: #00a8e6 }
.segment:nth-child(2), .bucket-legend li:nth-child(2) { --bucket: #68cbf8 }
.segment:nth-child(3), .bucket-legend li:nth-child(3) { --bucket: #84abe8 }
.segment:nth-child(4), .bucket-legend li:nth-child(4) { --bucket: #114a86 }
.segment {
  background: var(--bucket);
  color: #082949;
  font-weight: 680;
  display: grid;
  place-items: center;
  flex: none;
  overflow: hidden;
}
.segment + .segment:not(.sliver) { box-shadow: inset 2px 0 var(--surface) }
.segment:nth-child(4) { color: white }
.bucket-legend { justify-content: space-between; gap: 10px; list-style: none; padding: 0; margin-top: 15px; flex-wrap: wrap }
.bucket-legend li { gap: .55em; font-size: .93em }
.bucket-legend i { width: .95em; height: .95em; border-radius: 50%; background: var(--bucket); flex: none }
.bucket-legend b { font-weight: 660; color: var(--board-title); font-size: 1.08em }
.bucket-legend small { color: var(--text); font-size: .9em }
.bucket-legend .on-bar { position: absolute; white-space: nowrap; clip-path: inset(50%); width: 1px; height: 1px; overflow: hidden }
.more { font-size: 14px; padding: 0 6px }
.more summary { cursor: pointer; color: var(--board-accent); font-weight: 600 }
.more summary span { margin-left: 10px; color: var(--text); font-weight: 400 }
.more div { margin-top: 10px; display: flex; flex-wrap: wrap; gap: 8px 24px }
@container opsboard (max-width: 1120px) {
  .kpi { padding-inline: 1.6cqi }
  .bucket-legend li { gap: .4em; font-size: 13px }
}
@container opsboard (max-width: 949px) {
  .bucket-legend { display: grid; grid-template-columns: 1fr 1fr; margin-top: 10px }
  .wait-highlight { flex-basis: 21% }
  .main-grid { grid-template-columns: minmax(0, 1fr) }
  .kpi-grid {
    grid-template-columns: 1fr 1.25fr 1fr;
    row-gap: 26px;
    background: linear-gradient(var(--board-line),var(--board-line)) center / calc(100% - 6cqi) 1px no-repeat var(--surface);
  }
  .kpi { padding-inline: 3cqi }
  .kpi:nth-child(4)::before { display: none }
  .kpi-value, .revenue .kpi-value { font-size: clamp(23px, 3.48cqi, 30px); line-height: 1.22 }
}
@container opsboard (max-width: 779px) {
  .distribution { display: grid; gap: 14px }
  .wait-highlight { display: flex; align-items: baseline; gap: 12px; border: 0; padding: 0 }
  .segments { height: 22px }
  .segment span { display: none }
  .bucket-legend .on-bar { position: static; clip-path: none; width: auto; height: auto }
}
@container opsboard (max-width: 570px) {
  .board-panel { border-radius: 12px; padding: 14px }
  .kpi-grid { padding: 0; grid-template-columns: .95fr 1.05fr; gap: 0; background: var(--surface) }
  .kpi { gap: 4px; padding: 14px 4cqi }
  .kpi:nth-child(n+3) { border-top: 1px solid var(--board-line) }
  .kpi:nth-child(odd)::before { display: none }
  .kpi:nth-child(even)::before { display: block; inset-block: 16px }
  .kpi-value, .revenue .kpi-value { font-size: clamp(20px, 5.7cqi, 26px) }
  .revenue .kpi-value { font-size: clamp(17px, 5.4cqi, 26px) }
  .kpi small { font-size: 12px }
  .bucket-legend { grid-template-columns: 1fr; gap: 0 }
  .bucket-legend li { font-size: 14px; padding-block: 7px }
  .bucket-legend b { margin-left: auto }
  .bucket-legend small { width: 4.5em; text-align: right }
  .more summary span { display: block; margin: 4px 0 0; font-size: 13px }
}
@media (min-width: 1000px) and (max-height: 960px) {
  .board-panel { padding-block: 15px }
  .ops-board { --panel-title: 20px; --panel-copy: 15px }
  .distribution { margin-top: 8px }
  .bucket-legend { margin-top: 12px }
}
@media (min-width: 1000px) and (max-height: 850px) {
  .ops-board { --panel-title: 18px; --panel-copy: 14px }
  .board-panel { padding-block: clamp(9px, 5vh - 29px, 12px) }
  .kpi { gap: 3px }
  .kpi-value, .revenue .kpi-value { font-size: clamp(24px, 2.5cqi, 32px); min-height: 1.22em }
  .distribution { margin-top: 6px }
  .wait-highlight strong { font-size: 32px }
  .segments { height: 24px }
  .bucket-legend { margin-top: 8px; gap: 6px }
}
</style>
