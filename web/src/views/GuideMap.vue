<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { Box, DoorOpen, Mouse, RotateCw } from 'lucide-vue-next'
import type { campus } from './campus'
import Directory from './wayfinding/Directory.vue'
import FloorPlan2D from './wayfinding/FloorPlan2D.vue'
import RoutePanel from './wayfinding/RoutePanel.vue'
import { floors, places, type MapView, type Place, type RouteMode } from './wayfinding/wayfindingData'

const props = defineProps<{ start: Place; address: string }>()
const host = ref<HTMLElement>()
const stage = ref<HTMLElement>()
const help = ref<HTMLDetailsElement>()
const motionPref = window.matchMedia('(prefers-reduced-motion: reduce)')
const reduced = ref(motionPref.matches)
function onMotionChange() { reduced.value = motionPref.matches }
function closeHelp(event: Event) {
  if (help.value?.open && event.target instanceof Node && !help.value.contains(event.target)) help.value.open = false
}
function revealHelp() {
  if (help.value?.open) {
    help.value.querySelector('div')?.scrollIntoView({ block: 'nearest', behavior: 'instant' })
  }
}
const query = ref('')
const target = shallowRef(props.start)
const floor = ref(props.start.floor)
const routeMode = ref<RouteMode>('standard')
const flat = ref(false)
const fallback = ref('')
const ready = ref(false)
const rooms = computed(() => places.filter((p) => p.floor === floor.value))
const view = computed<MapView>(() => ({
  floor: floor.value, targetFloor: target.value.floor, slot: target.value.slot, mode: routeMode.value,
}))
const preview = computed(() => floor.value !== target.value.floor)
const accessible = computed(() => routeMode.value === 'accessible')
const floorName = computed(() => floors[floor.value - 1]!.name)
let scene: ReturnType<typeof campus> | undefined

function showFloor(f: number) {
  if (!floors[f - 1]) return
  floor.value = f
  scene?.reset()
}
function pick(p: Place) {
  query.value = ''
  target.value = p
  showFloor(p.floor)
}
function locate(p: Place) {
  pick(p)
  revealMap()
}
function followStep(n: number) {
  showFloor(n)
  revealMap()
}
function switchView(plan: boolean) {
  flat.value = plan
  revealMap()
}
async function revealMap() {
  await nextTick()
  if (!stage.value) return
  const main = stage.value.closest('main')
  const top = main && getComputedStyle(main).overflowY === 'auto' ? main.getBoundingClientRect().top : 0
  const nav = stage.value.closest('.care-app')?.querySelector('nav')
  const bottom = nav && getComputedStyle(nav).position === 'fixed'
    ? nav.getBoundingClientRect().top : window.innerHeight
  // On short screens the map and both toolbars may not fit above the patient tabs.
  const focus = stage.value.offsetHeight + 10 > bottom - top
    ? stage.value.querySelector<HTMLElement>('.map-view') ?? stage.value
    : stage.value
  const rect = focus.getBoundingClientRect()
  if (rect.top < top || rect.bottom > bottom) {
    focus.scrollIntoView({ block: 'start', behavior: 'instant' })
  }
}
function toggleRoute() {
  routeMode.value = accessible.value ? 'standard' : 'accessible'
  if (preview.value && floor.value !== 1) showFloor(target.value.floor)
}
function fallbackToPlan(reason: string) {
  fallback.value = reason
  flat.value = true
  scene?.dispose()
  scene = undefined
}
function handleKey(e: KeyboardEvent) {
  if (e.metaKey || e.ctrlKey || e.altKey) return
  const key = e.key.toLowerCase()
  if (key === 'escape' && help.value?.open) {
    help.value.open = false
    help.value.querySelector('summary')?.focus()
  } else if (/^[1-4]$/.test(key)) showFloor(Number(key))
  else if (key === 'e') toggleRoute()
  else if (key === 'r' || key === '0') showFloor(target.value.floor)
  else if (flat.value || !scene) return
  else if (key === 'arrowleft' || key === 'arrowright') scene.rotate(key === 'arrowleft' ? -1 : 1)
  else if (key === 'arrowup' || key === 'arrowdown') scene.tilt(key === 'arrowup' ? -1 : 1)
  else if (key === '+' || key === '=') scene.zoom(1.2)
  else if (key === '-' || key === '_') scene.zoom(1 / 1.2)
  else return
  e.preventDefault()
  e.stopPropagation()
}

// Opening another doctor's link in the same department must also reset a manual selection.
watch([() => props.start, () => props.address], ([place]) => pick(place))
watch(floor, () => {
  if (!reduced.value) {
    stage.value?.querySelector('.map-frame')?.animate?.(
      [{ opacity: 0.64, transform: 'translateY(4px)' }, { opacity: 1, transform: 'none' }],
      { duration: 180, easing: 'ease-out' },
    )
  }
})
watch(view, (v) => { if (!flat.value) scene?.show(v) })
watch(flat, async (isFlat) => {
  await nextTick()
  if (!scene) return
  scene.pause(isFlat)
  if (!isFlat) scene.show(view.value)
})
onMounted(async () => {
  motionPref.addEventListener('change', onMotionChange)
  document.addEventListener('pointerdown', closeHelp)
  document.addEventListener('focusin', closeHelp)
  try {
    const { campus } = await import('./campus')
    if (!host.value) return
    scene = campus(host.value, (i) => pick(rooms.value[i]!), () => fallbackToPlan('三维视图中断，已切换为平面图。'))
    scene.show(view.value)
    if (flat.value) scene.pause(true)
  } catch {
    fallbackToPlan('三维视图不可用，已切换为平面图。')
  } finally {
    ready.value = true
  }
})
onBeforeUnmount(() => {
  motionPref.removeEventListener('change', onMotionChange)
  document.removeEventListener('pointerdown', closeHelp)
  document.removeEventListener('focusin', closeHelp)
  scene?.dispose()
})
</script>

<template>
  <div class="wayfinder" :class="{ reduced }">
    <div class="guide-layout">
      <section class="map-stage" aria-label="门诊楼导览" ref="stage" @keydown="handleKey">
        <header class="stage-head">
          <div class="floor-title" aria-live="polite">
            <span>门诊楼</span><b>{{ floor }}F</b><strong>{{ floorName }}</strong>
          </div>
          <div v-if="!fallback" class="map-mode" role="group" aria-label="导览视图">
            <button type="button" aria-label="3D 导览" :aria-pressed="!flat" @click="switchView(false)">
              <Box :size="16" aria-hidden="true"/>3D<span>导览</span>
            </button>
            <button type="button" :aria-pressed="flat" @click="switchView(true)"><I name="Map" :size="16"/>平面图</button>
          </div>
          <span v-else>平面图</span>
        </header>
        <div class="map-view">
          <div role="group" aria-label="切换楼层" class="floor-rail">
            <button v-for="f in [4, 3, 2, 1]" :key="f" type="button"
              :title="floors[f-1]!.name" :aria-label="`${f}F ${floors[f-1]!.name}`"
              :aria-pressed="floor === f" :class="{ destination: target.floor === f }"
              @click="followStep(f)">{{ f }}F</button>
          </div>
          <div class="map-frame" role="region" tabindex="0"
            aria-label="门诊楼楼层图。数字 1 到 4 切换楼层，E 切换无障碍路线，R 返回目的地。三维视图可用方向键旋转，加减键缩放。">
            <div class="model" ref="host" v-show="!flat" :class="{ ready }">
              <button v-for="p in rooms" type="button" :key="p.slot" :data-anchor="p.slot"
                class="nameplate" :aria-pressed="target.name === p.name" @click="pick(p)">
                <I :name="target.name === p.name ? 'MapPin' : p.icon" :size="16" :weight="2"/>{{ p.name }}
              </button>
              <span v-show="floor === 1" data-anchor="3" class="facility entry-sign">
                <DoorOpen :size="15" aria-hidden="true"/>{{ accessible ? '无障碍坡道' : '南侧正门' }}
              </span>
              <span data-anchor="4" class="facility lift-sign"
                :class="{ via: accessible && target.floor > 1 && (!preview || floor === 1) }">
                <I name="ArrowUpDown" :size="14"/>直梯
              </span>
              <span data-anchor="5" class="facility stair-sign"
                :class="{ via: !accessible && target.floor > 1 && (!preview || floor === 1) }">
                <I name="ArrowUpRight" :size="14"/>扶梯
              </span>
              <span class="north" aria-hidden="true">北<i></i></span>
            </div>
            <p v-if="!flat && !ready" role="status" class="map-loading">正在加载楼层图…</p>
            <FloorPlan2D v-if="flat" :view="view" :rooms="rooms" @pick="pick"/>
          </div>
        </div>
        <footer class="stage-foot">
          <button v-if="preview" type="button" class="back-target" @click="followStep(target.floor)">
            <I name="LocateFixed" :size="16"/>返回 {{ target.floor }}F · {{ target.name }}
          </button>
          <p v-else-if="!flat" class="hint"><Mouse :size="16" aria-hidden="true"/>拖动旋转 · 滚轮缩放 · 点击诊区定位</p>
          <p v-else-if="!fallback" class="hint">点击诊区查看路线</p>
          <details class="guide-help" ref="help" @toggle="revealHelp">
            <summary aria-label="导览说明" title="导览说明"><I name="CircleHelp" :size="18"/></summary>
            <div>
              <strong>导览说明</strong>
              <p>绿色圆点为起点，蓝色线路指向目的地。跨楼层时可点击路线步骤查看该层。</p>
              <p>楼层图为教学示意，请以就诊凭证和现场标识为准。</p>
              <p class="shortcuts">聚焦地图后，按 1–4 切换楼层，E 切换无障碍路线，R 复位。三维视图中用方向键旋转，＋／－ 缩放。</p>
              <label><input type="checkbox" v-model="reduced"/>减少动效</label>
            </div>
          </details>
          <div v-if="!flat" class="view-tools" role="group" aria-label="三维视角控制">
            <button type="button" aria-label="左旋视角" title="左旋视角" @click="scene?.rotate(-1)"><I name="RotateCcw"/></button>
            <button type="button" aria-label="右旋视角" title="右旋视角" @click="scene?.rotate(1)"><RotateCw :size="18" aria-hidden="true"/></button>
            <i></i>
            <button type="button" aria-label="缩小" title="缩小" @click="scene?.zoom(1 / 1.2)"><I name="Minus"/></button>
            <button type="button" aria-label="放大" title="放大" @click="scene?.zoom(1.2)"><I name="Plus"/></button>
            <i></i>
            <button type="button" aria-label="复位视角" title="复位视角" @click="followStep(target.floor)"><I name="LocateFixed"/></button>
          </div>
          <p v-if="fallback" class="fallback-banner" role="status">{{ fallback }}</p>
        </footer>
      </section>

      <aside class="directions">
        <Directory v-model:query="query" :target="target" @pick="locate" />
        <RoutePanel :target="target" :active-floor="floor" :mode="routeMode"
          @toggle="toggleRoute" @preview="followStep"/>
      </aside>
    </div>
  </div>
</template>

<style scoped src="./wayfinding/guide.css"></style>
