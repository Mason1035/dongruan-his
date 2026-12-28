<script setup lang="ts">
import { ref, onMounted, onBeforeUnmount, computed } from 'vue'
import { api } from '../api'
import { ticket, problem } from '../utils'
import { useQueueEvents } from '../queueEvents'
import type { Call } from '../types'
import VoiceBar from './announcements/VoiceBar.vue'
import { createAnnouncementController, type AnnouncementState } from './announcements/controller'
import { createBrowserSpeechDriver } from './announcements/speech'

// 白名单投影：仅保留 /api/screen 真实公开字段，杜绝未来接口扩展时意外渲染隐私信息
function sanitize(list: unknown): Call[] {
  if (!Array.isArray(list)) throw new Error('候诊数据格式有误')
  return list
    .filter((item): item is Record<string, unknown> => !!item && typeof item === 'object')
    .filter(
      (item) =>
        typeof item.queueNo === 'number' &&
        Number.isSafeInteger(item.queueNo) &&
        item.queueNo > 0 &&
        item.queueNo <= 999999 &&
        ['WAITING', 'CALLED'].includes(String(item.visitState)),
    )
    .map((item) => ({
      queueNo: item.queueNo as number,
      visitState: item.visitState as string,
      department: typeof item.department === 'string' ? item.department : '—',
      room: typeof item.room === 'string' ? item.room : '—',
      calledAt: typeof item.calledAt === 'string' ? item.calledAt : null,
    }))
}

const rows = ref<Call[]>([])
const clock = ref(new Date())
const loaded = ref(false)
const off = ref(false)
const recovered = ref(false)
const syncing = ref(false)
const lastSync = ref('')
const largeFont = ref(false)
const isFullscreen = ref(false)
const slide = ref(0)

const voice = createAnnouncementController(createBrowserSpeechDriver())
const voiceState = ref<AnnouncementState>(voice.state)
const unsubVoice = voice.subscribe((next) => {
  voiceState.value = next
})
let returningForeground = false
function toggleVoice() {
  voice.toggle()
}
function replayCurrent() {
  voice.replay(primaryCall.value)
}

const PAGE_SIZE = 8

const active = computed(() =>
  rows.value
    .filter((r) => r.visitState === 'CALLED')
    .sort((a, b) => (b.calledAt || '').localeCompare(a.calledAt || '') || a.queueNo - b.queueNo),
)
const primaryCall = computed(() => active.value[0] || null)
const nextCallsPage = ref(0)
const secondaryCount = computed(() => Math.max(1, Math.ceil((active.value.length - 1) / 2)))
const secondaryCalls = computed(() => {
  const start = 1 + 2 * (nextCallsPage.value % secondaryCount.value)
  return active.value.slice(start, start + 2)
})
const paused = ref(false)
const waiting = computed(() => rows.value.filter((r) => r.visitState === 'WAITING'))
const pageCount = computed(() => Math.max(1, Math.ceil(waiting.value.length / PAGE_SIZE)))
const pageIndex = computed(() => slide.value % pageCount.value)
const visibleWaiting = computed(() => {
  const start = pageIndex.value * PAGE_SIZE
  return waiting.value.slice(start, start + PAGE_SIZE)
})

const timeZone = 'Asia/Shanghai'
const dateFmt = new Intl.DateTimeFormat('zh-CN', {
  timeZone,
  year: 'numeric',
  month: 'long',
  day: 'numeric',
  weekday: 'long',
})
const timeFmt = new Intl.DateTimeFormat('zh-CN', {
  timeZone,
  hourCycle: 'h23',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
})
const dateText = computed(() => dateFmt.format(clock.value))
const clockText = computed(() => timeFmt.format(clock.value))
let generation = 0
let rotation = 0
function updateClock() {
  const now = new Date()
  if (dateFmt.format(now) !== dateText.value) {
    // Never keep yesterday's queue on screen after midnight, even when offline.
    generation++
    syncing.value = false
    rows.value = []
    loaded.value = false
    lastSync.value = ''
    recovered.value = false
    slide.value = nextCallsPage.value = 0
    voice.handleDayChange()
  }
  clock.value = now
}

let timer = 0
let tick = 0
let recoverTimer = 0

async function load(manual = false) {
  updateClock()
  if ((syncing.value && !manual) || (navigator.onLine === false && !manual)) return
  const version = ++generation
  syncing.value = true
  const wasOff = off.value
  try {
    const raw = await api<Call[]>('/screen')
    updateClock()
    if (version !== generation) return
    rows.value = sanitize(raw)
    if (slide.value >= pageCount.value) slide.value = 0
    loaded.value = true
    off.value = false
    lastSync.value = timeFmt.format(clock.value)
    if (document.hidden) {
      returningForeground = true
      voice.handleHidden()
    } else if (wasOff || returningForeground) {
      returningForeground = false
      voice.resumeToBaseline()
    }
    voice.syncCalls(active.value)
    if (wasOff) {
      recovered.value = true
      window.clearTimeout(recoverTimer)
      recoverTimer = window.setTimeout(() => {
        recovered.value = false
      }, 4500)
    }
  } catch {
    if (version !== generation) return
    off.value = true
    recovered.value = false
    voice.handleOffline()
  } finally {
    if (version === generation) syncing.value = false
  }
}

useQueueEvents(
  () => true,
  () => void load(),
)

function handleOffline() {
  generation++
  syncing.value = false
  off.value = true
  recovered.value = false
  voice.handleOffline()
}

function handleOnline() {
  void load(true)
}

function handleVisibility() {
  if (document.hidden) {
    generation++
    syncing.value = false
    returningForeground = true
    voice.handleHidden()
  } else {
    returningForeground = true
    void load(true)
  }
}

function handleFullscreenChange() {
  isFullscreen.value = !!document.fullscreenElement
}

function prevPage() {
  slide.value = (pageIndex.value - 1 + pageCount.value) % pageCount.value
}

function nextPage() {
  slide.value = (pageIndex.value + 1) % pageCount.value
}

async function toggleFull() {
  try {
    if (document.fullscreenElement) {
      await document.exitFullscreen()
    } else if (document.documentElement.requestFullscreen) {
      await document.documentElement.requestFullscreen()
    } else {
      throw new Error('此浏览器不支持全屏显示')
    }
  } catch {
    problem(new Error('此浏览器不支持全屏显示，可按 F11 或使用系统全屏'))
  }
}

onMounted(() => {
  document.title = '候诊大屏 · 东软云医疗'
  isFullscreen.value = !!document.fullscreenElement
  if (typeof navigator !== 'undefined' && navigator.onLine === false) {
    off.value = true
  }
  void load()
  timer = window.setInterval(() => {
    if (!document.hidden) void load()
  }, 3000)
  tick = window.setInterval(updateClock, 1000)
  rotation = window.setInterval(() => {
    if (document.hidden || paused.value) return
    if (pageCount.value > 1) nextPage()
    if (secondaryCount.value > 1) nextCallsPage.value = (nextCallsPage.value + 1) % secondaryCount.value
  }, 7000)
  window.addEventListener('offline', handleOffline)
  window.addEventListener('online', handleOnline)
  document.addEventListener('visibilitychange', handleVisibility)
  document.addEventListener('fullscreenchange', handleFullscreenChange)
})

onBeforeUnmount(() => {
  generation++
  window.clearInterval(rotation)
  window.clearInterval(timer)
  window.clearInterval(tick)
  window.clearTimeout(recoverTimer)
  window.removeEventListener('offline', handleOffline)
  window.removeEventListener('online', handleOnline)
  document.removeEventListener('visibilitychange', handleVisibility)
  document.removeEventListener('fullscreenchange', handleFullscreenChange)
  unsubVoice()
  voice.dispose()
})
</script>

<template>
  <div class="waiting-board" :class="{ 'is-large': largeFont, 'is-offline': off }">
    <header class="wb-header">
      <div class="wb-brand-group">
        <a href="#/" class="wb-brand" title="返回工作台">
          <img src="/mark.svg" alt="" />
          <strong>东软云医疗</strong>
        </a>
        <span class="wb-divider" aria-hidden="true"></span>
        <span class="wb-subtitle">门诊候诊大屏</span>
      </div>

      <div class="wb-header-right">
        <div
          class="wb-status"
          :class="{ offline: off, recovered: !off && recovered }"
          role="status"
          aria-live="polite"
        >
          <span class="wb-dot" aria-hidden="true"></span>
          <template v-if="off">
            <span>连接中断</span>
          </template>
          <template v-else-if="recovered">
            <I name="CheckCircle2" :size="16" />
            <span>连接已恢复</span>
          </template>
          <template v-else>
            <span>{{ loaded ? '实时同步' : '正在连接' }}</span>
            <time v-if="lastSync" class="wb-sync-time">{{ lastSync }}</time>
          </template>
        </div>

        <div class="wb-clock" aria-label="当前时间">
          <strong>{{ clockText }}</strong>
          <small>{{ dateText }}</small>
        </div>

        <div class="wb-controls">
          <button
            v-if="pageCount > 1 || secondaryCount > 1"
            type="button"
            class="wb-ctrl-btn"
            :aria-pressed="paused"
            @click="paused = !paused"
          >
            {{ paused ? '继续翻页' : '暂停翻页' }}
          </button>
          <button
            type="button"
            class="wb-ctrl-btn"
            :class="{ active: largeFont }"
            :aria-pressed="largeFont"
            :aria-label="largeFont ? '切换为标准投影字号' : '切换为大字投影模式'"
            @click="largeFont = !largeFont"
          >
            <span class="wb-font-badge" aria-hidden="true">A</span>
            <span>{{ largeFont ? '标准字号' : '大字投影' }}</span>
          </button>
          <button
            type="button"
            class="wb-ctrl-btn"
            :aria-label="isFullscreen ? '退出全屏' : '全屏显示'"
            :title="isFullscreen ? '退出全屏' : '全屏显示'"
            @click="toggleFull"
          >
            <I :name="isFullscreen ? 'Minimize2' : 'Maximize2'" :size="18" />
            <span>{{ isFullscreen ? '退出全屏' : '全屏' }}</span>
          </button>
        </div>
      </div>
    </header>

    <div class="wb-voice-strip">
      <VoiceBar
        :state="voiceState"
        :primary-ticket="primaryCall ? ticket(primaryCall.queueNo) : null"
        :offline="off"
        @toggle="toggleVoice"
        @replay="replayCurrent"
      />
    </div>

    <div v-if="off" class="wb-banner wb-banner-offline" role="alert">
      <I name="CircleAlert" :size="20" />
      <span>
        连接中断。<template v-if="lastSync">当前显示 {{ lastSync }} 的队列。</template>请以诊台叫号为准。
      </span>
      <button type="button" class="wb-retry-btn" :disabled="syncing" @click="load(true)">
        <I name="RefreshCw" :size="16" />
        <span>{{ syncing ? '重试中…' : '立即重试' }}</span>
      </button>
    </div>
    <div v-else-if="recovered" class="wb-banner wb-banner-ok" role="status">
      <I name="CheckCircle2" :size="19" />
      <span>已恢复实时同步，数据已更新至最新状态。</span>
    </div>

    <main class="wb-grid">
      <section class="wb-panel wb-calling-panel" aria-labelledby="wb-calling-title">
        <div class="wb-panel-head">
          <h1 id="wb-calling-title">
            <I name="Megaphone" :size="26" />
            <span>正在叫号</span>
          </h1>
          <div class="wb-waiting-meta">
            <span class="wb-count-pill">{{ active.length }} 位叫号中</span>
            <button
              v-if="secondaryCount > 1"
              type="button"
              class="wb-ctrl-btn"
              @click="nextCallsPage = (nextCallsPage + 1) % secondaryCount"
            >
              其他叫号 {{ (nextCallsPage % secondaryCount) + 1 }} / {{ secondaryCount }}
              <I name="ChevronRight" :size="16" />
            </button>
          </div>
        </div>

        <div v-if="!loaded && !rows.length" class="wb-empty">
          <I name="Clock3" :size="44" />
          <p>{{ off ? '暂未获取到候诊数据，正在等待连接恢复…' : '正在连接候诊队列…' }}</p>
        </div>

        <div v-else-if="!primaryCall" class="wb-empty">
          <I name="Inbox" :size="48" />
          <strong>当前暂无诊室叫号</strong>
          <p>请留意屏幕号码更新与诊台播报</p>
        </div>

        <template v-else>
          <article class="wb-hero-call" role="status" aria-live="polite">
            <div class="wb-hero-meta">
              <span class="wb-now-tag">请就诊</span>
              <span v-if="primaryCall.calledAt" class="wb-call-time">
                <I name="Clock3" :size="16" />
                {{ primaryCall.calledAt.slice(11, 16) }}
              </span>
            </div>
            <div class="wb-hero-main">
              <strong class="wb-hero-number">{{ ticket(primaryCall.queueNo) }}</strong>
              <div class="wb-hero-place">
                <span class="wb-hero-dept">{{ primaryCall.department }}</span>
                <span class="wb-hero-room">
                  <I name="MapPin" :size="20" />
                  <span>{{ primaryCall.room }}</span>
                </span>
              </div>
            </div>
          </article>

          <ul v-if="secondaryCalls.length" class="wb-sub-calls" aria-label="其他正在叫号">
            <li v-for="call in secondaryCalls" :key="call.queueNo" class="wb-sub-card">
              <strong class="wb-sub-number">{{ ticket(call.queueNo) }}</strong>
              <div class="wb-sub-info">
                <span class="wb-sub-dept">{{ call.department }}</span>
                <span class="wb-sub-room">{{ call.room }}</span>
              </div>
              <time v-if="call.calledAt" class="wb-sub-time">{{ call.calledAt.slice(11, 16) }}</time>
            </li>
          </ul>
        </template>
      </section>

      <section class="wb-panel wb-waiting-panel" aria-labelledby="wb-waiting-title">
        <div class="wb-panel-head">
          <h2 id="wb-waiting-title">
            <I name="UsersRound" :size="24" />
            <span>候诊队列</span>
          </h2>
          <div class="wb-waiting-meta">
            <span class="wb-count-pill wb-pill-subtle">等候 {{ waiting.length }} 人</span>
            <div v-if="pageCount > 1" class="wb-pager" aria-label="候诊队列翻页">
              <button type="button" class="wb-page-btn" aria-label="上一页" @click="prevPage">
                <I name="ChevronLeft" :size="18" />
              </button>
              <span class="wb-page-info">{{ pageIndex + 1 }} / {{ pageCount }}</span>
              <button type="button" class="wb-page-btn" aria-label="下一页" @click="nextPage">
                <I name="ChevronRight" :size="18" />
              </button>
            </div>
          </div>
        </div>

        <div v-if="!loaded && !rows.length" class="wb-empty">
          <I name="Clock3" :size="40" />
          <p>{{ off ? '等待服务恢复…' : '正在加载候诊队列…' }}</p>
        </div>

        <div v-else-if="!waiting.length" class="wb-empty">
          <I name="UsersRound" :size="46" />
          <strong>暂无排队等候</strong>
          <p>到院报到后，您的候诊号将显示在这里</p>
        </div>

        <ul v-else class="wb-wait-grid" aria-label="候诊号码列表">
          <li v-for="item in visibleWaiting" :key="item.queueNo" class="wb-wait-card">
            <strong class="wb-wait-number">{{ ticket(item.queueNo) }}</strong>
            <div class="wb-wait-place">
              <span class="wb-wait-dept">{{ item.department }}</span>
              <span class="wb-wait-room">{{ item.room }}</span>
            </div>
          </li>
        </ul>
      </section>
    </main>

    <footer class="wb-footer">
      <div class="wb-privacy">
        <I name="ShieldCheck" :size="18" />
        <span>请先报到，再按叫号前往相应诊室。各诊室独立排队，过号请联系诊台。</span>
      </div>
    </footer>
  </div>
</template>

<style scoped>
.waiting-board {
  --wb-bg: #072230;
  --wb-surface: rgba(12, 48, 63, 0.82);
  --wb-surface-alt: rgba(8, 34, 49, 0.86);
  --wb-border: rgba(164, 224, 220, 0.18);
  --wb-text: #f3fbfb;
  --wb-muted: #b6d4da;
  --wb-accent: #7df2d0;
  --wb-hero-bg: #baf7e6;
  --wb-hero-ink: #043e3b;
  --wb-scale: 1;

  min-height: 100svh;
  display: flex;
  flex-direction: column;
  gap: clamp(14px, 2vh, 24px);
  padding: clamp(16px, 2.2vh, 28px) clamp(16px, 3vw, 48px);
  background:
    radial-gradient(ellipse at 0% 0%, #14635f 0%, transparent 56%),
    radial-gradient(ellipse at 100% 100%, #0f4660 0%, transparent 52%), var(--wb-bg);
  color: var(--wb-text);
  font-size: calc(clamp(15px, 1.15vw, 22px) * var(--wb-scale));
  font-variant-numeric: tabular-nums;
  line-height: 1.4;
}

.waiting-board.is-large {
  --wb-scale: 1.24;
}

/* Header */
.wb-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px 24px;
  padding-bottom: clamp(12px, 1.5vh, 18px);
  border-bottom: 1px solid var(--wb-border);
}

.wb-brand-group {
  display: flex;
  align-items: center;
  gap: 14px;
  min-width: 0;
}

.wb-brand {
  display: inline-flex;
  align-items: center;
  gap: 12px;
  color: #ffffff;
  font-size: clamp(20px, 1.7vw, 32px);
  font-weight: 700;
  letter-spacing: 0.4px;
  white-space: nowrap;
}

.wb-brand img {
  width: clamp(32px, 2.4vw, 44px);
  height: clamp(32px, 2.4vw, 44px);
  background: #ffffff;
  border-radius: 10px;
  padding: 4px;
  flex-shrink: 0;
}

.wb-brand strong {
  color: #ffffff;
  font-weight: 700;
}

.wb-divider {
  width: 1px;
  height: 26px;
  background: rgba(255, 255, 255, 0.28);
}

.wb-subtitle {
  font-size: clamp(16px, 1.3vw, 24px);
  color: #d4efef;
  font-weight: 500;
  white-space: nowrap;
}

.wb-header-right {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px 18px;
}

.wb-status {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 6px 14px;
  border-radius: 999px;
  background: rgba(20, 148, 128, 0.24);
  border: 1px solid rgba(125, 242, 208, 0.35);
  color: #d8fff2;
  font-size: 0.78em;
  font-weight: 550;
  white-space: nowrap;
}

.wb-status .wb-dot {
  width: 9px;
  height: 9px;
  border-radius: 50%;
  background: #5ff2c6;
  box-shadow: 0 0 0 4px rgba(95, 242, 198, 0.22);
  animation: wb-pulse 2.2s ease-in-out infinite;
}

.wb-status.offline {
  background: rgba(168, 34, 48, 0.78);
  border-color: rgba(255, 190, 196, 0.6);
  color: #ffecee;
}

.wb-status.offline .wb-dot {
  background: #ffb3b8;
  box-shadow: 0 0 0 4px rgba(255, 179, 184, 0.25);
  animation: none;
}

.wb-status.recovered {
  background: rgba(18, 130, 96, 0.85);
  border-color: rgba(154, 247, 214, 0.65);
  color: #e8fff6;
}

.wb-sync-time {
  color: #aee9da;
  font-weight: 450;
}

.wb-clock {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  line-height: 1.15;
}

.wb-clock strong {
  color: #ffffff;
  font-size: clamp(22px, 2vw, 36px);
  font-weight: 700;
  letter-spacing: 0.5px;
}

.wb-clock small {
  color: var(--wb-muted);
  font-size: clamp(11px, 0.78vw, 15px);
  margin-top: 2px;
  white-space: nowrap;
}

.wb-controls {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.wb-ctrl-btn {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  min-height: 44px;
  padding: 0 14px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.11);
  border: 1px solid rgba(255, 255, 255, 0.24);
  color: #ffffff;
  font-size: clamp(13px, 0.82vw, 16px);
  font-weight: 560;
  white-space: nowrap;
}

.wb-voice-strip {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 14px;
  padding: 10px 14px;
  border-radius: 14px;
  border: 1px solid var(--wb-border);
  background: rgba(8, 36, 50, 0.72);
}

.wb-ctrl-btn:hover {
  background: rgba(255, 255, 255, 0.2);
}

.wb-ctrl-btn:focus-visible {
  outline: 3px solid var(--wb-accent);
  outline-offset: 2px;
}

.wb-ctrl-btn.active {
  background: var(--wb-accent);
  border-color: var(--wb-accent);
  color: #043e3b;
}

.wb-font-badge {
  display: inline-grid;
  place-items: center;
  width: 22px;
  height: 22px;
  border-radius: 6px;
  border: 1.5px solid currentColor;
  font-weight: 760;
  font-size: 13px;
  line-height: 1;
}

/* Banners */
.wb-banner {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 14px;
  padding: 12px 20px;
  border-radius: 12px;
  font-size: 0.92em;
  font-weight: 540;
}

.wb-banner-offline {
  background: #7c1c2c;
  border: 1px solid #f095a3;
  color: #fff2d6;
}

.wb-banner-ok {
  background: #0d5c4c;
  border: 1px solid #75e5c4;
  color: #e4fff6;
}

.wb-retry-btn {
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 36px;
  padding: 0 14px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.16);
  border: 1px solid rgba(255, 255, 255, 0.45);
  color: #ffffff;
  font-size: 0.9em;
  font-weight: 600;
}

.wb-retry-btn:hover:not(:disabled) {
  background: rgba(255, 255, 255, 0.28);
}

/* Main dual column grid */
.wb-grid {
  flex: 1;
  display: grid;
  grid-template-columns: minmax(0, 1.1fr) minmax(0, 1fr);
  gap: clamp(16px, 2.2vw, 32px);
  min-height: 0;
}

.wb-panel {
  display: flex;
  flex-direction: column;
  gap: clamp(14px, 1.8vh, 22px);
  padding: clamp(18px, 2.2vh, 30px) clamp(18px, 2.2vw, 34px);
  border-radius: 20px;
  border: 1px solid var(--wb-border);
  background: var(--wb-surface);
  min-width: 0;
}

.wb-waiting-panel {
  background: var(--wb-surface-alt);
}

.wb-panel-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 14px;
}

.wb-panel-head h1,
.wb-panel-head h2 {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  font-size: clamp(22px, 1.75vw, 34px);
  font-weight: 680;
  color: #ffffff;
  letter-spacing: 0.5px;
}

.wb-panel-head h1 svg {
  color: var(--wb-accent);
}

.wb-panel-head h2 svg {
  color: #8fd2ee;
}

.wb-waiting-meta {
  display: inline-flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.wb-count-pill {
  display: inline-flex;
  align-items: center;
  padding: 5px 14px;
  border-radius: 999px;
  background: rgba(125, 242, 208, 0.16);
  color: var(--wb-accent);
  font-size: 0.8em;
  font-weight: 600;
  white-space: nowrap;
}

.wb-pill-subtle {
  background: rgba(182, 212, 218, 0.14);
  color: #dceef2;
}

/* Calling hero card */
.wb-hero-call {
  border-radius: 18px;
  padding: clamp(20px, 3vh, 38px) clamp(20px, 2.4vw, 38px);
  background: var(--wb-hero-bg);
  color: var(--wb-hero-ink);
  box-shadow: 0 12px 32px rgba(0, 0, 0, 0.24);
  display: flex;
  flex-direction: column;
  gap: clamp(10px, 1.6vh, 18px);
}

.wb-hero-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.wb-now-tag {
  display: inline-flex;
  align-items: center;
  padding: 4px 14px;
  border-radius: 999px;
  background: #006a5f;
  color: #ffffff;
  font-size: 0.82em;
  font-weight: 660;
  letter-spacing: 0.8px;
}

.wb-call-time {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: #0b524d;
  font-size: 0.84em;
  font-weight: 600;
}

.wb-hero-main {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px 28px;
  flex-wrap: wrap;
}

.wb-hero-number {
  font-size: clamp(3.1rem, 5.4vw, 6.2rem);
  font-weight: 800;
  line-height: 1;
  color: var(--wb-hero-ink);
  letter-spacing: 1.5px;
}

.waiting-board.is-large .wb-hero-number {
  font-size: clamp(3.5rem, 6.4vw, 7.2rem);
}

.wb-hero-place {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 8px;
  min-width: 0;
}

.wb-hero-dept {
  font-size: clamp(1.5rem, 2.2vw, 2.75rem);
  font-weight: 720;
  color: var(--wb-hero-ink);
  line-height: 1.2;
}

.waiting-board.is-large .wb-hero-dept {
  font-size: clamp(1.7rem, 2.6vw, 3.2rem);
}

.wb-hero-room {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 6px 16px;
  border-radius: 10px;
  background: rgba(4, 62, 59, 0.12);
  color: #043e3b;
  font-size: 1.15em;
  font-weight: 680;
}

/* Secondary active calls */
.wb-sub-calls {
  list-style: none;
  padding: 0;
  margin: 0;
  display: grid;
  gap: clamp(10px, 1.4vh, 16px);
}

.wb-sub-card {
  display: flex;
  align-items: center;
  gap: 16px 24px;
  padding: clamp(14px, 2vh, 22px) clamp(16px, 2vw, 26px);
  border-radius: 15px;
  background: rgba(24, 96, 98, 0.86);
  border: 1px solid rgba(125, 242, 208, 0.28);
  flex-wrap: wrap;
}

.wb-sub-number {
  font-size: 2.1em;
  font-weight: 780;
  color: var(--wb-accent);
  line-height: 1.1;
  min-width: 3.4em;
}

.wb-sub-info {
  display: flex;
  flex-direction: column;
  gap: 3px;
  flex: 1;
  min-width: 0;
}

.wb-sub-dept {
  font-size: 1.25em;
  font-weight: 660;
  color: #ffffff;
}

.wb-sub-room {
  font-size: 0.96em;
  color: #d0eeee;
  font-weight: 540;
}

.wb-sub-time {
  color: #b4e2dd;
  font-size: 0.86em;
  font-weight: 540;
}

/* Waiting queue grid */
.wb-pager {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.wb-page-btn {
  display: inline-grid;
  place-items: center;
  width: 34px;
  height: 34px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.1);
  border: 1px solid rgba(255, 255, 255, 0.2);
  color: #ffffff;
}

.wb-page-btn:hover {
  background: rgba(255, 255, 255, 0.22);
}

.wb-page-info {
  font-size: 0.8em;
  color: #cfe4e8;
  min-width: 3.2em;
  text-align: center;
}

.wb-wait-grid {
  list-style: none;
  padding: 0;
  margin: 0;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: clamp(10px, 1.3vh, 16px);
}

.wb-wait-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: clamp(13px, 1.8vh, 20px) clamp(14px, 1.5vw, 22px);
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.06);
  border: 1px solid rgba(255, 255, 255, 0.12);
  min-width: 0;
}

.wb-wait-number {
  font-size: 1.65em;
  font-weight: 740;
  color: #ffffff;
  line-height: 1.15;
}

.wb-wait-place {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 4px 10px;
}

.wb-wait-dept {
  font-size: 0.96em;
  color: #e4f4f6;
  font-weight: 560;
}

.wb-wait-room {
  font-size: 0.86em;
  color: var(--wb-muted);
  font-weight: 500;
}

/* Empty & loading state */
.wb-empty {
  flex: 1;
  min-height: 220px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 12px;
  text-align: center;
  color: var(--wb-muted);
  border-radius: 16px;
  border: 1px dashed rgba(182, 212, 218, 0.25);
  padding: 24px;
}

.wb-empty svg {
  color: #79c9bf;
}

.wb-empty strong {
  font-size: 1.25em;
  color: #e8f7f7;
}

.wb-empty p {
  font-size: 0.94em;
  max-width: 28em;
}

/* Footer */
.wb-footer {
  padding-top: 4px;
}

.wb-privacy {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  text-align: center;
  color: #c2dee2;
  font-size: clamp(12px, 0.88vw, 17px);
  line-height: 1.5;
}

.wb-privacy svg {
  color: var(--wb-accent);
  flex-shrink: 0;
}

@keyframes wb-pulse {
  0%,
  100% {
    opacity: 1;
  }
  50% {
    opacity: 0.45;
  }
}

.wb-wait-dept,
.wb-wait-room,
.wb-sub-info,
.wb-hero-place {
  overflow-wrap: anywhere;
}
@media (min-width: 1025px) {
  .wb-wait-grid,
  .wb-hero-call {
    flex: 1;
  }
  .wb-wait-grid {
    grid-auto-rows: minmax(min-content, 1fr);
    grid-template-rows: repeat(4, minmax(min-content, 1fr));
  }
  .wb-wait-card {
    justify-content: center;
  }
  .wb-wait-number {
    font-size: 1.95em;
  }
  .wb-hero-call {
    justify-content: center;
    gap: clamp(14px, 3vh, 30px);
  }
  .wb-sub-card {
    min-height: 13vh;
  }
  .wb-hero-number {
    font-size: clamp(3.6rem, 6.4vw, 8rem);
  }
  .waiting-board.is-large .wb-hero-number {
    font-size: clamp(4rem, 7.4vw, 9rem);
  }
}
@media (min-width: 1025px) and (max-height: 800px) {
  .waiting-board {
    gap: 11px;
    padding-block: 12px;
  }
  .wb-panel {
    gap: 12px;
    padding: 16px 18px;
  }
  .wb-wait-card,
  .wb-sub-card {
    padding: 9px 14px;
    gap: 4px 12px;
  }
  .wb-hero-call {
    padding: 16px 22px;
  }
  .wb-wait-grid {
    gap: 8px;
  }
}
@media (max-width: 1024px) {
  .wb-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

@media (max-width: 680px) {
  .wb-header {
    gap: 12px;
  }

  .wb-divider,
  .wb-subtitle {
    display: none;
  }

  .wb-header-right {
    width: 100%;
    justify-content: space-between;
  }

  .wb-clock {
    align-items: flex-start;
  }

  .wb-hero-place {
    align-items: flex-start;
  }

  .wb-wait-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .wb-ctrl-btn {
    padding: 0 11px;
  }

  .wb-retry-btn {
    margin-left: 0;
  }
}

@media (max-width: 420px) {
  .wb-header-right {
    gap: 10px;
  }

  .wb-controls {
    flex-wrap: wrap;
    width: 100%;
  }

  .wb-ctrl-btn {
    flex: 1;
    justify-content: center;
  }

  .wb-wait-place {
    flex-direction: column;
    gap: 2px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .wb-status .wb-dot {
    animation: none;
  }
}
</style>
