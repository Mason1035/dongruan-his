<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { Doctor, Item, Visit } from '../../types'
import LabComparison from './LabComparison.vue'
import {
  buildHealthRecords,
  filterHealthTimeline,
  type RecordKindFilter,
  type ViewTarget,
} from './records'

const props = defineProps<{
  patientId: number | null | undefined
  visits: readonly Visit[]
  orders: readonly Item[]
  doctors: readonly Doctor[]
  offline?: boolean
}>()

const emit = defineEmits<{
  view: [payload: ViewTarget]
}>()

const dateFilter = ref('all')
const from = ref(''), to = ref('')
const rangeError = computed(() => dateFilter.value === 'range' && !!to.value && from.value > to.value)
const deptFilter = ref('all')
const kindFilter = ref<RecordKindFilter>('all')

// 切卡或撤权时立刻重置全部筛选状态，避免残留前一就诊人的筛选条件
watch(
  () => props.patientId,
  () => {
    resetFilters()
  },
)

const model = computed(() =>
  buildHealthRecords({
    patientId: props.patientId,
    visits: props.visits,
    orders: props.orders,
    doctors: props.doctors,
    offline: props.offline,
  }),
)

const filteredVisits = computed(() =>
  filterHealthTimeline(model.value.timeline, {
    date: dateFilter.value,
    from: dateFilter.value === 'range' ? from.value : '',
    to: dateFilter.value === 'range' ? to.value : '',
    department: deptFilter.value,
    kind: kindFilter.value,
  }),
)

const hasActiveFilter = computed(
  () => dateFilter.value !== 'all' || deptFilter.value !== 'all' || kindFilter.value !== 'all',
)

const kindOptions: { value: RecordKindFilter; label: string }[] = [
  { value: 'all', label: '全部记录' },
  { value: 'reports', label: '已发布报告' },
  { value: 'rx', label: '处方记录' },
  { value: 'exception', label: '撤销与退款' },
]

function resetFilters() {
  from.value = to.value = ''
  dateFilter.value = 'all'
  deptFilter.value = 'all'
  kindFilter.value = 'all'
}

function emitView(target: ViewTarget) {
  if (props.offline || !model.value.hasCard) return
  emit('view', target)
}
</script>

<template>
  <section class="health-records" aria-label="手机健康档案与健康时间轴">
    <div v-if="offline" class="hr-offline" role="status" data-testid="hr-offline">
      <I name="WifiOff" :size="16" />
      <span>当前网络已断开，暂禁从旧记录进入详情，请恢复联网后再操作。</span>
    </div>

    <div v-if="model.hasCard" class="hr-identity" role="status" aria-live="polite">
      <span class="hr-who">
        <I name="UserRound" :size="16" />
        <strong>{{ model.patientName }}</strong>
        <span class="hr-card-no">就诊卡 #{{ model.patientId }}</span>
      </span>
      <span class="hr-stats">
        {{ model.timeline.length }} 次就诊 · {{ model.totalPublishedReports }} 份已发布报告 ·
        {{ model.totalPrescriptions }} 条处方
      </span>
    </div>

    <div v-if="!model.hasCard" class="hr-empty" role="status">
      <p class="hr-empty-title">未获取到当前就诊卡</p>
      <p class="hr-empty-sub">请先登录或切换有效就诊人后再查看健康时间轴。</p>
    </div>

    <template v-else>
      <LabComparison
        :patient-key="model.patientId ?? 'none'"
        :comparisons="model.comparisons"
        :uncomparable-hints="model.uncomparableHints"
        :has-published-lab="model.hasPublishedLab"
        :offline="!!offline"
        @view="emitView"
      />

      <div class="hr-filters" role="group" aria-label="健康时间轴筛选">
        <div class="hr-filter-head">
          <span class="hr-filter-label">
            <I name="SlidersHorizontal" :size="15" />
            组合筛选
          </span>
          <button
            v-if="hasActiveFilter"
            type="button"
            class="hr-reset-btn"
            @click="resetFilters"
          >
            <I name="RotateCcw" :size="14" />
            清空筛选
          </button>
        </div>

        <div class="hr-filter-grid">
          <label class="hr-field">
            <span>就诊日期</span>
            <select v-model="dateFilter" aria-label="按就诊日期筛选" data-testid="hr-filter-date">
              <option value="all">全部日期</option>
              <option value="range">自选日期范围</option>
              <option v-for="opt in model.dateOptions" :key="opt.value" :value="opt.value">
                {{ opt.label }}
              </option>
            </select>
          </label>

          <label class="hr-field">
            <span>就诊科室</span>
            <select v-model="deptFilter" aria-label="按科室筛选" data-testid="hr-filter-dept">
              <option value="all">全部科室</option>
              <option v-for="dept in model.departmentOptions" :key="dept" :value="dept">
                {{ dept }}
              </option>
            </select>
          </label>

          <template v-if="dateFilter === 'range'">
            <label class="hr-field">开始日期<input type="date" :max="to" v-model="from" /></label>
            <label class="hr-field">结束日期<input type="date" :min="from" v-model="to" /></label>
          </template>
          <label class="hr-field hr-field-wide">
            <span>记录种类</span>
            <select v-model="kindFilter" aria-label="按记录种类筛选" data-testid="hr-filter-kind">
              <option v-for="opt in kindOptions" :key="opt.value" :value="opt.value">
                {{ opt.label }}
              </option>
            </select>
          </label>
        </div>
      </div>

      <p v-if="rangeError" role="alert">结束日期应晚于或等于开始日期。</p>
      <ol v-else-if="filteredVisits.length" class="hr-timeline" aria-label="就诊时间轴">
        <li
          v-for="entry in filteredVisits"
          :key="`${entry.patientId}-${entry.id}`"
          class="hr-node"
          :class="'vt-' + entry.visitTone"
          :data-hr-visit="entry.id"
        >
          <div class="hr-node-head">
            <div class="hr-node-date-row">
              <span class="hr-date" :class="{ 'is-missing': entry.dateMissing }">
                <I name="CalendarDays" :size="15" />
                {{ entry.dateLabel }}
              </span>
              <span class="hr-state-pill" :class="'vt-' + entry.visitTone">
                {{ entry.visitStateLabel }}
              </span>
            </div>

            <div class="hr-node-title">
              <I name="Stethoscope" :size="16" />
              <span>{{ entry.department }} · {{ entry.doctorName }}</span>
            </div>
            <div v-if="entry.room" class="hr-node-meta">诊室：{{ entry.room }}</div>
            <div v-if="entry.missingNotes.length" class="hr-missing-note">
              信息提示：{{ entry.missingNotes.join('、') }}
            </div>
          </div>

          <div v-if="entry.publishedReports.length" class="hr-block">
            <div class="hr-block-title">
              <I name="FileText" :size="14" />
              <span>已发布报告（{{ entry.publishedReports.length }}）</span>
            </div>
            <ul class="hr-item-list">
              <li
                v-for="rep in entry.publishedReports"
                :key="rep.id"
                class="hr-item tone-published"
                :data-hr-item="rep.id"
              >
                <div class="hr-item-top">
                  <span class="hr-item-badge tone-published">{{ rep.badge }}</span>
                  <span v-if="rep.updatedText" class="hr-item-time">{{ rep.updatedText }}</span>
                </div>
                <div class="hr-item-name">{{ rep.title }}</div>
                <div v-if="rep.duplicateName" class="hr-disambig" data-testid="hr-disambig">
                  同名区分：{{ rep.disambiguator }}
                </div>
                <div class="hr-item-meta">{{ rep.objectiveMeta }}</div>
                <button
                  type="button"
                  class="hr-btn hr-btn-primary"
                  :disabled="!!offline"
                  :aria-label="`查看报告 ${rep.title} ${rep.disambiguator}`"
                  @click="emitView(rep.target)"
                >
                  查看报告
                </button>
              </li>
            </ul>
          </div>

          <div v-if="entry.prescriptions.length" class="hr-block">
            <div class="hr-block-title">
              <I name="Pill" :size="14" />
              <span>处方记录（{{ entry.prescriptions.length }}）</span>
            </div>
            <ul class="hr-item-list">
              <li
                v-for="rx in entry.prescriptions"
                :key="rx.id"
                class="hr-item"
                :class="'tone-' + rx.tone"
                :data-hr-item="rx.id"
              >
                <div class="hr-item-top">
                  <span class="hr-item-badge" :class="'tone-' + rx.tone">{{ rx.badge }}</span>
                  <span v-if="rx.updatedText" class="hr-item-time">{{ rx.updatedText }}</span>
                </div>
                <div class="hr-item-name">{{ rx.title }}</div>
                <div v-if="rx.duplicateName" class="hr-disambig">
                  同名区分：{{ rx.disambiguator }}
                </div>
                <div v-if="rx.objectiveMeta" class="hr-item-meta">{{ rx.objectiveMeta }}</div>
                <button
                  type="button"
                  class="hr-btn hr-btn-secondary"
                  :disabled="!!offline"
                  :aria-label="`查看处方 ${rx.title} ${rx.disambiguator}`"
                  @click="emitView(rx.target)"
                >
                  查看处方
                </button>
              </li>
            </ul>
          </div>

          <div v-if="entry.exceptionItems.some((e) => e.kind !== 'RX')" class="hr-block">
            <div class="hr-block-title">
              <I name="CircleAlert" :size="14" />
              <span>已退费 / 已撤销项目</span>
            </div>
            <ul class="hr-item-list">
              <li
                v-for="ex in entry.exceptionItems.filter((e) => e.kind !== 'RX')"
                :key="ex.id"
                class="hr-item tone-exception"
                :data-hr-item="ex.id"
              >
                <div class="hr-item-top">
                  <span class="hr-item-badge tone-exception">{{ ex.badge }}</span>
                  <span v-if="ex.updatedText" class="hr-item-time">{{ ex.updatedText }}</span>
                </div>
                <div class="hr-item-name">{{ ex.title }}</div>
                <div class="hr-item-meta">{{ ex.objectiveMeta }}</div>
              </li>
            </ul>
          </div>

          <p v-if="entry.pendingTechHint" class="hr-pending-hint">
            {{ entry.pendingTechHint }}
          </p>

          <div class="hr-node-actions">
            <button
              type="button"
              class="hr-btn hr-btn-secondary"
              :disabled="!!offline"
              :aria-label="`查看就诊 ${entry.dateLabel} ${entry.department} 项目与报告`"
              @click="emitView({ visitId: entry.id, tab: 'orders' })"
            >
              <I name="FileText" :size="15" />
              项目与报告
            </button>
            <button
              type="button"
              class="hr-btn hr-btn-secondary"
              :disabled="!!offline"
              :aria-label="`查看就诊 ${entry.dateLabel} ${entry.department} 费用明细`"
              @click="emitView({ visitId: entry.id, tab: 'fees' })"
            >
              <I name="ReceiptText" :size="15" />
              费用明细
            </button>
          </div>
        </li>
      </ol>

      <div v-else class="hr-empty" role="status">
        <p class="hr-empty-title">
          {{ hasActiveFilter ? '当前筛选下没有匹配的就诊记录' : '暂无就诊时间轴记录' }}
        </p>
        <p class="hr-empty-sub">
          {{
            hasActiveFilter
              ? '可调整日期、科室或记录种类，或清空筛选查看全部就诊。'
              : '完成挂号、就诊后，已发布报告、处方和费用入口会按时间倒序汇总在这里。'
          }}
        </p>
        <button
          v-if="hasActiveFilter"
          type="button"
          class="hr-btn hr-btn-secondary"
          @click="resetFilters"
        >
          查看全部记录
        </button>
      </div>
    </template>
  </section>
</template>

<style scoped>
.health-records {
  --hr-bg: #ffffff;
  --hr-well: #f3f7f6;
  --hr-ink: #10242c;
  --hr-text: #2c4650;
  --hr-muted: #566e77;
  --hr-line: #d6e2e0;
  --hr-brand: #007366;
  --hr-brand-soft: #e6f4f1;
  --hr-brand-ink: #00544b;
  --hr-warn-bg: #fff6e6;
  --hr-warn-line: #e9c48d;
  --hr-warn-ink: #804806;
  --hr-danger-bg: #fdf1f1;
  --hr-danger-line: #e8b8bc;
  --hr-danger-ink: #9d2834;
  --hr-active-bg: #eef5ff;
  --hr-active-line: #b6d1f3;
  --hr-active-ink: #1b4f8c;
  --hr-neutral-bg: #eef2f5;
  --hr-neutral-ink: #415560;

  box-sizing: border-box;
  width: 100%;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
  color: var(--hr-text);
  font-size: 14px;
  line-height: 1.45;
  overflow-wrap: anywhere;
}

.health-records *,
.health-records *::before,
.health-records *::after {
  box-sizing: border-box;
}

:global(html.dr-night .health-records) {
  --hr-bg: var(--night-surface, #152732);
  --hr-well: var(--night-well, #1b303b);
  --hr-ink: var(--night-title, #f0f8fb);
  --hr-text: var(--night-copy, #d7e5ec);
  --hr-muted: var(--night-subtle, #afc4d0);
  --hr-line: var(--night-edge, #3a5361);
  --hr-brand: var(--night-copy-mint, #75e2ca);
  --hr-brand-soft: var(--night-tint-mint, #123c3c);
  --hr-brand-ink: #acf1db;
  --hr-warn-bg: var(--night-tint-amber, #443421);
  --hr-warn-line: var(--night-edge-amber, #896844);
  --hr-warn-ink: var(--night-copy-amber, #ffcb83);
  --hr-danger-bg: var(--night-tint-red, #48292e);
  --hr-danger-line: var(--night-edge-red, #93535a);
  --hr-danger-ink: var(--night-copy-red, #ffabb0);
  --hr-active-bg: var(--night-tint-blue, #203951);
  --hr-active-line: var(--night-edge-blue, #507398);
  --hr-active-ink: var(--night-copy-blue, #96c4ff);
  --hr-neutral-bg: #223542;
  --hr-neutral-ink: #cad9e1;
}

.hr-offline {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  border-radius: 10px;
  border: 1px solid var(--hr-warn-line);
  background: var(--hr-warn-bg);
  color: var(--hr-warn-ink);
  font-size: 13px;
  font-weight: 600;
}

.hr-identity {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 10px;
  padding: 10px 12px;
  border-radius: 12px;
  background: var(--hr-brand-soft);
  color: var(--hr-brand-ink);
}

.hr-who {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  font-size: 14px;
}

.hr-card-no {
  font-size: 12px;
  padding: 1px 6px;
  border-radius: 6px;
  background: var(--hr-bg);
  color: var(--hr-text);
  font-variant-numeric: tabular-nums;
}

.hr-stats {
  font-size: 12px;
  color: var(--hr-brand-ink);
  font-variant-numeric: tabular-nums;
}

.hr-filters {
  border: 1px solid var(--hr-line);
  border-radius: 14px;
  background: var(--hr-bg);
  padding: 12px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.hr-filter-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.hr-filter-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 14px;
  font-weight: 700;
  color: var(--hr-ink);
}

.hr-reset-btn {
  appearance: none;
  min-height: 44px;
  padding: 0 10px;
  border: 1px solid var(--hr-line);
  border-radius: 8px;
  background: var(--hr-well);
  color: var(--hr-brand-ink);
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.hr-filter-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.hr-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  font-size: 12px;
  color: var(--hr-muted);
}

.hr-field-wide {
  grid-column: span 2;
}

.hr-field input, .hr-field select {
  box-sizing: border-box;
  width: 100%;
  min-width: 0;
  min-height: 44px;
  padding: 6px 8px;
  border: 1px solid var(--hr-line);
  border-radius: 8px;
  background: var(--hr-well);
  color: var(--hr-ink);
  font: inherit;
  font-size: 14px;
}

.hr-timeline {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.hr-node {
  border: 1px solid var(--hr-line);
  border-left: 4px solid var(--hr-brand);
  border-radius: 14px;
  background: var(--hr-bg);
  padding: 12px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
}

.hr-node.vt-cancelled {
  border-left-color: var(--hr-danger-ink);
}

.hr-node.vt-active {
  border-left-color: var(--hr-active-ink);
}

.hr-node-head {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.hr-node-date-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}

.hr-date {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 14px;
  font-weight: 700;
  color: var(--hr-ink);
  font-variant-numeric: tabular-nums;
}

.hr-date.is-missing {
  color: var(--hr-warn-ink);
}

.hr-state-pill {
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

.hr-state-pill.vt-done {
  background: var(--hr-brand-soft);
  color: var(--hr-brand-ink);
}

.hr-state-pill.vt-active {
  background: var(--hr-active-bg);
  color: var(--hr-active-ink);
}

.hr-state-pill.vt-cancelled {
  background: var(--hr-danger-bg);
  color: var(--hr-danger-ink);
}

.hr-node-title {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 15px;
  font-weight: 700;
  color: var(--hr-ink);
}

.hr-node-meta {
  font-size: 12px;
  color: var(--hr-muted);
}

.hr-missing-note {
  padding: 6px 8px;
  border-radius: 8px;
  background: var(--hr-warn-bg);
  color: var(--hr-warn-ink);
  font-size: 12px;
}

.hr-block {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.hr-block-title {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 13px;
  font-weight: 700;
  color: var(--hr-text);
}

.hr-item-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.hr-item {
  border: 1px solid var(--hr-line);
  border-radius: 10px;
  padding: 10px;
  background: var(--hr-well);
  display: flex;
  flex-direction: column;
  gap: 5px;
  min-width: 0;
}

.hr-item.tone-exception {
  border-color: var(--hr-danger-line);
  background: var(--hr-danger-bg);
}

.hr-item-top {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}

.hr-item-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 7px;
  border-radius: 6px;
  font-size: 12px;
  font-weight: 700;
  background: var(--hr-neutral-bg);
  color: var(--hr-neutral-ink);
}

.hr-item-badge.tone-published {
  background: var(--hr-brand-soft);
  color: var(--hr-brand-ink);
}

.hr-item-badge.tone-active {
  background: var(--hr-active-bg);
  color: var(--hr-active-ink);
}

.hr-item-badge.tone-pending {
  background: var(--hr-warn-bg);
  color: var(--hr-warn-ink);
}

.hr-item-badge.tone-exception {
  background: var(--hr-bg);
  color: var(--hr-danger-ink);
}

.hr-item-time {
  font-size: 12px;
  color: var(--hr-muted);
  font-variant-numeric: tabular-nums;
}

.hr-item-name {
  font-size: 15px;
  font-weight: 700;
  color: var(--hr-ink);
}

.hr-disambig {
  display: inline-flex;
  align-self: flex-start;
  padding: 2px 8px;
  border-radius: 6px;
  background: var(--hr-bg);
  color: var(--hr-text);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.hr-item-meta {
  font-size: 12px;
  color: var(--hr-muted);
}

.hr-pending-hint {
  margin: 0;
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--hr-warn-bg);
  color: var(--hr-warn-ink);
  font-size: 12px;
}

.hr-node-actions {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.hr-btn {
  appearance: none;
  min-height: 44px;
  padding: 8px 12px;
  border-radius: 10px;
  border: 1px solid transparent;
  font: inherit;
  font-size: 14px;
  font-weight: 650;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  text-align: center;
  white-space: normal;
}

.hr-btn:disabled {
  opacity: 0.52;
  cursor: not-allowed;
}

.hr-btn-primary {
  background: #007366;
  color: #ffffff;
}

.hr-btn-secondary {
  background: var(--hr-well);
  border-color: var(--hr-line);
  color: var(--hr-ink);
}

.hr-item .hr-btn-secondary {
  background: var(--hr-bg);
}

.health-records :is(button, input, select):focus-visible {
  outline: 2px solid var(--hr-brand);
  outline-offset: 2px;
}

.hr-empty {
  border: 1px dashed var(--hr-line);
  border-radius: 14px;
  background: var(--hr-well);
  padding: 18px 14px;
  text-align: center;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
}

.hr-empty-title {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
  color: var(--hr-ink);
}

.hr-empty-sub {
  margin: 0;
  font-size: 13px;
  color: var(--hr-muted);
}

:global(html.care-large .health-records) {
  font-size: 16px;
}
:global(html.care-large .health-records .hr-node-title),
:global(html.care-large .health-records .hr-item-name),
:global(html.care-large .health-records .hr-who) {
  font-size: 17px;
}
:global(html.care-large .health-records .hr-btn),
:global(html.care-large .health-records .hr-field input),
:global(html.care-large .health-records .hr-field select),
:global(html.care-large .health-records .hr-reset-btn) {
  font-size: 15px;
}
:global(html.care-large .health-records .hr-node-meta),
:global(html.care-large .health-records .hr-item-meta),
:global(html.care-large .health-records .hr-item-time),
:global(html.care-large .health-records .hr-item-badge),
:global(html.care-large .health-records .hr-state-pill),
:global(html.care-large .health-records .hr-stats),
:global(html.care-large .health-records .hr-field),
:global(html.care-large .health-records .hr-disambig),
:global(html.care-large .health-records .hr-pending-hint),
:global(html.care-large .health-records .hr-missing-note),
:global(html.care-large .health-records .hr-offline) {
  font-size: 14px;
}

@media screen and (max-width: 340px) {
  .hr-filter-grid {
    grid-template-columns: minmax(0, 1fr);
  }
  .hr-field-wide {
    grid-column: span 1;
  }
  .hr-node-actions {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
