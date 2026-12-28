// 候诊大屏语音播报控制器（零 DOM 依赖、状态机可控、可独立单元测试）。
// 负责：默认静音、基线防追播、去重、复叫、多诊室按叫号时间排队、
// 过号/接诊/替换即时取消、离线/隐藏/跨日/卸载清空、手动重播当前队号。

import { buildAnnouncementText } from './format'
import type { SpeechDriver, VoiceAvailability } from './speech'

export interface ScreenCallItem {
  queueNo: number
  visitState: string
  department?: string
  room: string
  calledAt: string | null
}

export interface AnnouncementState {
  enabled: boolean
  availability: VoiceAvailability
  voiceName: string | null
  speakingTicket: string | null
  pendingCount: number
  lastError: 'blocked' | 'timeout' | null
  statusText: string
}

interface QueueTask {
  eventKey: string
  queueNo: number
  room: string
  calledAt: string | null
  text: string
  visualTicket: string
}

export interface AnnouncementController {
  readonly state: AnnouncementState
  subscribe(listener: (snapshot: AnnouncementState) => void): () => void
  enable(): void
  disable(): void
  toggle(): void
  syncCalls(activeCalls: readonly ScreenCallItem[]): void
  replay(call: ScreenCallItem | null | undefined): boolean
  handleOffline(): void
  handleHidden(): void
  handleDayChange(): void
  resumeToBaseline(): void
  dispose(): void
}

function eventKeyOf(call: Pick<ScreenCallItem, 'queueNo' | 'calledAt'>): string {
  return `${call.queueNo}@${call.calledAt ?? ''}`
}

function sortByCalledTimeAsc(a: ScreenCallItem, b: ScreenCallItem): number {
  const ta = a.calledAt ?? ''
  const tb = b.calledAt ?? ''
  if (ta !== tb) return ta.localeCompare(tb)
  return a.queueNo - b.queueNo
}

function computeStatusText(
  enabled: boolean,
  availability: VoiceAvailability,
  offline: boolean,
  speakingTicket: string | null,
  pendingCount: number,
  lastError: 'blocked' | 'timeout' | null,
): string {
  if (!enabled) return '语音已静音，点击开启播报'
  if (availability === 'checking') return '正在检测本地中文语音…'
  if (availability === 'unavailable') return '无可用本地中文语音，仅保留屏幕视觉叫号'
  if (offline) return '网络中断，已暂停语音播报'
  if (lastError === 'blocked') return '语音被浏览器拦截，请点击重播或重新开启'
  if (lastError === 'timeout') return '上次播报超时，已自动继续后续队列'
  if (speakingTicket) {
    return pendingCount > 0
      ? `正在播报 ${speakingTicket}（待播 ${pendingCount}）`
      : `正在播报 ${speakingTicket}`
  }
  return '本地中文语音已开启'
}

export function createAnnouncementController(driver: SpeechDriver): AnnouncementController {
  let enabled = false
  let offline = false
  let hidden = false
  let disposed = false
  let initialized = false
  let needsBaseline = true
  let availability: VoiceAvailability = driver.availability
  let voiceName: string | null = driver.voiceName
  let speakingTicket: string | null = null
  let lastError: 'blocked' | 'timeout' | null = null

  const seenKeys = new Set<string>()
  let latestActive = new Map<number, ScreenCallItem>()
  const queue: QueueTask[] = []
  let activeTask: QueueTask | null = null
  let runToken = 0
  let pumpRunning = false

  const listeners = new Set<(snapshot: AnnouncementState) => void>()

  function snapshot(): AnnouncementState {
    return {
      enabled,
      availability,
      voiceName,
      speakingTicket,
      pendingCount: queue.length,
      lastError,
      statusText: computeStatusText(enabled, availability, offline, speakingTicket, queue.length, lastError),
    }
  }

  function emit() {
    if (disposed) return
    const snap = snapshot()
    for (const fn of listeners) fn(snap)
  }

  function ensureInit() {
    if (initialized || disposed) return
    initialized = true
    driver.init((nextAvailability, nextVoiceName) => {
      availability = nextAvailability
      voiceName = nextVoiceName
      if (availability === 'unavailable') clearQueueAndCancel()
      emit()
      if (enabled && availability === 'ready' && !offline && !hidden) {
        void pump()
      }
    })
  }

  function clearQueueAndCancel() {
    runToken++
    queue.length = 0
    activeTask = null
    speakingTicket = null
    driver.cancel()
  }

  function recordBaseline(calls: readonly ScreenCallItem[]) {
    for (const call of calls) {
      if (call.visitState === 'CALLED' && Number.isSafeInteger(call.queueNo) && call.queueNo > 0) {
        seenKeys.add(eventKeyOf(call))
      }
    }
  }

  function pruneStaleTasks() {
    // 移除已过号、已接诊或已被同一队列号新事件替换的待播任务
    for (let i = queue.length - 1; i >= 0; i--) {
      const task = queue[i]!
      const current = latestActive.get(task.queueNo)
      if (!current || eventKeyOf(current) !== task.eventKey) {
        queue.splice(i, 1)
      }
    }
    // 如果正在播报的自动任务已被过号、接诊或被新叫号替换，立即取消当前朗读
    if (activeTask) {
      const current = latestActive.get(activeTask.queueNo)
      if (!current || eventKeyOf(current) !== activeTask.eventKey) {
        runToken++
        activeTask = null
        speakingTicket = null
        driver.cancel()
      }
    }
  }

  async function pump() {
    if (pumpRunning || disposed) return
    pumpRunning = true
    try {
      while (!disposed && enabled && !offline && !hidden && availability === 'ready') {
        const next = queue.shift()
        if (!next) break

        // 播报前再次校验有效性，避免排队间隙内已过号/已接诊
        const current = latestActive.get(next.queueNo)
        if (!current || eventKeyOf(current) !== next.eventKey) continue

        const myToken = ++runToken
        activeTask = next
        speakingTicket = next.visualTicket
        lastError = null
        emit()

        const outcome = await driver.speak(next.text).catch(() => 'unavailable' as const)
        if (disposed || myToken !== runToken) {
          // 已被取消、静音、断网、替换或卸载
          continue
        }
        activeTask = null
        speakingTicket = null

        if (outcome === 'blocked') {
          lastError = 'blocked'
          // 浏览器策略拦截时清空待播，避免连续报错，等待用户下次点击
          queue.length = 0
          emit()
          break
        }
        if (outcome === 'timeout') {
          lastError = 'timeout'
          emit()
          continue
        }
        if (outcome === 'unavailable') {
          availability = 'unavailable'
          queue.length = 0
          emit()
          break
        }
        emit()
      }
    } finally {
      pumpRunning = false
    }
  }

  function enable() {
    if (disposed || enabled) return
    ensureInit()
    enabled = true
    lastError = null
    // 刚启用时只建立当前屏基线，不追播历史号
    emit()
  }

  function disable() {
    if (disposed) return
    enabled = false
    lastError = null
    clearQueueAndCancel()
    emit()
  }

  function toggle() {
    if (enabled) disable()
    else enable()
  }

  function syncCalls(activeCalls: readonly ScreenCallItem[]) {
    if (disposed) return
    const calledList = activeCalls.filter(
      (c) => c.visitState === 'CALLED' && Number.isSafeInteger(c.queueNo) && c.queueNo > 0,
    )
    const nextMap = new Map<number, ScreenCallItem>()
    for (const item of calledList) {
      const existing = nextMap.get(item.queueNo)
      if (!existing || (item.calledAt ?? '') >= (existing.calledAt ?? '')) {
        nextMap.set(item.queueNo, item)
      }
    }
    latestActive = nextMap

    // 取消过期/过号/已接诊/被替换任务
    pruneStaleTasks()

    // 未开启、隐藏、离线或刚恢复时只建立基线，绝不追播历史号
    if (!enabled || offline || hidden || needsBaseline || availability === 'unavailable') {
      recordBaseline([...nextMap.values()])
      if (!offline && !hidden) needsBaseline = false
      emit()
      return
    }

    const fresh = [...nextMap.values()].filter((c) => !seenKeys.has(eventKeyOf(c))).sort(sortByCalledTimeAsc)

    for (const call of fresh) {
      const key = eventKeyOf(call)
      seenKeys.add(key)
      const built = buildAnnouncementText({ queueNo: call.queueNo, room: call.room })
      if (!built) continue
      queue.push({
        eventKey: key,
        queueNo: call.queueNo,
        room: call.room,
        calledAt: call.calledAt,
        text: built.text,
        visualTicket: built.visualTicket,
      })
    }

    emit()
    if (queue.length > 0 && availability === 'ready') {
      void pump()
    }
  }

  function replay(call: ScreenCallItem | null | undefined): boolean {
    if (disposed || !enabled || offline || hidden || needsBaseline || availability !== 'ready' || !call)
      return false
    const current = latestActive.get(call.queueNo)
    if (!current || eventKeyOf(current) !== eventKeyOf(call)) return false
    const built = buildAnnouncementText(current)
    if (!built) return false
    lastError = null
    // 手动重播立即中止当前冲突朗读并优先播报当前主叫号
    // A replay can move one call to the front, never drop another room's pending call.
    const key = eventKeyOf(current)
    const oldIndex = queue.findIndex((item) => item.eventKey === key)
    if (oldIndex !== -1) queue.splice(oldIndex, 1)
    if (activeTask?.eventKey === key) {
      runToken++
      activeTask = null
      speakingTicket = null
      driver.cancel()
    }
    queue.unshift({
      eventKey: key,
      queueNo: current.queueNo,
      room: current.room,
      calledAt: current.calledAt,
      text: built.text,
      visualTicket: built.visualTicket,
    })
    emit()
    void pump()
    return true
  }

  function handleOffline() {
    if (disposed) return
    offline = true
    needsBaseline = true
    clearQueueAndCancel()
    emit()
  }

  function handleHidden() {
    if (disposed) return
    hidden = true
    needsBaseline = true
    clearQueueAndCancel()
    emit()
  }

  function handleDayChange() {
    if (disposed) return
    seenKeys.clear()
    latestActive = new Map()
    needsBaseline = true
    clearQueueAndCancel()
    emit()
  }

  // 当页面从隐藏回到前台或从离线恢复时，在 syncCalls 之前调用以显式解除暂停标记但保留 needsBaseline=true
  function prepareForegroundOrOnline() {
    hidden = false
    offline = false
    needsBaseline = true
  }

  function dispose() {
    if (disposed) return
    disposed = true
    listeners.clear()
    seenKeys.clear()
    latestActive = new Map()
    queue.length = 0
    activeTask = null
    speakingTicket = null
    driver.dispose()
  }

  // 扩展方法供 Screen.vue 在恢复前台/在线时重置暂停标记，同时保持 needsBaseline=true 不追播
  const controller: AnnouncementController = {
    get state() {
      return snapshot()
    },
    subscribe(listener) {
      listeners.add(listener)
      listener(snapshot())
      return () => {
        listeners.delete(listener)
      }
    },
    enable,
    disable,
    toggle,
    syncCalls,
    replay,
    handleOffline,
    handleHidden,
    handleDayChange,
    resumeToBaseline: prepareForegroundOrOnline,
    dispose,
  }
  return controller
}
