<script setup lang="ts">
import { ref, watch } from 'vue'
import {
  COMPARISON_DISCLAIMER,
  type LabComparisonSeries,
  type LabUncomparableHint,
  type ViewTarget,
} from './records'

const props = defineProps<{
  patientKey: string | number
  comparisons: readonly LabComparisonSeries[]
  uncomparableHints: readonly LabUncomparableHint[]
  hasPublishedLab: boolean
  offline?: boolean
}>()

const emit = defineEmits<{
  view: [payload: ViewTarget]
}>()

const open = ref(false)

// 切换就诊卡或撤销授权时立刻收起折叠面板，防止残留前一就诊人的展开状态
watch(
  () => props.patientKey,
  () => {
    open.value = false
  },
)

function openReport(target: ViewTarget) {
  if (props.offline) return
  emit('view', target)
}
</script>

<template>
  <section class="hr-lab-card" aria-label="历史检验结果对照">
    <button
      type="button"
      class="hr-lab-toggle"
      :aria-expanded="open"
      aria-controls="hr-lab-panel"
      data-testid="hr-lab-toggle"
      @click="open = !open"
    >
      <span class="hr-lab-toggle-main">
        <I name="FlaskConical" :size="18" />
        <span class="hr-lab-toggle-title">历史检验结果对照</span>
      </span>
      <span class="hr-lab-toggle-meta">
        <span v-if="comparisons.length" class="hr-lab-pill is-ready">
          可对照 {{ comparisons.length }} 项
        </span>
        <span v-else-if="uncomparableHints.length" class="hr-lab-pill is-hint">
          提示 {{ uncomparableHints.length }} 项
        </span>
        <span v-else class="hr-lab-pill">暂无数据</span>
        <I :name="open ? 'ChevronUp' : 'ChevronDown'" :size="18" />
      </span>
    </button>

    <div
      v-show="open"
      id="hr-lab-panel"
      class="hr-lab-panel"
      role="region"
      aria-label="历史检验对照详情"
    >
      <p class="hr-lab-disclaimer">{{ COMPARISON_DISCLAIMER }}</p>

      <div v-if="comparisons.length" class="hr-series-list">
        <article
          v-for="series in comparisons"
          :key="series.key"
          class="hr-series"
          :data-hr-series="series.metricName"
        >
          <div class="hr-series-head">
            <div class="hr-series-title">
              <strong>{{ series.metricName }}</strong>
              <span class="hr-series-unit">{{ series.unit }}</span>
            </div>
            <div class="hr-series-sub">
              {{ series.itemName }} · 项目 #{{ series.itemId }} · {{ series.points.length }} 次已发布记录
            </div>
          </div>

          <ol class="hr-points">
            <li v-for="point in series.points" :key="point.orderId" class="hr-point">
              <div class="hr-point-top">
                <span class="hr-point-date">
                  {{ point.date }}<span v-if="point.timeText.includes(' ')"> {{ point.timeText.split(' ')[1] }}</span>
                  <small v-if="point.disambiguator"> · {{ point.disambiguator }}</small>
                </span>
                <span class="hr-point-val-wrap">
                  <strong class="hr-point-val">{{ point.rawValue }} {{ point.unit }}</strong>
                  <span
                    v-if="point.flagText"
                    class="hr-point-flag"
                    :class="point.flag ? 'is-' + point.flag.toLowerCase() : ''"
                  >
                    {{ point.flagText }}
                  </span>
                </span>
              </div>

              <div class="hr-bar-track" aria-hidden="true">
                <span class="hr-bar-fill" :style="{ left: point.barStart + '%', width: point.barPercent + '%' }" />
                <span v-if="series.minValue < 0" class="hr-bar-zero" :style="{ left: series.zeroPercent + '%' }" />
              </div>

              <div class="hr-point-foot">
                <span class="hr-point-range">
                  {{ point.rangeText ? '本次参考 ' + point.rangeText : '未提供参考范围' }}
                </span>
                <button
                  type="button"
                  class="hr-inline-btn"
                  :disabled="!!offline"
                  :aria-label="`查看 ${point.date} ${series.metricName} ${point.disambiguator} ${point.rawValue} ${point.unit} 原报告`"
                  @click="openReport(point.target)"
                >
                  查看原报告
                </button>
              </div>
            </li>
          </ol>
        </article>
      </div>

      <div v-else-if="!hasPublishedLab" class="hr-lab-empty">
        暂无已发布的检验报告记录。未发布或审核中的草稿不会纳入历史对照。
      </div>

      <div v-if="uncomparableHints.length" class="hr-hints" data-testid="hr-lab-hints">
        <div class="hr-hints-title">
          <I name="CircleAlert" :size="15" />
          <span>未纳入对照的说明（字段不足或单位不一致）</span>
        </div>
        <ul class="hr-hint-list">
          <li v-for="hint in uncomparableHints" :key="hint.key">
            <strong>{{ hint.itemName }} · {{ hint.metricName }}</strong>：{{ hint.reason }}
          </li>
        </ul>
      </div>
    </div>
  </section>
</template>

<style scoped>
.hr-lab-card {
  border: 1px solid var(--hr-line);
  border-radius: 14px;
  background: var(--hr-bg);
  overflow: hidden;
  min-width: 0;
}

.hr-lab-toggle {
  appearance: none;
  width: 100%;
  min-height: 48px;
  padding: 12px 14px;
  border: 0;
  background: var(--hr-well);
  color: var(--hr-ink);
  font: inherit;
  cursor: pointer;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  text-align: left;
}

.hr-lab-toggle-main,
.hr-lab-toggle-meta {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.hr-lab-toggle-title {
  font-size: 15px;
  font-weight: 700;
}

.hr-lab-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  background: var(--hr-neutral-bg);
  color: var(--hr-neutral-ink);
  white-space: nowrap;
}

.hr-lab-pill.is-ready {
  background: var(--hr-brand-soft);
  color: var(--hr-brand-ink);
}

.hr-lab-pill.is-hint {
  background: var(--hr-warn-bg);
  color: var(--hr-warn-ink);
}

.hr-lab-panel {
  padding: 12px;
  border-top: 1px solid var(--hr-line);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.hr-lab-disclaimer {
  margin: 0;
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--hr-well);
  color: var(--hr-muted);
  font-size: 12px;
  line-height: 1.5;
}

.hr-series-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.hr-series {
  border: 1px solid var(--hr-line);
  border-radius: 10px;
  padding: 10px 12px;
  background: var(--hr-bg);
  min-width: 0;
}

.hr-series-head {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin-bottom: 8px;
}

.hr-series-title {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px;
  color: var(--hr-ink);
  font-size: 15px;
}

.hr-series-unit {
  font-size: 12px;
  font-weight: 600;
  padding: 1px 6px;
  border-radius: 4px;
  background: var(--hr-well);
  color: var(--hr-muted);
}

.hr-series-sub {
  font-size: 12px;
  color: var(--hr-muted);
}

.hr-points {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.hr-point {
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--hr-well);
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.hr-point-top,
.hr-point-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 4px 8px;
}

.hr-point-date {
  font-size: 13px;
  color: var(--hr-text);
  font-variant-numeric: tabular-nums;
}

.hr-point-val-wrap {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.hr-point-val {
  font-size: 15px;
  color: var(--hr-ink);
  font-variant-numeric: tabular-nums;
}

.hr-point-flag {
  font-size: 11px;
  font-weight: 600;
  padding: 1px 6px;
  border-radius: 4px;
  background: var(--hr-neutral-bg);
  color: var(--hr-neutral-ink);
}

.hr-point-flag.is-high,
.hr-point-flag.is-low {
  background: var(--hr-warn-bg);
  color: var(--hr-warn-ink);
}

.hr-bar-track {
  position: relative;
  width: 100%;
  height: 6px;
  border-radius: 999px;
  background: var(--hr-line);
  overflow: hidden;
}

.hr-bar-zero {
  width: 1px;
  background: var(--hr-text);
  position: absolute;
  inset-block: 0;
  transform: translateX(-1px);
}
.hr-bar-fill {
  position: absolute;
  display: block;
  height: 100%;
  border-radius: 999px;
  background: var(--hr-brand);
}

.hr-point-range {
  font-size: 12px;
  color: var(--hr-muted);
  font-variant-numeric: tabular-nums;
}

.hr-inline-btn {
  appearance: none;
  min-height: 44px;
  padding: 0 10px;
  border: 1px solid var(--hr-line);
  border-radius: 8px;
  background: var(--hr-bg);
  color: var(--hr-brand-ink);
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}

.hr-inline-btn:disabled {
  opacity: 0.52;
  cursor: not-allowed;
}

.hr-lab-toggle:focus-visible,
.hr-inline-btn:focus-visible {
  outline: 2px solid var(--hr-brand);
  outline-offset: 2px;
}

.hr-lab-empty {
  font-size: 13px;
  color: var(--hr-muted);
  padding: 8px 4px;
}

.hr-hints {
  padding: 10px;
  border-radius: 10px;
  background: var(--hr-warn-bg);
  border: 1px solid var(--hr-warn-line);
  color: var(--hr-warn-ink);
  font-size: 12px;
  line-height: 1.5;
}

.hr-hints-title {
  display: flex;
  align-items: center;
  gap: 5px;
  font-weight: 700;
  margin-bottom: 6px;
}

.hr-hint-list {
  margin: 0;
  padding-left: 16px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

:global(html.care-large .health-records .hr-lab-toggle-title),
:global(html.care-large .health-records .hr-series-title),
:global(html.care-large .health-records .hr-point-val) {
  font-size: 17px;
}

:global(html.care-large .health-records .hr-inline-btn),
:global(html.care-large .health-records .hr-point-date) {
  font-size: 15px;
}

:global(html.care-large .health-records .hr-lab-disclaimer),
:global(html.care-large .health-records .hr-series-sub),
:global(html.care-large .health-records .hr-point-range),
:global(html.care-large .health-records .hr-hints),
:global(html.care-large .health-records .hr-lab-pill) {
  font-size: 14px;
}
</style>
