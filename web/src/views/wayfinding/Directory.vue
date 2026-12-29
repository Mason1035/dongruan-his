<script setup lang="ts">
import { computed, ref } from 'vue'
import { useHis } from '../../store'
import { floors, places, searchPlaces, type Place } from './wayfindingData'

defineProps<{ target: Place }>()
const emit = defineEmits<{ pick: [place: Place] }>()
const h = useHis()
const input = ref<HTMLInputElement>()
const query = defineModel<string>('query', { required: true })
const results = computed(() => searchPlaces(query.value, h.board.doctors, h.board.services))

function pick(place: Place) {
  input.value?.blur()
  emit('pick', place)
}
function clearSearch() {
  query.value = ''
  input.value?.focus()
}
function submit(e: KeyboardEvent) {
  if (e.isComposing) return
  if (results.value.length === 1) pick(results.value[0]!.place)
}
</script>

<template>
  <section class="destination-index" aria-label="选择目的地">
    <h2>选择目的地</h2>
    <div class="finder-field">
      <I name="Search" :size="17"/>
      <input v-model="query" ref="input" aria-label="搜索科室、医生、诊室或项目"
        placeholder="搜索科室、医生、诊室或项目" maxlength="60" enterkeyhint="search" autocomplete="off"
        @keydown.enter="submit" @keydown.esc.stop="clearSearch"/>
      <button type="button" v-if="query" aria-label="清空搜索" @click="clearSearch"><I name="X" :size="17"/></button>
    </div>
    <div v-if="!query.trim()" class="floor-index">
      <div class="room-list" v-for="(f, index) in floors" :key="f.name" role="group" :aria-label="`${index+1}F ${f.name}`">
        <strong>{{ index+1 }}F</strong>
        <button v-for="room in places.filter(p => p.floor === index+1)" :key="room.name" type="button"
          :aria-pressed="target.name === room.name" @click="pick(room)">
          {{ room.name }}
        </button>
      </div>
    </div>
    <div v-else class="matches">
      <p role="status" v-if="!results.length">未找到对应地点，请换个关键词或向一楼导诊台确认。</p>
      <button v-for="{ place, detail } in results" :key="place.name" type="button" @click="pick(place)">
        <strong>{{ place.floor }}F</strong>
        <span>{{ place.name }}<small v-if="detail">{{ detail }}</small></span>
        <I name="ChevronRight" :size="16"/>
      </button>
    </div>
  </section>
</template>

<style scoped>
.destination-index { padding: var(--gutter) var(--gutter) 10px; min-width: 0; }
h2 { font-size: 17px; font-weight: 650; color: var(--ink); margin-bottom: 12px; }
.finder-field { display: flex; align-items: center; position: relative; color: var(--mid); margin-bottom: 9px; }
.finder-field > svg { position: absolute; left: 11px; pointer-events: none; }
.finder-field input {
  width: 100%;
  min-width: 0;
  border: 1px solid var(--line);
  border-radius: 6px;
  padding: 0 34px;
  background: var(--well);
  color: var(--ink);
  height: 38px;
  font-size: 14px;
}
.finder-field input:placeholder-shown { padding-right: 8px; }
.finder-field button { position: absolute; right: 0; width: 36px; height: 36px; border-radius: 6px; }
.room-list {
  display: grid;
  grid-template-columns: 29px repeat(3, minmax(0,1fr));
  align-items: center;
  gap: 5px;
  min-height: clamp(49px, 6.5vh, 75px);
}
.room-list + .room-list, .matches button + button { border-top: 1px solid var(--hair); }
.room-list strong { color: var(--mid); font-size: 13px; font-weight: 650; }
.room-list button {
  min-height: 34px;
  padding: 4px 0;
  font-size: 14px;
  border-radius: 6px;
  color: var(--text);
}
.room-list button:hover, .matches button:hover { background: var(--well); color: var(--action); }
.room-list button[aria-pressed="true"] {
  color: var(--action);
  background: var(--wash);
  font-weight: 600;
  box-shadow: inset 0 0 0 1px var(--night-edge-blue, #ccdefd);
}
.matches { max-height: 245px; overflow: auto; scrollbar-width: thin; }
.matches p { margin: 16px 0 12px; font-size: 14px; color: var(--mid); }
.matches button {
  text-align: left;
  display: grid;
  width: 100%;
  grid-template-columns: 30px minmax(0,1fr) 16px;
  padding: 10px 4px;
  min-height: 48px;
  overflow-wrap: anywhere;
  color: var(--ink);
}
.matches button strong { font-size: 14px; color: var(--action); }
.matches small { display: block; margin-top: 3px; color: var(--mid); font-size: 13px; }
@media (max-height: 850px) {
  @container guide (min-width: 861px) {
    .destination-index { padding-block: 14px 7px; }
    .room-list { min-height: 44px; }
    .finder-field { margin-bottom: 4px; }
    h2 { margin-bottom: 8px; }
  }
}
@container guide (max-width: 860px) {
  .destination-index { display: contents; }
  h2 { margin: 14px var(--gutter) 0; font-size: 16px; }
  .floor-index { padding: 0 var(--gutter) 8px; }
  .finder-field { order: -4; margin: 10px; }
  .matches {
    order: -3;
    margin: 0 12px 8px;
    /* Leave room for the patient header, search field and fixed tab bar. */
    max-height: clamp(60px, calc(var(--usable-height, 100dvh) - 232px - env(safe-area-inset-bottom)), 245px);
    scroll-padding-block: 4px;
  }
  .finder-field input, .finder-field button, .room-list button { min-height: 44px; }
  .finder-field button { width: 44px; }
  .finder-field input { font-size: 16px; padding-right: 44px; }
  .room-list { min-height: 52px; }
  .room-list button { font-size: 15px; }
}
@container guide (max-width: 360px) {
  .room-list { grid-template-columns: 24px repeat(2, minmax(0,1fr)) minmax(0,1.22fr); gap: 2px; }
  .floor-index { padding-inline: 10px; }
  .room-list button { font-size: 13px; }
}
.room-list button { word-break: keep-all; }
:global(html.care-large .care-app .wayfinder .destination-index .room-list button) { font-size: 16px; }
:global(.care-large .destination-index h2) { font-size: 19px; }
</style>
