// 浏览器 Web Speech API 驱动（仅允许本地中文语音，绝不使用远程 TTS）。
// 不修改系统音量，支持注入测试替身验证 voiceschanged 延迟、拦截、超时与不可用降级。

export type VoiceAvailability = 'checking' | 'ready' | 'unavailable'
export type SpeechOutcome = 'ended' | 'canceled' | 'blocked' | 'timeout' | 'unavailable'

export interface SpeechDriver {
  readonly availability: VoiceAvailability
  readonly voiceName: string | null
  init(onReadyChange: (availability: VoiceAvailability, voiceName: string | null) => void): void
  speak(text: string): Promise<SpeechOutcome>
  cancel(): void
  dispose(): void
}

export interface BrowserSpeechOptions {
  /** 等待 voiceschanged 列表加载的上限（毫秒） */
  voiceWaitMs?: number
  /** 单条语音朗读防卡死超时（毫秒） */
  speakTimeoutMs?: number
  /** 供单测注入的合成器替身 */
  synthesis?: SpeechSynthesis | null
  /** 供单测注入的 Utterance 构造器 */
  createUtterance?: (text: string) => SpeechSynthesisUtterance
}

const LOCAL_ZH_LANG_RE = /^(?:zh(?:[-_]|$)|cmn(?:[-_]|$))/i
const PREFERRED_ZH_LANG_RE = /^(?:zh[-_](?:cn|hans|sg)|cmn[-_]hans)/i

/**
 * 严格筛选本地中文语音（localService === true）。
 * 远程云端语音一律拒绝，避免外发文本或离线失声。
 */
export function pickLocalChineseVoice(
  voices: readonly SpeechSynthesisVoice[] | null | undefined,
): SpeechSynthesisVoice | null {
  if (!Array.isArray(voices) || voices.length === 0) return null
  const localZh = voices.filter(
    (v) =>
      !!v && v.localService === true && typeof v.lang === 'string' && LOCAL_ZH_LANG_RE.test(v.lang.trim()),
  )
  if (!localZh.length) return null
  const preferred = localZh.find((v) => PREFERRED_ZH_LANG_RE.test(v.lang.trim()))
  if (preferred) return preferred
  const defaultLocal = localZh.find((v) => v.default)
  return defaultLocal ?? localZh[0] ?? null
}

export function createBrowserSpeechDriver(options: BrowserSpeechOptions = {}): SpeechDriver {
  const voiceWaitMs = options.voiceWaitMs ?? 1500
  const speakTimeoutMs = options.speakTimeoutMs ?? 10000
  const synth: SpeechSynthesis | null =
    options.synthesis !== undefined
      ? options.synthesis
      : typeof window !== 'undefined' && 'speechSynthesis' in window
        ? window.speechSynthesis
        : null
  const createUtterance = options.createUtterance ?? ((text: string) => new SpeechSynthesisUtterance(text))

  let availability: VoiceAvailability = synth ? 'checking' : 'unavailable'
  let voice: SpeechSynthesisVoice | null = null
  let disposed = false
  let waitTimer = 0
  let speakTimer = 0
  let activeFinish: ((outcome: SpeechOutcome) => void) | null = null
  let listener: ((availability: VoiceAvailability, voiceName: string | null) => void) | null = null
  let listeningVoices = false

  function notify() {
    if (disposed || !listener) return
    listener(availability, voice ? voice.name : null)
  }

  function clearVoiceWait() {
    if (waitTimer) {
      globalThis.clearTimeout(waitTimer)
      waitTimer = 0
    }
  }

  function unlistenVoices() {
    if (synth && listeningVoices) {
      if (typeof synth.removeEventListener === 'function') {
        synth.removeEventListener('voiceschanged', handleVoicesChanged)
      }
      listeningVoices = false
    }
  }

  function resolveVoices(finalAttempt = false) {
    if (disposed || !synth) return
    let list: SpeechSynthesisVoice[] = []
    try {
      list = synth.getVoices() || []
    } catch {
      availability = 'unavailable'
      voice = null
      clearVoiceWait()
      notify()
      return
    }
    const matched = pickLocalChineseVoice(list)
    if (matched) {
      voice = matched
      availability = 'ready'
      clearVoiceWait()
      notify()
      return
    }
    if (finalAttempt || availability === 'ready') {
      voice = null
      availability = 'unavailable'
      clearVoiceWait()
      notify()
    }
  }

  function handleVoicesChanged() {
    resolveVoices(false)
  }

  function init(onReadyChange: (status: VoiceAvailability, voiceName: string | null) => void) {
    listener = onReadyChange
    if (disposed) return
    if (
      !synth ||
      (options.createUtterance === undefined && typeof SpeechSynthesisUtterance === 'undefined')
    ) {
      availability = 'unavailable'
      voice = null
      notify()
      return
    }
    if (!listeningVoices && typeof synth.addEventListener === 'function') {
      synth.addEventListener('voiceschanged', handleVoicesChanged)
      listeningVoices = true
    }
    resolveVoices(false)
    if (availability === 'ready') return
    availability = 'checking'
    notify()
    waitTimer = globalThis.setTimeout(() => {
      waitTimer = 0
      resolveVoices(true)
    }, voiceWaitMs) as unknown as number
  }

  function cancel() {
    if (speakTimer) {
      globalThis.clearTimeout(speakTimer)
      speakTimer = 0
    }
    const finish = activeFinish
    activeFinish = null
    if (synth) {
      try {
        synth.cancel()
      } catch {
        // 忽略卸载或浏览器不支持 cancel 时的异常
      }
    }
    if (finish) finish('canceled')
  }

  function speak(text: string): Promise<SpeechOutcome> {
    if (disposed || !synth) return Promise.resolve('unavailable')
    if (availability !== 'ready' || !voice) {
      resolveVoices(false)
      if (!voice) return Promise.resolve('unavailable')
    }
    cancel()

    return new Promise<SpeechOutcome>((resolve) => {
      let settled = false
      const done = (outcome: SpeechOutcome) => {
        if (settled) return
        settled = true
        if (speakTimer) {
          globalThis.clearTimeout(speakTimer)
          speakTimer = 0
        }
        if (activeFinish === done) activeFinish = null
        resolve(outcome)
      }
      activeFinish = done

      let utterance: SpeechSynthesisUtterance
      try {
        utterance = createUtterance(text)
      } catch {
        done('unavailable')
        return
      }

      utterance.voice = voice
      utterance.lang = voice?.lang || 'zh-CN'
      utterance.rate = 0.95
      utterance.pitch = 1
      // 严禁修改系统音量或覆盖用户硬件偏好，保留默认 utterance.volume。

      utterance.onend = () => done('ended')
      utterance.onerror = (event: SpeechSynthesisErrorEvent) => {
        const err = String(event?.error || '')
        if (err === 'canceled' || err === 'interrupted') {
          done('canceled')
          return
        }
        if (err === 'not-allowed' || err === 'audio-busy' || err === 'synthesis-unavailable') {
          done('blocked')
          return
        }
        done('unavailable')
      }

      speakTimer = globalThis.setTimeout(() => {
        speakTimer = 0
        done('timeout')
        try {
          synth.cancel()
        } catch {
          // ignore
        }
      }, speakTimeoutMs) as unknown as number

      try {
        synth.speak(utterance)
      } catch {
        done('blocked')
      }
    })
  }

  function dispose() {
    if (disposed) return
    disposed = true
    cancel()
    clearVoiceWait()
    unlistenVoices()
    listener = null
  }

  return {
    get availability() {
      return availability
    },
    get voiceName() {
      return voice ? voice.name : null
    },
    init,
    speak,
    cancel,
    dispose,
  }
}
