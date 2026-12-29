<script setup lang="ts">
import { computed } from 'vue'
import { bays, routePoints, type MapView, type Place } from './wayfindingData'

const props = defineProps<{ view: MapView; rooms: Place[] }>()
defineEmits<{ pick: [room: Place] }>()
const points = computed(() => routePoints(props.view))
// Uniform 18 × 12 viewBox; HTML controls stay legible when the drawing scales down.
const path = computed(() => points.value.map(([x, y], i) => `${i ? 'L' : 'M'}${x},${y}`).join(' '))
const start = computed(() => points.value[0])
const end = computed(() => points.value.at(-1))
</script>

<template>
  <div class="floor-sheet" role="group" :aria-label="`${view.floor}F 楼层平面图`">
    <div class="floor-plan">
      <svg class="plan-svg" viewBox="-9 -5.5 18 12" aria-hidden="true">
        <rect x="-7.8" y="-4.74" width="15.6" height="9.48" rx=".24" fill="var(--surface)" stroke="var(--plan-edge)" stroke-width=".11"/>
        <g v-for="(x, i) in bays" :key="x" :transform="`translate(${x} 0)`">
          <rect x="-2.39" y="-4.52" width="4.78" height="3.91" rx=".16"
            :fill="view.floor === view.targetFloor && i === view.slot ? 'var(--wash)' : 'var(--well)'"/>
          <path d="M-.79,-.6 H-2.45 V-4.57 H2.45 V-.6 H.79" stroke="var(--plan-edge)" stroke-width=".085" fill="none"/>
        </g>
        <g v-for="x in [-5.47, 2.52]" :key="x" :transform="`translate(${x} 2)`" fill="var(--plan-seat)">
          <g v-for="row in [0,1]" :key="row" :transform="`translate(0 ${row * 1.13})`">
            <rect v-for="i in 4" :key="i" :x="(i - 2.5)*.68-.29" width=".58" height=".59" rx=".09"/>
          </g>
        </g>
        <g stroke="var(--plan-edge)" stroke-width=".07" fill="var(--well)">
          <rect x="-3.61" y="2.12" width="2.15" height="1.96" rx=".12"/>
          <rect x="4.48" y="1.61" width="2.37" height="2.45" rx=".12"/>
          <path v-for="n in 7" :key="n" :d="`M4.6 ${1.62+n*.3} h2.12`"/>
        </g>
        <template v-if="view.floor === 1">
          <rect x="-1.51" y="4.55" width="2.96" height="1.27" fill="var(--surface)"/>
          <path d="M-1.56 4.5v1.4h3v-1.4M-.6 4.8v1M-.6 5.11h2M-.6 5.5h2" stroke="var(--plan-edge)" stroke-width=".07" fill="none"/>
        </template>
        <g v-if="start && end">
          <path :d="path" fill="none" stroke="var(--plan-blue)" stroke-width=".15" stroke-linejoin="round"/>
          <path :d="path" fill="none" stroke="white" stroke-width=".04" stroke-dasharray=".16 .16"/>
          <circle :cx="start[0]" :cy="start[1]" r=".23" stroke="white" stroke-width=".075" fill="#008b78"/>
          <circle :cx="end[0]" :cy="end[1]" r=".38" fill="var(--plan-blue)" opacity=".16"/>
          <circle :cx="end[0]" :cy="end[1]" r=".23" stroke="white" stroke-width=".07" fill="var(--plan-blue)"/>
        </g>
      </svg>
      <button v-for="room in rooms" :key="room.name" type="button" class="plan-room"
        :style="{ left: `${50 + bays[room.slot]! / 18 * 100}%` }"
        :aria-pressed="view.floor === view.targetFloor && room.slot === view.slot" @click="$emit('pick', room)">
        <I :name="room.icon" :size="20" />{{ room.name }}
      </button>
      <span class="plan-lift">直梯</span><span class="plan-stairs">扶梯</span>
      <span v-if="view.floor === 1" class="plan-entry">{{ view.mode === 'accessible' ? '无障碍坡道' : '南侧正门' }}</span>
    </div>
  </div>
</template>

<style scoped>
.floor-sheet {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  container-type: size;
  --plan-edge: var(--night-edge-blue, #a6bfd7);
  --plan-blue: var(--night-copy-blue, #2563eb);
  --plan-seat: var(--night-edge-blue, #c6d9ee);
}
/* Landscape: height can constrain the plan well before the viewport gets narrow. */
.floor-plan { position: relative; width: min(100cqw, 139cqh); aspect-ratio: 3/2; container-type: inline-size; }
.plan-svg { width: 100%; height: 100%; display: block; }
.plan-room, .floor-plan span {
  position: absolute;
  transform: translate(-50%, -50%);
  text-align: center;
  line-height: 1.3;
  white-space: nowrap;
}
.plan-room {
  top: 23%;
  font-weight: 600;
  font-size: clamp(13px, 2.4cqw, 19px);
  flex-direction: column;
  color: var(--ink);
  width: 25.5%;
  height: 25%;
  min-height: 44px;
  border-radius: 6px;
}
.plan-room:hover, .plan-room[aria-pressed="true"] { color: white; background: var(--brand); }
.floor-plan span { font-size: clamp(12px, 2.2cqw, 16px); font-weight: 600; padding: 2px 3px; border-radius: 5px; }
.plan-lift, .plan-stairs { left: 35.9%; top: 69.5%; background: var(--well); color: var(--text); }
.plan-lift { top: 71.7%; }
.plan-stairs { left: 81.4%; }
.plan-entry { left: 50%; top: 98%; color: var(--good); }
@container (max-width: 400px) {
  .plan-room { font-size: 12px; gap: 4px; width: 27%; }
  :global(html.care-large .care-app .wayfinder .floor-sheet .plan-room) { font-size: clamp(14px, 5.1cqw, 17px); }
  .plan-room svg { width: 16px; height: 16px; }
  .plan-entry { top: 100%; }
}
</style>
