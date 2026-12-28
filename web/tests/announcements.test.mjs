import test from 'node:test'
import assert from 'node:assert/strict'
import { registerHooks } from 'node:module'
import { existsSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { resolve, dirname } from 'node:path'

// 允许 Node 原生 TS 运行无后缀的相对导入（与 Vite / vue-tsc 保持一致），零外部依赖
registerHooks({
  resolve(specifier, context, nextResolve) {
    if (
      (specifier.startsWith('./') || specifier.startsWith('../')) &&
      !/\.[a-zA-Z0-9]+$/.test(specifier) &&
      context.parentURL?.startsWith('file://')
    ) {
      const candidate = resolve(dirname(fileURLToPath(context.parentURL)), specifier + '.ts')
      if (existsSync(candidate)) {
        return nextResolve(specifier + '.ts', context)
      }
    }
    return nextResolve(specifier, context)
  },
})

const { formatTicketSpoken, parseRoomWhitelist, buildAnnouncementText } = await import(
  '../src/views/announcements/format.ts'
)
const { pickLocalChineseVoice, createBrowserSpeechDriver } = await import(
  '../src/views/announcements/speech.ts'
)
const { createAnnouncementController } = await import('../src/views/announcements/controller.ts')

function makeFakeDriver({ availability = 'ready', voiceName = '本地中文女声', autoEnd = true } = {}) {
  const spoken = []
  let cancelCount = 0
  let disposed = false
  let onReady = null
  const pendingResolvers = []

  return {
    spoken,
    pendingResolvers,
    get cancelCount() {
      return cancelCount
    },
    get disposed() {
      return disposed
    },
    setAvailability(next, name = voiceName) {
      availability = next
      voiceName = name
      onReady?.(next, name)
    },
    flushNext(outcome = 'ended') {
      const next = pendingResolvers.shift()
      if (next) next(outcome)
    },
    driver: {
      get availability() {
        return availability
      },
      get voiceName() {
        return voiceName
      },
      init(cb) {
        onReady = cb
        cb(availability, voiceName)
      },
      speak(text) {
        spoken.push(text)
        if (autoEnd) return Promise.resolve('ended')
        return new Promise((res) => pendingResolvers.push(res))
      },
      cancel() {
        cancelCount++
        while (pendingResolvers.length) {
          pendingResolvers.shift()('canceled')
        }
      },
      dispose() {
        disposed = true
        this.cancel()
      },
    },
  }
}

const flush = () => new Promise((r) => setTimeout(r, 0))

test('队号白名单格式化：A012 清楚读出零、一、二，非法值一律拒绝', () => {
  assert.deepEqual(formatTicketSpoken(1), { visual: 'A001', digits: '零零一' })
  assert.deepEqual(formatTicketSpoken(12), { visual: 'A012', digits: '零一二' })
  assert.deepEqual(formatTicketSpoken(105), { visual: 'A105', digits: '一零五' })
  assert.deepEqual(formatTicketSpoken(1024), { visual: 'A1024', digits: '一零二四' })

  for (const bad of [0, -5, 1.5, NaN, Infinity, '12', null, undefined, 1000000]) {
    assert.equal(formatTicketSpoken(bad), null)
  }
})

test('诊室白名单解析：仅放行规范编号，拒绝自由文本与隐私内容', () => {
  assert.deepEqual(parseRoomWhitelist('3F · 301'), {
    floorSpoken: '三楼',
    roomSpoken: '三零一诊室',
  })
  assert.deepEqual(parseRoomWhitelist('4F · 402'), {
    floorSpoken: '四楼',
    roomSpoken: '四零二诊室',
  })
  assert.deepEqual(parseRoomWhitelist('305'), {
    floorSpoken: null,
    roomSpoken: '三零五诊室',
  })

  for (const unsafe of [
    '—',
    '',
    '2F · 检查区',
    '3F · 301 张三',
    '3F · 301 请带医保卡',
    '呼吸内科 301',
    null,
    undefined,
  ]) {
    assert.equal(parseRoomWhitelist(unsafe), null)
  }
})

test('播报文本白名单：绝不朗读科室、姓名、卡号或自由文本', () => {
  const ok = buildAnnouncementText({
    queueNo: 12,
    room: '3F · 301',
    department: '呼吸内科',
    realName: '张三',
    cardId: 10001,
  })
  assert.equal(ok.text, '请A零一二号到三楼三零一诊室就诊')
  assert.equal(ok.visualTicket, 'A012')
  assert.equal(ok.hasRoom, true)

  const fallback = buildAnnouncementText({
    queueNo: 12,
    room: '张三 MZ000123 病毒性感冒',
  })
  assert.equal(fallback.text, '请A零一二号就诊，请看屏幕提示')
  assert.equal(fallback.hasRoom, false)
  assert.ok(!fallback.text.includes('张三'))
  assert.ok(!fallback.text.includes('MZ'))
  assert.ok(!fallback.text.includes('感冒'))
})

test('本地中文语音筛选：严禁回退远程云端 TTS', () => {
  const remoteZh = { name: 'Remote ZH', lang: 'zh-CN', localService: false, default: true }
  const localEn = { name: 'Local EN', lang: 'en-US', localService: true, default: false }
  const localZhTw = { name: 'Local TW', lang: 'zh-TW', localService: true, default: false }
  const localZhCn = { name: 'Local CN', lang: 'zh-CN', localService: true, default: false }

  assert.equal(pickLocalChineseVoice([remoteZh, localEn]), null)
  assert.equal(pickLocalChineseVoice([remoteZh, localZhTw]), localZhTw)
  assert.equal(pickLocalChineseVoice([remoteZh, localZhTw, localZhCn]), localZhCn)
})

test('SpeechDriver：处理 voiceschanged 延迟加载与无本地语音超时', async () => {
  const listeners = new Map()
  let currentVoices = []
  const fakeSynth = {
    getVoices: () => currentVoices,
    addEventListener: (name, fn) => listeners.set(name, fn),
    removeEventListener: (name) => listeners.delete(name),
    speak: () => {},
    cancel: () => {},
  }
  const states = []
  const driver = createBrowserSpeechDriver({
    synthesis: fakeSynth,
    createUtterance: (text) => ({ text }),
    voiceWaitMs: 60,
  })
  driver.init((s) => states.push(s))
  assert.equal(driver.availability, 'checking')

  // 延迟返回本地中文语音
  currentVoices = [{ name: 'SinMei', lang: 'zh-CN', localService: true, default: false }]
  listeners.get('voiceschanged')?.()
  assert.equal(driver.availability, 'ready')
  currentVoices = [{ name: 'remote', lang: 'zh-CN', localService: false, default: true }]
  listeners.get('voiceschanged')?.()
  assert.equal(driver.availability, 'unavailable')
  currentVoices = [{ name: '本地中文', lang: 'zh-CN', localService: true, default: false }]
  listeners.get('voiceschanged')?.()
  assert.equal(driver.availability, 'ready')
  driver.dispose()
  assert.equal(listeners.size, 0)

  // 超时仍仅远程语音 -> unavailable
  const fakeRemote = {
    getVoices: () => [{ name: 'CloudZH', lang: 'zh-CN', localService: false, default: true }],
    addEventListener: () => {},
    removeEventListener: () => {},
    speak: () => {},
    cancel: () => {},
  }
  const driver2 = createBrowserSpeechDriver({
    synthesis: fakeRemote,
    createUtterance: (text) => ({ text }),
    voiceWaitMs: 40,
  })
  driver2.init(() => {})
  await new Promise((r) => setTimeout(r, 70))
  assert.equal(driver2.availability, 'unavailable')
  driver2.dispose()

  // 播放被阻止（not-allowed）与超时防卡死
  let canceled = 0
  const fakeBlock = {
    getVoices: () => [{ name: 'SinMei', lang: 'zh-CN', localService: true, default: true }],
    addEventListener: () => {},
    removeEventListener: () => {},
    speak: (u) => {
      u.onerror?.({ error: 'not-allowed' })
    },
    cancel: () => {
      canceled++
    },
  }
  const driver3 = createBrowserSpeechDriver({
    synthesis: fakeBlock,
    createUtterance: (text) => ({ text }),
    speakTimeoutMs: 50,
  })
  driver3.init(() => {})
  assert.equal(await driver3.speak('请A零零一号就诊'), 'blocked')
  driver3.dispose()

  const fakeHang = {
    getVoices: () => [{ name: 'SinMei', lang: 'zh-CN', localService: true, default: true }],
    addEventListener: () => {},
    removeEventListener: () => {},
    speak: () => {
      // 故意不触发 onend/onerror，验证看门狗超时
    },
    cancel: () => {
      canceled++
    },
  }
  const driver4 = createBrowserSpeechDriver({
    synthesis: fakeHang,
    createUtterance: (text) => ({ text }),
    speakTimeoutMs: 35,
  })
  driver4.init(() => {})
  assert.equal(await driver4.speak('请A零零一号就诊'), 'timeout')
  assert.ok(canceled >= 1)
  driver4.dispose()
})

test('控制器：默认静音、启用建基线、去重、复叫、多诊室按时间排队', async () => {
  const fake = makeFakeDriver()
  const ctrl = createAnnouncementController(fake.driver)
  assert.equal(ctrl.state.enabled, false)

  const initial = [{ queueNo: 1, visitState: 'CALLED', room: '3F · 301', calledAt: '2026-12-26T09:00:00' }]
  ctrl.syncCalls(initial)
  await flush()
  assert.equal(fake.spoken.length, 0)

  // 开启语音：只建基线不追播历史号
  ctrl.enable()
  ctrl.syncCalls(initial)
  await flush()
  assert.equal(fake.spoken.length, 0)

  // 重复刷新同 (queueNo, calledAt) 去重
  ctrl.syncCalls(initial)
  await flush()
  assert.equal(fake.spoken.length, 0)

  // 同批多诊室新叫号：按 calledAt 升序排队
  const batch = [
    ...initial,
    { queueNo: 12, visitState: 'CALLED', room: '3F · 305', calledAt: '2026-12-26T09:02:00' },
    { queueNo: 5, visitState: 'CALLED', room: '4F · 401', calledAt: '2026-12-26T09:01:00' },
  ]
  ctrl.syncCalls(batch)
  await flush()
  assert.deepEqual(fake.spoken, ['请A零零五号到四楼四零一诊室就诊', '请A零一二号到三楼三零五诊室就诊'])

  // 真实复叫（新 calledAt）应再次播报
  ctrl.syncCalls([{ queueNo: 12, visitState: 'CALLED', room: '3F · 305', calledAt: '2026-12-26T09:03:00' }])
  await flush()
  assert.equal(fake.spoken.length, 3)
  assert.equal(fake.spoken[2], '请A零一二号到三楼三零五诊室就诊')
  ctrl.dispose()
})

test('控制器：过号/已接诊/替换即时取消待播与中断过期朗读', async () => {
  const fake = makeFakeDriver({ autoEnd: false })
  const ctrl = createAnnouncementController(fake.driver)
  ctrl.enable()
  ctrl.syncCalls([])

  // 同批进入 A001（正在播报）与 A002（待播）
  ctrl.syncCalls([
    { queueNo: 1, visitState: 'CALLED', room: '3F · 301', calledAt: '2026-12-26T10:00:00' },
    { queueNo: 2, visitState: 'CALLED', room: '3F · 305', calledAt: '2026-12-26T10:00:01' },
    { queueNo: 3, visitState: 'CALLED', room: '4F · 401', calledAt: '2026-12-26T10:00:02' },
  ])
  await flush()
  assert.deepEqual(fake.spoken, ['请A零零一号到三楼三零一诊室就诊'])
  assert.equal(ctrl.state.pendingCount, 2)

  // A001 过号移出、A002 接诊移出，只剩 A003 -> 立即 cancel A001 并直接播 A003
  ctrl.syncCalls([{ queueNo: 3, visitState: 'CALLED', room: '4F · 401', calledAt: '2026-12-26T10:00:02' }])
  await flush()
  assert.ok(fake.cancelCount >= 1)
  assert.equal(fake.spoken[1], '请A零零三号到四楼四零一诊室就诊')
  ctrl.dispose()
})

test('控制器：离线恢复、重回前台、跨日只建基线，静音与卸载清空队列', async () => {
  const fake = makeFakeDriver({ autoEnd: false })
  const ctrl = createAnnouncementController(fake.driver)
  ctrl.enable()
  ctrl.syncCalls([])

  // 断网 -> 恢复并带入历史叫号 -> 不追播
  ctrl.handleOffline()
  ctrl.resumeToBaseline()
  ctrl.syncCalls([{ queueNo: 7, visitState: 'CALLED', room: '3F · 301', calledAt: '2026-12-26T11:00:00' }])
  await flush()
  assert.equal(fake.spoken.length, 0)

  // 隐藏 -> 回前台并带入新叫号 -> 不追播
  ctrl.handleHidden()
  ctrl.resumeToBaseline()
  ctrl.syncCalls([{ queueNo: 8, visitState: 'CALLED', room: '3F · 301', calledAt: '2026-12-26T11:05:00' }])
  await flush()
  assert.equal(fake.spoken.length, 0)

  // 正常新叫号可以播报
  ctrl.syncCalls([{ queueNo: 9, visitState: 'CALLED', room: '3F · 301', calledAt: '2026-12-26T11:06:00' }])
  await flush()
  assert.equal(fake.spoken.length, 1)

  // 静音清空并取消
  const beforeCancel = fake.cancelCount
  ctrl.disable()
  assert.equal(ctrl.state.pendingCount, 0)
  assert.ok(fake.cancelCount > beforeCancel)

  // 跨日清空 seenKeys 与基线
  ctrl.enable()
  ctrl.handleDayChange()
  ctrl.syncCalls([{ queueNo: 9, visitState: 'CALLED', room: '3F · 301', calledAt: '2026-12-26T11:06:00' }])
  await flush()
  assert.equal(fake.spoken.length, 1)

  // 手动重播可用
  assert.equal(
    ctrl.replay({ queueNo: 9, visitState: 'CALLED', room: '3F · 301', calledAt: '2026-12-26T11:06:00' }),
    true,
  )
  await flush()
  assert.equal(fake.spoken.length, 2)

  ctrl.dispose()
  assert.equal(fake.disposed, true)
})

const event = (queueNo, at = 1) => ({
  queueNo,
  room: '3F · 301',
  visitState: 'CALLED',
  calledAt: '2026-12-27T10:05:0' + at,
})

test('启用早于首个响应时首批只作为基线，缺少语音时不积压旧号', async () => {
  const fake = makeFakeDriver()
  const ctrl = createAnnouncementController(fake.driver)
  ctrl.enable()
  ctrl.syncCalls([event(1)])
  fake.setAvailability('unavailable')
  ctrl.syncCalls([event(2)])
  fake.setAvailability('ready')
  await flush()
  assert.deepEqual(fake.spoken, [])
  ctrl.syncCalls([event(2), event(3)])
  await flush()
  assert.deepEqual(fake.spoken, ['请A零零三号到三楼三零一诊室就诊'])
  ctrl.dispose()
})

test('手动重播不能替其他诊室清空待播，过号时也要取消重播', async () => {
  const fake = makeFakeDriver({ autoEnd: false })
  const ctrl = createAnnouncementController(fake.driver)
  ctrl.syncCalls([])
  ctrl.enable()
  ctrl.syncCalls([event(1), event(2), event(3)])
  assert.equal(ctrl.replay(event(6)), false)
  assert.equal(ctrl.replay(event(3)), true)
  await flush()
  ctrl.syncCalls([event(2)])
  await flush()
  assert.equal(ctrl.state.speakingTicket, 'A002')
  assert.equal(ctrl.replay(event(3)), false)
  ctrl.handleHidden()
  assert.equal(ctrl.replay(event(2)), false)
  ctrl.dispose()
})
