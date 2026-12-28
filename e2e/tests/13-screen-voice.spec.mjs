import { test, expect } from '@playwright/test'
import { mkdirSync } from 'node:fs'
import { resolve } from 'node:path'
import { apiCall, apiOk, loginViaUI, makeRequestKey , testIdentity } from './helpers.mjs'

const SHOT_DIR = process.env.HIS_SHOT_DIR || resolve('test-results/r5-shots')

/**
 * 注入可控 Web Speech API 测试桩（仅用于验证播报调度、文案与降级状态，
 * 不代表真实物理扬声器发声）。
 */
async function installFakeSpeech(page, options = {}) {
  await page.addInitScript((cfg) => {
    const spoken = []
    let cancels = 0
    let voices = cfg.voices || []
    const listeners = new Set()
    const pending = []

    const synth = {
      getVoices() {
        return voices
      },
      addEventListener(name, fn) {
        if (name === 'voiceschanged') listeners.add(fn)
      },
      removeEventListener(name, fn) {
        if (name === 'voiceschanged') listeners.delete(fn)
      },
      cancel() {
        cancels++
        while (pending.length) {
          const item = pending.shift()
          item.onerror?.({ error: 'canceled' })
        }
      },
      speak(u) {
        spoken.push(u.text)
        if (cfg.mode === 'block') {
          setTimeout(() => u.onerror?.({ error: 'not-allowed' }), 10)
          return
        }
        if (cfg.mode === 'hold') {
          pending.push(u)
          return
        }
        setTimeout(() => u.onend?.({}), cfg.speakDelayMs ?? 15)
      },
    }

    function FakeUtterance(text) {
      this.text = text
      this.lang = ''
      this.voice = null
      this.rate = 1
      this.pitch = 1
      this.onend = null
      this.onerror = null
    }

    Object.defineProperty(window, 'speechSynthesis', { value: synth, configurable: true })
    Object.defineProperty(window, 'SpeechSynthesisUtterance', {
      value: FakeUtterance,
      configurable: true,
    })

    window.__fakeSpeech = {
      spoken,
      getCancels: () => cancels,
      setVoices(next) {
        voices = next
        for (const fn of listeners) fn()
      },
      finishOne() {
        const u = pending.shift()
        u?.onend?.({})
      },
      getPendingCount: () => pending.length,
    }
  }, options)
}

const okBody = (list) => ({
  status: 200,
  contentType: 'application/json',
  body: JSON.stringify({ list, totalCount: list.length, msg: '', status: 200 }),
})

test('可控语音回调：默认静音、延迟加载、基线防追播、去重、复叫、多诊室排序、过号取消、断网恢复、隐私白名单', async ({
  page,
}) => {
  let screenRows = [
    {
      queueNo: 1,
      visitState: 'CALLED',
      department: '呼吸内科',
      room: '3F · 301',
      calledAt: '2026-12-27T09:00:00',
      realName: '绝密张三',
      cardId: '998877',
      diagnosis: '保密病情',
    },
  ]
  let failScreen = false

  await installFakeSpeech(page, { voices: [], mode: 'auto', speakDelayMs: 25 })
  await page.route('**/api/screen/events', (route) => route.abort())
  await page.route('**/api/screen', async (route) => {
    if (failScreen) {
      await route.fulfill({ status: 503, body: 'offline' })
      return
    }
    await route.fulfill(okBody(screenRows))
  })

  await page.setViewportSize({ width: 1280, height: 720 })
  await page.goto('/#/screen', { waitUntil: 'domcontentloaded' })
  await expect(page.locator('.wb-hero-number')).toHaveText('A001')

  // 默认静音，绝不朗读，也不泄露隐私字段到 DOM
  await expect(page.getByRole('button', { name: '开启语音叫号' })).toHaveAttribute('aria-pressed', 'false')
  await expect(page.locator('body')).not.toContainText('绝密张三')
  await expect(page.locator('body')).not.toContainText('998877')
  await expect(page.locator('body')).not.toContainText('保密病情')
  expect(await page.evaluate(() => window.__fakeSpeech.spoken)).toEqual([])

  // 开启语音：模拟 voiceschanged 延迟返回（先含远程语音，再加本地中文语音）
  await page.getByRole('button', { name: '开启语音叫号' }).click()
  await page.evaluate(() => {
    window.__fakeSpeech.setVoices([
      { name: 'CloudZH', lang: 'zh-CN', localService: false, default: true },
      { name: 'LocalZH', lang: 'zh-CN', localService: true, default: false },
    ])
  })
  await expect(page.locator('.wb-voice-status')).toContainText('本地中文语音已开启')
  // 刚启用只建立基线，不追播 A001
  expect(await page.evaluate(() => window.__fakeSpeech.spoken)).toEqual([])

  // 同一事件重复刷新去重（等一次轮询周期或触发可见性/恢复？这里更新为同 data 并等 3.3s）
  await page.waitForTimeout(3300)
  expect(await page.evaluate(() => window.__fakeSpeech.spoken)).toEqual([])

  // 同批多诊室新叫号：按 calledAt 升序排队（A005 早于 A012）；A012 必须读作「零一二」
  // 同时注入一条非法诊室名，验证只读队号并提示看屏幕，绝不朗读自由文本
  screenRows = [
    ...screenRows,
    {
      queueNo: 12,
      visitState: 'CALLED',
      department: '呼吸内科',
      room: '3F · 305',
      calledAt: '2026-12-27T09:02:00',
      realName: '隐藏李四',
    },
    {
      queueNo: 5,
      visitState: 'CALLED',
      department: '普外科',
      room: '4F · 401',
      calledAt: '2026-12-27T09:01:00',
    },
    {
      queueNo: 18,
      visitState: 'CALLED',
      department: '眼科',
      room: '王五 秘密备注 MZ000999',
      calledAt: '2026-12-27T09:03:00',
    },
  ]
  await expect.poll(() => page.evaluate(() => window.__fakeSpeech.spoken.length), { timeout: 6000 }).toBe(3)
  expect(await page.evaluate(() => window.__fakeSpeech.spoken)).toEqual([
    '请A零零五号到四楼四零一诊室就诊',
    '请A零一二号到三楼三零五诊室就诊',
    '请A零一八号就诊，请看屏幕提示',
  ])

  // 真实复叫（A012 产生新 calledAt）应再次播报
  screenRows = screenRows.map((r) => (r.queueNo === 12 ? { ...r, calledAt: '2026-12-27T09:05:00' } : r))
  await expect.poll(() => page.evaluate(() => window.__fakeSpeech.spoken.length), { timeout: 6000 }).toBe(4)
  expect(await page.evaluate(() => window.__fakeSpeech.spoken.at(-1))).toBe('请A零一二号到三楼三零五诊室就诊')

  // 手动重播当前主叫队号（A012，calledAt 最新）
  await page.getByRole('button', { name: /重播当前队号 A012/ }).click()
  await expect.poll(() => page.evaluate(() => window.__fakeSpeech.spoken.length), { timeout: 4000 }).toBe(5)

  // 断网后恢复：期间新增的 A022 只作为恢复基线，不追播
  failScreen = true
  await expect(page.locator('.wb-banner-offline')).toBeVisible({ timeout: 6000 })
  failScreen = false
  screenRows = [
    ...screenRows,
    {
      queueNo: 22,
      visitState: 'CALLED',
      department: '儿科',
      room: '3F · 306',
      calledAt: '2026-12-27T09:09:00',
    },
  ]
  await page.getByRole('button', { name: '立即重试' }).click()
  await expect(page.locator('.wb-hero-number')).toHaveText('A022')
  expect(await page.evaluate(() => window.__fakeSpeech.spoken.length)).toBe(5)

  // 静音清空并触发 cancel
  const cancelsBefore = await page.evaluate(() => window.__fakeSpeech.getCancels())
  await page.getByRole('button', { name: '关闭语音叫号' }).click()
  await expect(page.locator('.wb-voice-status')).toContainText('语音已静音')
  expect(await page.evaluate(() => window.__fakeSpeech.getCancels())).toBeGreaterThan(cancelsBefore)
})

test('可控语音回调：过号取消待播与中断、无本地中文语音降级、被浏览器拦截提示', async ({ browser }) => {
  // 1) 无本地中文语音（仅有远程云端语音）
  const ctx1 = await browser.newContext()
  const p1 = await ctx1.newPage()
  await installFakeSpeech(p1, {
    voices: [{ name: 'RemoteOnly', lang: 'zh-CN', localService: false, default: true }],
  })
  await p1.route('**/api/screen/events', (r) => r.abort())
  await p1.route('**/api/screen', (r) =>
    r.fulfill(
      okBody([
        {
          queueNo: 1,
          visitState: 'CALLED',
          department: '呼吸内科',
          room: '3F · 301',
          calledAt: '2026-12-27T08:00:00',
        },
      ]),
    ),
  )
  await p1.goto('/#/screen', { waitUntil: 'domcontentloaded' })
  await p1.getByRole('button', { name: '开启语音叫号' }).click()
  await expect(p1.locator('.wb-voice-status')).toContainText('无可用本地中文语音', { timeout: 4000 })
  // 视觉叫号仍正常显示，重播按钮禁用
  await expect(p1.locator('.wb-hero-number')).toHaveText('A001')
  await expect(p1.locator('.wb-voice-replay')).toBeDisabled()
  await ctx1.close()

  // 2) 浏览器策略拦截（not-allowed）
  const ctx2 = await browser.newContext()
  const p2 = await ctx2.newPage()
  let rows2 = []
  await installFakeSpeech(p2, {
    voices: [{ name: 'LocalZH', lang: 'zh-CN', localService: true, default: true }],
    mode: 'block',
  })
  await p2.route('**/api/screen/events', (r) => r.abort())
  await p2.route('**/api/screen', (r) => r.fulfill(okBody(rows2)))
  await p2.goto('/#/screen', { waitUntil: 'domcontentloaded' })
  await p2.getByRole('button', { name: '开启语音叫号' }).click()
  rows2 = [
    {
      queueNo: 9,
      visitState: 'CALLED',
      department: '呼吸内科',
      room: '3F · 301',
      calledAt: '2026-12-27T08:10:00',
    },
  ]
  await expect(p2.locator('.wb-voice-status')).toContainText('语音被浏览器拦截', { timeout: 6000 })
  await ctx2.close()

  // 3) 过号/接诊取消待播并中断正在朗读的过期号码
  const ctx3 = await browser.newContext()
  const p3 = await ctx3.newPage()
  let rows3 = []
  await installFakeSpeech(p3, {
    voices: [{ name: 'LocalZH', lang: 'zh-CN', localService: true, default: true }],
    mode: 'hold',
  })
  await p3.route('**/api/screen/events', (r) => r.abort())
  await p3.route('**/api/screen', (r) => r.fulfill(okBody(rows3)))
  await p3.goto('/#/screen', { waitUntil: 'domcontentloaded' })
  await p3.getByRole('button', { name: '开启语音叫号' }).click()
  rows3 = [
    {
      queueNo: 1,
      visitState: 'CALLED',
      department: '呼吸内科',
      room: '3F · 301',
      calledAt: '2026-12-27T08:20:00',
    },
    {
      queueNo: 2,
      visitState: 'CALLED',
      department: '呼吸内科',
      room: '3F · 305',
      calledAt: '2026-12-27T08:20:01',
    },
    {
      queueNo: 3,
      visitState: 'CALLED',
      department: '普外科',
      room: '4F · 401',
      calledAt: '2026-12-27T08:20:02',
    },
  ]
  await expect.poll(() => p3.evaluate(() => window.__fakeSpeech.spoken.length), { timeout: 6000 }).toBe(1)
  // A001 过号、A002 接诊，只保留 A003 -> 立即 cancel A001 并播 A003
  const cancelsBefore = await p3.evaluate(() => window.__fakeSpeech.getCancels())
  rows3 = [
    {
      queueNo: 3,
      visitState: 'CALLED',
      department: '普外科',
      room: '4F · 401',
      calledAt: '2026-12-27T08:20:02',
    },
  ]
  await expect.poll(() => p3.evaluate(() => window.__fakeSpeech.spoken.length), { timeout: 6000 }).toBe(2)
  expect(await p3.evaluate(() => window.__fakeSpeech.getCancels())).toBeGreaterThan(cancelsBefore)
  expect(await p3.evaluate(() => window.__fakeSpeech.spoken)).toEqual([
    '请A零零一号到三楼三零一诊室就诊',
    '请A零零三号到四楼四零一诊室就诊',
  ])
  await ctx3.close()
})

test('大屏语音栏响应式、大字模式与键盘可达性（390 / 1280 / 1920）', async ({ page }) => {
  mkdirSync(SHOT_DIR, { recursive: true })
  await installFakeSpeech(page, {
    voices: [{ name: 'LocalZH', lang: 'zh-CN', localService: true, default: true }],
  })
  await page.route('**/api/screen/events', (r) => r.abort())
  await page.route('**/api/screen', (r) =>
    r.fulfill(
      okBody([
        {
          queueNo: 12,
          visitState: 'CALLED',
          department: '呼吸内科',
          room: '3F · 301',
          calledAt: '2026-12-27T09:12:00',
        },
        {
          queueNo: 5,
          visitState: 'CALLED',
          department: '呼吸内科',
          room: '3F · 305',
          calledAt: '2026-12-27T09:10:00',
        },
        {
          queueNo: 13,
          visitState: 'WAITING',
          department: '普外科',
          room: '4F · 401',
          calledAt: null,
        },
        {
          queueNo: 14,
          visitState: 'WAITING',
          department: '儿科',
          room: '3F · 306',
          calledAt: null,
        },
      ]),
    ),
  )

  await page.goto('/#/screen', { waitUntil: 'domcontentloaded' })
  await page.getByRole('button', { name: '开启语音叫号' }).click()
  await expect(page.locator('.wb-voice-status')).toContainText('本地中文语音已开启')

  const sizes = [
    { width: 390, height: 844, shot: 'screen-voice-390x844-large.png' },
    { width: 1280, height: 720, shot: 'screen-voice-1280x720.png' },
    { width: 1920, height: 1080, shot: 'screen-voice-1920x1080-large.png' },
  ]

  for (const s of sizes) {
    await page.setViewportSize({ width: s.width, height: s.height })
    // 标准字检查
    const largeBtn = page.getByRole('button', { name: /投影/ })
    if ((await largeBtn.getAttribute('aria-pressed')) === 'true') await largeBtn.click()
    await expect
      .poll(() => page.evaluate(() => document.documentElement.scrollWidth - innerWidth))
      .toBeLessThanOrEqual(0)
    const minHeight = await page
      .locator('.wb-voice-btn')
      .evaluateAll((es) => Math.min(...es.map((e) => e.getBoundingClientRect().height)))
    expect(minHeight).toBeGreaterThanOrEqual(44)

    // 大字模式检查
    if (s.shot.includes('large')) {
      await largeBtn.click()
      await expect(page.locator('.waiting-board')).toHaveClass(/is-large/)
    }
    await expect
      .poll(() => page.evaluate(() => document.documentElement.scrollWidth - innerWidth))
      .toBeLessThanOrEqual(0)
    await page.screenshot({ path: resolve(SHOT_DIR, s.shot), fullPage: false })
  }

  // 键盘可达性验证：Focus 可以落到语音开关和重播按钮
  const voiceToggle = page.getByRole('button', { name: '关闭语音叫号' })
  await voiceToggle.focus()
  await expect(voiceToggle).toBeFocused()
  await page.keyboard.press('Tab')
  await expect(page.locator('.wb-voice-replay')).toBeFocused()
})

test('本地真实 JDK17 + H2 多工号联调：R001 建号、双诊室医生叫号复叫与过号（禁 ROOT）', async ({
  context,
  page: screen,
}) => {
  test.setTimeout(90_000)
  const tag = String(Date.now()).slice(-5)

  // 仅注入假语音回调以断言朗读文本，所有 HTTP 与 SSE 均为真实隔离后端
  await installFakeSpeech(screen, {
    voices: [{ name: 'LocalZH', lang: 'zh-CN', localService: true, default: true }],
    mode: 'auto',
    speakDelayMs: 20,
  })
  await screen.setViewportSize({ width: 1280, height: 720 })
  await screen.goto('/#/screen', { waitUntil: 'domcontentloaded' })
  await screen.getByRole('button', { name: '开启语音叫号' }).click()
  await expect(screen.locator('.wb-voice-status')).toContainText('本地中文语音已开启')

  const regPage = await context.newPage()
  await loginViaUI(regPage, '/workbench', 'R001', 'Demo-2026-R001')

  const board = await apiOk(regPage, 'workbench', '/board')
  const screenRows = await apiOk(screen, '', '/screen')
  const busyRooms = new Set(screenRows.filter((r) => r.visitState === 'CALLED').map((r) => r.room))
  const today = board.today
  const idleDoctors = board.doctors.filter(
    (d) => !d.temporaryClosure && d.remaining > 0 && !busyRooms.has(d.room),
  )
  expect(idleDoctors.length, '至少需要 2 个当前未在叫号的出诊诊室用于联调').toBeGreaterThanOrEqual(2)
  const [d1, d2] = idleDoctors
  const accountFor = (id) => 'D' + String(id).padStart(3, '0')
  const doc1 = await context.newPage()
  const doc2 = await context.newPage()
  await loginViaUI(doc1, '/workbench', accountFor(d1.id), 'Demo-2026-' + accountFor(d1.id))
  await loginViaUI(doc2, '/workbench', accountFor(d2.id), 'Demo-2026-' + accountFor(d2.id))

  const spokenRoomOf = (room) => {
    const words = ['零', '一', '二', '三', '四', '五', '六', '七', '八', '九']
    const m = /^([1-9])F\s*·\s*(\d{2,4})$/.exec(room)
    if (!m) return ''
    return words[Number(m[1])] + '楼' + [...m[2]].map((c) => words[Number(c)]).join('') + '诊室'
  }

  const created = []
  const admitWalkIn = async (doctor, name) => {
    const opened = await apiOk(regPage, 'workbench', '/payments', {
      method: 'POST',
      body: {
        requestKey: makeRequestKey('r5voice'),
        channel: 'CASH',
        registration: {
          doctorId: doctor.id,
          day: today,
          slot: 'WALK_IN',
          realName: name,
          idNumber: testIdentity(),
          age: 26,
          gender: '女',
          expectedFee: doctor.fee,
          expectedDoctor: doctor.name,
          expectedDepartment: doctor.department,
        },
      },
    })
    const settled = await apiOk(regPage, 'workbench', `/payments/${opened.trade.tradeNo}/simulate`, {
      method: 'POST',
      body: { result: 'SUCCESS' },
    })
    expect(settled.trade.payState).toBe('SUCCESS')
    created.push(settled.trade.registerId)
    return settled.trade.registerId
  }

  try {
    const name1 = `语音甲${tag}`
    const name2 = `语音乙${tag}`
    const visit1 = await admitWalkIn(d1, name1)
    const visit2 = await admitWalkIn(d2, name2)

    // 诊室 1 真实叫号 -> SSE 推动大屏播报规范诊室号，绝不含姓名
    await apiOk(doc1, 'workbench', `/visits/${visit1}/transition`, {
      method: 'POST',
      body: { action: 'call' },
    })
    await expect
      .poll(() => screen.evaluate(() => window.__fakeSpeech.spoken.length), { timeout: 10_000 })
      .toBe(1)
    const firstSpoken = await screen.evaluate(() => window.__fakeSpeech.spoken[0])
    expect(firstSpoken).toContain(spokenRoomOf(d1.room))
    expect(firstSpoken).not.toContain(name1)
    await expect(screen.locator('body')).not.toContainText(name1)

    // 等待超过 1.1 秒后诊室 1 再次叫号（产生新的 calledAt），验证复叫触发第 2 次播报
    await screen.waitForTimeout(1200)
    await apiOk(doc1, 'workbench', `/visits/${visit1}/transition`, {
      method: 'POST',
      body: { action: 'call' },
    })
    await expect
      .poll(() => screen.evaluate(() => window.__fakeSpeech.spoken.length), { timeout: 10_000 })
      .toBe(2)

    // 诊室 2 真实叫号 -> 播报第 2 诊室规范号
    await apiOk(doc2, 'workbench', `/visits/${visit2}/transition`, {
      method: 'POST',
      body: { action: 'call' },
    })
    await expect
      .poll(() => screen.evaluate(() => window.__fakeSpeech.spoken.length), { timeout: 10_000 })
      .toBe(3)
    const thirdSpoken = await screen.evaluate(() => window.__fakeSpeech.spoken[2])
    expect(thirdSpoken).toContain(spokenRoomOf(d2.room))
    expect(thirdSpoken).not.toContain(name2)

    // 诊室 1 真实过号 -> 对应号从主叫移出
    await apiOk(doc1, 'workbench', `/visits/${visit1}/transition`, {
      method: 'POST',
      body: { action: 'skip' },
    })
    await expect(screen.locator('.wb-calling-panel')).not.toContainText(d1.room, {
      timeout: 8000,
    })
  } finally {
    // 必须使用 R001 的 workbench 门户退号清理（helpers.cancelVisitIfActive 硬编码为 patient 门户）
    for (const id of created) {
      const detail = await apiCall(regPage, 'workbench', `/visits/${id}`)
      const v = detail?.data?.visit
      if (v && ['BOOKED', 'WAITING', 'CALLED'].includes(v.visitState)) {
        await apiCall(regPage, 'workbench', `/visits/${id}/transition`, {
          method: 'POST',
          body: { action: 'cancel', revision: v.bookingRevision },
        })
      }
    }
  }
})
