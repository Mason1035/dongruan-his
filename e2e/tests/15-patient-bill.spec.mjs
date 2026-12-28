import { test, expect } from '@playwright/test'
import { mkdirSync } from 'node:fs'
import { resolve } from 'node:path'
import {
  apiCall,
  apiOk,
  cancelVisitIfActive,
  loginViaUI,
  makeRequestKey,
  registerSamplePatient,
} from './helpers.mjs'

const SHOT_DIR = process.env.HIS_SHOT_DIR
const button = (scope, name) =>
  scope.getByRole('button', { name, exact: typeof name === 'string' })

const yuan = (fen) =>
  '¥' + (fen / 100).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })

async function shot(page, name) {
  if (!SHOT_DIR) return
  mkdirSync(SHOT_DIR, { recursive: true })
  await page.screenshot({ path: resolve(SHOT_DIR, name + '.png'), animations: 'disabled' })
}

async function openFees(page) {
  const drawer = page.locator('.patient-detail')
  if (!(await drawer.isVisible().catch(() => false))) {
    await button(page, '就诊详情').first().click()
    await expect(drawer).toBeVisible()
  }
  await button(drawer, '费用明细').click()
  const bill = drawer.locator('.patient-bill')
  await expect(bill).toBeVisible()
  return { drawer, bill }
}

async function closeDrawer(page) {
  const drawer = page.locator('.patient-detail')
  if (await drawer.isVisible().catch(() => false)) {
    await drawer.locator('.el-drawer__close-btn').click()
    await expect(drawer).toHaveCount(0)
  }
}

async function assertFits(page, label) {
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth - innerWidth), label + ' 整页横向溢出')
    .toBeLessThanOrEqual(1)
  const drawerOverflow = await page
    .locator('.patient-detail .el-drawer__body, .patient-bill')
    .evaluateAll((els) => els.map((e) => e.scrollWidth - e.clientWidth))
  expect(
    drawerOverflow.filter((n) => n > 1),
    label + ' 抽屉/账单容器横向溢出',
  ).toEqual([])
}

async function assertTouchTargets(bill, label) {
  const heights = await bill
    .locator('.pb-toggle:visible')
    .evaluateAll((els) => els.map((e) => Math.round(e.getBoundingClientRect().height)))
  expect(heights.length, label + ' 应至少有一个可展开合并支付按钮').toBeGreaterThan(0)
  expect(Math.min(...heights), label + ' 展开按钮高度应 >= 44px').toBeGreaterThanOrEqual(44)
}

async function payWithChannel(page, channelLabel) {
  const modal = page.locator('.cashier')
  await expect(modal).toBeVisible()
  await button(modal, channelLabel).click()
  await button(modal, '创建支付单').click()
  await button(modal, '模拟付款成功').click()
  await button(modal, '完成').click()
  await expect(modal).toHaveCount(0)
}

async function findSharedFutureDay(page) {
  const week = await apiOk(page, 'patient', '/appointments/week')
  for (let i = 1; i < week.length; i++) {
    const plan = week[i]
    const d7 = plan.doctors.find((d) => d.id === 7 && !d.suspended)
    const d1 = plan.doctors.find((d) => d.id === 1 && !d.suspended)
    if (!d7 || !d1) continue
    const s7 = d7.slots.filter((s) => s.code !== 'WALK_IN' && !s.elapsed && s.remaining > 0)
    const s1 = d1.slots.filter((s) => s.code !== 'WALK_IN' && !s.elapsed && s.remaining > 0)
    if (s7.length >= 2 && s1.length >= 2 && d7.remaining >= 2 && d1.remaining >= 2) {
      return { dayIndex: i, day: plan.day, d7, d1 }
    }
  }
  return null
}

async function payViaApi(page, channel, payload) {
  const opened = await apiOk(page, 'patient', '/payments', {
    method: 'POST',
    body: { requestKey: makeRequestKey('r7bill'), channel, ...payload },
  })
  const settled = await apiOk(page, 'patient', `/payments/${opened.trade.tradeNo}/simulate`, {
    method: 'POST',
    body: { result: 'SUCCESS' },
  })
  expect(settled.trade.payState).toBe('SUCCESS')
  return settled.trade
}

test('挂号和改约：D007 1800 → 补差失败不入账 → 补差成功 2500 → 换回退 700 → 退号归零', async ({ page }) => {
  test.setTimeout(90_000)
  const errors = []
  page.on('pageerror', (e) => errors.push(e.message))
  await page.setViewportSize({ width: 390, height: 844 })

  const tag = String(Date.now()).slice(-5)
  await registerSamplePatient(page, { name: `账单改约${tag}`, gender: '女', age: 29, password: `R7-Ex-${tag}` })
  const shared = await findSharedFutureDay(page)
  expect(shared, '需至少一个 D007 与 D001 均出诊且余号充足的未来日期').toBeTruthy()
  const fee7 = shared.d7.fee
  const fee1 = shared.d1.fee
  const diff = fee1 - fee7
  expect(fee7).toBe(1800)
  expect(fee1).toBe(2500)
  expect(diff).toBe(700)

  let visitId = 0
  try {
    // 1) 挂号 D007 (1800)
    await button(page, '预约挂号').click()
    const book = page.locator('.booking-dialog')
    await book.locator('.book-week button').nth(shared.dayIndex).click()
    await book.locator('.book-doctor').filter({ hasText: shared.d7.name }).click()
    await book.locator('.book-slots button:enabled:not(.wait-slot)').first().click()
    await button(book, /去缴费/).click()
    await payWithChannel(page, '微信支付')

    visitId = (await apiOk(page, 'patient', '/board')).visits[0].id
    let { bill } = await openFees(page)
    await expect(bill.getByTestId('bill-net')).toHaveText(yuan(fee7))
    await expect(bill.getByTestId('bill-paid')).toHaveText(yuan(fee7))
    await expect(bill.getByTestId('bill-refunded')).toHaveText(yuan(0))
    await closeDrawer(page)

    // 2) 同科改约到 D001 补差 700：先模拟失败
    const card7 = page.locator('.visit-card').filter({ hasText: shared.d7.name }).first()
    await button(card7, '改约时间').click()
    await book.locator('.exchange-clinic button').filter({ hasText: shared.d1.name }).click()
    await book.locator('.book-slots button:enabled:not(.wait-slot)').first().click()
    await expect(book.locator('.exchange-price')).toContainText('7.00')
    await button(book, /去补差/).click()
    await page.locator('.el-message-box .el-button--primary').click()

    const cashier = page.locator('.cashier')
    await expect(cashier.locator('.pay-amount')).toContainText('7.00')
    await button(cashier, '支付宝').click()
    await button(cashier, '创建支付单').click()
    await button(cashier, '模拟失败').click()
    await expect(cashier.locator('.no-charge')).toContainText('未变更原预约')

    const afterFail = await apiOk(page, 'patient', `/visits/${visitId}`)
    expect(afterFail.visit.doctorId).toBe(7)
    expect(afterFail.visit.registrationFee).toBe(fee7)
    expect(afterFail.receipts.filter((r) => r.orderId === 0)).toHaveLength(1)

    // 重试补差成功
    await button(cashier, '重新支付').click()
    await button(cashier, '支付宝').click()
    await button(cashier, '创建支付单').click()
    await button(cashier, '模拟付款成功').click()
    await expect(cashier.locator('.el-dialog__title')).toContainText('改约成功')
    await button(cashier, '完成').click()

    ;({ bill } = await openFees(page))
    await expect(bill.getByTestId('bill-net')).toHaveText(yuan(fee1))
    await expect(bill.getByTestId('bill-paid')).toHaveText(yuan(fee1))
    await expect(bill.getByTestId('bill-refunded')).toHaveText(yuan(0))
    await closeDrawer(page)

    // 3) 换回 D007 退差价 700
    const card1 = page.locator('.visit-card').filter({ hasText: shared.d1.name }).first()
    await button(card1, '改约时间').click()
    await book.locator('.exchange-clinic button').filter({ hasText: shared.d7.name }).click()
    await book.locator('.book-slots button:enabled:not(.wait-slot)').first().click()
    await expect(book.locator('.exchange-price')).toContainText('原路退回')
    await button(book, '确认改约').click()
    await page.locator('.el-message-box .el-button--primary').click()
    await expect(book).toHaveCount(0)

    ;({ bill } = await openFees(page))
    await expect(bill.getByTestId('bill-net')).toHaveText(yuan(fee7))
    await expect(bill.getByTestId('bill-paid')).toHaveText(yuan(fee1))
    await expect(bill.getByTestId('bill-refunded')).toHaveText(yuan(diff))
    await expect(bill).toContainText('改约退差价')
    await closeDrawer(page)

    // 4) 最终退号退 1800 -> 已付 2500 / 已退 2500 / 实付 0（已全额退款 != 未付款）
    const cardBack = page.locator('.visit-card').filter({ hasText: shared.d7.name }).first()
    await button(cardBack, '退号').click()
    await button(page, '确认退号').click()
    await expect.poll(async () => (await apiOk(page, 'patient', `/visits/${visitId}`)).visit.visitState).toBe('CANCELLED')

    const finalDetail = await apiOk(page, 'patient', `/visits/${visitId}`)
    const regReceipts = finalDetail.receipts.filter((r) => r.orderId === 0)
    expect(regReceipts.filter((r) => r.amount > 0).reduce((s, r) => s + r.amount, 0)).toBe(2500)
    expect(regReceipts.filter((r) => r.amount < 0).reduce((s, r) => s - r.amount, 0)).toBe(2500)
    expect(regReceipts.reduce((s, r) => s + r.amount, 0)).toBe(0)

    ;({ bill } = await openFees(page))
    await expect(bill.getByTestId('bill-net')).toHaveText('¥0.00')
    await expect(bill.getByTestId('bill-paid')).toHaveText('¥25.00')
    await expect(bill.getByTestId('bill-refunded')).toHaveText('¥25.00')
    await expect(bill.locator('.pb-status-pill')).toHaveText('已全额退款')
    const billText = await bill.innerText()
    expect(billText).not.toContain('未付款')
    for (const r of finalDetail.receipts) {
      if (r.tradeNo) expect(billText).not.toContain(r.tradeNo)
      if (r.gatewayNo) expect(billText).not.toContain(r.gatewayNo)
      if (r.actor) expect(billText).not.toContain(r.actor)
      expect(billText).not.toContain('#' + r.id)
    }
    await shot(page, 'bill-reschedule-full-refund')
    expect(errors).toEqual([])
  } finally {
    if (visitId) {
      const info = await apiCall(page, 'patient', `/visits/${visitId}`)
      if (info.status === 200 && ['BOOKED', 'WAITING'].includes(info.data.visit.visitState)) {
        await cancelVisitIfActive(page, visitId, info.data.visit.bookingRevision)
      }
    }
  }
})

async function paidBundle(context, patient) {
  const tag = String(Date.now()).slice(-5)
  const owner = await registerSamplePatient(patient, {
    name: `账单合并${tag}`,
    gender: '男',
    age: 34,
    password: `R7-Merge-${tag}`,
  })
  const pBoard = await apiOk(patient, 'patient', '/board')
  const screenRows = await apiOk(patient, '', '/screen')
  const busyRooms = new Set(screenRows.filter((r) => r.visitState === 'CALLED').map((r) => r.room))
  const idleDoc =
    pBoard.doctors.find((d) => d.id === 1 && !d.temporaryClosure && d.remaining > 0 && !busyRooms.has(d.room)) ||
    pBoard.doctors.find((d) => [1, 2, 4].includes(d.id) && !d.temporaryClosure && d.fee === 2500 && d.remaining > 0 && !busyRooms.has(d.room))
  expect(idleDoc, '需一位 2500 分空闲医生').toBeTruthy()
  const docAcc = 'D' + String(idleDoc.id).padStart(3, '0')

  const staff = async (acc) => {
    const p = await context.newPage()
    await loginViaUI(p, '/workbench', acc, 'Demo-2026-' + acc)
    return p
  }
  const doc = await staff(docAcc)

  const regFee = idleDoc.fee
  const svcCheck = pBoard.services.find((s) => s.kind === 'CHECK')
  const svcLab = pBoard.services.find((s) => s.kind === 'LAB')
  const svcTreat = pBoard.services.find((s) => s.kind === 'TREAT')
  const bundleSum = svcCheck.price + svcLab.price + svcTreat.price
  expect(regFee).toBe(2500)
  expect(bundleSum).toBe(18700)

  const regTrade = await payViaApi(patient, 'WECHAT', {
    registration: {
      doctorId: idleDoc.id,
      day: pBoard.today,
      slot: 'WALK_IN',
      realName: owner.name,
      age: 34,
      gender: '男',
      cardId: owner.card,
      expectedFee: regFee,
      expectedDoctor: idleDoc.name,
      expectedDepartment: idleDoc.department,
    },
  })
  const visitId = regTrade.registerId
  const visitPath = `/visits/${visitId}`
  const ticketRes = await apiOk(patient, 'patient', `/payments/${regTrade.tradeNo}/ticket`, { method: 'POST', body: {} })
  await apiOk(patient, 'patient', `/appointments/${visitId}/check-in`, {
    method: 'POST',
    body: { revision: ticketRes.visit.bookingRevision },
  })

  await apiOk(doc, 'workbench', `${visitPath}/transition`, { method: 'POST', body: { action: 'start' } })
  await apiOk(doc, 'workbench', `${visitPath}/note`, {
    method: 'PUT',
    body: { revision: 0, complaint: '第七轮费用测试', history: '', allergy: '', diagnosis: '', advice: '' },
  })
  for (const svc of [svcCheck, svcLab, svcTreat]) {
    await apiOk(doc, 'workbench', `${visitPath}/orders`, {
      method: 'POST',
      body: { kind: svc.kind, itemId: svc.id, quantity: 1, requestKey: makeRequestKey('ord') },
    })
  }

  // 患者通过真实合并缴费 UI 付款 18700
  await patient.reload({ waitUntil: 'domcontentloaded' })
  await button(patient, /合并缴费/).click()
  await expect(patient.locator('.merged-lines input:checked')).toHaveCount(3)
  await payWithChannel(patient, '支付宝')

  return { doc, staff, visitPath, visitId, regFee, bundleSum, svcCheck, svcLab, svcTreat }
}

test('合并缴费、退药退款、打印隔离与四视口模拟（320 大字 / 390 夜间 / 430 标准 / 320 短视口）', async ({
  context,
  page: patient,
}) => {
  test.setTimeout(120_000)
  const errors = []
  patient.on('pageerror', (e) => errors.push(e.message))
  await patient.setViewportSize({ width: 390, height: 844 })

  const { doc, staff, visitPath, visitId, regFee, bundleSum, svcCheck, svcLab, svcTreat } = await paidBundle(context, patient)
  const [c1, c2, lab, treat, pharm] = await Promise.all(['C001', 'C002', 'L001', 'T001', 'P001'].map(staff))

  // 打开费用明细，验证合并付款默认折叠为 1 条、展开后 3 项清晰无重复相加
  let { drawer, bill } = await openFees(patient)
  const beforeRx = regFee + bundleSum
  await expect(bill.getByTestId('bill-net')).toHaveText(yuan(beforeRx))
  await expect(bill.getByTestId('bill-paid')).toHaveText(yuan(beforeRx))
  await expect(bill.getByTestId('bill-refunded')).toHaveText('¥0.00')
  await expect(bill.locator('.pb-card.is-merged')).toHaveCount(1)
  const toggle = bill.locator('.pb-toggle').first()
  await expect(toggle).toHaveAttribute('aria-expanded', 'false')
  await toggle.click()
  await expect(toggle).toHaveAttribute('aria-expanded', 'true')
  await expect(bill.locator('.pb-sub-item')).toHaveCount(3)
  await expect(bill.locator('.pb-sub-panel')).toContainText(yuan(svcCheck.price))
  await expect(bill.locator('.pb-sub-panel')).toContainText(yuan(svcLab.price))
  await expect(bill.locator('.pb-sub-panel')).toContainText(yuan(svcTreat.price))
  await closeDrawer(patient)

  // 完成三项医技 + 确诊 + 开立 525 分处方并支付
  const orders = (await apiOk(patient, 'patient', visitPath)).orders
  const wf = async (p, orderId, body, fetchAfter = false) => {
    const cur = await apiOk(p, 'workbench', `${visitPath}/orders/${orderId}/workflow`)
    await apiOk(p, 'workbench', `${visitPath}/orders/${orderId}/workflow`, {
      method: 'POST',
      body: { ...body, revision: cur?.revision ?? 0 },
    })
    return fetchAfter ? apiOk(p, 'workbench', `${visitPath}/orders/${orderId}/workflow`) : null
  }
  const checkOrder = orders.find((o) => o.kind === 'CHECK')
  const labOrder = orders.find((o) => o.kind === 'LAB')
  const treatOrder = orders.find((o) => o.kind === 'TREAT')
  await wf(c1, checkOrder.id, { action: 'scheduleNow' })
  await wf(c1, checkOrder.id, { action: 'submit', text: '模拟影像报告', imageCode: 'GRID' })
  await wf(c2, checkOrder.id, { action: 'approve' })
  const bcTask = await wf(lab, labOrder.id, { action: 'barcode', sampleType: '模拟全血' }, true)
  await wf(lab, labOrder.id, { action: 'collect', barcode: bcTask.barcode })
  await wf(lab, labOrder.id, {
    action: 'labReport',
    text: '检验正常',
    readings: [{ name: '白细胞示例', value: '6.2', unit: 'U', low: '4', high: '10' }],
  })
  await wf(treat, treatOrder.id, { action: 'signIn' })
  await wf(treat, treatOrder.id, { action: 'record', text: '已处置完成' })
  await wf(treat, treatOrder.id, { action: 'complete' })

  await apiOk(doc, 'workbench', `${visitPath}/note`, {
    method: 'PUT',
    body: {
      revision: 1,
      complaint: '第七轮费用测试',
      history: '',
      allergy: '',
      diagnosis: '第七轮模拟诊断',
      advice: '',
    },
  })
  await apiOk(doc, 'workbench', `${visitPath}/diagnosis`, { method: 'POST', body: { revision: 2 } })
  const dBoard = await apiOk(doc, 'workbench', '/board')
  const drug = dBoard.drugs.find(d => d.code === 'CN0005')
  // Note: /api/board drugs[].price is in yuan (5.25), while care_order.unitPrice and receipts are in integer fen (525).
  const rxCatalogFen = drug.priceFen
  expect(Number.isSafeInteger(rxCatalogFen)).toBe(true)
  expect(Math.round(Number(drug.price) * 100)).toBe(rxCatalogFen)
  expect(rxCatalogFen).toBe(525)
  await apiOk(doc, 'workbench', `${visitPath}/orders`, {
    method: 'POST',
    body: {
      kind: 'RX',
      itemId: drug.id,
      quantity: 1,
      reviewed: true,
      noteRevision: (await apiOk(doc, 'workbench', visitPath)).note.revision,
      requestKey: makeRequestKey('rx'),
      usage: { route: '口服', dose: '模拟1片', frequency: '每日1次', days: 1 },
    },
  })
  const rxOrder = (await apiOk(patient, 'patient', visitPath)).orders.find((o) => o.kind === 'RX')
  const rxPrice = rxOrder.unitPrice * rxOrder.quantity
  expect(rxPrice).toBe(525)
  await payViaApi(patient, 'WECHAT', { registerId: visitId, orderId: rxOrder.id })

  const withRxTotal = beforeRx + rxPrice
  expect(withRxTotal).toBe(21725)

  // P001 发药后退药
  for (const action of ['reviewRx', 'prepareRx', 'checkRx']) {
    await apiOk(pharm, 'workbench', visitPath + '/orders/' + rxOrder.id, {
      method: 'POST', body: { action },
    })
  }
  await apiOk(pharm, 'workbench', `${visitPath}/orders/${rxOrder.id}`, {
    method: 'POST',
    body: { action: 'dispense' },
  })
  await apiOk(pharm, 'workbench', `${visitPath}/orders/${rxOrder.id}`, {
    method: 'POST',
    body: { action: 'return', text: '患者不适模拟退药' },
  })

  // 患者刷新并重新打开费用明细核对：已支付 217.25、已退款 5.25、实付 212.00
  await patient.reload({ waitUntil: 'domcontentloaded' })
  ;({ drawer, bill } = await openFees(patient))
  await expect(bill.getByTestId('bill-paid')).toHaveText(yuan(withRxTotal))
  await expect(bill.getByTestId('bill-refunded')).toHaveText(yuan(rxPrice))
  await expect(bill.getByTestId('bill-net')).toHaveText(yuan(beforeRx))
  await expect(bill).toContainText('退药退款')
  await bill.locator('.pb-toggle').first().click()
  await expect(bill.locator('.pb-sub-item')).toHaveCount(3)

  // 打印媒体隔离：隐藏新增汇总，保留原始逐笔明细
  await patient.emulateMedia({ media: 'print' })
  await expect(bill).not.toBeVisible()
  await expect(drawer.locator('.fee-sheet')).toBeVisible()
  await expect(drawer.locator('article')).toHaveCount(6) // reg + 3 merged + rx + rx return
  await patient.emulateMedia({ media: 'screen' })

  // 四视口桌面浏览器模拟（含大字、夜间、标准、短视口）
  await patient.setViewportSize({ width: 320, height: 667 })
  const baseNetSize = await bill.getByTestId('bill-net').evaluate((el) => parseFloat(getComputedStyle(el).fontSize))
  await button(drawer, '大字模式').click()
  await expect(patient.locator('html')).toHaveClass(/care-large/)
  const largeNetSize = await bill.getByTestId('bill-net').evaluate((el) => parseFloat(getComputedStyle(el).fontSize))
  expect(largeNetSize, '大字模式下主金额字号应增大').toBeGreaterThan(baseNetSize)
  await assertFits(patient, '320×667 大字')
  await assertTouchTargets(bill, '320×667 大字')
  await bill.locator('.pb-hero').evaluate((el) => el.scrollIntoView({ block: 'start', behavior: 'instant' }))
  await shot(patient, 'bill-320-large')
  await button(drawer, '大字模式').click()
  await expect(patient.locator('html')).not.toHaveClass(/care-large/)

  await patient.setViewportSize({ width: 390, height: 844 })
  // 由相同门户的独立标签切换真实偏好，验证已打开的账单也会跟随。
  const guest = await context.newPage()
  await guest.goto('/patient')
  await button(guest, '夜间模式').click()
  await expect(patient.locator('html')).toHaveClass(/dr-night/)
  const nightCardBg = await bill.locator('.pb-card').first().evaluate((el) => getComputedStyle(el).backgroundColor)
  expect(nightCardBg, '夜间模式下费用卡片不应为纯白背景').not.toBe('rgb(255, 255, 255)')
  await assertFits(patient, '390×844 夜间')
  await assertTouchTargets(bill, '390×844 夜间')
  await bill.locator('.pb-hero').evaluate((el) => el.scrollIntoView({ block: 'start', behavior: 'instant' }))
  await shot(patient, 'bill-390-night')
  await button(guest, '夜间模式').click()
  await expect(patient.locator('html')).not.toHaveClass(/dr-night/)
  await guest.close()

  await patient.setViewportSize({ width: 430, height: 932 })
  await assertFits(patient, '430×932 标准')
  await assertTouchTargets(bill, '430×932 标准')
  await bill.locator('.pb-list-wrap').evaluate((el) => el.scrollIntoView({ block: 'start', behavior: 'instant' }))
  await shot(patient, 'bill-430-standard')

  await patient.setViewportSize({ width: 320, height: 345 })
  await assertFits(patient, '320×345 短视口')
  await assertTouchTargets(bill, '320×345 短视口')
  await bill.locator('.pb-hero').evaluate((el) => el.scrollIntoView({ block: 'start', behavior: 'instant' }))
  await shot(patient, 'bill-320x345-short')

  // 关闭其他角色标签页
  await Promise.all([doc, c1, c2, lab, treat, pharm].map((p) => p.close()))
  expect(errors).toEqual([])
})

test('家人代办与身份隔离：切换就诊人、刷新、返回与撤销授权绝不串账', async ({ context, page: proxy }) => {
  test.setTimeout(90_000)
  const errors = []
  proxy.on('pageerror', (e) => errors.push(e.message))
  await proxy.setViewportSize({ width: 390, height: 844 })

  const tag = String(Date.now()).slice(-5)
  const memberPage = await context.newPage()
  const member = await registerSamplePatient(memberPage, {
    name: `账单家人${tag}`,
    gender: '男',
    age: 62,
    password: `R7-Mem-${tag}`,
  })
  const owner = await registerSamplePatient(proxy, {
    name: `账单本人${tag}`,
    gender: '女',
    age: 30,
    password: `R7-Own-${tag}`,
  })

  const invite = await apiOk(memberPage, 'patient', '/account/invite', { method: 'POST', body: {} })
  await apiOk(proxy, 'patient', '/account/link', { method: 'POST', body: { code: invite } })

  const shared = await findSharedFutureDay(proxy)
  expect(shared).toBeTruthy()
  const ownerTrade = await payViaApi(proxy, 'WECHAT', {
    registration: {
      doctorId: shared.d7.id,
      day: shared.day,
      slot: shared.d7.slots.find((s) => s.code !== 'WALK_IN' && !s.elapsed && s.remaining > 0).code,
      realName: owner.name,
      age: 30,
      gender: '女',
      cardId: owner.card,
      expectedFee: shared.d7.fee,
      expectedDoctor: shared.d7.name,
      expectedDepartment: shared.d7.department,
    },
  })
  const memberTrade = await payViaApi(memberPage, 'ALIPAY', {
    registration: {
      doctorId: shared.d1.id,
      day: shared.day,
      slot: shared.d1.slots.find((s) => s.code !== 'WALK_IN' && !s.elapsed && s.remaining > 0).code,
      realName: member.name,
      age: 62,
      gender: '男',
      cardId: member.card,
      expectedFee: shared.d1.fee,
      expectedDoctor: shared.d1.name,
      expectedDepartment: shared.d1.department,
    },
  })

  try {
    // 本人看本人账单 ¥18.00
    await proxy.reload({ waitUntil: 'domcontentloaded' })
    let { bill } = await openFees(proxy)
    await expect(bill.getByTestId('bill-net')).toHaveText('¥18.00')
    await expect(bill).not.toContainText('¥25.00')

    // 浏览器返回关闭抽屉
    await proxy.goBack()
    await expect(proxy.locator('.patient-detail')).toHaveCount(0)

    // 切换至家人卡，确认只显示家人账单 ¥25.00，绝不残留 ¥18.00
    await proxy.getByRole('navigation').getByRole('link', { name: '我的' }).click()
    await button(proxy, '切换就诊人').click()
    await expect(proxy.locator('.care-proxy')).toHaveText('家人代办')

    await proxy.getByRole('navigation').getByRole('link', { name: '首页' }).click()
    ;({ bill } = await openFees(proxy))
    await expect(bill.getByTestId('bill-net')).toHaveText('¥25.00')
    await expect(bill).not.toContainText('¥18.00')

    // 刷新后仍保持当前家人账单，不串回本人
    await proxy.reload({ waitUntil: 'domcontentloaded' })
    ;({ bill } = await openFees(proxy))
    await expect(bill.getByTestId('bill-net')).toHaveText('¥25.00')
    await expect(bill).not.toContainText('¥18.00')
    // 保持费用页打开，撤权后无需手动刷新也应清除账单。
    await apiOk(memberPage, 'patient', `/account/family/${owner.card}?trustee=true`, {
      method: 'DELETE',
      body: {},
    })
    await expect(proxy.locator('.patient-bill')).toHaveCount(0, { timeout: 15000 })
    await expect(proxy.locator('.patient-detail')).toHaveCount(0)
    await proxy.reload({ waitUntil: 'domcontentloaded' })
    await expect(proxy.locator('input[autocomplete=username]')).toBeVisible()
    await expect(proxy.locator('.patient-bill')).toHaveCount(0)
    expect(errors).toEqual([])
  } finally {
    const oInfo = await apiCall(proxy, 'patient', `/visits/${ownerTrade.registerId}`)
    if (oInfo.status === 200) await cancelVisitIfActive(proxy, ownerTrade.registerId, oInfo.data.visit.bookingRevision)
    const mInfo = await apiCall(memberPage, 'patient', `/visits/${memberTrade.registerId}`)
    if (mInfo.status === 200) await cancelVisitIfActive(memberPage, memberTrade.registerId, mInfo.data.visit.bookingRevision)
    await memberPage.close()
  }
})

test('患者微信挂号后窗口代退 · 现金不变，代退按经办与原单独立归属', async ({ context, page: patient }) => {
  const reg = await context.newPage()
  await loginViaUI(reg, '/workbench', 'R001', 'Demo-2026-R001')
  const tag = String(Date.now()).slice(-5)
  const person = await registerSamplePatient(patient, {
    name: '家人代退' + tag, gender: '女', age: 26, password: 'R7-Online-' + tag,
  })
  const { d7, day } = await findSharedFutureDay(patient)
  const today = (await apiOk(reg, 'workbench', '/board')).today
  const receipts = () => apiOk(reg, 'workbench', '/receipts?day=' + today)
  const previous = new Set((await receipts()).map(r => r.id))
  const paid = await payViaApi(patient, 'WECHAT', {
    registration: {
      doctorId: d7.id, day, slot: d7.slots.find(s => s.code !== 'WALK_IN' && !s.elapsed && s.remaining > 0).code,
      realName: person.name, age: 26, gender: '女', cardId: person.card,
      expectedFee: 1800, expectedDoctor: d7.name, expectedDepartment: d7.department,
    },
  })
  const path = '/visits/' + paid.registerId
  const { visit } = await apiOk(reg, 'workbench', path)
  await apiOk(reg, 'workbench', path + '/transition', {
    method: 'POST', body: { action: 'cancel', revision: visit.bookingRevision },
  })
  const all = await receipts()
  const delta = all.filter(r => !previous.has(r.id) && r.registerId === paid.registerId)
  const payment = delta.find(r => r.amount === 1800)
  const refund = delta.find(r => r.amount === -1800)
  expect(delta).toHaveLength(2)
  expect(payment.payChannel).toBe('WECHAT')
  expect(payment.tradeNo).toBeTruthy()
  expect(refund).toMatchObject({ payChannel: 'WECHAT', originalNo: payment.tradeNo, sourceActor: payment.actor })
  const isReg = name => name?.endsWith(' · R001')
  const sum = rows => rows.reduce((n, r) => n + r.amount, 0)
  const cash = rows => sum(rows.filter(r => r.payChannel === 'CASH'))
  const mine = delta.filter(r => isReg(r.actor))
  const origin = delta.filter(r => isReg(r.amount < 0 ? r.sourceActor : r.actor))
  expect([mine, origin, delta].map(sum)).toEqual([-1800, 0, 0])
  expect([mine, origin, delta].map(cash)).toEqual([0, 0, 0])

  // 同一日可能已有其他业务。页面合计按全日经办范围核对，不假定初始计数为零。
  const proxy = all.filter(r => r.amount < 0 && isReg(r.actor) && r.sourceActor && !isReg(r.sourceActor))
  const tip = '我代退其他原单 ' + proxy.length + ' 笔，共 ' + yuan(-sum(proxy)) + '，其中现金 ' + yuan(Math.abs(cash(proxy)))
  await button(reg, '收支流水').click()
  await button(reg, '日结核对').click()
  const modal = reg.locator('.daily-closing:visible')
  await button(modal, '我的经办').click()
  await expect(modal.locator('.scope-tip')).toContainText(tip + '（已计入本页）')
  await button(modal, '我的原单').click()
  await expect(modal.locator('.scope-tip')).toContainText(tip + '（未计入本页）')
  await patient.reload()
  const { bill } = await openFees(patient)
  await expect(bill.getByTestId('bill-net')).toHaveText('¥0.00')
  await expect(bill.locator('.pb-status-pill')).toHaveText('已全额退款')
  await expect(bill).toContainText('微信支付')
  await expect(bill).not.toContainText('R001')
  await expect(bill).not.toContainText(payment.tradeNo)
})

test('合并支付只退处置 · 拒绝重复退费，三项展开态随自动对账保留', async ({ context, page: patient }) => {
  test.setTimeout(90_000)
  await patient.setViewportSize({ width: 390, height: 844 })
  const { staff, visitPath } = await paidBundle(context, patient)
  const reg = await staff('R001')
  const before = await apiOk(patient, 'patient', visitPath)
  const line = before.orders.find(o => o.kind === 'TREAT')
  const charge = before.receipts.find(r => r.orderId === line.id)
  expect(charge.amount).toBe(3500)
  expect(charge.bundleNo).toBeTruthy()
  expect(charge.payChannel).toBe('ALIPAY')
  const { bill } = await openFees(patient)
  const toggle = bill.locator('.pb-toggle')
  await toggle.press('Enter')
  await expect(toggle).toHaveAttribute('aria-expanded', 'true')
  await expect(bill.getByTestId('bill-net')).toHaveText('¥212.00')
  const endpoint = visitPath + '/orders/' + line.id
  const request = { method: 'POST', body: { action: 'refund' } }
  await apiOk(reg, 'workbench', endpoint, request)
  const duplicate = await apiCall(reg, 'workbench', endpoint, request)
  expect(duplicate.status).toBe(409)

  // 不关抽屉，不刷新页面，也不再点击展开。等待本次就诊的后台刷新。
  await expect(bill.getByTestId('bill-net')).toHaveText('¥177.00', { timeout: 15_000 })
  await expect(bill.getByTestId('bill-paid')).toHaveText('¥212.00')
  await expect(bill.getByTestId('bill-refunded')).toHaveText('¥35.00')
  await expect(toggle).toHaveAttribute('aria-expanded', 'true')
  await expect(toggle).toContainText('部分退款')
  await expect(toggle.locator('.pb-summary')).toContainText('实付 ¥152.00')
  const children = bill.locator('.pb-sub-item')
  await expect(children).toHaveCount(3)
  await expect(children.filter({ hasText: '已全额退' })).toHaveCount(1)
  await expect(children.filter({ hasText: '已全额退' })).toContainText(line.itemName)
  await expect(children.filter({ hasText: '已支付' })).toHaveCount(2)
  await expect(children.locator('.pb-refund-amt')).toHaveText('-¥35.00')
  await expect(bill.getByTestId('bill-unmatched')).toHaveCount(0)
  const after = await apiOk(patient, 'patient', visitPath)
  expect(after.receipts).toHaveLength(5)
  expect(after.receipts.filter(r => r.amount < 0)).toMatchObject([{
    amount: -3500, orderId: line.id, originalNo: charge.tradeNo, payChannel: 'ALIPAY',
  }])
  expect(after.orders.filter(o => o.orderState === 'PAID')).toHaveLength(2)
  expect(after.orders.find(o => o.id === line.id).orderState).toBe('REFUNDED')
  await shot(bill, 'bill-one-refund')
})
