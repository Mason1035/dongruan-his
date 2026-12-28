<script setup lang="ts">
import type { RouteMode, RouteSegment } from './wayfindingData'

defineProps<{
  floor: number
  place: string
  mode: RouteMode
  activeFloor: number
  segments: RouteSegment[]
  fallback: boolean
  mapMode: boolean
  mismatchNotice?: string
}>()

const emit = defineEmits<{
  'change-mode': [mode: RouteMode]
  'focus-floor': [floor: number]
}>()
</script>

<template>
  <section class="route-card" aria-label="路线指引">
    <div class="route-head">
      <div class="dest-title">
        <I name="Navigation" :size="19" />
        <h2>{{ floor }}F · {{ place }}</h2>
      </div>
      <div class="route-modes" role="group" aria-label="选择路线模式">
        <button
          type="button"
          :aria-pressed="mode === 'standard'"
          :class="{ on: mode === 'standard' }"
          @click="emit('change-mode', 'standard')"
        >
          常规路线
        </button>
        <button
          type="button"
          :aria-pressed="mode === 'accessible'"
          :class="{ on: mode === 'accessible', acc: mode === 'accessible' }"
          @click="emit('change-mode', 'accessible')"
        >
          电梯无障碍
        </button>
      </div>
    </div>

    <p v-if="mismatchNotice" class="mismatch-tip" role="alert">
      <I name="CircleAlert" :size="16" />{{ mismatchNotice }}
    </p>

    <ol class="segments" aria-live="polite">
      <li v-for="seg in segments" :key="seg.id">
        <button
          type="button"
          class="seg-btn"
          :class="{ active: activeFloor === seg.floor, accessible: mode === 'accessible' }"
          :aria-current="activeFloor === seg.floor ? 'step' : undefined"
          @click="emit('focus-floor', seg.floor)"
        >
          <span class="seg-badge" :class="[seg.kind, mode]">{{ seg.badge }}</span>
          <span class="seg-text">
            <strong>{{ seg.title }}</strong>
            <small>{{ seg.detail }}</small>
          </span>
        </button>
      </li>
    </ol>

    <p class="route-foot">
      {{
        fallback
          ? '当前环境未启用 3D 渲染，已切换为可读平面图与文字分段指引。'
          : mapMode
            ? '点击分段步骤可切换对应楼层预览；点击平面图诊区可重新定位。'
            : '拖动旋转、双指缩放、点击房间定位；方向键旋转/俯仰，E 切无障碍电梯，R 复位。'
      }}
    </p>
  </section>
</template>

<style scoped>
.route-card {
  width: calc(100% - 32px);
  margin: 12px 16px 16px;
  padding: 14px 16px;
  background: var(--night-surface, #fffffffa);
  border-radius: 13px;
  border: 1px solid var(--night-edge, #d7e6e5);
  box-shadow: 0 3px 16px #184e4c0d;
  z-index: 2;
  display: grid;
  gap: 10px;
}
.route-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}
.dest-title {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--night-copy-mint, #006f63);
}
.dest-title h2 {
  font-size: 16px;
  margin: 0;
  color: var(--night-title, #14363a);
}
.route-modes {
  display: inline-flex;
  background: var(--night-tint-blue, #f1f5f7);
  padding: 3px;
  border-radius: 9px;
  gap: 2px;
}
.route-modes button {
  min-height: 30px;
  padding: 0 11px;
  border-radius: 7px;
  font-size: 12.5px;
  color: var(--night-copy, #46606c);
  font-weight: 540;
  white-space: nowrap;
}
.route-modes button.on {
  background: var(--night-surface, #ffffff);
  color: var(--night-copy-mint, #006f63);
  box-shadow: 0 1px 3px #102a4318;
  font-weight: 640;
}
.route-modes button.on.acc {
  background: #1d4ed8;
  color: #ffffff;
}
.mismatch-tip {
  display: flex;
  align-items: flex-start;
  gap: 7px;
  margin: 0;
  padding: 8px 11px;
  border-radius: 8px;
  background: var(--night-tint-amber, #fff2e8);
  color: var(--night-copy-red, #9a3412);
  font-size: 12.5px;
  line-height: 1.5;
}
.segments {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(170px, 1fr));
  gap: 8px;
}
.seg-btn {
  width: 100%;
  text-align: left;
  justify-content: flex-start;
  align-items: flex-start;
  flex-direction: column;
  gap: 4px;
  padding: 9px 11px;
  border-radius: 10px;
  border: 1px solid var(--night-edge, #e1eceb);
  background: var(--night-well, #f9fcfc);
  min-height: 44px;
}
.seg-btn:hover {
  border-color: var(--night-edge, #99d2c7);
  background: var(--night-well, #f0faf7);
}
.seg-btn.active {
  border-color: #007d71;
  background: var(--night-tint-mint, #eaf8f4);
}
.seg-btn.active.accessible {
  border-color: #1d4ed8;
  background: var(--night-well, #eff6ff);
}
.seg-badge {
  font-size: 11px;
  font-weight: 650;
  padding: 1px 7px;
  border-radius: 5px;
  background: var(--night-tint-mint, #e2eeed);
  color: var(--night-title, #1e4b4c);
}
.seg-badge.vertical.accessible,
.seg-badge.entrance.accessible {
  background: var(--night-tint-blue, #dbeafe);
  color: var(--night-copy-blue, #1e40af);
}
.seg-badge.destination {
  background: var(--night-tint-amber, #fef3c7);
  color: var(--night-copy-amber, #92400e);
}
.seg-text {
  display: grid;
  gap: 2px;
}
.seg-text strong {
  font-size: 13px;
  line-height: 1.35;
  color: var(--night-title, #16353a);
}
.seg-text small {
  font-size: 12px;
  line-height: 1.45;
  color: var(--night-copy, #546a76);
}
.route-foot {
  margin: 0;
  font-size: 12px;
  color: var(--night-copy, #5c727e);
  line-height: 1.5;
}
@media (max-width: 640px) {
  .route-card {
    width: calc(100% - 20px);
    margin: 10px;
    padding: 12px;
  }
  .segments {
    grid-template-columns: 1fr;
  }
  .route-modes button {
    min-height: 36px;
  }
}
@media (pointer: coarse) {
  .route-modes button {
    min-height: 44px;
  }
}
</style>
