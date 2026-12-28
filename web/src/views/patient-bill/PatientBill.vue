<script setup lang="ts">
import { computed, ref } from 'vue'
import type { Item, Receipt, Visit } from '../../types'
import { buildPatientBill } from './bill'

const props = defineProps<{
  visit: Visit
  receipts: readonly Receipt[]
  orders: readonly Item[]
}>()

const expanded = ref<string[]>([])

// The parent keys this view by patient and visit. Refreshing the same visit keeps its groups open.
const bill = computed(() => buildPatientBill(props.visit, props.receipts, props.orders))

function isExpanded(key: string): boolean {
  return expanded.value.includes(key)
}

function toggleGroup(key: string) {
  expanded.value = isExpanded(key)
    ? expanded.value.filter((k) => k !== key)
    : [...expanded.value, key]
}
</script>

<template>
  <section class="patient-bill" aria-label="本次费用汇总">
    <div class="pb-hero" :class="'status-' + bill.overallStatus.toLowerCase()">
      <div class="pb-hero-top">
        <span class="pb-label">本次实付</span>
        <span class="pb-status-pill" :class="'is-' + bill.overallStatus.toLowerCase()">
          {{ bill.statusText }}
        </span>
      </div>
      <div class="pb-net" data-testid="bill-net">{{ bill.netText }}</div>
      <p v-if="bill.headline" class="pb-headline">{{ bill.headline }}</p>
      <div class="pb-metrics">
        <div class="pb-metric">
          <span class="pb-metric-label">已支付（{{ bill.paymentCount }} 笔）</span>
          <strong class="pb-metric-val" data-testid="bill-paid">{{ bill.paidText }}</strong>
        </div>
        <div class="pb-metric pb-metric-refund">
          <span class="pb-metric-label">已退款（{{ bill.refundCount }} 笔）</span>
          <strong class="pb-metric-val" data-testid="bill-refunded">{{ bill.refundedText }}</strong>
        </div>
      </div>
      <p class="pb-sim-note">教学模拟，不涉及真实扣款或退款。</p>
    </div>

    <div v-if="bill.unmatchedRefunds.length" class="pb-alert" role="status" data-testid="bill-unmatched">
      <div class="pb-alert-title">
        待核对退款（{{ bill.unmatchedRefunds.length }} 笔）
      </div>
      <ul class="pb-alert-list">
        <li v-for="(u, index) in bill.unmatchedRefunds" :key="index" class="pb-alert-item">
          <div class="pb-row">
            <span class="pb-item-name">{{ u.method }} · {{ u.title }}</span>
            <strong class="pb-refund-amt">{{ u.amountText }}</strong>
          </div>
          <div class="pb-meta">{{ u.timeText }} · {{ u.channelText }}</div>
          <div class="pb-meta">{{ u.reason }}。{{ u.hint }}</div>
        </li>
      </ul>
    </div>

    <div v-if="bill.entries.length" class="pb-list-wrap">
      <div class="pb-section-head">
        <span>付款与退款说明</span>
        <small v-if="bill.mergedGroupCount">点击合并支付可查看各项费用</small>
      </div>
      <ul class="pb-list">
        <li v-for="entry in bill.entries" :key="entry.key" class="pb-card" :class="{ 'is-merged': entry.isMerged }">
          <template v-if="entry.isMerged">
            <button
              type="button"
              class="pb-toggle"
              :aria-expanded="isExpanded(entry.key)"
              :aria-controls="'pb-panel-' + entry.key"
              @click="toggleGroup(entry.key)"
            >
              <span class="pb-toggle-main">
                <span class="pb-entry-title">
                  {{ entry.title }}
                  <span class="pb-count-badge">{{ entry.itemCount }} 项</span>
                </span>
                <span class="pb-entry-status" :class="'es-' + entry.status.toLowerCase()">
                  {{ entry.statusText }}
                </span>
              </span>
              <span class="pb-toggle-amounts">
                <span class="pb-amount-pair">
                  <small v-if="entry.refundedFen > 0">实付</small>
                  <strong>{{ entry.netText }}</strong>
                </span>
                <span class="pb-toggle-cta">
                  {{ isExpanded(entry.key) ? '收起明细' : '展开 ' + entry.itemCount + ' 项' }}
                  <span class="pb-chevron" :class="{ open: isExpanded(entry.key) }" aria-hidden="true">▾</span>
                </span>
              </span>
              <span class="pb-summary">{{ entry.summary }}</span>
              <span class="pb-meta">{{ entry.timeText }} · {{ entry.channelText }}</span>
            </button>

            <div
              v-show="isExpanded(entry.key)"
              :id="'pb-panel-' + entry.key"
              class="pb-sub-panel"
              role="region"
              :aria-label="entry.title + '子项目明细'"
            >
              <ul class="pb-sub-list">
                <li v-for="(sub, index) in entry.items" :key="index" class="pb-sub-item">
                  <div class="pb-row">
                    <span class="pb-item-name">
                      <span class="pb-kind">{{ sub.kindText }}</span>
                      {{ sub.title }}
                    </span>
                    <strong class="pb-sub-amt">{{ sub.paidText }}</strong>
                  </div>
                  <div class="pb-sub-foot">
                    <span class="pb-entry-status is-compact" :class="'es-' + sub.status.toLowerCase()">
                      {{ sub.statusText }}
                    </span>
                    <span v-if="sub.refundedFen > 0" class="pb-meta">
                      已退 {{ sub.refundedText }} · 实付 {{ sub.netText }}
                    </span>
                  </div>
                  <ul v-if="sub.refunds.length" class="pb-refund-trace">
                    <li v-for="(rf, n) in sub.refunds" :key="n" class="pb-refund-row">
                      <div class="pb-row">
                        <span class="pb-refund-label">{{ rf.method }}</span>
                        <strong class="pb-refund-amt">{{ rf.amountText }}</strong>
                      </div>
                      <div class="pb-meta">{{ rf.timeText }} · {{ rf.channelText }}</div>
                    </li>
                  </ul>
                </li>
              </ul>
            </div>
          </template>

          <template v-else>
            <div class="pb-single">
              <div class="pb-row">
                <span class="pb-entry-title">{{ entry.title }}</span>
                <strong class="pb-single-amt">{{ entry.paidText }}</strong>
              </div>
              <div class="pb-single-tags">
                <span class="pb-entry-status is-compact" :class="'es-' + entry.status.toLowerCase()">
                  {{ entry.statusText }}
                </span>
                <span v-if="entry.refundedFen > 0" class="pb-meta">
                  已退 {{ entry.refundedText }} · 实付 {{ entry.netText }}
                </span>
              </div>
              <div class="pb-meta">{{ entry.timeText }} · {{ entry.channelText }}</div>

              <ul v-if="entry.refunds.length" class="pb-refund-trace">
                <li v-for="(rf, n) in entry.refunds" :key="n" class="pb-refund-row">
                  <div class="pb-row">
                    <span class="pb-refund-label">{{ rf.method }}</span>
                    <strong class="pb-refund-amt">{{ rf.amountText }}</strong>
                  </div>
                  <div class="pb-meta">{{ rf.timeText }} · {{ rf.channelText }}</div>
                </li>
              </ul>
            </div>
          </template>
        </li>
      </ul>
    </div>

    <div v-else-if="!bill.unmatchedRefunds.length" class="pb-empty">
      <div class="pb-empty-title">暂无已入账记录</div>
      <p class="pb-meta">支付成功后可在这里查看收退款明细。</p>
    </div>

    <div class="pb-raw-divider">
      <span>逐笔流水与打印凭据</span>
    </div>
  </section>
</template>

<style scoped>
.patient-bill {
  --pb-bg: #ffffff;
  --pb-well: #f2f7f6;
  --pb-ink: #10242c;
  --pb-text: #2a434d;
  --pb-muted: #566e77;
  --pb-line: #d6e2e0;
  --pb-brand: #00796c;
  --pb-brand-soft: #e6f4f1;
  --pb-brand-ink: #005b52;
  --pb-warn-bg: #fff6ea;
  --pb-warn-line: #e9c48d;
  --pb-warn-ink: #8a5308;
  --pb-refund-bg: #fdf1f1;
  --pb-refund-line: #e8b8bc;
  --pb-refund-ink: #9d2834;
  --pb-neutral-bg: #eef2f5;
  --pb-neutral-ink: #415560;

  box-sizing: border-box;
  width: 100%;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
  margin-bottom: 14px;
  color: var(--pb-text);
  font-size: 14px;
  line-height: 1.45;
  overflow-wrap: anywhere;
}

.patient-bill *,
.patient-bill *::before,
.patient-bill *::after {
  box-sizing: border-box;
}

:global(html.dr-night .patient-bill) {
  --pb-bg: var(--night-surface, #152732);
  --pb-well: var(--night-well, #1b303b);
  --pb-ink: var(--night-title, #f0f8fb);
  --pb-text: var(--night-copy, #d7e5ec);
  --pb-muted: var(--night-subtle, #afc4d0);
  --pb-line: var(--night-edge, #3a5361);
  --pb-brand: var(--night-copy-mint, #75e2ca);
  --pb-brand-soft: var(--night-tint-mint, #123c3c);
  --pb-brand-ink: #acf1db;
  --pb-warn-bg: var(--night-tint-amber, #443421);
  --pb-warn-line: var(--night-edge-amber, #896844);
  --pb-warn-ink: var(--night-copy-amber, #ffcb83);
  --pb-refund-bg: var(--night-tint-red, #48292e);
  --pb-refund-line: var(--night-edge-red, #93535a);
  --pb-refund-ink: var(--night-copy-red, #ffabb0);
  --pb-neutral-bg: #203440;
  --pb-neutral-ink: #cad9e1;
}

.pb-hero {
  background: linear-gradient(160deg, var(--pb-brand-soft) 0%, var(--pb-bg) 72%);
  border: 1px solid var(--pb-line);
  border-radius: 14px;
  padding: 14px 16px;
  min-width: 0;
}

.pb-hero.status-full_refund {
  background: linear-gradient(160deg, var(--pb-neutral-bg) 0%, var(--pb-bg) 72%);
}

.pb-hero.status-check_required,
.pb-hero.status-refund_only {
  background: linear-gradient(160deg, var(--pb-refund-bg) 0%, var(--pb-bg) 72%);
  border-color: var(--pb-refund-line);
}

.pb-hero-top {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.pb-label {
  font-size: 13px;
  font-weight: 600;
  color: var(--pb-muted);
}

.pb-status-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  background: var(--pb-brand-soft);
  color: var(--pb-brand-ink);
  border: 1px solid transparent;
}

.pb-status-pill.is-full_refund,
.pb-status-pill.is-no_receipts {
  background: var(--pb-neutral-bg);
  color: var(--pb-neutral-ink);
}

.pb-status-pill.is-partial_refund {
  background: var(--pb-warn-bg);
  color: var(--pb-warn-ink);
  border-color: var(--pb-warn-line);
}

.pb-status-pill.is-check_required,
.pb-status-pill.is-refund_only {
  background: var(--pb-refund-bg);
  color: var(--pb-refund-ink);
  border-color: var(--pb-refund-line);
}

.pb-net {
  margin-top: 6px;
  font-size: 32px;
  line-height: 1.15;
  font-weight: 800;
  color: var(--pb-ink);
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.02em;
  overflow-wrap: anywhere;
}

.pb-headline {
  margin: 6px 0 0;
  font-size: 13px;
  color: var(--pb-text);
}

.pb-metrics {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
  margin-top: 12px;
}

.pb-metric {
  background: var(--pb-bg);
  border: 1px solid var(--pb-line);
  border-radius: 10px;
  padding: 8px 10px;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.pb-metric-label {
  font-size: 12px;
  color: var(--pb-muted);
}

.pb-metric-val {
  font-size: 17px;
  font-weight: 700;
  color: var(--pb-ink);
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}

.pb-metric-refund .pb-metric-val {
  color: var(--pb-refund-ink);
}

.pb-sim-note {
  margin: 10px 0 0;
  padding-top: 8px;
  border-top: 1px dashed var(--pb-line);
  font-size: 12px;
  color: var(--pb-muted);
}

.pb-alert {
  background: var(--pb-warn-bg);
  border: 1px solid var(--pb-warn-line);
  border-radius: 12px;
  padding: 12px 14px;
  color: var(--pb-warn-ink);
}

.pb-alert-title {
  font-weight: 700;
  font-size: 14px;
  margin-bottom: 6px;
}

.pb-alert-list,
.pb-list,
.pb-sub-list,
.pb-refund-trace {
  list-style: none;
  margin: 0;
  padding: 0;
}

.pb-alert-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.pb-alert-item {
  background: var(--pb-bg);
  border: 1px solid var(--pb-warn-line);
  border-radius: 8px;
  padding: 8px 10px;
  color: var(--pb-text);
}

.pb-list-wrap {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.pb-section-head {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 4px 10px;
  padding: 0 2px;
}

.pb-section-head span {
  font-size: 14px;
  font-weight: 700;
  color: var(--pb-ink);
}

.pb-section-head small {
  font-size: 12px;
  color: var(--pb-muted);
}

.pb-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.pb-card {
  background: var(--pb-bg);
  border: 1px solid var(--pb-line);
  border-radius: 12px;
  overflow: hidden;
  min-width: 0;
}

.pb-card.is-merged {
  border-color: var(--pb-brand);
}

.pb-toggle {
  appearance: none;
  width: 100%;
  min-height: 48px;
  border: 0;
  background: transparent;
  padding: 12px 14px;
  text-align: left;
  color: inherit;
  font: inherit;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  justify-content: flex-start;
  gap: 6px;
}

.pb-toggle:hover {
  background: var(--pb-well);
}

.pb-toggle:focus-visible {
  outline: 2px solid var(--pb-brand);
  outline-offset: -2px;
}

.pb-toggle-main,
.pb-toggle-amounts,
.pb-row {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 6px 10px;
  width: 100%;
  min-width: 0;
}

.pb-entry-title {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  font-weight: 700;
  font-size: 15px;
  color: var(--pb-ink);
  min-width: 0;
  flex: 1 1 auto;
}

.pb-count-badge {
  display: inline-flex;
  align-items: center;
  padding: 1px 7px;
  border-radius: 999px;
  background: var(--pb-brand-soft);
  color: var(--pb-brand-ink);
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
}

.pb-amount-pair {
  display: inline-flex;
  align-items: baseline;
  gap: 4px;
  font-variant-numeric: tabular-nums;
}

.pb-amount-pair small {
  font-size: 12px;
  color: var(--pb-muted);
}

.pb-amount-pair strong,
.pb-single-amt,
.pb-sub-amt,
.pb-refund-amt {
  font-size: 16px;
  font-weight: 700;
  color: var(--pb-ink);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.pb-refund-amt {
  color: var(--pb-refund-ink);
}

.pb-toggle-cta {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 28px;
  padding: 2px 10px;
  border-radius: 999px;
  background: var(--pb-brand-soft);
  color: var(--pb-brand-ink);
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
}

.pb-chevron {
  display: inline-block;
  transition: transform 0.15s ease;
}

.pb-chevron.open {
  transform: rotate(180deg);
}

.pb-entry-status {
  display: inline-flex;
  align-items: center;
  padding: 1px 8px;
  border-radius: 6px;
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
  background: var(--pb-brand-soft);
  color: var(--pb-brand-ink);
}

.pb-entry-status.es-partial_refund {
  background: var(--pb-warn-bg);
  color: var(--pb-warn-ink);
}

.pb-entry-status.es-full_refund {
  background: var(--pb-neutral-bg);
  color: var(--pb-neutral-ink);
}

.pb-sub-panel {
  border-top: 1px solid var(--pb-line);
  background: var(--pb-well);
  padding: 10px 12px;
}

.pb-sub-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.pb-sub-item {
  background: var(--pb-bg);
  border: 1px solid var(--pb-line);
  border-radius: 8px;
  padding: 8px 10px;
  min-width: 0;
}

.pb-item-name {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 5px;
  font-weight: 600;
  color: var(--pb-ink);
  flex: 1 1 120px;
  min-width: 0;
  overflow-wrap: anywhere;
}

.pb-kind {
  display: inline-block;
  padding: 0 6px;
  border-radius: 4px;
  background: var(--pb-neutral-bg);
  color: var(--pb-neutral-ink);
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
}

.pb-sub-foot,
.pb-single-tags {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 10px;
  margin-top: 4px;
}

.pb-single {
  padding: 12px 14px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.pb-summary {
  margin: 0;
  width: 100%;
  text-align: left;
  font-size: 13px;
  color: var(--pb-text);
  overflow-wrap: anywhere;
}

.pb-meta {
  width: 100%;
  text-align: left;
  font-size: 12px;
  color: var(--pb-muted);
  overflow-wrap: anywhere;
}

.pb-refund-trace {
  margin-top: 6px;
  padding-left: 10px;
  border-left: 2px solid var(--pb-refund-line);
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.pb-refund-row {
  background: var(--pb-refund-bg);
  border-radius: 6px;
  padding: 6px 8px;
}

.pb-refund-label {
  font-size: 13px;
  font-weight: 600;
  color: var(--pb-refund-ink);
  flex: 1 1 auto;
  min-width: 0;
}

.pb-empty {
  background: var(--pb-well);
  border: 1px dashed var(--pb-line);
  border-radius: 12px;
  padding: 14px;
}

.pb-empty-title {
  font-weight: 700;
  color: var(--pb-ink);
  margin-bottom: 4px;
}

.pb-empty p {
  margin: 0;
}

.pb-raw-divider {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 2px;
  font-size: 12px;
  color: var(--pb-muted);
}

.pb-raw-divider::before,
.pb-raw-divider::after {
  content: '';
  flex: 1 1 auto;
  border-top: 1px dashed var(--pb-line);
}

/* Large text mode for elderly patients */
:global(html.care-large .patient-bill) {
  font-size: 16px;
}
:global(html.care-large .patient-bill .pb-net) {
  font-size: 36px;
}
:global(html.care-large .patient-bill .pb-metric-val) {
  font-size: 19px;
}
:global(html.care-large .patient-bill .pb-entry-title),
:global(html.care-large .patient-bill .pb-amount-pair strong),
:global(html.care-large .patient-bill .pb-single-amt) {
  font-size: 17px;
}
:global(html.care-large .patient-bill .pb-summary),
:global(html.care-large .patient-bill .pb-headline) {
  font-size: 15px;
}
:global(html.care-large .patient-bill .pb-meta),
:global(html.care-large .patient-bill .pb-label),
:global(html.care-large .patient-bill .pb-metric-label),
:global(html.care-large .patient-bill .pb-sim-note),
:global(html.care-large .patient-bill .pb-toggle-cta),
:global(html.care-large .patient-bill .pb-entry-status),
:global(html.care-large .patient-bill .pb-status-pill) {
  font-size: 14px;
}
:global(html.care-large .patient-bill .pb-toggle) {
  min-height: 56px;
}

/* Narrow screens (320px / 360px) stack summary metrics cleanly when large text is on */
@media screen and (max-width: 340px) {
  .pb-hero {
    padding: 12px;
  }
  .pb-net {
    font-size: 28px;
  }
  :global(html.care-large .patient-bill .pb-metrics) {
    grid-template-columns: 1fr;
  }
}

/* Keep native print and PDF strictly limited to original itemized receipts */
@media print {
  .patient-bill {
    display: none !important;
  }
}
</style>
