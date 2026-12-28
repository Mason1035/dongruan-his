<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { Doctor, Item, ServiceItem, Visit } from '../../types'
import { buildReportCenter, filterGroupEntries, type ReportEntry, type ReportFilter } from './reports'

const props = defineProps<{
  activePatientId: number | null | undefined
  visits: readonly Visit[]
  orders: readonly Item[]
  doctors: readonly Doctor[]
  pastDoctors?: readonly Doctor[]
  services: readonly ServiceItem[]
  offline?: boolean
  syncing?: boolean
  busy?: boolean
}>()

const emit = defineEmits<{
  view: [payload: { visitId: number; itemId?: number; tab?: 'orders' | 'fees' }]
  pay: [payload: { visitId: number; itemId?: number }]
}>()

const filter = ref<ReportFilter>('all')
const collapsed = ref<number[]>([])

// Reset filters and collapse state immediately when switching cards or revoking authority.
watch(
  () => props.activePatientId,
  () => {
    filter.value = 'all'
    collapsed.value = []
  },
)

const model = computed(() =>
  buildReportCenter({
    activePatientId: props.activePatientId,
    visits: props.visits,
    orders: props.orders,
    doctors: props.doctors,
    pastDoctors: props.pastDoctors,
    services: props.services,
    offline: props.offline,
    syncing: props.syncing,
    busy: props.busy,
  }),
)

const filterTabs = computed(() => [
  {
    key: 'all' as const,
    label: '全部',
    count: model.value.totalPublished + model.value.totalWaiting + model.value.totalAction + model.value.totalOther,
  },
  { key: 'published' as const, label: '已发布', count: model.value.totalPublished },
  { key: 'waiting' as const, label: '等待结果', count: model.value.totalWaiting },
  { key: 'action' as const, label: '需先办理', count: model.value.totalAction },
])

const visibleGroups = computed(() =>
  model.value.groups
    .map((group) => ({ group, items: filterGroupEntries(group, filter.value) }))
    .filter((pair) => pair.items.length > 0),
)

function isCollapsed(visitId: number): boolean {
  return collapsed.value.includes(visitId)
}

function toggleGroup(visitId: number) {
  collapsed.value = isCollapsed(visitId)
    ? collapsed.value.filter((id) => id !== visitId)
    : [...collapsed.value, visitId]
}

function handlePrimary(entry: ReportEntry) {
  if (entry.primaryAction === 'pay') {
    if (!entry.canPay) return
    emit('pay', { visitId: entry.visitId, itemId: entry.itemId })
    return
  }
  emit('view', { visitId: entry.visitId, itemId: entry.itemId, tab: entry.detailTab })
}

function formatYuan(fen: number): string {
  return '¥' + (fen / 100).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}
</script>

<template>
  <section class="report-center" aria-label="移动端报告中心">
    <p v-if="model.staleNotice" class="rc-stale" role="status" data-testid="rc-stale">
      {{ model.staleNotice }}
    </p>

    <div class="rc-filters" role="group" aria-label="报告状态汇总与筛选">
      <button
        v-for="tab in filterTabs"
        :key="tab.key"
        type="button"
        class="rc-filter-btn"
        :class="['tab-' + tab.key, { active: filter === tab.key }]"
        :aria-pressed="filter === tab.key"
        :data-rc-filter="tab.key"
        @click="filter = tab.key"
      >
        <strong class="rc-count">{{ tab.count }}</strong>
        <span>{{ tab.label }}</span>
      </button>
    </div>

    <div v-if="visibleGroups.length" class="rc-groups">
      <section
        v-for="{ group, items } in visibleGroups"
        :key="`${group.patientId}-${group.visitId}`"
        class="rc-visit-card"
        :class="{ 'is-ongoing': group.isOngoing }"
        :data-rc-visit="group.visitId"
      >
        <button
          type="button"
          class="rc-group-head"
          :aria-expanded="!isCollapsed(group.visitId)"
          :aria-controls="'rc-list-' + group.visitId"
          @click="toggleGroup(group.visitId)"
        >
          <span class="rc-group-title-row">
            <span class="rc-group-title">
              {{ group.department }}
              <template v-if="group.doctorName"> · {{ group.doctorName }}</template>
            </span>
            <span class="rc-visit-tag" :class="'vs-' + group.visitState.toLowerCase()">
              {{ group.visitStateText }}
            </span>
          </span>
          <span class="rc-group-meta-row">
            <span class="rc-meta">{{ group.visitDay }} · {{ items.length }} 项</span>
            <span class="rc-expand-hint">
              {{ isCollapsed(group.visitId) ? '展开' : '收起' }}
              <span class="rc-chevron" :class="{ open: !isCollapsed(group.visitId) }" aria-hidden="true">▾</span>
            </span>
          </span>
        </button>

        <div
          v-if="group.returnStatus !== 'NONE'"
          class="rc-return-banner"
          :class="'rt-' + group.returnStatus.toLowerCase()"
          :data-rc-return="group.returnStatus"
        >
          <div class="rc-return-main">{{ group.returnText }}</div>
          <div class="rc-return-sub">{{ group.returnSubtext }}</div>
          <RouterLink
            v-if="group.returnStatus === 'READY' && group.roomKnown"
            class="rc-return-link"
            :to="{ path: '/guide', query: { clinic: group.doctorId } }"
          >
            查看诊室位置
          </RouterLink>
        </div>

        <ul
          v-show="!isCollapsed(group.visitId)"
          :id="'rc-list-' + group.visitId"
          class="rc-items"
        >
          <li
            v-for="entry in items"
            :key="entry.key"
            class="rc-item"
            :class="'bk-' + entry.bucket"
            :data-rc-bucket="entry.bucket"
            :data-rc-item="entry.itemId"
          >
            <div class="rc-item-top">
              <span class="rc-badge" :class="'bk-' + entry.bucket">{{ entry.badge }}</span>
              <span v-if="entry.updatedText" class="rc-time">{{ entry.updatedText }}</span>
            </div>

            <div class="rc-item-title">{{ entry.title }}</div>

            <div v-if="entry.duplicateName" class="rc-disambig" data-testid="rc-disambig">
              同名项目区分：{{ entry.disambiguator }}
            </div>

            <p class="rc-detail">{{ entry.detailText }}</p>
            <p v-if="entry.objectiveMeta" class="rc-meta-line">{{ entry.objectiveMeta }}</p>

            <div class="rc-actions">
              <template v-if="entry.primaryAction === 'guide' && entry.guideTo">
                <RouterLink
                  class="rc-btn rc-btn-secondary"
                  :to="{ path: '/guide', query: { to: entry.guideTo } }"
                >
                  {{ entry.primaryLabel }}
                </RouterLink>
                <button
                  type="button"
                  class="rc-btn rc-btn-link"
                  :aria-label="'查看详情 · ' + entry.title + (entry.duplicateName ? ' · 项目 ' + entry.itemId : '')"
                  @click="emit('view', { visitId: entry.visitId, itemId: entry.itemId, tab: entry.detailTab })"
                >
                  查看详情
                </button>
              </template>
              <template v-else-if="entry.primaryAction === 'pay'">
                <button
                  type="button"
                  class="rc-btn rc-btn-primary"
                  :disabled="!entry.canPay"
                  :aria-label="entry.ariaLabel"
                  @click="handlePrimary(entry)"
                >
                  {{ entry.primaryLabel }}
                  <span v-if="entry.amountFen != null"> {{ formatYuan(entry.amountFen) }}</span>
                </button>
                <button
                  type="button"
                  class="rc-btn rc-btn-link"
                  :aria-label="'查看详情 · ' + entry.title"
                  @click="emit('view', { visitId: entry.visitId, itemId: entry.itemId, tab: 'orders' })"
                >
                  查看详情
                </button>
              </template>
              <button
                v-else
                type="button"
                class="rc-btn"
                :class="entry.bucket === 'published' ? 'rc-btn-primary' : 'rc-btn-secondary'"
                :aria-label="entry.ariaLabel"
                @click="handlePrimary(entry)"
              >
                {{ entry.primaryLabel }}
              </button>
            </div>
          </li>
        </ul>
      </section>
    </div>

    <div v-else class="rc-empty">
      <div class="rc-empty-title">
        {{ filter === 'all' ? '暂无检查检验报告记录' : '当前筛选下没有项目' }}
      </div>
      <p class="rc-meta">
        {{
          filter === 'all'
            ? '医生开立检查、检验或处置项目后，已发布报告、待出结果和待办理项目会按就诊展示在这里。'
            : '可切换至「全部」查看其他状态的项目。'
        }}
      </p>
      <button
        v-if="filter !== 'all'"
        type="button"
        class="rc-btn rc-btn-secondary"
        @click="filter = 'all'"
      >
        查看全部
      </button>
    </div>
  </section>
</template>

<style scoped>
.report-center {
  --rc-bg: #ffffff;
  --rc-well: #f3f7f6;
  --rc-ink: #10242c;
  --rc-text: #2c4650;
  --rc-muted: #566e77;
  --rc-line: #d6e2e0;
  --rc-brand: #007366;
  --rc-brand-soft: #e6f4f1;
  --rc-brand-ink: #00544b;
  --rc-wait-bg: #fff6e6;
  --rc-wait-line: #e9c48d;
  --rc-wait-ink: #804806;
  --rc-action-bg: #eef5ff;
  --rc-action-line: #b6d1f3;
  --rc-action-ink: #1b4f8c;
  --rc-neutral-bg: #eef2f5;
  --rc-neutral-ink: #415560;
  --rc-ready-bg: #e7f6f1;
  --rc-ready-line: #8ad0bd;
  --rc-ready-ink: #0b5446;

  box-sizing: border-box;
  width: 100%;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
  color: var(--rc-text);
  font-size: 14px;
  line-height: 1.45;
  overflow-wrap: anywhere;
}

.report-center *,
.report-center *::before,
.report-center *::after {
  box-sizing: border-box;
}

:global(html.dr-night .report-center) {
  --rc-bg: var(--night-surface, #152732);
  --rc-well: var(--night-well, #1b303b);
  --rc-ink: var(--night-title, #f0f8fb);
  --rc-text: var(--night-copy, #d7e5ec);
  --rc-muted: var(--night-subtle, #afc4d0);
  --rc-line: var(--night-edge, #3a5361);
  --rc-brand: var(--night-copy-mint, #75e2ca);
  --rc-brand-soft: var(--night-tint-mint, #123c3c);
  --rc-brand-ink: #acf1db;
  --rc-wait-bg: var(--night-tint-amber, #443421);
  --rc-wait-line: var(--night-edge-amber, #896844);
  --rc-wait-ink: var(--night-copy-amber, #ffcb83);
  --rc-action-bg: var(--night-tint-blue, #203951);
  --rc-action-line: var(--night-edge-blue, #507398);
  --rc-action-ink: var(--night-copy-blue, #96c4ff);
  --rc-neutral-bg: #223542;
  --rc-neutral-ink: #cad9e1;
  --rc-ready-bg: var(--night-tint-mint, #123c3c);
  --rc-ready-line: var(--night-edge-mint, #377b70);
  --rc-ready-ink: #acf1db;
}

.rc-stale {
  margin: 0;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--rc-wait-bg);
  border: 1px solid var(--rc-wait-line);
  color: var(--rc-wait-ink);
  font-size: 13px;
  font-weight: 600;
}

.rc-filters {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 6px;
}

.rc-filter-btn {
  appearance: none;
  min-height: 52px;
  padding: 6px 4px;
  border-radius: 12px;
  border: 1px solid var(--rc-line);
  background: var(--rc-well);
  color: var(--rc-text);
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  min-width: 0;
  text-align: center;
}

.rc-filter-btn.tab-published .rc-count {
  color: var(--rc-brand-ink);
}

.rc-filter-btn.tab-waiting .rc-count {
  color: var(--rc-wait-ink);
}

.rc-filter-btn.tab-action .rc-count {
  color: var(--rc-action-ink);
}

.rc-filter-btn.active {
  background: var(--rc-brand-soft);
  border-color: var(--rc-brand);
  color: var(--rc-brand-ink);
}

.rc-filter-btn:focus-visible,
.rc-group-head:focus-visible,
.rc-btn:focus-visible,
.rc-return-link:focus-visible {
  outline: 2px solid var(--rc-brand);
  outline-offset: 2px;
}

.rc-count {
  font-size: 19px;
  line-height: 1.1;
  font-variant-numeric: tabular-nums;
  color: var(--rc-ink);
}

.rc-groups {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.rc-visit-card {
  background: var(--rc-bg);
  border: 1px solid var(--rc-line);
  border-radius: 14px;
  overflow: hidden;
  min-width: 0;
}

.rc-visit-card.is-ongoing {
  border-color: var(--rc-brand);
}

.rc-group-head {
  appearance: none;
  width: 100%;
  min-height: 48px;
  border: 0;
  background: var(--rc-well);
  padding: 10px 14px;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
}

.rc-group-title-row,
.rc-group-meta-row,
.rc-item-top {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 8px;
  width: 100%;
  min-width: 0;
}

.rc-group-title {
  font-size: 15px;
  font-weight: 700;
  color: var(--rc-ink);
  flex: 1 1 auto;
  min-width: 0;
}

.rc-visit-tag {
  padding: 1px 8px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
  background: var(--rc-neutral-bg);
  color: var(--rc-neutral-ink);
}

.rc-visit-tag.vs-in_visit {
  background: var(--rc-brand-soft);
  color: var(--rc-brand-ink);
}

.rc-meta,
.rc-time,
.rc-meta-line {
  font-size: 12px;
  color: var(--rc-muted);
  margin: 0;
}

.rc-expand-hint {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  font-size: 12px;
  font-weight: 600;
  color: var(--rc-brand-ink);
  white-space: nowrap;
}

.rc-chevron {
  display: inline-block;
  transition: transform 0.15s ease;
}

.rc-chevron.open {
  transform: rotate(180deg);
}

.rc-return-banner {
  margin: 10px 12px 0;
  padding: 10px 12px;
  border-radius: 10px;
  border: 1px solid var(--rc-wait-line);
  background: var(--rc-wait-bg);
  color: var(--rc-wait-ink);
}

.rc-return-banner.rt-ready {
  border-color: var(--rc-ready-line);
  background: var(--rc-ready-bg);
  color: var(--rc-ready-ink);
}

.rc-return-main {
  font-weight: 700;
  font-size: 14px;
}

.rc-return-sub {
  margin-top: 2px;
  font-size: 12px;
}

.rc-return-link {
  display: inline-flex;
  align-items: center;
  min-height: 44px;
  margin-top: 2px;
  font-size: 13px;
  font-weight: 700;
  color: inherit;
  text-decoration: underline;
}

.rc-items {
  list-style: none;
  margin: 0;
  padding: 10px 12px 12px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.rc-item {
  border: 1px solid var(--rc-line);
  border-radius: 10px;
  padding: 10px 12px;
  background: var(--rc-bg);
  display: flex;
  flex-direction: column;
  gap: 5px;
  min-width: 0;
}

.rc-item.bk-published {
  border-color: var(--rc-ready-line);
}

.rc-item.bk-waiting {
  border-color: var(--rc-wait-line);
}

.rc-item.bk-action {
  border-color: var(--rc-action-line);
}

.rc-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: 6px;
  font-size: 12px;
  font-weight: 700;
  background: var(--rc-neutral-bg);
  color: var(--rc-neutral-ink);
}

.rc-badge.bk-published {
  background: var(--rc-brand-soft);
  color: var(--rc-brand-ink);
}

.rc-badge.bk-waiting {
  background: var(--rc-wait-bg);
  color: var(--rc-wait-ink);
}

.rc-badge.bk-action {
  background: var(--rc-action-bg);
  color: var(--rc-action-ink);
}

.rc-item-title {
  font-size: 15px;
  font-weight: 700;
  color: var(--rc-ink);
  overflow-wrap: anywhere;
}

.rc-disambig {
  display: inline-flex;
  align-self: flex-start;
  padding: 2px 8px;
  border-radius: 6px;
  background: var(--rc-well);
  color: var(--rc-text);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.rc-detail {
  margin: 0;
  font-size: 13px;
  color: var(--rc-text);
}

.rc-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 4px;
}

.rc-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 44px;
  padding: 0 14px;
  border-radius: 10px;
  font: inherit;
  font-size: 14px;
  font-weight: 650;
  cursor: pointer;
  text-decoration: none;
  border: 1px solid transparent;
  white-space: normal;
  text-align: center;
}

.rc-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.rc-btn-primary {
  background: #007366;
  color: #ffffff;
}

.rc-btn-secondary {
  background: var(--rc-well);
  border-color: var(--rc-line);
  color: var(--rc-ink);
}

.rc-btn-link {
  background: transparent;
  color: var(--rc-brand-ink);
  padding: 0 10px;
}

.rc-empty {
  background: var(--rc-well);
  border: 1px dashed var(--rc-line);
  border-radius: 12px;
  padding: 18px 14px;
  text-align: center;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
}

.rc-empty-title {
  font-size: 15px;
  font-weight: 700;
  color: var(--rc-ink);
}

:global(html.care-large .report-center) {
  font-size: 16px;
}
:global(html.care-large .report-center .rc-item-title),
:global(html.care-large .report-center .rc-group-title),
:global(html.care-large .report-center .rc-return-main) {
  font-size: 17px;
}
:global(html.care-large .report-center .rc-detail),
:global(html.care-large .report-center .rc-btn),
:global(html.care-large .report-center .rc-filter-btn) {
  font-size: 15px;
}
:global(html.care-large .report-center .rc-badge),
:global(html.care-large .report-center .rc-meta),
:global(html.care-large .report-center .rc-meta-line),
:global(html.care-large .report-center .rc-disambig),
:global(html.care-large .report-center .rc-time),
:global(html.care-large .report-center .rc-return-sub),
:global(html.care-large .report-center .rc-stale) {
  font-size: 14px;
}

@media screen and (max-width: 340px) {
  .rc-filters {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .rc-items {
    padding: 8px 10px 10px;
  }
  .rc-actions .rc-btn {
    flex: 1 1 auto;
  }
}
</style>
