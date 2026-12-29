<script setup lang="ts">
import { computed } from 'vue'
import { Accessibility } from 'lucide-vue-next'
import { useHis } from '../../store'
import { buildRouteSegments, type Place, type RouteMode } from './wayfindingData'

const props = defineProps<{ target: Place; activeFloor: number; mode: RouteMode }>()
defineEmits<{ toggle: []; preview: [floor: number] }>()
const h = useHis()
const steps = computed(() => buildRouteSegments(props.target, props.mode))
const department = computed(() => h.board.doctors.filter((d) => d.department === props.target.name))
const prefix = computed(() => `${props.target.floor}F · `)
const here = computed(() => department.value.filter((d) => d.room.startsWith(prefix.value)))
const moved = computed(() => department.value.filter((d) => !d.room.startsWith(prefix.value)))
</script>

<template>
  <section class="route-card" aria-label="路线指引">
    <div class="route-top">
      <h2 aria-live="polite"><I name="Navigation" :size="18" />{{ target.floor }}F · {{ target.name }}</h2>
      <div class="quick-flags">
        <button type="button" :aria-pressed="mode === 'accessible'" @click="$emit('toggle')">
          <Accessibility :size="17" aria-hidden="true"/>无障碍
          <span class="switch" aria-hidden="true"></span>
        </button>
      </div>
    </div>
    <div v-if="moved.length" class="route-warning" role="alert">
      <strong><I name="CircleAlert" :size="16" /> 部分诊室另有安排</strong>
      <p v-for="d of moved" :key="d.id">{{ d.name }} · {{ d.room }}</p>
      请以就诊凭证地址为准。
    </div>
    <ol aria-live="polite">
      <li v-for="(step, i) in steps" :key="i">
        <button type="button" :aria-label="`查看 ${step.floor}F，${step.title}`" @click="$emit('preview', step.floor)">
          <span class="node">
            <I v-if="i === steps.length - 1" name="MapPin" :size="19" :weight="2.4"/>
            <I v-else-if="i" name="ArrowUp" :size="17" :weight="2.4"/>
          </span>
          <span>
            <strong>{{ step.title }}</strong>
            <span class="direction">{{ step.detail }}</span>
          </span>
          <I v-if="step.floor !== activeFloor" name="ChevronRight" class="jump" :size="16"/>
        </button>
      </li>
    </ol>
    <div v-if="here.length" class="consultations">
      <div v-for="d in here" :key="d.id">
        <b>{{ d.room.slice(prefix.length) }}</b>
        <strong>{{ d.name }}</strong>
        <span>{{ d.title }}</span>
      </div>
    </div>
  </section>
</template>

<style scoped>
.route-card {
  padding: var(--gutter);
  min-width: 0;
  border-top: 1px solid var(--line);
  overflow-wrap: anywhere;
}
.route-top, h2, .route-top button, .route-warning strong, .consultations div {
  display: flex;
  align-items: center;
  gap: 7px;
}
.route-top {
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 4px;
  margin: -4px 0 12px;
}
h2 { color: var(--ink); font-weight: 650; font-size: 17px; line-height: 1.4; }
h2 svg, .node { color: var(--blue); }
.route-top button {
  border-radius: 6px;
  color: var(--text);
  min-height: 34px;
  font-size: 13px;
  gap: 4px;
}
.route-top button:is(:hover,[aria-pressed="true"]) { color: var(--action); }
.switch { background: #8393aa; width: 27px; padding: 3px; border-radius: 10px; margin-left: 2px; }
.switch::before { content: ''; display: block; width: 11px; height: 11px; border-radius: 50%; background: white; }
[aria-pressed="true"] .switch { background: var(--brand); }
[aria-pressed="true"] .switch::before { margin-left: auto; }
ol { list-style: none; padding: 0; }
li { position: relative; }
li:not(:last-child)::before {
  content: '';
  position: absolute;
  left: 10px;
  top: 23px;
  bottom: -6px;
  border-left: 1.5px dashed var(--night-edge-blue, #a4bee6);
}
li button {
  text-align: left;
  width: 100%;
  display: grid;
  grid-template-columns: 21px minmax(0,1fr) auto;
  justify-content: start;
  align-items: start;
  gap: 8px;
  border-radius: 5px;
  padding: 4px 0;
}
li + li { padding-top: clamp(6px, 1.4vh, 16px); }
.node { display: grid; height: 21px; place-items: center; }
li:first-child .node::before {
  content: '';
  width: 7px;
  height: 7px;
  border: 3px solid var(--night-copy-mint, #06977f);
  border-radius: 50%;
}
li strong { font-weight: 580; line-height: 21px; color: var(--ink); }
li button:hover strong { color: var(--action); }
.direction { display: block; font-size: 13px; color: var(--mid); margin-top: 3px; line-height: 1.6; }
.jump { margin-top: 3px; color: var(--action); }
.consultations { display: grid; gap: 8px; margin: 8px 0 0 28px; font-size: 13px; }
.consultations div { flex-wrap: wrap; color: var(--mid); }
.consultations b { color: var(--action); background: var(--wash); border-radius: 4px; padding: 1px 6px; }
.consultations strong { color: var(--ink); font-weight: 550; }
.route-warning { margin: 0 0 10px; padding: 10px; border-radius: 6px; background: var(--warn-bg); color: var(--orange); font-size: 13px; }
@media (max-height: 850px) {
  @container guide (min-width: 861px) {
    .route-top { margin: -6px 0 6px; }
    li + li { padding-top: 4px; }
    .direction { margin-top: 1px; }
    .consultations { gap: 4px; }
    .route-card { padding-block: 15px; }
  }
}
@container guide (max-width: 860px) {
  .route-card { border-top: 0; border-bottom: 1px solid var(--line); }
  .route-top { margin: -6px 0 5px; }
  .route-top button { min-height: 44px; }
  li + li { padding-top: 5px; }
}
@container guide (max-width: 342px) {
  .route-top button svg, h2 svg { display: none; }
  h2 { font-size: 16px; }
}
:global(.care-large .route-card h2) { font-size: 19px; }
:global(.care-large .route-card button), :global(.care-large .route-card .direction),
:global(.care-large .route-card .consultations) { font-size: 16px; }
</style>
