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

async function shot(page, name) {
  if (!SHOT_DIR) return
  mkdirSync(SHOT_DIR, { recursive: true })
  await page.screenshot({ path: resolve(SHOT_DIR, name + '.png'), animations: 'disabled' })
}

async function assertFits(page, label) {
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth - innerWidth), label + ' 横向溢出')
    .toBeLessThanOrEqual(1)
  const panelOverflow = await page
    .locator('.arrival-panel:visible')
    .evaluateAll((els) => els.map((e) => e.scrollWidth - e.clientWidth))
  expect(panelOverflow.filter((n) => n > 1), label + ' 提示卡横向溢出').toEqual([])
}

async function assertTouchTargets(page, label) {
  const heights = await page
    .locator('.arrival-panel button:visible')
    .evaluateAll((els) => els.map((e) => Math.round(e.getBoundingClientRect().height)))
  if (heights.length) {
    expect(Math.min(...heights), label + ' 按钮高度应 >= 44px').toBeGreaterThanOrEqual(44)
  }
}

async function bookWalkInViaUI(page, doctorName) {
  await button(page, '预约挂号').click()
  const book = page.locator('.booking-dialog')
  await book.locator('.book-doctor').filter({ hasText: doctorName }).click()
  await button(book, /今天就诊/).click()
  await button(book, /去缴费/).click()
  const modal = page.locator('.cashier')
  await button(modal, '微信支付').click()
  await button(modal, '创建支付单').click()
  await button(modal, '模拟付款成功').click()
  // Intentionally click 完成 (NOT 到院报到) to verify payment alone does NOT enter queue.
  await button(modal, '完成').click()
  await expect(modal).toHaveCount(0)
}

async function selectInClinic(docPage, patientName) {
  const search = docPage.locator('.room-toolbar input')
  await search.fill(patientName)
  const row = docPage.locator('.roster-list button').filter({ hasText: patientName })
  await expect(row).toHaveCount(1)
  await row.click()
  await expect(docPage.locator('.consultation')).toContainText(patientName)
}

test('真实接口主线 · 两名新患者 A/B + 对应医生 + R001：付款未入队、取消报到、仅入队一次、叫号/复叫/过号排到队尾、接诊 B 再叫 A、不重复收费', async ({
  context,
  page: patA,
}) => {
  test.setTimeout(120_000)
  const errors = []
  patA.on('pageerror', (e) => errors.push(e.message))
  await patA.setViewportSize({ width: 390, height: 844 })

  const tag = String(Date.now()).slice(-5)
  const infoA = await registerSamplePatient(patA, {
    name: `候诊甲${tag}`,
    gender: '女',
    age: 27,
    password: `R8-PatA-${tag}`,
  })
  const patB = await context.newPage()
  patB.on('pageerror', (e) => errors.push(e.message))
  await patB.setViewportSize({ width: 390, height: 844 })
  const infoB = await registerSamplePatient(patB, {
    name: `候诊乙${tag}`,
    gender: '男',
    age: 30,
    password: `R8-PatB-${tag}`,
  })

  const regPage = await context.newPage()
  await regPage.setViewportSize({ width: 1280, height: 800 })
  await loginViaUI(regPage, '/workbench', 'R001', 'Demo-2026-R001')

  // Dynamically pick an available WALK_IN doctor today with no active CALLED visit
  const rBoard = await apiOk(regPage, 'workbench', '/board')
  const today = rBoard.today
  const week = await apiOk(patA, 'patient', '/appointments/week')
  const todayPlan = week.find((d) => d.day === today)
  const callingDocs = new Set(rBoard.visits.filter((v) => v.visitState === 'CALLED').map((v) => v.doctorId))
  const chosenDoc = todayPlan.doctors.find(
    (d) =>
      !d.suspended &&
      !callingDocs.has(d.id) &&
      d.slots.some((s) => s.code === 'WALK_IN' && s.remaining >= 3),
  )
  expect(chosenDoc, '当天需至少一位空闲且 WALK_IN 余号 >= 3 的医生').toBeTruthy()
  const docAcc = 'D' + String(chosenDoc.id).padStart(3, '0')
  const peerSameDept = todayPlan.doctors.find((d) => d.department === chosenDoc.department && d.id !== chosenDoc.id)

  const baseAhead = rBoard.visits.filter(
    (v) => v.doctorId === chosenDoc.id && ['WAITING', 'CALLED'].includes(v.visitState),
  ).length

  const docPage = await context.newPage()
  await docPage.setViewportSize({ width: 1280, height: 800 })
  await loginViaUI(docPage, '/workbench', docAcc, 'Demo-2026-' + docAcc)

  // 1) Patient A pays WALK_IN via real UI, clicks 完成 (not check-in)
  await bookWalkInViaUI(patA, chosenDoc.name)
  const detailA0 = await apiOk(patA, 'patient', '/visits/' + (await apiOk(patA, 'patient', '/board')).visits[0].id)
  const visitAId = detailA0.visit.id
  expect(detailA0.visit.visitState).toBe('BOOKED')
  expect(detailA0.visit.arrivalStatus).toBe('OPEN')
  expect(detailA0.receipts).toHaveLength(1)

  // Verify A is NOT in R001's waiting queue yet
  const rCheck0 = await apiOk(regPage, 'workbench', '/board')
  expect(rCheck0.visits.find((v) => v.id === visitAId)?.visitState).toBe('BOOKED')

  // Verify ArrivalPanel shows WALK_IN without fabricated time window
  const cardA = patA.locator('.visit-card').filter({ hasText: chosenDoc.name }).first()
  const panelA = cardA.locator('.arrival-panel')
  await expect(panelA).toHaveAttribute('data-arrival-stage', 'OPEN')
  await expect(panelA).toContainText('当日现场号')
  await expect(panelA).not.toContainText('–')

  // 2) Cancel check-in confirmation -> stays BOOKED
  await button(panelA, '我已到院，报到').click()
  await patA.locator('.el-message-box .el-button:not(.el-button--primary)').click()
  const detailACancel = await apiOk(patA, 'patient', '/visits/' + visitAId)
  expect(detailACancel.visit.visitState).toBe('BOOKED')

  // 3) Confirm check-in -> enters WAITING once; duplicate check-in rejected (409) & no extra charge
  await button(panelA, '我已到院，报到').click()
  await patA.locator('.el-message-box .el-button--primary').click()
  await expect(panelA).toHaveAttribute('data-arrival-stage', 'WAITING')

  const detailA1 = await apiOk(patA, 'patient', '/visits/' + visitAId)
  expect(detailA1.visit.visitState).toBe('WAITING')
  expect(detailA1.visit.ahead).toBe(baseAhead)
  expect(detailA1.receipts).toHaveLength(1)
  const dupCheckIn = await apiCall(patA, 'patient', `/appointments/${visitAId}/check-in`, {
    method: 'POST',
    body: { revision: detailA1.visit.bookingRevision },
  })
  expect(dupCheckIn.status).toBe(409)

  // 4) Patient B books same doctor WALK_IN and checks in -> B is behind A (baseAhead + 1)
  await bookWalkInViaUI(patB, chosenDoc.name)
  const visitBId = (await apiOk(patB, 'patient', '/board')).visits[0].id
  const panelB = patB.locator('.visit-card').filter({ hasText: chosenDoc.name }).first().locator('.arrival-panel')
  await button(panelB, '我已到院，报到').click()
  await patB.locator('.el-message-box .el-button--primary').click()
  await expect(panelB).toHaveAttribute('data-arrival-stage', 'WAITING')

  const detailB1 = await apiOk(patB, 'patient', '/visits/' + visitBId)
  expect(detailB1.visit.ahead).toBe(baseAhead + 1)
  expect(detailB1.visit.queueRank).toBeGreaterThan(detailA1.visit.queueRank)

  // Cross-room check: peer doctor in the same department must NOT see A or B
  if (peerSameDept) {
    const peerAcc = 'D' + String(peerSameDept.id).padStart(3, '0')
    const peerPage = await context.newPage()
    await loginViaUI(peerPage, '/workbench', peerAcc, 'Demo-2026-' + peerAcc)
    const peerBoard = await apiOk(peerPage, 'workbench', '/board')
    expect(peerBoard.visits.some((v) => v.id === visitAId || v.id === visitBId)).toBe(false)
    await peerPage.close()
  }

  // 5) Doctor calls A via real Clinic UI -> patient A updates automatically (NO manual reload!)
  await selectInClinic(docPage, infoA.name)
  await button(docPage.locator('.consultation'), '叫号').click()
  await expect(panelA).toHaveAttribute('data-arrival-stage', 'CALLED', { timeout: 15_000 })
  await expect(panelA).toHaveClass(/urgent/)
  await expect(panelA).toContainText(chosenDoc.room)
  const called1 = await apiOk(patA, 'patient', '/visits/' + visitAId)
  const firstCalledAt = called1.visit.calledAt

  // 6) Doctor recalls A -> stays CALLED, calledAt updates, still 1 receipt
  await docPage.waitForTimeout(1100)
  await button(docPage.locator('.consultation'), '再次叫号').click()
  await expect
    .poll(async () => (await apiOk(patA, 'patient', '/visits/' + visitAId)).visit.calledAt)
    .not.toBe(firstCalledAt)
  const called2 = await apiOk(patA, 'patient', '/visits/' + visitAId)
  expect(called2.visit.visitState).toBe('CALLED')
  expect(called2.receipts).toHaveLength(1)

  // 7) Doctor skips A (过号) -> A returns to WAITING at tail (behind B!), skippedCount=1, no new charge
  await button(docPage.locator('.consultation'), '过号').click()
  await docPage.locator('.el-message-box .el-button--primary').click()
  await expect(panelA).toHaveAttribute('data-arrival-stage', 'REQUEUED', { timeout: 15_000 })
  await expect(panelA).toContainText('无需重新挂号')
  await shot(patA, 'arrival-requeued-real')

  const afterSkipA = await apiOk(patA, 'patient', '/visits/' + visitAId)
  const afterSkipB = await apiOk(patB, 'patient', '/visits/' + visitBId)
  expect(afterSkipA.visit.visitState).toBe('WAITING')
  expect(afterSkipA.visit.skippedCount).toBe(1)
  expect(afterSkipA.visit.queueRank).toBeGreaterThan(afterSkipB.visit.queueRank)
  expect(afterSkipA.visit.ahead).toBe(baseAhead + 1)
  expect(afterSkipB.visit.ahead).toBe(baseAhead)
  expect(afterSkipA.receipts).toHaveLength(1)
  expect((await apiOk(patA, 'patient', '/board')).visits).toHaveLength(1)

  // 8) Doctor starts B -> A's ahead drops to baseAhead
  await selectInClinic(docPage, infoB.name)
  await button(docPage.locator('.consultation'), '开始接诊').click()
  const detail = docPage.locator('.encounter')
  await expect(detail).toBeVisible({ timeout: 10_000 })
  await detail.locator('.el-drawer__close-btn').click()
  await expect(detail).toHaveCount(0)
  await expect
    .poll(async () => (await apiOk(patA, 'patient', '/visits/' + visitAId)).visit.ahead)
    .toBe(baseAhead)

  // 9) Doctor calls A again -> old requeue prompt disappears immediately
  await docPage.getByRole('button', { name: /^候诊/ }).click()
  await selectInClinic(docPage, infoA.name)
  await button(docPage.locator('.consultation'), '叫号').click()
  await expect(panelA).toHaveAttribute('data-arrival-stage', 'CALLED', { timeout: 15_000 })
  await expect(panelA).not.toContainText('过号已重排')
  await expect(panelA).toContainText(chosenDoc.room)

  // 10) R001 can find both A and B in Queue UI and verify single registration charge each
  await regPage.getByRole('link', { name: '门诊队列' }).click()
  await regPage.getByRole('searchbox', { name: '搜索当日患者' }).fill(infoA.name)
  await expect(regPage.locator('tbody tr')).toHaveCount(1)
  await expect(regPage.locator('tbody tr').first()).toContainText('已叫号')
  const finalA = await apiOk(patA, 'patient', '/visits/' + visitAId)
  const finalB = await apiOk(patB, 'patient', '/visits/' + visitBId)
  expect(finalA.receipts).toHaveLength(1)
  expect(finalB.receipts).toHaveLength(1)

  // Clean up CALLED visit A so this test does not block subsequent tests on the same doctor
  await cancelVisitIfActive(patA, visitAId, finalA.visit.bookingRevision)
  await Promise.all([patB, regPage, docPage].map((p) => p.close()))
  expect(errors).toEqual([])
})

test('真实接口边界 · 家人双卡隔离、撤权、断网恢复、连续双击报到与停诊后旧确认框拒绝', async ({
  context,
  page: owner,
}) => {
  test.setTimeout(120_000)
  const errors = []
  owner.on('pageerror', (e) => errors.push(e.message))
  await owner.setViewportSize({ width: 390, height: 844 })

  const tag = String(Date.now()).slice(-5)
  const memberPage = await context.newPage()
  const member = await registerSamplePatient(memberPage, {
    name: `边界家人${tag}`,
    gender: '男',
    age: 63,
    password: `R8-Mem-${tag}`,
  })
  const own = await registerSamplePatient(owner, {
    name: `边界本人${tag}`,
    gender: '女',
    age: 31,
    password: `R8-Own-${tag}`,
  })
  const invite = await apiOk(memberPage, 'patient', '/account/invite', { method: 'POST', body: {} })
  await apiOk(owner, 'patient', '/account/link', { method: 'POST', body: { code: invite } })

  const mgrPage = await context.newPage()
  await loginViaUI(mgrPage, '/admin', 'M001', 'Demo-2026-M001')

  const oBoard = await apiOk(owner, 'patient', '/board')
  const today = oBoard.today
  const week = await apiOk(owner, 'patient', '/appointments/week')
  const todayPlan = week.find((d) => d.day === today)
  const openDocs = todayPlan.doctors.filter(
    (d) => !d.suspended && d.slots.some((s) => s.code === 'WALK_IN' && s.remaining >= 2),
  )
  expect(openDocs.length).toBeGreaterThanOrEqual(2)
  const doc1 = openDocs[0]
  const doc2 = openDocs[1]
  const payWalkIn = async (p, profile, doc) => {
    const opened = await apiOk(p, 'patient', '/payments', {
      method: 'POST',
      body: {
        requestKey: makeRequestKey('r8w'),
        channel: 'WECHAT',
        registration: {
          doctorId: doc.id,
          day: today,
          slot: 'WALK_IN',
          realName: profile.name,
          age: profile.card === own.card ? 31 : 63,
          gender: profile.card === own.card ? '女' : '男',
          cardId: profile.card,
          expectedFee: doc.fee,
          expectedDoctor: doc.name,
          expectedDepartment: doc.department,
        },
      },
    })
    const done = await apiOk(p, 'patient', `/payments/${opened.trade.tradeNo}/simulate`, {
      method: 'POST',
      body: { result: 'SUCCESS' },
    })
    return done.trade.registerId
  }

  let ownVisit1 = 0
  let ownVisit2 = 0
  let memVisit = 0
  let suspended = false
  let suspCheckVisit = 0

  try {
    // Same-day TWO visits on owner (different doctors)
    ownVisit1 = await payWalkIn(owner, own, doc1)
    ownVisit2 = await payWalkIn(owner, own, doc2)
    memVisit = await payWalkIn(memberPage, member, doc1)

    await owner.reload({ waitUntil: 'domcontentloaded' })
    await expect(owner.locator('.visit-card')).toHaveCount(2)
    const c1 = owner.locator('.visit-card').filter({ hasText: doc1.name }).first()
    const c2 = owner.locator('.visit-card').filter({ hasText: doc2.name }).first()

    // Offline disables check-in & shows stale notice; online restores it
    await context.setOffline(true)
    try {
      await expect(c1.locator('[data-testid="arrival-stale"]')).toBeVisible()
      await expect(button(c1, '我已到院，报到')).toBeDisabled()
      await expect(button(c2, '我已到院，报到')).toBeDisabled()
    } finally {
      await context.setOffline(false)
    }
    await expect(button(c1, '我已到院，报到')).toBeEnabled()
    await expect(c1.locator('[data-testid="arrival-stale"]')).toHaveCount(0)

    // Double-click check-in triggers only one dialog and one check-in
    await button(c1, '我已到院，报到').dblclick()
    await expect(owner.locator('.el-message-box')).toHaveCount(1)
    await owner.locator('.el-message-box .el-button--primary').click()
    await expect(c1.locator('.arrival-panel')).toHaveAttribute('data-arrival-stage', 'WAITING')
    // Second card (same day, different doctor) remains OPEN and independent!
    await expect(c2.locator('.arrival-panel')).toHaveAttribute('data-arrival-stage', 'OPEN')

    // Switch to family member -> only member's visit shown; owner's cards NOT leaked
    await owner.getByRole('navigation').getByRole('link', { name: '我的' }).click()
    await button(owner, '切换就诊人').click()
    await expect(owner.locator('.care-proxy')).toHaveText('家人代办')
    await owner.getByRole('navigation').getByRole('link', { name: '首页' }).click()
    await expect(owner.locator('.visit-card')).toHaveCount(1)
    await expect(owner.locator('.visit-card')).toContainText(member.name)
    await expect(owner.locator('.visit-card')).not.toContainText(own.name)

    // Revoke authorization -> reload bounces to login, zero arrival panels remain
    await apiOk(memberPage, 'patient', `/account/family/${own.card}?trustee=true`, {
      method: 'DELETE',
      body: {},
    })
    await owner.reload({ waitUntil: 'domcontentloaded' })
    await expect(owner.locator('input[autocomplete=username]')).toBeVisible()
    await expect(owner.locator('.arrival-panel')).toHaveCount(0)

    // Stale confirm box after temporary suspension: open confirm while OPEN, then M001 suspends, click confirm -> 409 rejected!
    suspCheckVisit = await payWalkIn(memberPage, member, doc2)
    await memberPage.reload({ waitUntil: 'domcontentloaded' })
    const sCard = memberPage.locator('.visit-card').filter({ hasText: doc2.name }).first()
    await button(sCard, '我已到院，报到').click()
    await expect(memberPage.locator('.el-message-box')).toBeVisible()

    const rowBefore = (await apiOk(mgrPage, 'admin', '/doctors?day=' + today)).find((d) => d.id === doc2.id)
    await apiOk(mgrPage, 'admin', '/appointments/closure', {
      method: 'PUT',
      body: {
        day: today,
        doctorId: doc2.id,
        suspended: true,
        substituteId: null,
        reason: '第八轮旧确认框竞态验证',
        revision: rowBefore.closureRevision || 0,
      },
    })
    suspended = true

    await memberPage.locator('.el-message-box .el-button--primary').click()
    await expect(memberPage.locator('.el-message--error')).toContainText('停诊')
    const afterSusp = await apiOk(memberPage, 'patient', '/visits/' + suspCheckVisit)
    expect(afterSusp.visit.visitState).toBe('BOOKED')
    expect(afterSusp.visit.arrivalStatus).toBe('SUSPENDED')
    await expect(sCard.locator('.arrival-panel')).toHaveAttribute('data-arrival-stage', 'SUSPENDED')
    await expect(button(sCard, '我已到院，报到')).toHaveCount(0)
    await expect(button(sCard, '选择替诊或改期')).toBeVisible()

    expect(errors).toEqual([])
  } finally {
    if (suspended) {
      const cur = (await apiOk(mgrPage, 'admin', '/doctors?day=' + today)).find((d) => d.id === doc2.id)
      if (cur?.temporaryClosure) {
        await apiOk(mgrPage, 'admin', '/appointments/closure', {
          method: 'PUT',
          body: {
            day: today,
            doctorId: doc2.id,
            suspended: false,
            substituteId: null,
            reason: '恢复出诊',
            revision: cur.closureRevision || 0,
          },
        })
      }
    }
    const clean = async (p, id) => {
      if (!id) return
      const res = await apiCall(p, 'patient', `/visits/${id}`)
      if (res.status === 200) await cancelVisitIfActive(p, id, res.data.visit.bookingRevision)
    }
    await clean(memberPage, memVisit)
    await clean(memberPage, suspCheckVisit)
    if (ownVisit1 || ownVisit2) {
      // The proxy tab has been revoked. Log in with the owner's own credential for cleanup.
      const original = await context.newPage()
      await loginViaUI(original, '/patient', own.card, `R8-Own-${tag}`)
      await clean(original, ownVisit1)
      await clean(original, ownVisit2)
      await original.close()
    }
    await mgrPage.close()
    await memberPage.close()
  }
})

test.describe('模拟状态 · 早到/迟到/无诊室叫号/未知人数与四视口脱敏截图（intercept /api/board）', () => {
  test('补足不可在当前时钟复现的状态，并检查 320 大字 / 390 夜间 / 430 标准 / 320 短视口', async ({ page }) => {
    const tag = String(Date.now()).slice(-5)
    await registerSamplePatient(page, { name: `模拟提示${tag}`, password: `R8-Mock-${tag}` })
    const realBoard = await apiOk(page, 'patient', '/board')
    const today = realBoard.today
    const doc = realBoard.doctors[0]
    const makeV = (id, overrides) => ({
      id,
      patientId: realBoard.profile.id,
      doctorId: doc.id,
      realName: '模拟患者',
      gender: '女',
      age: 30,
      queueNo: id - 8000,
      visitDay: today,
      slotCode: '14:00',
      checkedInAt: null,
      ahead: null,
      queueRank: id - 8000,
      skippedCount: 0,
      registrationFee: doc.fee,
      bookingRevision: 1,
      channelName: 'PATIENT',
      substituteId: null,
      arrivalStatus: 'EARLY',
      visitState: 'BOOKED',
      arrivedAt: `${today}T08:00:00`,
      calledAt: null,
      startedAt: null,
      endedAt: null,
      updatedAt: `${today}T08:00:00`,
      ...overrides,
    })

    const mockVisits = [
      makeV(8001, { visitState: 'CALLED', arrivalStatus: null, doctorId: 9999, calledAt: `${today}T09:00:00` }),
      makeV(8002, { visitState: 'WAITING', arrivalStatus: null, ahead: null }),
      makeV(8003, { visitState: 'BOOKED', arrivalStatus: 'EARLY', slotCode: '16:00' }),
      makeV(8004, { visitState: 'BOOKED', arrivalStatus: 'LATE', slotCode: '08:00' }),
      makeV(8005, { visitState: 'NO_SHOW', arrivalStatus: null }),
      makeV(8006, { visitState: 'EXPIRED', arrivalStatus: null }),
    ]

    await page.route('**/api/board**', async (route) => {
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ list: { ...realBoard, visits: mockVisits, orders: [] }, totalCount: 1, msg: '', status: 200 }),
      })
    })

    await page.setViewportSize({ width: 390, height: 844 })
    await page.reload({ waitUntil: 'domcontentloaded' })
    const panels = page.locator('.arrival-panel')
    await expect(panels).toHaveCount(6)
    await expect(page.locator('[data-arrival-stage="CALLED"]')).not.toContainText('undefined')
    await expect(page.locator('[data-arrival-stage="CALLED"]')).toContainText('现场大屏')
    await expect(page.locator('[data-arrival-stage="WAITING"]')).toContainText('前方人数待更新')
    await expect(page.locator('[data-arrival-stage="EARLY"]')).toContainText('15:30–17:00')
    await expect(page.locator('[data-arrival-stage="LATE"]')).toContainText('一楼挂号窗口')
    await expect(page.locator('[data-arrival-stage="NO_SHOW"]')).toContainText('预约未报到')
    await expect(page.locator('[data-arrival-stage="EXPIRED"]')).toContainText('已报到')

    // 320x667 large text
    await page.setViewportSize({ width: 320, height: 667 })
    await button(page, '大字模式').click()
    await expect(page.locator('html')).toHaveClass(/care-large/)
    await assertFits(page, '320×667 大字')
    await assertTouchTargets(page, '320×667 大字')
    await page.locator('[data-arrival-stage="CALLED"]').evaluate((el) => el.scrollIntoView({ block: 'start', behavior: 'instant' }))
    await shot(page, 'arrival-320-large')
    await button(page, '大字模式').click()

    // 390x844 night mode
    await page.setViewportSize({ width: 390, height: 844 })
    await page.evaluate(() => document.documentElement.classList.add('dr-night'))
    const nightBg = await page.locator('[data-arrival-stage="CALLED"]').evaluate((el) => getComputedStyle(el).backgroundColor)
    expect(nightBg, '夜间模式下紧急卡片不应保持浅底').not.toBe('rgb(255, 241, 220)')
    await assertFits(page, '390×844 夜间')
    await assertTouchTargets(page, '390×844 夜间')
    await page.locator('[data-arrival-stage="CALLED"]').evaluate((el) => el.scrollIntoView({ block: 'start', behavior: 'instant' }))
    await shot(page, 'arrival-390-night')
    await page.evaluate(() => document.documentElement.classList.remove('dr-night'))

    // 430x932 standard
    await page.setViewportSize({ width: 430, height: 932 })
    await assertFits(page, '430×932 标准')
    await assertTouchTargets(page, '430×932 标准')
    await page.locator('[data-arrival-stage="EARLY"]').evaluate((el) => el.scrollIntoView({ block: 'center', behavior: 'instant' }))
    await shot(page, 'arrival-430-standard')

    // 320x345 short viewport
    await page.setViewportSize({ width: 320, height: 345 })
    await assertFits(page, '320×345 短视口')
    await assertTouchTargets(page, '320×345 短视口')
    await page.locator('[data-arrival-stage="LATE"]').evaluate((el) => el.scrollIntoView({ block: 'center', behavior: 'instant' }))
    await shot(page, 'arrival-320x345-short')
  })
})
