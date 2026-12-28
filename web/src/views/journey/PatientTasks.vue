<script setup lang="ts">
import { computed } from 'vue'
import { money } from '../../utils'
import { buildPatientTasks, type JourneyTask } from './tasks'
import type { Doctor, Item, ServiceItem, Visit } from '../../types'

const props = defineProps<{
  visit: Visit
  items: Item[]
  doctor?: Doctor
  services?: ServiceItem[]
  offline?: boolean
}>()

const emit = defineEmits<{
  view: [payload: { visitId: number; tab: 'orders' | 'fees'; itemId?: number }]
  pay: [payload: { visitId: number; item?: Item; items: Item[] }]
  guide: [payload: { visitId: number; to?: string; clinic?: number }]
}>()

const isOffline = computed(() => props.offline === true)
const summary = computed(() =>
  buildPatientTasks(props.visit, props.items, props.doctor, props.services),
)

const groups = computed(() =>
  [
    {
      key: 'action' as const,
      title: '现在可以办',
      list: summary.value.action.filter((task) => !isOffline.value || task.tag !== 'RETURN_DOCTOR'),
    },
    { key: 'waiting' as const, title: '等结果', list: summary.value.waiting },
    { key: 'done' as const, title: '已完成', list: summary.value.done },
  ].filter((g) => g.list.length > 0),
)

// 短时防连点保护（防止患者在弱网或触控抖动下连续触发两次跳转/弹框）
let lastEmitAt = 0
function guardClick(fn: () => void) {
  const now = Date.now()
  if (now - lastEmitAt < 250) return
  lastEmitAt = now
  fn()
}

function runPrimary(task: JourneyTask) {
  guardClick(() => {
    if (task.primaryAction === 'pay' && task.item) {
      if (isOffline.value) return
      emit('pay', { visitId: task.visitId, item: task.item, items: [task.item] })
      return
    }
    if (task.primaryAction === 'guide' && (task.guideTo || task.guideClinic)) {
      emit('guide', { visitId: task.visitId, to: task.guideTo, clinic: task.guideClinic })
      return
    }
    emit('view', { visitId: task.visitId, tab: task.detailTab, itemId: task.itemId })
  })
}

function payAll() {
  if (isOffline.value || summary.value.unpaidItems.length < 2) return
  guardClick(() => {
    emit('pay', {
      visitId: summary.value.visitId,
      items: summary.value.unpaidItems,
    })
  })
}

function openDetail(task: JourneyTask) {
  guardClick(() => {
    emit('view', { visitId: task.visitId, tab: task.detailTab, itemId: task.itemId })
  })
}
</script>

<template>
  <section
    v-if="groups.length"
    class="journey-board"
    :data-visit-id="visit.id"
    aria-label="本次就医清单"
  >
    <header v-if="isOffline || !summary.readyToReturn" class="journey-summary" :class="'tone-' + summary.tone" role="status" aria-live="polite">
      <strong class="journey-headline">{{ isOffline ? '就医清单待同步' : summary.headline }}</strong>
      <p class="journey-subtitle" v-if="isOffline">
        {{ summary.unpaidCount ? '当前显示上次记录，重新同步后可缴费。' : '当前显示上次记录，联网更新后再确认回诊信息。' }}
      </p>
      <p class="journey-subtitle" v-else>{{ summary.subtitle }}</p>
      <button
        v-if="summary.unpaidCount > 1"
        type="button"
        class="journey-merge-btn"
        :disabled="isOffline"
        @click="payAll"
      >
        <span>合并缴费 · {{ summary.unpaidCount }} 项</span>
        <span class="journey-total">{{ money(summary.unpaidTotalFen) }}</span>
      </button>
    </header>

    <div v-for="group in groups" :key="group.key" class="journey-group" :data-group="group.key">
      <h3 class="journey-group-title">
        <span>{{ group.title }}</span>
        <em class="journey-count">{{ group.list.length }}</em>
      </h3>

      <ul class="journey-list">
        <li
          v-for="task in group.list"
          :key="task.id"
          class="journey-card"
          :role="task.tag === 'RETURN_DOCTOR' ? 'status' : undefined"
          :class="['journey-' + group.key, 'tag-' + task.tag.toLowerCase()]"
        >
          <div class="journey-card-top">
            <span class="journey-badge">{{ task.badge }}</span>
            <b v-if="task.amountFen != null" class="journey-amount">{{ money(task.amountFen) }}</b>
          </div>

          <strong class="journey-title" :id="'journey-' + task.id">{{ task.title }}</strong>
          <p class="journey-detail">{{ task.detail }}</p>
          <p v-if="task.meta" class="journey-meta">{{ task.meta }}</p>

          <div v-if="task.location && (group.key !== 'waiting' || !task.locationKnown)" class="journey-place"  :class="{ unknown: !task.locationKnown }">
            <svg
              viewBox="0 0 24 24"
              width="15"
              height="15"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <path d="M20 10c0 6-8 12-8 12s-8-6-8-12a8 8 0 0 1 16 0Z" />
              <circle cx="12" cy="10" r="3" />
            </svg>
            <span>{{ task.location }}</span>
          </div>

          <div class="journey-actions">
            <button
              type="button"
              class="journey-btn"
              :aria-describedby="'journey-' + task.id"
              :class="group.key === 'action' && task.primaryAction !== 'view' ? 'primary' : 'secondary'"
              :disabled="task.primaryAction === 'pay' && isOffline"
              @click="runPrimary(task)"
            >
              {{ task.actionLabel }}
            </button>
            <button
              v-if="task.primaryAction && task.primaryAction !== 'view' && task.itemId"
              type="button"
              class="journey-link"
              :aria-describedby="'journey-' + task.id"
              @click="openDetail(task)"
            >
              详情
            </button>
          </div>
        </li>
      </ul>
    </div>
  </section>
</template>

<style scoped>
.journey-board, .journey-summary { scroll-margin-top: 10px; }
.journey-board {
  display: grid;
  gap: 14px;
  min-width: 0;
  margin-top: 12px;
  color: var(--text, #20373c);
}

.journey-summary {
  display: grid;
  gap: 6px;
  padding: 13px 14px;
  border-radius: 14px;
  border: 1px solid var(--night-edge-mint, #a9d9cf);
  background: var(--mint, #ebf7f3);
  color: var(--teal-dark, #0d574e);
  min-width: 0;
}

.journey-summary.tone-waiting {
  border-color: var(--night-edge-blue, #b8d3ea);
  background: var(--night-tint-blue, #eef5fb);
  color: var(--blue, #164f78);
}

.journey-summary.tone-return {
  border-color: var(--night-edge-mint, #45ad97);
  background: var(--mint, #e3f9f2);
  color: var(--teal-dark, #064e44);
}

.journey-summary.tone-action {
  border-color: var(--night-edge-amber, #e4be83);
  background: var(--night-tint-amber, #fff7e6);
  color: var(--night-copy-amber, #7a3e06);
}

.journey-headline {
  font-size: 1.02em;
  font-weight: 700;
  line-height: 1.4;
  overflow-wrap: anywhere;
}

.journey-subtitle {
  margin: 0;
  font-size: 0.92em;
  line-height: 1.55;
  overflow-wrap: anywhere;
}

.journey-merge-btn {
  margin-top: 6px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  width: 100%;
  min-height: 46px;
  padding: 8px 14px;
  border: 0;
  border-radius: 10px;
  background: var(--night-solid-brand, var(--teal, #007666));
  color: #ffffff;
  font-size: 0.95em;
  font-weight: 640;
  cursor: pointer;
}

.journey-merge-btn .journey-total {
  color: inherit;
  font-weight: 750;
  white-space: nowrap;
}
.journey-merge-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.journey-merge-btn:focus-visible,
.journey-btn:focus-visible,
.journey-link:focus-visible {
  outline: 3px solid var(--night-copy-mint, var(--teal, #007666));
  outline-offset: 2px;
}

.journey-group {
  display: grid;
  gap: 8px;
  min-width: 0;
}

.journey-group-title {
  display: flex;
  align-items: center;
  gap: 7px;
  margin: 0;
  font-size: 0.95em;
  font-weight: 700;
  color: var(--ink, #153a3b);
}

.journey-count {
  display: inline-grid;
  place-items: center;
  min-width: 22px;
  height: 22px;
  padding: 0 7px;
  border-radius: 999px;
  font-style: normal;
  font-size: 0.82em;
  font-weight: 650;
  background: var(--night-well, #eef3f5);
  color: var(--mid, #526f70);
}

.journey-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 10px;
  min-width: 0;
}

.journey-card {
  display: grid;
  gap: 6px;
  padding: 13px 14px;
  border-radius: 14px;
  border: 1px solid var(--line, #d6e4e4);
  background: var(--night-surface, #ffffff);
  min-width: 0;
  overflow-wrap: anywhere;
}

.journey-card.journey-action {
  border-color: var(--night-edge-mint, #9cd5c9);
}

.journey-card.tag-rx_rejected,
.journey-card.tag-return_doctor {
  border-color: var(--night-edge-amber, #e0b46f);
  background: var(--night-tint-amber, #fffaf0);
}

.journey-card.tag-return_doctor {
  border-color: var(--night-edge-mint, #4aa996);
  background: var(--mint, #ecf9f4);
}

.journey-card.journey-waiting {
  border-color: var(--night-edge-blue, #bfd5e8);
  background: var(--night-well, #f7fbfe);
}

.journey-card.journey-done {
  background: var(--night-well, #f8fafb);
}

.journey-card-top {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 10px;
}

.journey-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 9px;
  border-radius: 999px;
  font-size: 0.8em;
  font-weight: 660;
  background: var(--mint, #e6f5f1);
  color: var(--teal-dark, #0b5d52);
}

.journey-card.tag-rx_rejected .journey-badge,
.journey-card.tag-unpaid .journey-badge,
.journey-card.tag-rework .journey-badge {
  background: var(--night-tint-amber, #ffeed1);
  color: var(--night-copy-amber, #7a3d06);
}

.journey-card.journey-waiting .journey-badge {
  background: var(--night-tint-blue, #e3f0fb);
  color: var(--blue, #144d77);
}

.journey-card.tag-rework .journey-badge {
  background: var(--night-tint-amber, #ffeed1);
  color: var(--night-copy-amber, #7a3d06);
}

.journey-card.journey-done .journey-badge {
  background: var(--night-surface, #e9eff1);
  color: var(--mid, #476064);
}

.journey-amount {
  font-variant-numeric: tabular-nums;
  font-size: 0.96em;
  color: var(--ink, #153a3b);
}

.journey-title {
  font-size: 0.98em;
  font-weight: 660;
  line-height: 1.45;
  color: var(--ink, #153a3b);
  overflow-wrap: anywhere;
  word-break: break-word;
}

.journey-detail,
.journey-meta {
  margin: 0;
  font-size: 0.88em;
  line-height: 1.5;
  color: var(--mid, #4d676a);
  overflow-wrap: anywhere;
}

.journey-meta {
  font-variant-numeric: tabular-nums;
}

.journey-place {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 0.86em;
  font-weight: 560;
  color: var(--teal-dark, #0f5c52);
  overflow-wrap: anywhere;
}

.journey-place svg {
  flex: none;
}

.journey-place.unknown {
  color: var(--mid, #5a6f73);
}

.journey-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
  margin-top: 2px;
}

.journey-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 44px;
  padding: 0 15px;
  border-radius: 10px;
  font-size: 0.92em;
  font-weight: 620;
  cursor: pointer;
  border: 1px solid transparent;
}

.journey-btn.primary {
  background: var(--night-solid-brand, var(--teal, #007666));
  color: #ffffff;
}

.journey-btn.secondary {
  background: var(--night-surface, #ffffff);
  border-color: var(--line, #c6d9d9);
  color: var(--ink, #183d3d);
}

.journey-btn:disabled {
  opacity: 0.52;
  cursor: not-allowed;
}

.journey-link {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 44px;
  padding: 0 8px;
  border: 0;
  background: transparent;
  color: var(--teal-dark, #0c6257);
  font-size: 0.9em;
  font-weight: 600;
  cursor: pointer;
}

@media screen and (max-width: 360px) {
  .journey-card {
    padding: 12px;
  }

  .journey-actions {
    width: 100%;
  }

  .journey-btn {
    flex: 1 1 auto;
  }
}
</style>
