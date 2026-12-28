<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useHis } from '../store'
import type { campus } from './campus'
import FloorPlan2D from './wayfinding/FloorPlan2D.vue'
import RoutePanel from './wayfinding/RoutePanel.vue'
import {
  buildRouteSegments,
  floorMeta,
  resolveTarget,
  zoneKind,
  zoneTag,
  type RouteMode,
} from './wayfinding/wayfindingData'

const props = defineProps<{ rooms: string[][]; start: number }>()
const h = useHis()
const host = ref<HTMLElement>()
const label = ref<HTMLElement>()

const resolved = computed(() => resolveTarget(props.rooms, props.start))
const floor = ref(resolved.value.valid ? resolved.value.floor : 1)
const slot = ref(resolved.value.valid ? resolved.value.slot : 0)
const previewFloor = ref(floor.value)
const routeMode = ref<RouteMode>('standard')
const reducedMotion = ref(
  typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches,
)

const mapMode = ref(false)
const fallback = ref(false)
const fallbackReason = ref('')
const ready = ref(false)

let scene: ReturnType<typeof campus> | undefined

const place = computed(() => props.rooms[floor.value - 1]?.[slot.value] ?? '')
const currentKind = computed(() => zoneKind(place.value, floor.value, slot.value))
const doctors = computed(() =>
  h.board.doctors.filter((d) => d.department === place.value && d.room.startsWith(floor.value + 'F · ')),
)
const crossFloorDoctors = computed(() =>
  h.board.doctors.filter((d) => d.department === place.value && !d.room.startsWith(floor.value + 'F · ')),
)
const mismatchNotice = computed(() => {
  if (!crossFloorDoctors.value.length) return ''
  return `注意：本科室部分医生当前诊室位于其他楼层（${crossFloorDoctors.value
    .map((d) => `${d.name} ${d.room}`)
    .join('、')}），请以就诊凭证地址为准。`
})

const segments = computed(() =>
  resolved.value.valid ? buildRouteSegments(floor.value, slot.value, place.value, routeMode.value, doctors.value) : [],
)

function select(f: number, n: number) {
  const row = props.rooms[f - 1]
  if (!row || !row[n]) return
  floor.value = f
  slot.value = n
  previewFloor.value = f
}

function focusFloor(f: number) {
  previewFloor.value = f
  scene?.previewFloor(f)
}

function setMode(next: RouteMode) {
  routeMode.value = next
  scene?.setMode(next)
}

function toggleAccessible() {
  setMode(routeMode.value === 'accessible' ? 'standard' : 'accessible')
}

function toggleReducedMotion() {
  reducedMotion.value = !reducedMotion.value
  scene?.setReducedMotion(reducedMotion.value)
}

function handleSceneLost() {
  fallback.value = true
  mapMode.value = true
  fallbackReason.value = '浏览器 WebGL 渲染上下文已中断，已自动切换为二维平面图与文字路线指引。'
}

function handleKey(e: KeyboardEvent) {
  if (e.key === 'ArrowLeft') {
    e.preventDefault()
    scene?.rotate(-1)
  } else if (e.key === 'ArrowRight') {
    e.preventDefault()
    scene?.rotate(1)
  } else if (e.key === 'ArrowUp') {
    e.preventDefault()
    scene?.tilt(-1)
  } else if (e.key === 'ArrowDown') {
    e.preventDefault()
    scene?.tilt(1)
  } else if (e.key === '+' || e.key === '=') {
    e.preventDefault()
    scene?.zoom(1.18)
  } else if (e.key === '-' || e.key === '_') {
    e.preventDefault()
    scene?.zoom(0.84)
  } else if (['1', '2', '3', '4'].includes(e.key)) {
    e.preventDefault()
    focusFloor(Number(e.key))
  } else if (e.key.toLowerCase() === 'e') {
    e.preventDefault()
    toggleAccessible()
  } else if (e.key.toLowerCase() === 'r' || e.key === '0') {
    e.preventDefault()
    previewFloor.value = floor.value
    scene?.reset()
  }
}

watch(
  () => props.start,
  (index) => {
    const next = resolveTarget(props.rooms, index)
    if (!next.valid) return
    select(next.floor, next.slot)
  },
)

watch([floor, slot], () => {
  scene?.set(floor.value, slot.value)
})

let mql: MediaQueryList | undefined
const onMotionChange = (ev: MediaQueryListEvent) => {
  reducedMotion.value = ev.matches
  scene?.setReducedMotion(ev.matches)
}

onMounted(async () => {
  if (typeof window !== 'undefined') {
    mql = window.matchMedia('(prefers-reduced-motion: reduce)')
    mql.addEventListener?.('change', onMotionChange)
  }
  if (!resolved.value.valid) {
    ready.value = true
    return
  }
  try {
    const { campus } = await import('./campus')
    if (!host.value || !label.value) return
    scene = campus(
      host.value,
      label.value,
      (n) => select(previewFloor.value, n),
      handleSceneLost,
      {
        rooms: props.rooms,
        mode: routeMode.value,
        reducedMotion: reducedMotion.value,
      },
    )
    scene.set(floor.value, slot.value)
  } catch {
    fallback.value = true
    mapMode.value = true
    fallbackReason.value = '当前设备不支持 WebGL 3D 渲染，已自动切换为二维平面图与文字路线指引。'
  } finally {
    ready.value = true
  }
})

onBeforeUnmount(() => {
  mql?.removeEventListener?.('change', onMotionChange)
  scene?.dispose()
})
</script>

<template>
  <!-- 地址未收录或 start 越界：明确展示文字核对指引，绝不误导至 1F 默认房间 -->
  <section v-if="!resolved.valid" class="guide-invalid panel" role="alert">
    <I name="CircleAlert" :size="26" />
    <div>
      <h2>未在楼层图中找到该地点</h2>
      <p>{{ resolved.reason }}</p>
      <p class="invalid-sub">请按就诊凭证或消息中心中的最新楼层地址前往，或向一楼大厅导诊台确认。</p>
      <div class="invalid-actions">
        <button type="button" class="secondary" @click="select(1, 1); mapMode = true">
          浏览 1F 候诊大厅
        </button>
      </div>
    </div>
  </section>

  <div v-else class="guide guide-v3 panel" :class="{ 'motion-reduced': reducedMotion }">
    <section class="destinations" aria-label="楼层与目的地列表">
      <div class="dest-header">
        <h2>门诊楼导览</h2>
        <small>点击切换目标</small>
      </div>
      <div v-for="f in [4, 3, 2, 1]" :key="f" class="floor-group">
        <button
          type="button"
          class="floor"
          :class="{ active: floor === f, previewing: previewFloor === f && floor !== f }"
          :aria-pressed="previewFloor === f"
          @click="focusFloor(f)"
        >
          {{ f }}F <span>{{ floorMeta(f).subtitle }}</span>
          <em v-if="floor === f" class="target-dot">目标</em>
        </button>
        <div class="room-list">
          <button
            v-for="(r, i) in rooms[f - 1] ?? []"
            :key="r"
            type="button"
            :aria-pressed="floor === f && slot === i"
            :class="{ picked: floor === f && slot === i }"
            @click="select(f, i)"
          >
            {{ r }}
          </button>
        </div>
      </div>
    </section>

    <section class="mapstage">
      <!-- 顶部视图控制条 -->
      <div class="top-controls">
        <div v-if="!fallback" class="switchbar" role="group" aria-label="导览视图">
          <button
            type="button"
            :aria-pressed="!mapMode"
            :class="{ picked: !mapMode }"
            @click="mapMode = false"
          >
            3D 导览
          </button>
          <button
            type="button"
            :aria-pressed="mapMode"
            :class="{ picked: mapMode }"
            @click="mapMode = true"
          >
            平面图
          </button>
        </div>

        <div class="quick-flags">
          <button
            type="button"
            class="flag-btn"
            :class="{ on: routeMode === 'accessible' }"
            :aria-pressed="routeMode === 'accessible'"
            @click="toggleAccessible"
          >
            <I name="ArrowUpRight" :size="15" />
            <span>{{ routeMode === 'accessible' ? '电梯路线已开' : '电梯无障碍' }}</span>
          </button>
          <button
            type="button"
            class="flag-btn"
            :class="{ on: reducedMotion }"
            :aria-pressed="reducedMotion"
            @click="toggleReducedMotion"
          >
            <I :name="reducedMotion ? 'Pause' : 'Play'" :size="14" />
            <span>{{ reducedMotion ? '动效已减' : '减少动效' }}</span>
          </button>
        </div>
      </div>

      <!-- 3D WebGL 视图 -->
      <div
        v-show="!mapMode && !fallback"
        ref="host"
        class="scene"
        tabindex="0"
        role="region"
        aria-label="门诊楼三维导览模型，使用方向键旋转与俯仰，加减键缩放，数字键 1 至 4 切楼，E 切换无障碍电梯，R 复位"
        @keydown="handleKey"
      >
        <span v-show="ready" ref="label" class="pin" :class="routeMode">
          <I name="MapPin" :size="15" />
          {{ floor }}F · {{ place }}（{{ zoneTag(currentKind) }}）
        </span>
        <span v-if="!ready" class="loading" role="status">正在载入楼层模型…</span>
      </div>

      <!-- 2D SVG 平面图降级/切换视图 -->
      <FloorPlan2D
        v-if="mapMode || fallback"
        :floor="previewFloor"
        :target-floor="floor"
        :rooms="rooms[previewFloor - 1] ?? []"
        :slot="slot"
        :mode="routeMode"
        :fallback-reason="fallback ? fallbackReason : undefined"
        @pick="(n) => select(previewFloor, n)"
      />

      <!-- 右上角 3D 工具栏 -->
      <div v-if="!mapMode && !fallback" class="tools" role="toolbar" aria-label="三维视角控制">
        <button type="button" aria-label="左旋视角" @click="scene?.rotate(-1)">
          <I name="ChevronLeft" :size="18" />
        </button>
        <button type="button" aria-label="右旋视角" @click="scene?.rotate(1)">
          <I name="Rotate3d" :size="17" />
        </button>
        <button type="button" aria-label="放大视图" @click="scene?.zoom(1.2)">
          <I name="Plus" :size="18" />
        </button>
        <button type="button" aria-label="缩小视图" @click="scene?.zoom(0.82)">
          <I name="Minus" :size="18" />
        </button>
        <button
          type="button"
          aria-label="复位视角并回到目标楼层"
          @click="
            previewFloor = floor;
            scene?.reset()
          "
        >
          <I name="LocateFixed" :size="17" />
        </button>
      </div>

      <!-- 分段路线文字卡片 -->
      <RoutePanel
        :floor="floor"
        :place="place"
        :mode="routeMode"
        :active-floor="previewFloor"
        :segments="segments"
        :fallback="fallback"
        :map-mode="mapMode"
        :mismatch-notice="mismatchNotice"
        @change-mode="setMode"
        @focus-floor="focusFloor"
      />
    </section>
  </div>
</template>

<style scoped>
.guide-invalid {
  display: flex;
  gap: 14px;
  align-items: flex-start;
  padding: clamp(20px, 4vw, 36px);
  color: var(--night-copy-red, #7c2d12);
  background: var(--night-well, #fff8f1);
  border-color: var(--night-edge-amber, #fed7aa);
}
.guide-invalid svg {
  flex-shrink: 0;
  color: var(--night-copy-red, #c2410c);
  margin-top: 2px;
}
.guide-invalid h2 {
  margin: 0 0 8px;
  color: var(--night-copy-red, #7c2d12);
}
.guide-invalid p {
  margin: 4px 0;
  line-height: 1.65;
  color: var(--night-copy, #4b5563);
}
.guide-invalid .invalid-sub {
  font-size: 13px;
  color: var(--night-subtle, #6b7280);
}
.invalid-actions {
  margin-top: 12px;
}

.guide-v3 {
  display: grid;
  grid-template-columns: clamp(248px, 23%, 312px) minmax(0, 1fr);
  overflow: hidden;
  min-height: clamp(620px, calc(100svh - 170px), 860px);
}
.dest-header {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}
.dest-header h2 {
  margin: 0;
  font-size: 17px;
}
.dest-header small {
  font-size: 12px;
  color: var(--mid);
}
.floor-group {
  display: grid;
  gap: 8px;
}
.floor {
  justify-content: flex-start;
  width: 100%;
  min-height: 34px;
}
.floor.previewing {
  color: var(--night-copy-blue, #1d4ed8);
}
.target-dot {
  margin-left: auto;
  font-style: normal;
  font-size: 11px;
  font-weight: 600;
  padding: 1px 7px;
  border-radius: 999px;
  background: var(--night-tint-mint, #dcfce7);
  color: var(--night-copy-mint, #166534);
}
.room-list button {
  min-height: 34px;
}
.mapstage {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: stretch;
  justify-content: flex-end;
  min-width: 0;
  min-height: 600px;
}
.top-controls {
  position: absolute;
  top: 14px;
  left: 16px;
  right: 68px;
  z-index: 4;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.top-controls .switchbar {
  position: static;
  margin: 0;
  box-shadow: 0 3px 12px #102a4312;
  background: var(--night-surface, #fffffffa);
  border: 1px solid var(--night-edge, #d7e6e5);
  border-radius: 10px;
  padding: 3px;
}
.quick-flags {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.flag-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 34px;
  padding: 0 11px;
  border-radius: 9px;
  border: 1px solid var(--night-edge, #d7e6e5);
  background: var(--night-surface, #fffffffa);
  color: var(--night-copy, #35525e);
  font-size: 12.5px;
  font-weight: 560;
  box-shadow: 0 3px 12px #102a4310;
  white-space: nowrap;
}
.flag-btn:hover {
  border-color: var(--night-edge, #93cec4);
  color: var(--teal);
}
.flag-btn.on {
  background: #1d4ed8;
  color: #ffffff;
  border-color: #1d4ed8;
}
.scene {
  position: absolute;
  inset: 0 0 182px;
  overflow: hidden;
  cursor: grab;
  outline-offset: -3px !important;
}
.pin.accessible {
  background: #1d4ed8;
}
.pin.accessible::after {
  border-top-color: #1d4ed8;
}
.tools {
  top: 14px;
  right: 16px;
  z-index: 4;
}
.tools button {
  width: 40px;
  height: 40px;
}
.motion-reduced * {
  transition-duration: 0.01s !important;
}

@media (max-width: 960px) {
  .guide-v3 {
    grid-template-columns: 220px minmax(0, 1fr);
  }
  .scene {
    inset: 0 0 245px;
  }
}
@media (max-width: 768px) {
  .guide-v3 {
    display: flex;
    flex-direction: column;
    min-height: auto;
  }
  .dest-header {
    display: none;
  }
  .destinations {
    gap: 8px;
    padding: 12px;
  }
  .floor-group {
    display: flex;
    align-items: center;
    gap: 8px;
  }
  .floor {
    width: auto;
    min-width: 36px;
  }
  .target-dot {
    display: none;
  }
  .mapstage {
    min-height: 540px;
    justify-content: flex-end;
  }
  .scene {
    position: relative;
    inset: auto;
    height: 330px;
    width: 100%;
  }
  .top-controls {
    position: static;
    padding: 10px 12px 0;
  }
  .tools {
    top: 64px;
    right: 10px;
  }
  .tools button {
    width: 38px;
    height: 38px;
  }
}
@media (pointer: coarse) {
  .room-list button,
  .flag-btn,
  .tools button {
    min-height: 44px;
  }
  .tools button {
    width: 44px;
  }
}
</style>
