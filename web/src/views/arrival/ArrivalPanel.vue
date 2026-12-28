<script setup lang="ts">
import { computed } from 'vue'
import { buildArrivalView, type ArrivalInput } from './arrival'

const props = defineProps<ArrivalInput>()

const emit = defineEmits<{
  checkIn: [visitId: number]
  remind: [visitId: number]
  reschedule: [visitId: number]
}>()

const view = computed(() => buildArrivalView(props))
</script>

<template>
  <div
    v-if="view.visible"
    class="care-next arrival-panel"
    :class="[
      'stage-' + view.stage.toLowerCase(),
      { urgent: view.urgent, 'is-stale': view.stale },
    ]"
    :data-arrival-stage="view.stage"
  >
    <div role="status" aria-live="polite" aria-atomic="true">
      <div :key="view.announceKey">
        <p v-if="view.stale" class="ap-stale" data-testid="arrival-stale">
          {{ view.staleNotice }}
        </p>
        <template v-else>
          <p v-if="view.stage === 'OPEN'" class="ap-meta">{{ view.meta }}</p>
          <p v-if="view.canRemind" class="ap-headline">
            <span class="ap-window">{{ view.stage === 'FUTURE' ? '就诊当天' : '今天' }}报到时间</span>
            <span class="ap-window">{{ view.meta }}</span>
          </p>
          <p v-else class="ap-headline">
            <I v-if="view.stage === 'CALLED'" name="Bell" :size="19" />
            {{ view.headline }}
          </p>
          <p v-if="view.nextStep" class="ap-next">{{ view.nextStep }}</p>
          <p v-if="view.stage==='WAITING' && visit.estimatedMinutes && visit.sampleIntervals" class="ap-next">
            预计还需约 {{visit.estimatedMinutes}} 分钟 · 按本诊室近期 {{visit.sampleIntervals}} 个接诊间隔估算，以实际叫号为准
          </p>
          <p v-if="view.substituteText" class="ap-sub">{{ view.substituteText }}</p>
        </template>
      </div>
    </div>

    <button
      v-if="view.stage === 'SUSPENDED'"
      type="button"
      class="primary ap-action"
      :disabled="!view.canReschedule"
      @click="emit('reschedule', visit.id)"
    >
      {{ view.rescheduleLabel }}
    </button>

    <button
      v-else-if="view.stage === 'OPEN'"
      type="button"
      class="primary ap-action"
      :disabled="!view.canCheckIn"
      @click="emit('checkIn', visit.id)"
    >
      <I name="TicketCheck" />{{ view.checkInLabel }}
    </button>

    <button
      v-else-if="view.canRemind"
      type="button"
      class="link reminder ap-remind"
      @click="emit('remind', visit.id)"
    >
      <I name="CalendarPlus" :size="17" />{{ view.remindLabel }}
    </button>
  </div>
</template>

<style scoped>
.arrival-panel {
  width: 100%;
  min-width: 0;
  border-radius: 12px;
  background: var(--night-tint-mint, #ebf7f3);
  color: var(--night-copy-mint, #185951);
  padding: 13px 15px;
  margin: 0 0 14px;
  text-align: left;
  font-size: 15px;
  line-height: 1.5;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.arrival-panel.urgent {
  background: var(--night-tint-amber, #fff3dd);
  color: var(--night-copy-amber, #753804);
}
.arrival-panel.stage-called:not(.is-stale) {
  box-shadow: inset 0 0 0 1px var(--night-edge-amber, #e9b765);
}
.arrival-panel.is-stale, .arrival-panel.stage-cancelled {
  background: var(--night-surface, #f0f4f5);
  color: var(--night-copy, #415765);
}
.arrival-panel p { margin: 0; color: inherit; }
.ap-headline {
  font-size: 1.06em;
  font-weight: 650;
  text-wrap: balance;
}
.ap-window { display: inline-block; white-space: nowrap; }
.ap-headline svg { vertical-align: -3px; }
.stage-called .ap-headline { font-size: 1.16em; }
.arrival-panel .ap-next, .arrival-panel .ap-sub { margin-top: 4px; font-size: .95em; }
.arrival-panel .ap-meta { margin-bottom: 3px; font-size: .91em; }
.ap-sub { font-weight: 600; }
.ap-action {
  width: 100%;
  min-height: 48px;
  margin-top: 10px;
  justify-content: center;
  font-size: 1.08em;
}
.ap-action:focus-visible, .ap-remind:focus-visible {
  outline: 2px solid currentColor;
  outline-offset: 2px;
}
.ap-remind {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 44px;
  margin: 4px 0 -6px;
  padding: 4px 0;
  font-size: .95em;
  text-align: left;
  white-space: normal;
}
:global(html.care-large .arrival-panel) { font-size: 17px; }
@media screen and (max-width: 374px) and (max-height: 740px) {
  .arrival-panel { padding: 9px 10px; margin-bottom: 8px; line-height: 1.42; }
  .ap-action { margin-top: 8px; }
  .stage-open .ap-meta { margin-bottom: 0; }
  .stage-open .ap-next { margin-top: 0; }
}
</style>
