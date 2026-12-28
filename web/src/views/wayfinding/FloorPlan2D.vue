<script setup lang="ts">
import { computed } from 'vue'
import type { RouteMode } from './wayfindingData'
import { floorMeta, zoneAccent, zoneKind, zoneTag } from './wayfindingData'

const props = defineProps<{
  floor: number
  targetFloor: number
  rooms: string[]
  slot: number
  mode: RouteMode
  fallbackReason?: string
}>()

const emit = defineEmits<{
  pick: [slot: number]
}>()

const meta = computed(() => floorMeta(props.floor))
const isTargetFloor = computed(() => props.floor === props.targetFloor)

// Room centers inside viewBox 0 0 600 320
const ROOM_BOXES = [
  { x: 24, y: 34, w: 170, h: 108, cx: 109, cy: 88, doorX: 109, doorY: 142 },
  { x: 215, y: 34, w: 170, h: 108, cx: 300, cy: 88, doorX: 300, doorY: 142 },
  { x: 406, y: 34, w: 170, h: 108, cx: 491, cy: 88, doorX: 491, doorY: 142 },
] as const

const routePath = computed(() => {
  const door = ROOM_BOXES[props.slot] ?? ROOM_BOXES[1]
  const corridorY = 186
  const accessible = props.mode === 'accessible'

  if (props.floor === 1) {
    if (isTargetFloor.value) {
      if (accessible) {
        return `M 235 282 L 235 264 L 300 264 L 300 ${corridorY} L ${door.doorX} ${corridorY} L ${door.doorX} ${door.doorY + 4}`
      }
      return `M 312 282 L 312 204 L ${door.doorX} 204 L ${door.doorX} ${door.doorY + 4}`
    }
    if (accessible) {
      return `M 235 282 L 235 272 L 266 272`
    }
    return `M 312 282 L 312 204 L 534 204 L 534 214`
  }

  // Upper floor (2F-4F): exit from top edge of vertical core so route never crosses box labels
  if (!isTargetFloor.value) return ''
  if (accessible) {
    return `M 300 214 L 300 ${corridorY} L ${door.doorX} ${corridorY} L ${door.doorX} ${door.doorY + 4}`
  }
  return `M 534 214 L 534 ${corridorY} L ${door.doorX} ${corridorY} L ${door.doorX} ${door.doorY + 4}`
})

const startPoint = computed(() => {
  if (props.floor === 1) {
    return props.mode === 'accessible'
      ? { x: 235, y: 282, label: '无障碍坡道' }
      : { x: 312, y: 282, label: '正门入口' }
  }
  if (!isTargetFloor.value) return null
  return props.mode === 'accessible'
    ? { x: 300, y: 214, label: '直梯出口' }
    : { x: 534, y: 214, label: '扶梯出口' }
})

const endPoint = computed(() => {
  if (isTargetFloor.value) {
    const door = ROOM_BOXES[props.slot] ?? ROOM_BOXES[1]
    return { x: door.doorX, y: door.doorY + 4 }
  }
  if (props.floor === 1 && props.targetFloor > 1) {
    return props.mode === 'accessible' ? { x: 266, y: 272 } : { x: 534, y: 214 }
  }
  return null
})
</script>

<template>
  <div class="plan2d">
    <p v-if="fallbackReason" class="fallback-banner" role="status">
      {{ fallbackReason }}
    </p>
    <div class="plan-head">
      <strong>{{ meta.label }} · {{ meta.subtitle }}平面图</strong>
      <span class="mode-pill" :class="mode">
        {{ mode === 'accessible' ? '电梯无障碍路线' : '常规扶梯路线' }}
      </span>
    </div>

    <div class="svg-wrap" role="region" :aria-label="`${meta.label} 二维楼层平面图`">
      <svg
        viewBox="0 0 600 320"
        class="plan-svg"
        role="group"
        :aria-label="`${meta.label} 功能区与步行路径`"
      >
        <defs>
          <marker
            id="wf-arrow-std"
            viewBox="0 0 10 10"
            refX="7"
            refY="5"
            markerWidth="6"
            markerHeight="6"
            orient="auto-start-reverse"
          >
            <path d="M 0 1 L 9 5 L 0 9 z" fill="#007d71" />
          </marker>
          <marker
            id="wf-arrow-acc"
            viewBox="0 0 10 10"
            refX="7"
            refY="5"
            markerWidth="6"
            markerHeight="6"
            orient="auto-start-reverse"
          >
            <path d="M 0 1 L 9 5 L 0 9 z" fill="#1d4ed8" />
          </marker>
        </defs>

        <!-- Building shell -->
        <rect x="10" y="18" width="580" height="280" rx="14" fill="#f8fbfb" stroke="#93b7b5" stroke-width="3" />

        <!-- Public corridor -->
        <rect x="24" y="152" width="552" height="48" rx="8" fill="#e1f0ef" />
        <text x="300" y="168" text-anchor="middle" class="corridor-text">
          {{ meta.label }} 公共主走廊（设无障碍扶手）
        </text>

        <!-- Seating areas -->
        <rect x="28" y="216" width="166" height="58" rx="8" fill="#edf4f7" stroke="#c8dbe2" />
        <text x="111" y="249" text-anchor="middle" class="muted-label">候诊座席区（西）</text>

        <rect x="382" y="216" width="102" height="58" rx="8" fill="#edf4f7" stroke="#c8dbe2" />
        <text x="433" y="249" text-anchor="middle" class="muted-label">候诊座席</text>

        <!-- Central accessible elevator core -->
        <rect
          x="252"
          y="214"
          width="96"
          height="58"
          rx="8"
          :fill="mode === 'accessible' ? '#dbeafe' : '#eef4f8'"
          :stroke="mode === 'accessible' ? '#1d4ed8' : '#94a3b8'"
          :stroke-width="mode === 'accessible' ? 2.5 : 1.5"
        />
        <text x="300" y="239" text-anchor="middle" class="core-title">中央直梯</text>
        <text x="300" y="257" text-anchor="middle" class="core-sub">无障碍电梯</text>

        <!-- East escalator / stair core -->
        <rect
          x="496"
          y="214"
          width="76"
          height="58"
          rx="8"
          :fill="mode === 'standard' ? '#d1fae5' : '#f1f5f9'"
          :stroke="mode === 'standard' ? '#007d71' : '#94a3b8'"
          :stroke-width="mode === 'standard' ? 2.5 : 1.5"
        />
        <text x="534" y="239" text-anchor="middle" class="core-title">扶梯</text>
        <text x="534" y="257" text-anchor="middle" class="core-sub">东侧楼梯</text>

        <!-- Entrance markers on 1F -->
        <template v-if="floor === 1">
          <rect
            x="196"
            y="282"
            width="78"
            height="26"
            rx="6"
            :fill="mode === 'accessible' ? '#1d4ed8' : '#e2e8f0'"
          />
          <text
            x="235"
            y="299"
            text-anchor="middle"
            class="entry-label"
            :fill="mode === 'accessible' ? '#ffffff' : '#334155'"
          >
            无障碍坡道
          </text>
          <rect
            x="278"
            y="282"
            width="68"
            height="26"
            rx="6"
            :fill="mode === 'standard' ? '#007d71' : '#e2e8f0'"
          />
          <text
            x="312"
            y="299"
            text-anchor="middle"
            class="entry-label"
            :fill="mode === 'standard' ? '#ffffff' : '#334155'"
          >
            一楼正门
          </text>
        </template>

        <!-- Interactive 3 room zones -->
        <g v-for="(box, i) in ROOM_BOXES" :key="rooms[i] ?? i">
          <g
            role="button"
            tabindex="0"
            class="room-node"
            :class="{ selected: isTargetFloor && i === slot }"
            :aria-label="`${floor}F ${rooms[i] ?? ''}，${zoneTag(zoneKind(rooms[i] ?? '', floor, i))}`"
            :aria-pressed="isTargetFloor && i === slot"
            @click="emit('pick', i)"
            @keydown.enter.prevent="emit('pick', i)"
            @keydown.space.prevent="emit('pick', i)"
          >
            <rect
              :x="box.x"
              :y="box.y"
              :width="box.w"
              :height="box.h"
              rx="10"
              :fill="isTargetFloor && i === slot ? '#007d71' : '#ffffff'"
              :stroke="isTargetFloor && i === slot ? '#005a51' : zoneAccent(zoneKind(rooms[i] ?? '', floor, i))"
              :stroke-width="isTargetFloor && i === slot ? 3 : 2"
            />
            <rect
              :x="box.x + 12"
              :y="box.y + 12"
              width="66"
              height="20"
              rx="5"
              :fill="isTargetFloor && i === slot ? '#ffffff2e' : '#edf6f5'"
            />
            <text
              :x="box.x + 45"
              :y="box.y + 26"
              text-anchor="middle"
              class="room-tag"
              :fill="isTargetFloor && i === slot ? '#ffffff' : zoneAccent(zoneKind(rooms[i] ?? '', floor, i))"
            >
              {{ zoneTag(zoneKind(rooms[i] ?? '', floor, i)) }}
            </text>
            <text
              :x="box.cx"
              :y="box.y + 66"
              text-anchor="middle"
              class="room-name"
              :fill="isTargetFloor && i === slot ? '#ffffff' : '#16353a'"
            >
              {{ rooms[i] ?? '' }}
            </text>
            <text
              :x="box.cx"
              :y="box.y + 88"
              text-anchor="middle"
              class="room-sub"
              :fill="isTargetFloor && i === slot ? '#dcfaf4' : '#5e7283'"
            >
              {{ isTargetFloor && i === slot ? '当前目标区域' : '点击切换定位' }}
            </text>
            <!-- Door notch -->
            <rect
              :x="box.doorX - 18"
              :y="box.doorY - 3"
              width="36"
              height="6"
              rx="3"
              :fill="isTargetFloor && i === slot ? '#fef08a' : '#8ab8b4'"
            />
          </g>
        </g>

        <!-- Segmented route polyline -->
        <path
          v-if="routePath"
          :d="routePath"
          fill="none"
          :stroke="mode === 'accessible' ? '#1d4ed8' : '#007d71'"
          stroke-width="5"
          stroke-linecap="round"
          stroke-linejoin="round"
          stroke-dasharray="10 6"
          :marker-end="mode === 'accessible' ? 'url(#wf-arrow-acc)' : 'url(#wf-arrow-std)'"
        />

        <!-- Start marker -->
        <circle
          v-if="startPoint"
          :cx="startPoint.x"
          :cy="startPoint.y"
          r="7"
          fill="#ffffff"
          :stroke="mode === 'accessible' ? '#1d4ed8' : '#007d71'"
          stroke-width="3.5"
        />

        <!-- Destination / transfer pulse dot -->
        <circle
          v-if="endPoint"
          :cx="endPoint.x"
          :cy="endPoint.y"
          r="6.5"
          :fill="isTargetFloor ? '#f59e0b' : mode === 'accessible' ? '#1d4ed8' : '#007d71'"
          stroke="#ffffff"
          stroke-width="2"
        />
      </svg>
    </div>

    <div class="legend" aria-hidden="true">
      <span><i class="dot std"></i>常规扶梯路线</span>
      <span><i class="dot acc"></i>电梯无障碍路线</span>
      <span><i class="dot dest"></i>目标门口</span>
      <span v-if="floor !== targetFloor" class="hint-chip">当前预览 {{ floor }}F，目标在 {{ targetFloor }}F</span>
    </div>
  </div>
</template>

<style scoped>
.plan2d {
  display: grid;
  gap: 12px;
  width: 100%;
  padding: 64px 20px 12px;
  align-content: start;
}
.fallback-banner {
  margin: 0;
  padding: 9px 12px;
  border-radius: 9px;
  background: #fff7e6;
  color: #8a4b00;
  border: 1px solid #f5d393;
  font-size: 13px;
  line-height: 1.5;
}
.plan-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}
.plan-head strong {
  font-size: 16px;
  color: #16353a;
}
.mode-pill {
  font-size: 12px;
  font-weight: 600;
  padding: 3px 10px;
  border-radius: 999px;
  background: #e1f6f1;
  color: #006659;
}
.mode-pill.accessible {
  background: #dbeafe;
  color: #1e40af;
}
.svg-wrap {
  width: 100%;
  overflow-x: auto;
  border-radius: 12px;
  background: #ffffff;
  border: 1px solid #d7e6e5;
  padding: 8px;
}
.plan-svg {
  display: block;
  width: 100%;
  min-width: 300px;
  height: auto;
}
.corridor-text {
  font-size: 12.5px;
  fill: #355f63;
  font-weight: 560;
}
.muted-label {
  font-size: 12px;
  fill: #58717a;
}
.core-title {
  font-size: 13px;
  font-weight: 650;
  fill: #173647;
}
.core-sub {
  font-size: 10.5px;
  fill: #4e6975;
}
.entry-label {
  font-size: 11px;
  font-weight: 600;
}
.room-node {
  cursor: pointer;
  outline: none;
}
.room-node:focus-visible rect:first-of-type {
  stroke: #f59e0b;
  stroke-width: 4;
}
.room-tag {
  font-size: 11px;
  font-weight: 600;
}
.room-name {
  font-size: 16px;
  font-weight: 680;
}
.room-sub {
  font-size: 11.5px;
}
.legend {
  display: flex;
  flex-wrap: wrap;
  gap: 10px 16px;
  align-items: center;
  font-size: 12px;
  color: #4b6570;
}
.legend span {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.dot {
  display: inline-block;
  width: 12px;
  height: 4px;
  border-radius: 2px;
}
.dot.std {
  background: #007d71;
}
.dot.acc {
  background: #1d4ed8;
}
.dot.dest {
  width: 10px;
  height: 10px;
  border-radius: 50%;
  background: #f59e0b;
}
.hint-chip {
  margin-left: auto;
  padding: 2px 8px;
  border-radius: 6px;
  background: #eef4f7;
  color: #2f5161;
  font-weight: 560;
}
@media (max-width: 640px) {
  .plan2d {
    padding: 58px 12px 10px;
  }
}
</style>
