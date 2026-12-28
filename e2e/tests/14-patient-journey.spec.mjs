import { test, expect } from '@playwright/test'
import { mkdirSync } from 'node:fs'
import { resolve } from 'node:path'
import { apiCall, apiOk, loginViaUI, makeRequestKey, registerSamplePatient } from './helpers.mjs'

const SHOT_DIR = process.env.HIS_SHOT_DIR || resolve('test-results/r6-shots')
const button = (scope, name) =>
  scope.getByRole('button', { name, exact: typeof name === 'string' })

async function showSummary(board) {
  await board.locator('.journey-summary').evaluate((el) => el.scrollIntoView({block:'start',behavior:'instant'}))
  const bounds = await board.locator('.journey-summary').boundingBox()
  expect(bounds.y).toBeGreaterThanOrEqual(-1)
  expect(bounds.y + bounds.height).toBeLessThan(275)
}

async function checkFits(page) {
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth - innerWidth))
    .toBeLessThanOrEqual(1)
  const overflow = await page
    .locator('.journey-board')
    .evaluateAll((es) => es.map((e) => e.scrollWidth - e.clientWidth))
  expect(overflow.filter((n) => n > 1), '清单容器不应横向溢出').toEqual([])
}

async function checkTouchTargets(page) {
  const heights = await page
    .locator('.journey-btn:visible, .journey-merge-btn:visible, .journey-link:visible')
    .evaluateAll((es) => es.map((e) => Math.round(e.getBoundingClientRect().height)))
  expect(heights.length).toBeGreaterThan(0)
  expect(Math.min(...heights), '清单交互按钮高度应 >= 44px').toBeGreaterThanOrEqual(44)
}

test.describe('模拟数据 · 视口/主题/状态/交互回归（intercept /api/board）', () => {
  test('320 大字、390 夜间、430 标准、320 短视口、刷新、返回、连点与长项目名', async ({ page }) => {
    mkdirSync(SHOT_DIR, { recursive: true })
    const errors = []
    page.on('pageerror', (e) => errors.push(e.message))

    const suffix = String(Date.now()).slice(-5)
    await registerSamplePatient(page, {
      name: `清单模拟${suffix}`,
      password: `R6-Mock-${suffix}`,
    })
    const realBoard = await apiOk(page, 'patient', '/board')
    const doc = realBoard.doctors[0]
    const today = realBoard.today
    const longName = '超长复合型多科室联合动态功能学模拟评估检查与专项处理项目名称示例ABCDEFGH'

    const mockVisit = {
      id: 990001,
      patientId: realBoard.profile.id,
      doctorId: doc.id,
      realName: realBoard.profile.realName,
      gender: realBoard.profile.gender,
      age: realBoard.profile.age,
      queueNo: 12,
      visitDay: today,
      slotCode: 'WALK_IN',
      checkedInAt: `${today}T08:30:00`,
      ahead: 0,
      queueRank: 1,
      skippedCount: 0,
      registrationFee: doc.fee,
      bookingRevision: 1,
      channelName: 'PATIENT',
      arrivalStatus: null,
      visitState: 'IN_VISIT',
      arrivedAt: `${today}T08:30:00`,
      calledAt: `${today}T08:35:00`,
      startedAt: `${today}T08:36:00`,
      endedAt: null,
      updatedAt: `${today}T08:40:00`,
    }

    const mockOrders = [
      {
        id: 8001,
        registerId: 990001,
        kind: 'CHECK',
        itemId: 1,
        itemName: longName,
        quantity: 1,
        unitPrice: 12800,
        orderState: 'UNPAID',
        report: null,
        instruction: '',
        createdAt: `${today}T08:40:00`,
        updatedAt: `${today}T08:40:00`,
      },
      {
        id: 8002,
        registerId: 990001,
        kind: 'CHECK',
        itemId: 1,
        itemName: '胸部影像检查（复核退回态）',
        quantity: 1,
        unitPrice: 12800,
        orderState: 'PAID',
        report: null,
        instruction: '',
        createdAt: `${today}T08:40:00`,
        updatedAt: `${today}T08:45:00`,
        progress: {
          stage: 'REWORK',
          revision: 2,
          appointmentAt: null,
          barcode: null,
          sampleType: null,
          imageCode: null,
          reviewer: null,
          startedAt: `${today}T08:41:00`,
          recordedAt: `${today}T08:43:00`,
          updatedAt: `${today}T08:45:00`,
          refundable: false,
        },
      },
      {
        id: 8003,
        registerId: 990001,
        kind: 'LAB',
        itemId: 5,
        itemName: '血常规（标本已采态）',
        quantity: 1,
        unitPrice: 2400,
        orderState: 'PAID',
        report: null,
        instruction: '',
        createdAt: `${today}T08:40:00`,
        updatedAt: `${today}T08:46:00`,
        progress: {
          stage: 'COLLECTED',
          revision: 2,
          appointmentAt: null,
          barcode: '20261227000123',
          sampleType: '模拟全血',
          imageCode: null,
          reviewer: null,
          startedAt: `${today}T08:42:00`,
          recordedAt: `${today}T08:46:00`,
          updatedAt: `${today}T08:46:00`,
          refundable: false,
        },
      },
      {
        id: 8004,
        registerId: 990001,
        kind: 'TREAT',
        itemId: 9999,
        itemName: '未知地点处置（已签到）',
        quantity: 1,
        unitPrice: 3500,
        orderState: 'PAID',
        report: null,
        instruction: '',
        createdAt: `${today}T08:40:00`,
        updatedAt: `${today}T08:47:00`,
        progress: {
          stage: 'SIGNED_IN',
          revision: 1,
          appointmentAt: null,
          barcode: null,
          sampleType: null,
          imageCode: null,
          reviewer: null,
          startedAt: `${today}T08:47:00`,
          recordedAt: null,
          updatedAt: `${today}T08:47:00`,
          refundable: false,
        },
      },
      {
        id: 8005,
        rxStage: 'READY',
        registerId: 990001,
        kind: 'RX',
        itemId: 1,
        itemName: '清风片 · 待取药示例',
        quantity: 1,
        unitPrice: 1680,
        orderState: 'PAID',
        report: null,
        instruction: '',
        createdAt: `${today}T08:48:00`,
        updatedAt: `${today}T08:48:00`,
      },
      {
        id: 8006,
        registerId: 990001,
        kind: 'RX',
        itemId: 2,
        itemName: '已退药处方示例',
        quantity: 1,
        unitPrice: 1200,
        orderState: 'RETURNED',
        report: null,
        instruction: '',
        createdAt: `${today}T08:48:00`,
        updatedAt: `${today}T08:50:00`,
        document: { decision: 'RETURNED', reason: '教学退药', readings: [] },
      },
      {
        id: 8007,
        registerId: 990001,
        kind: 'RX',
        itemId: 3,
        itemName: '审方驳回处方示例',
        quantity: 1,
        unitPrice: 1500,
        orderState: 'REFUNDED',
        report: null,
        instruction: '',
        createdAt: `${today}T08:48:00`,
        updatedAt: `${today}T08:51:00`,
        document: { decision: 'REJECTED', reason: '用法待核对', readings: [] },
      },
      {
        id: 8008,
        registerId: 990001,
        kind: 'TREAT',
        itemId: 9,
        itemName: '门诊换药（已完成报告）',
        quantity: 1,
        unitPrice: 3500,
        orderState: 'DONE',
        report: '换药已完成',
        instruction: '',
        createdAt: `${today}T08:40:00`,
        updatedAt: `${today}T08:52:00`,
      },
      // 模拟另一条就诊的医嘱，严禁串入当前清单
      {
        id: 8999,
        registerId: 777777,
        kind: 'CHECK',
        itemId: 1,
        itemName: '他人串单测试项目_不可出现',
        quantity: 1,
        unitPrice: 9900,
        orderState: 'UNPAID',
        report: null,
        instruction: '',
        createdAt: `${today}T08:40:00`,
        updatedAt: `${today}T08:40:00`,
      },
    ]

    await page.route('**/api/board**', async (route) => {
      const payload = {
        ...realBoard,
        visits: [mockVisit],
        orders: mockOrders,
      }
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ list: payload, totalCount: 1, msg: '', status: 200 }),
      })
    })

    // 模拟部分状态核对
    await page.setViewportSize({ width: 320, height: 667 })
    await page.goto('/patient', { waitUntil: 'domcontentloaded' })
    const board = page.locator('.journey-board')
    await expect(board).toBeVisible()
    await expect(board).toContainText('处方被药房驳回，请先查看原因')
    await expect(board).toContainText('部分报告已出（1 / 5 项）')
    await expect(board).toContainText('复核退回')
    await expect(board).toContainText('标本已采')
    await expect(board).toContainText('处置签到')
    await expect(board).toContainText('请向导诊台确认地点')
    await expect(board).toContainText('处方待取')
    await expect(board).toContainText('已退药')
    await expect(board).toContainText('无需取药，已退药退款')
    await expect(board).toContainText('审方驳回')
    await expect(board).toContainText('已退回并退款，请回原诊室核对')
    await expect(board).toContainText(longName)
    await expect(board).not.toContainText('他人串单测试项目_不可出现')
    await expect(board).not.toContainText('全部报告已出齐')

    // 1) 320 大字
    await button(page, '大字模式').click()
    await expect(page.locator('html')).toHaveClass(/care-large/)
    await checkFits(page)
    await checkTouchTargets(page)
    await showSummary(board)
    await page.screenshot({ path: resolve(SHOT_DIR, 'journey-320-large.png'), fullPage: false })

    // 2) 390 夜间（切回标准字后开启夜间模式，并核对 colorScheme === 'dark'）
    await button(page, '大字模式').click()
    await page.setViewportSize({ width: 390, height: 844 })
    await page.getByRole('navigation').getByRole('link', { name: '我的' }).click()
    const nightBtn = page.getByRole('button', { name: '夜间模式', exact: true })
    if ((await nightBtn.getAttribute('aria-pressed')) !== 'true') await nightBtn.click()
    expect(await page.evaluate(() => getComputedStyle(document.documentElement).colorScheme)).toBe(
      'dark',
    )
    await page.getByRole('navigation').getByRole('link', { name: '首页' }).click()
    await expect(board).toBeVisible()
    await checkFits(page)
    await checkTouchTargets(page)
    await showSummary(board)
    await page.screenshot({ path: resolve(SHOT_DIR, 'journey-390-night.png'), fullPage: false })

    // 3) 430 标准（关闭夜间模式）
    await page.getByRole('navigation').getByRole('link', { name: '我的' }).click()
    await nightBtn.click()
    await page.getByRole('navigation').getByRole('link', { name: '首页' }).click()
    await page.setViewportSize({ width: 430, height: 932 })
    await expect(board).toBeVisible()
    await checkFits(page)
    await checkTouchTargets(page)
    await showSummary(board)
    await page.screenshot({ path: resolve(SHOT_DIR, 'journey-430-std.png'), fullPage: false })

    // 4) 320 短视口
    await page.setViewportSize({ width: 320, height: 345 })
    await checkFits(page)
    await checkTouchTargets(page)
    await showSummary(board)
    await page.screenshot({ path: resolve(SHOT_DIR, 'journey-320-short.png'), fullPage: false })

    // 刷新后状态保留
    await page.reload({ waitUntil: 'domcontentloaded' })
    await expect(board).toBeVisible()
    await expect(board).toContainText('审方驳回')

    // 连续点击导览位置按钮，验证防连点与浏览器返回
    const guideBtn = board.locator('.tag-rx_ready button', { hasText: '查看位置' })
    await guideBtn.evaluate((btn) => { btn.click(); btn.click() })
    await expect(page).toHaveURL(/#\/guide/)
    await page.goBack()
    await expect(board).toBeVisible()

    expect(errors).toEqual([])
  })
})

test.describe('真实 Java + H2 分岗联调（禁 ROOT）', () => {
  test('三项医技只出一份报告、全部完成、药师驳回、切换本人和家人不串单', async ({
    context,
    page: patient,
  }) => {
    test.setTimeout(150_000)
    const errors = []
    const watch = (p) => p.on('pageerror', (e) => errors.push(e.message))
    watch(patient)
    context.on('page', watch)

    const suffix = String(Date.now()).slice(-5)
    mkdirSync(SHOT_DIR,{recursive:true})
    await patient.setViewportSize({ width: 390, height: 844 })
    const memberPage = await context.newPage()
    const family = await registerSamplePatient(memberPage, {
      name: `清单家人${suffix}`,
      password: `R6-Fam-${suffix}`,
    })
    const owner = await registerSamplePatient(patient, {
      name: `清单本人${suffix}`,
      password: `R6-Own-${suffix}`,
    })
    const invite = await apiOk(memberPage, 'patient', '/account/invite', { method: 'POST', body: {} })
    await apiOk(patient, 'patient', '/account/link', { method: 'POST', body: { code: invite } })

    const staff = async (id) => {
      const p = await context.newPage()
      await p.setViewportSize({ width: 1280, height: 800 })
      await loginViaUI(p, '/workbench', id, 'Demo-2026-' + id)
      return p
    }
    const c1 = await staff('C001')
    const c2 = await staff('C002')
    const lab = await staff('L001')
    const treat = await staff('T001')
    const pharm = await staff('P001')

    // 动态选择当前无正在叫号的空闲诊室医生
    const pBoard = await apiOk(patient, 'patient', '/board')
    const screenRows = await apiOk(patient, '', '/screen')
    const busyRooms = new Set(
      screenRows.filter((r) => r.visitState === 'CALLED').map((r) => r.room),
    )
    const idleDoc = pBoard.doctors.find(
      (d) => [1, 2, 4, 7].includes(d.id) && !d.temporaryClosure && d.remaining > 0 && !busyRooms.has(d.room),
    )
    expect(idleDoc, '需要至少一位空闲出诊医生').toBeTruthy()
    const docAcc = 'D' + String(idleDoc.id).padStart(3, '0')
    const doc = await staff(docAcc)

    const today = pBoard.today
    const post = (p, portal, url, body, method = 'POST') =>
      apiOk(p, portal, url, { method, body })
    const pay = async (body) => {
      const { trade } = await post(patient, 'patient', '/payments', {
        ...body,
        channel: 'WECHAT',
        requestKey: makeRequestKey('r6'),
      })
      const done = await post(patient, 'patient', `/payments/${trade.tradeNo}/simulate`, {
        result: 'SUCCESS',
      })
      expect(done.trade.payState).toBe('SUCCESS')
      return done.trade
    }

    // 1) 本人挂现场号并报到
    const regTrade = await pay({
      registration: {
        doctorId: idleDoc.id,
        day: today,
        slot: 'WALK_IN',
        realName: owner.name,
        age: 26,
        gender: '女',
        cardId: owner.card,
        expectedFee: idleDoc.fee,
        expectedDoctor: idleDoc.name,
        expectedDepartment: idleDoc.department,
      },
    })
    const visitId = regTrade.registerId
    const visitPath = `/visits/${visitId}`
    const ticketRes = await post(patient, 'patient', `/payments/${regTrade.tradeNo}/ticket`, {})
    await post(patient, 'patient', `/appointments/${visitId}/check-in`, {
      revision: ticketRes.visit.bookingRevision,
    })

    // 2) 医生接诊、保存病历并开立检查/检验/处置 3 项
    await post(doc, 'workbench', `${visitPath}/transition`, { action: 'start' })
    await post(
      doc,
      'workbench',
      `${visitPath}/note`,
      { revision: 0, complaint: '第六轮清单测试', history: '', allergy: '', diagnosis: '', advice: '' },
      'PUT',
    )
    const services = pBoard.services
    const svc = (kind) => services.find((s) => s.kind === kind)
    for (const kind of ['CHECK', 'LAB', 'TREAT']) {
      await post(doc, 'workbench', `${visitPath}/orders`, {
        kind,
        itemId: svc(kind).id,
        quantity: 1,
        requestKey: makeRequestKey('ord'),
      })
    }
    const orders = (await apiOk(patient, 'patient', visitPath)).orders
    expect(orders).toHaveLength(3)

    // 患者首页验证 3 项未付及合并缴费入口
    await patient.reload({ waitUntil: 'domcontentloaded' })
    const jBoard = patient.locator('.journey-board')
    await expect(jBoard).toBeVisible()
    await expect(jBoard.locator('.journey-merge-btn')).toContainText('合并缴费 · 3 项')
    await expect(jBoard.locator('[data-group="action"] .journey-card')).toHaveCount(3)

    await expect(patient.getByRole('button', {name: /合并缴费/})).toHaveCount(1)
    const singles = jBoard.getByRole('button', {name:'去缴费',exact:true})
    await expect(singles).toHaveCount(3)
    // 模拟断网与恢复，单项和合并收费均应及时禁用，恢复后重新加载当前卡。
    await context.setOffline(true)
    try {
      await expect(jBoard.locator('.journey-merge-btn')).toBeDisabled()
      await expect(singles.first()).toBeDisabled()
      await expect(jBoard).toContainText('重新同步后可缴费')
    } finally {
      await context.setOffline(false)
    }
    await expect(singles.first()).toBeEnabled()
    await expect(jBoard.locator('.journey-merge-btn')).toBeEnabled()
    const modal = patient.locator('.cashier')
    await singles.first().click()
    await expect(modal).toContainText(owner.name)
    await expect(modal.locator('.merged-lines')).toHaveCount(0)
    await button(modal,'返回').click()
    await expect(modal).toHaveCount(0)

    // 从清单提交同次就诊的三项，核对收银台、每项流水和支付归组。
    await jBoard.locator('.journey-merge-btn').click()
    await expect(modal.locator('.merged-lines input:checked')).toHaveCount(3)
    await button(modal, '微信支付').click()
    await button(modal, '创建支付单').click()
    await button(modal, '模拟付款成功').click()
    await button(modal, '完成').click()
    await expect(modal).toHaveCount(0)
    const records = (await apiOk(patient,'patient',visitPath)).receipts.filter((r)=>r.orderId>0)
    expect(records).toHaveLength(3)
    expect(records.reduce((n,r)=>n+r.amount,0)).toBe(orders.reduce((n,o)=>n+o.unitPrice*o.quantity,0))
    expect(records[0].bundleNo).toBeTruthy()
    expect(new Set(records.map((r)=>r.bundleNo)).size).toBe(1)

    const checkOrder = orders.find((o) => o.kind === 'CHECK')
    const labOrder = orders.find((o) => o.kind === 'LAB')
    const treatOrder = orders.find((o) => o.kind === 'TREAT')

    const wf = async (p, orderId, body, fetchAfter = false) => {
      const cur = await apiOk(p, 'workbench', `${visitPath}/orders/${orderId}/workflow`)
      const rev = cur?.revision ?? 0
      await post(p, 'workbench', `${visitPath}/orders/${orderId}/workflow`, { ...body, revision: rev })
      return fetchAfter ? apiOk(p, 'workbench', `${visitPath}/orders/${orderId}/workflow`) : null
    }

    // 3) 三项医技只出一份报告：检查 REWORK 复核退回、检验 COLLECTED 标本已采、处置 DONE 完成
    await wf(c1, checkOrder.id, { action: 'scheduleNow' })
    await wf(c1, checkOrder.id, { action: 'submit', text: '初稿影像结果', imageCode: 'GRID' })
    await wf(c2, checkOrder.id, { action: 'reject', text: '请补充说明' })
    const bcTask = await wf(lab, labOrder.id, { action: 'barcode', sampleType: '模拟全血' }, true)
    await wf(lab, labOrder.id, { action: 'collect', barcode: bcTask.barcode })
    await wf(treat, treatOrder.id, { action: 'signIn' })
    await wf(treat, treatOrder.id, { action: 'record', text: '已换药记录' })
    await wf(treat, treatOrder.id, { action: 'complete' })

    await patient.reload({ waitUntil: 'domcontentloaded' })
    await expect(jBoard).toContainText('部分报告已出（1 / 3 项）')
    const waitingCards = jBoard.locator('[data-group="waiting"] .journey-card')
    await expect(waitingCards).toHaveCount(2)
    const cardHeights = await waitingCards.evaluateAll(nodes => nodes.map(n => n.getBoundingClientRect().height))
    expect(Math.max(...cardHeights), '等待卡片不可继承整屏加载态的最小高度').toBeLessThan(325)
    await expect(jBoard.locator('[data-group="waiting"]')).not.toContainText('前往')
    await expect(jBoard.locator('[data-group="waiting"]')).toContainText('复核退回')
    await expect(jBoard.locator('[data-group="waiting"]')).toContainText('标本已采')
    await expect(jBoard.locator('[data-group="done"] .journey-card')).toHaveCount(1)
    await expect(jBoard).not.toContainText('全部报告已出齐')

    await jBoard.evaluate((el) => el.scrollIntoView({block: 'start', behavior:'instant'}))
    await patient.screenshot({path: resolve(SHOT_DIR, 'journey-partial.png')})

    // 4) 全部完成 -> 出现「全部报告已出齐，请回原诊室」且写明「无需重复挂号」
    await wf(c1, checkOrder.id, { action: 'submit', text: '补充后的影像结果', imageCode: 'GRID' })
    await wf(c2, checkOrder.id, { action: 'approve' })
    await wf(lab, labOrder.id, {
      action: 'labReport',
      text: '检验正常',
      readings: [{ name: '白细胞示例', value: '6.2', unit: 'U', low: '4', high: '10' }],
    })

    await patient.reload({ waitUntil: 'domcontentloaded' })
    await expect(jBoard).toContainText('全部报告已出齐，请回原诊室')
    await expect(jBoard).toContainText('无需重复挂号')
    await expect(jBoard.locator('[data-group="done"] .journey-card')).toHaveCount(3)
    await expect(jBoard.locator('[data-group="waiting"]')).toHaveCount(0)

    await jBoard.evaluate((el) => el.scrollIntoView({block: 'start', behavior:'instant'}))
    await patient.screenshot({path: resolve(SHOT_DIR, 'journey-return.png')})
    const drawer = patient.locator('.patient-detail')
    const checkResult = jBoard.locator('.tag-report_done').filter({ hasText: checkOrder.itemName })
    await button(checkResult,'查看报告').click()
    await expect(drawer.locator('.lines article').first()).toContainText('补充后的影像结果')
    await drawer.locator('.el-drawer__close-btn').click()
    await expect(drawer).toHaveCount(0)

    // 5) 药师驳回：确诊开处方 -> 缴费 -> P001 审方驳回
    await post(
      doc,
      'workbench',
      `${visitPath}/note`,
      {
        revision: 1,
        complaint: '第六轮清单测试',
        history: '',
        allergy: '',
        diagnosis: '第六轮教学诊断',
        advice: '',
      },
      'PUT',
    )
    await post(doc, 'workbench', `${visitPath}/diagnosis`, { revision: 2 })
    const dBoard = await apiOk(doc, 'workbench', '/board')
    const drug = dBoard.drugs[0]
    await post(doc, 'workbench', `${visitPath}/orders`, {
      kind: 'RX',
      itemId: drug.id,
      quantity: 1,
      reviewed: true,
      noteRevision: (await apiOk(doc, 'workbench', visitPath)).note.revision,
      requestKey: makeRequestKey('rx'),
      usage: { route: '口服', dose: '模拟1片', frequency: '每日1次', days: 1 },
    })
    const rxOrder = (await apiOk(patient, 'patient', visitPath)).orders.find((o) => o.kind === 'RX')
    await pay({ registerId: visitId, orderId: rxOrder.id })
    await post(pharm, 'workbench', `${visitPath}/orders/${rxOrder.id}`, {
      action: 'reject',
      text: '用法待核对，退回重开',
    })

    await patient.reload({ waitUntil: 'domcontentloaded' })
    await expect(jBoard.locator('[data-group="action"]')).toContainText('审方驳回')
    await expect(jBoard.locator('[data-group="action"]')).toContainText('无需重复挂号')
    await expect(jBoard).not.toContainText('全部报告已出齐')

    const rejected = await apiOk(patient, 'patient', visitPath)
    const rxReceipts = rejected.receipts.filter((r) => r.orderId === rxOrder.id)
    expect(rxReceipts.map((r) => r.amount).sort((a,b)=>a-b)).toEqual([-rxOrder.unitPrice, rxOrder.unitPrice])
    await button(jBoard.locator('.tag-rx_rejected'), '查看原因').click()
    await expect(drawer.locator('.lines article').first()).toContainText('用法待核对，退回重开')
    await drawer.locator('.el-drawer__close-btn').click()
    await expect(drawer).toHaveCount(0)

    // 6) 切换本人和家人不串单
    await patient.getByRole('navigation').getByRole('link', { name: '我的' }).click()
    await button(patient, '切换就诊人').click()
    await patient.getByRole('navigation').getByRole('link', { name: '首页' }).click()
    await expect(patient.locator('.care-proxy')).toHaveText('家人代办')
    await expect(patient.locator('.journey-board')).toHaveCount(0)
    await expect(patient.locator('body')).not.toContainText(rxOrder.itemName)
    await patient.reload({waitUntil:'domcontentloaded'})
    await expect(patient.locator('.care-proxy')).toHaveText('家人代办')
    await expect(patient.locator('.journey-board')).toHaveCount(0)
    await expect(patient.locator('body')).not.toContainText(rxOrder.itemName)

    // 切回本人恢复完整清单
    await patient.getByRole('navigation').getByRole('link', { name: '我的' }).click()
    await button(patient, '切换就诊人').click()
    await patient.getByRole('navigation').getByRole('link', { name: '首页' }).click()
    await expect(jBoard).toBeVisible()
    await expect(jBoard.locator('[data-group="action"]')).toContainText('审方驳回')
    await expect(jBoard).toHaveAttribute('data-visit-id', String(visitId))

    // 解除家人代办清理
    await apiCall(memberPage, 'patient', `/account/family/${owner.card}?trustee=true`, {
      method: 'DELETE',
      body: {},
    })
    await memberPage.close()
    expect(errors).toEqual([])
  })
})
