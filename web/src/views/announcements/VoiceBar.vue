<script setup lang="ts">
import { computed } from 'vue'
import type { AnnouncementState } from './controller'

const props = defineProps<{
  state: AnnouncementState
  primaryTicket: string | null
  offline: boolean
}>()

const emit = defineEmits<{
  toggle: []
  replay: []
}>()

const canReplay = computed(
  () =>
    props.state.enabled && props.state.availability === 'ready' && !props.offline && !!props.primaryTicket,
)

const toneClass = computed(() => {
  if (!props.state.enabled) return 'muted'
  if (props.state.availability === 'unavailable' || props.state.lastError === 'blocked') return 'warn'
  if (props.state.speakingTicket) return 'speaking'
  if (props.state.availability === 'ready') return 'ready'
  return 'muted'
})
</script>

<template>
  <div class="wb-voice-bar" aria-label="语音叫号控制">
    <button
      type="button"
      class="wb-voice-btn"
      :class="{ active: state.enabled && state.availability === 'ready' }"
      :aria-pressed="state.enabled"
      :aria-label="state.enabled ? '关闭语音叫号' : '开启语音叫号'"
      @click="emit('toggle')"
    >
      <svg
        v-if="state.enabled"
        viewBox="0 0 24 24"
        width="18"
        height="18"
        fill="none"
        stroke="currentColor"
        stroke-width="2"
        stroke-linecap="round"
        stroke-linejoin="round"
        aria-hidden="true"
      >
        <path d="M11 5 6 9H2v6h4l5 4V5Z" />
        <path d="M15.54 8.46a5 5 0 0 1 0 7.07" />
        <path d="M19.07 4.93a10 10 0 0 1 0 14.14" />
      </svg>
      <svg
        v-else
        viewBox="0 0 24 24"
        width="18"
        height="18"
        fill="none"
        stroke="currentColor"
        stroke-width="2"
        stroke-linecap="round"
        stroke-linejoin="round"
        aria-hidden="true"
      >
        <path d="M11 5 6 9H2v6h4l5 4V5Z" />
        <line x1="22" y1="9" x2="16" y2="15" />
        <line x1="16" y1="9" x2="22" y2="15" />
      </svg>
      <span>{{ state.enabled ? '语音已开' : '开启语音' }}</span>
    </button>

    <button
      type="button"
      class="wb-voice-btn wb-voice-replay"
      :disabled="!canReplay"
      :aria-label="primaryTicket ? `重播当前队号 ${primaryTicket}` : '暂无可重播的当前队号'"
      @click="emit('replay')"
    >
      <svg
        viewBox="0 0 24 24"
        width="18"
        height="18"
        fill="none"
        stroke="currentColor"
        stroke-width="2"
        stroke-linecap="round"
        stroke-linejoin="round"
        aria-hidden="true"
      >
        <path d="M3 12a9 9 0 1 0 3-6.7L3 8" />
        <path d="M3 3v5h5" />
      </svg>
      <span>{{ primaryTicket ? `重播 ${primaryTicket}` : '重播当前' }}</span>
    </button>

    <span class="wb-voice-status" :class="toneClass" role="status" aria-live="polite">
      {{ state.statusText }}
    </span>
  </div>
</template>

<style scoped>
.wb-voice-bar {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 10px;
  min-width: 0;
}

.wb-voice-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  min-height: 44px;
  padding: 0 14px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.11);
  border: 1px solid rgba(255, 255, 255, 0.24);
  color: #ffffff;
  font-size: clamp(13px, 0.85vw, 17px);
  font-weight: 560;
  white-space: nowrap;
  cursor: pointer;
}

.wb-voice-btn:not(.active):hover:not(:disabled) {
  background: rgba(255, 255, 255, 0.2);
}

.wb-voice-btn:focus-visible {
  outline: 3px solid var(--wb-accent, #7df2d0);
  outline-offset: 2px;
}

.wb-voice-btn.active {
  transition: none;
  background: #7df2d0;
  border-color: #7df2d0;
  color: #043e3b;
}

.wb-voice-btn:disabled {
  opacity: 0.48;
  cursor: not-allowed;
}

.wb-voice-status {
  display: inline-flex;
  align-items: center;
  min-height: 34px;
  padding: 4px 12px;
  border-radius: 999px;
  font-size: clamp(12px, 0.78vw, 16px);
  font-weight: 520;
  line-height: 1.3;
  max-width: 100%;
  overflow-wrap: anywhere;
}

.wb-voice-status.muted {
  background: rgba(255, 255, 255, 0.08);
  border: 1px solid rgba(255, 255, 255, 0.16);
  color: #d4e8ec;
}

.wb-voice-status.ready {
  background: rgba(20, 148, 128, 0.26);
  border: 1px solid rgba(125, 242, 208, 0.4);
  color: #dcfff3;
}

.wb-voice-status.speaking {
  background: rgba(125, 242, 208, 0.22);
  border: 1px solid #7df2d0;
  color: #ffffff;
  font-weight: 650;
}

.wb-voice-status.warn {
  background: rgba(168, 92, 18, 0.42);
  border: 1px solid rgba(255, 204, 128, 0.58);
  color: #fff3d6;
}

@media (max-width: 680px) {
  .wb-voice-bar {
    width: 100%;
  }

  .wb-voice-btn {
    flex: 1 1 auto;
    padding: 0 11px;
  }

  .wb-voice-status {
    width: 100%;
    justify-content: center;
    text-align: center;
  }
}
</style>
