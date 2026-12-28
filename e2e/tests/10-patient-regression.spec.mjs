import { test, expect } from '@playwright/test'
import { mkdirSync } from 'node:fs'
import { resolve } from 'node:path'
import { apiOk, cancelVisitIfActive, registerSamplePatient } from './helpers.mjs'

const button = (scope, name) =>
  scope.getByRole('button', { name, exact: typeof name === 'string' })

const SHOT_DIR = process.env.HIS_SHOT_DIR || resolve('test-results/r4-shots')

async function captureFailure(page, fileName) {
  mkdirSync(SHOT_DIR, { recursive: true })
  await page.screenshot({ path: resolve(SHOT_DIR, fileName), fullPage: false })
}

async function setLargeMode(page, scope, desired) {
  const toggle = button(scope, '大字模式')
  await expect(toggle).toBeVisible()
  const pressed = (await toggle.getAttribute('aria-pressed')) === 'true'
  if (pressed !== desired) await toggle.click()
  if (desired) {
    await expect(page.locator('html')).toHaveClass(/care-large/)
  } else {
    await expect(page.locator('html')).not.toHaveClass(/care-large/)
  }
}

async function checkNoHorizontalOverflow(page) {
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth - innerWidth))
    .toBeLessThanOrEqual(0)
  for (const selector of [
    '.booking-dialog',
    '.book-scroll',
    '.book-week',
    '.cashier .el-dialog__body',
  ]) {
    const extra = await page
      .locator(selector)
      .evaluateAll((es) => es.map((e) => e.scrollWidth - e.clientWidth))
    expect(
      extra.filter((n) => n > 2),
      selector + ' 横向溢出',
    ).toEqual([])
  }
}

function trackPageErrors(page) {
  const errors = []
  page.on('pageerror', (e) => errors.push(e.message))
  return errors
}

/**
 * 动态选取未来日期索引（i >= 1，避开 today 和本机午夜跨日），
 * 确保指定医生在该日均未停诊且有可用分时号。
 */
async function findOpenFutureDayIndex(page, doctorIds = [1]) {
  const week = await apiOk(page, 'patient', '/appointments/week')
  const index = week.findIndex((plan, i) => {
    if (i < 1) return false
    return doctorIds.every((id) => {
      const d = plan.doctors.find((item) => item.id === id)
      return (
        !!d &&
        !d.suspended &&
        d.slots.some((s) => s.code !== 'WALK_IN' && !s.elapsed && s.remaining > 0)
      )
    })
  })
  expect(index, `未来 7 天内未找到医生 [${doctorIds.join(',')}] 同时可约的分时日期`).toBeGreaterThanOrEqual(
    1,
  )
  return index
}

/**
 * 第一项必测：320×345 短视口模拟软键盘弹出后，输入「呼吸科 陈」，
 * 第一次单次点击陈嘉宁即可直接进入时段页（2/2）。
 * 同时覆盖 320×345 与 390×345 的标准字与大字模式。
 */
test('320×345 短视口输入「呼吸科 陈」后首次点击陈嘉宁进入时段页（含 390 标准与大字）', async ({
  page,
}) => {
  const errors = trackPageErrors(page)
  const cases = [
    { width: 320, height: 345, large: false, label: '320x345-std' },
    { width: 320, height: 345, large: true, label: '320x345-large' },
    { width: 390, height: 345, large: false, label: '390x345-std' },
    { width: 390, height: 345, large: true, label: '390x345-large' },
  ]

  for (const c of cases) {
    await test.step(c.label, async () => {
      await page.setViewportSize({ width: c.width, height: c.height })
      await page.goto('/patient', { waitUntil: 'domcontentloaded' })
      await button(page, /先看号源/).click()
      const dialog = page.locator('.booking-dialog')
      await expect(dialog).toBeVisible()
      await setLargeMode(page, dialog, c.large)

      // 动态选未来出诊日（避开本机午夜跨日及周二轮休）
      const openDayIndex = await findOpenFutureDayIndex(page, [1])
      const dates = dialog.locator('.book-week button')
      await expect(dates).toHaveCount(7)
      await dates.nth(openDayIndex).click()

      // 聚焦搜索框触发 patientViewport.ts 短视口 keyboard-open 状态
      const query = dialog.locator('.book-search input')
      await query.click()
      await query.fill('呼吸科 陈')
      await expect(page.locator('html')).toHaveClass(/keyboard-open/)

      const card = dialog.locator('.book-doctor').filter({ hasText: '陈嘉宁' })
      await expect(card).toHaveCount(1)

      try {
        // 严格单次点击，不允许重试或二次点击
        await card.click({ clickCount: 1, timeout: 5000 })
        await expect(dialog.locator('.book-times')).toBeVisible({ timeout: 5000 })
        await expect(dialog.locator('.book-selected')).toContainText('陈嘉宁')
        await expect(dialog.locator('.book-step')).toContainText('2/2')
      } catch (err) {
        await captureFailure(page, `fail-first-click-${c.label}.png`)
        throw err
      }
      await checkNoHorizontalOverflow(page)
    })
  }
  expect(errors).toEqual([])
})

/**
 * 访客两步浏览器返回（usePatientBack）：
 * 2/2 时段页 -> 第 1 次返回回 1/2 医生列表 -> 第 2 次返回关闭弹窗且停留 /patient。
 */
test('访客两步浏览器返回（320 / 390 标准字与大字）', async ({ page }) => {
  const errors = trackPageErrors(page)
  const cases = [
    { width: 320, height: 667, large: false, label: '320-std' },
    { width: 320, height: 667, large: true, label: '320-large' },
    { width: 390, height: 844, large: false, label: '390-std' },
    { width: 390, height: 844, large: true, label: '390-large' },
  ]

  for (const c of cases) {
    await test.step(c.label, async () => {
      await page.setViewportSize({ width: c.width, height: c.height })
      await page.goto('/patient', { waitUntil: 'domcontentloaded' })
      await button(page, /先看号源/).click()
      const dialog = page.locator('.booking-dialog')
      await expect(dialog).toBeVisible()
      await setLargeMode(page, dialog, c.large)

      const openDayIndex = await findOpenFutureDayIndex(page, [1])
      await dialog.locator('.book-week button').nth(openDayIndex).click()
      await dialog.locator('.book-doctor').filter({ hasText: '陈嘉宁' }).click()
      await expect(dialog.locator('.book-times')).toBeVisible()
      await expect(dialog.locator('.book-step')).toContainText('2/2')
      await checkNoHorizontalOverflow(page)

      // 第 1 次浏览器返回：退回医生列表（1/2）
      await page.goBack()
      try {
        await expect(dialog).toBeVisible()
        await expect(dialog.locator('.book-search input')).toBeVisible()
        await expect(dialog.locator('.book-step')).toContainText('1/2')
        expect(new URL(page.url()).pathname).toBe('/patient')
      } catch (err) {
        await captureFailure(page, `fail-guest-back-step1-${c.label}.png`)
        throw err
      }

      // 第 2 次浏览器返回：关闭弹窗，仍在 /patient
      await page.goBack()
      try {
        await expect(dialog).toHaveCount(0)
        expect(new URL(page.url()).pathname).toBe('/patient')
        await expect(button(page, /先看号源/)).toBeVisible()
      } catch (err) {
        await captureFailure(page, `fail-guest-back-step2-${c.label}.png`)
        throw err
      }
    })
  }
  expect(errors).toEqual([])
})

/**
 * 已登录收银返回保留选择 + 已创建支付单的误退保护（320 / 390 标准字与大字）。
 */
test('已登录收银返回保留选择与 PENDING 支付单误退保护（320 / 390 标准与大字）', async ({
  page,
}) => {
  const errors = trackPageErrors(page)
  const suffix = String(Date.now()).slice(-5)
  await registerSamplePatient(page, {
    name: `回归甲${suffix}`,
    gender: '女',
    age: 27,
    password: `R4-Reg-A-${suffix}`,
  })

  const cases = [
    { width: 320, height: 667, large: false, label: '320-std' },
    { width: 320, height: 667, large: true, label: '320-large' },
    { width: 390, height: 844, large: false, label: '390-std' },
    { width: 390, height: 844, large: true, label: '390-large' },
  ]

  for (const c of cases) {
    await test.step(c.label, async () => {
      await page.setViewportSize({ width: c.width, height: c.height })
      await setLargeMode(page, page, c.large)
      await button(page, '预约挂号').click()
      const dialog = page.locator('.booking-dialog')
      await expect(dialog).toBeVisible()
      const openDayIndex = await findOpenFutureDayIndex(page, [1])
      await dialog.locator('.book-week button').nth(openDayIndex).click()
      await dialog.locator('.book-doctor').filter({ hasText: '陈嘉宁' }).click()
      await expect(dialog.locator('.book-times')).toBeVisible()

      const firstFree = dialog.locator('.book-slots button:enabled:not(.wait-slot)').first()
      await firstFree.click()
      const chosenClock = await dialog.locator('.book-slots button[aria-pressed="true"] b').innerText()
      await button(dialog, /去缴费/).click()

      // 尚未创建支付单：浏览器返回应关闭收银台并完整保留医生与时段选择
      const cashier = page.locator('.cashier')
      await expect(cashier).toBeVisible()
      await checkNoHorizontalOverflow(page)
      await page.goBack()

      try {
        await expect(cashier).toHaveCount(0)
        await expect(dialog).toBeVisible()
        await expect(dialog.locator('.book-selected')).toContainText('陈嘉宁')
        await expect(dialog.locator('.book-slots button[aria-pressed="true"] b')).toHaveText(
          chosenClock,
        )
      } catch (err) {
        await captureFailure(page, `fail-cashier-back-keep-${c.label}.png`)
        throw err
      }

      // 再次进入收银台并创建支付单（PENDING）：浏览器返回必须拦截，提示等待中
      await button(dialog, /去缴费/).click()
      await expect(cashier).toBeVisible()
      await button(cashier, '创建支付单').click()
      await expect(cashier.locator('.pay-countdown')).toBeVisible()
      await checkNoHorizontalOverflow(page)

      await page.goBack()
      try {
        await expect(cashier).toBeVisible()
        await expect(cashier.locator('.pay-countdown')).toBeVisible()
        await expect(cashier.locator('[role="alert"]')).toContainText(
          '支付等待中。请先选择取消支付或确认付款。',
        )
      } catch (err) {
        await captureFailure(page, `fail-pending-back-guard-${c.label}.png`)
        throw err
      }

      // 干净取消支付单并关闭弹窗，避免影响下一组用例
      await button(cashier, '取消支付').click()
      await expect(cashier.locator('.pay-result')).toBeVisible()
      await button(cashier, '返回').click()
      await expect(cashier).toHaveCount(0)
      if (await dialog.isVisible()) {
        await dialog.locator('.el-dialog__headerbtn').click()
        await expect(dialog).toHaveCount(0)
      }
    })
  }
  expect(errors).toEqual([])
})

/**
 * 家人代办与改约补差（徐亦安 ¥18 -> 陈嘉宁 ¥25，补差 ¥7.00）的就诊人核对。
 * 覆盖 320px 与 390px 的标准字与大字模式。
 */
test('家人代办与改约补差就诊人核对（320 / 390 标准字与大字）', async ({ context, page }) => {
  test.setTimeout(120_000)
  const errors = trackPageErrors(page)
  const suffix = String(Date.now()).slice(-5)
  const memberPage = await context.newPage()
  const member = await registerSamplePatient(memberPage, {
    name: `代办林${suffix}`,
    gender: '女',
    age: 24,
    password: `R4-Mem-${suffix}`,
  })
  const owner = await registerSamplePatient(page, {
    name: `主卡江${suffix}`,
    gender: '男',
    age: 35,
    password: `R4-Own-${suffix}`,
  })

  let visitId = 0
  let visitRevision = 0
  try {
    const invite = await apiOk(memberPage, 'patient', '/account/invite', { method: 'POST', body: {} })
    await apiOk(page, 'patient', '/account/link', { method: 'POST', body: { code: invite } })

    await page.setViewportSize({ width: 320, height: 667 })
    await page.getByRole('navigation').getByRole('link', { name: '我的' }).click()
    await button(page, '切换就诊人').click()
    await expect(page.locator('.care-proxy')).toHaveText('家人代办')
    await setLargeMode(page, page, true)

    // 动态选取未来日期（i >= 1，避开本机午夜且确保徐亦安与陈嘉宁同日均有可约分时号）
    const sharedDayIndex = await findOpenFutureDayIndex(page, [1, 7])

    // 先挂徐亦安 ¥18
    const dialog = page.locator('.booking-dialog')
    await button(page, '预约挂号').click()
    await dialog.locator('.book-week button').nth(sharedDayIndex).click()
    await dialog.locator('.book-doctor').filter({ hasText: '徐亦安' }).click()
    await expect(dialog.locator('select')).toHaveValue(String(member.card))
    await expect(dialog.locator('.book-family')).toHaveText('家人代办')
    await dialog.locator('.book-slots button:enabled:not(.wait-slot)').first().click()
    await button(dialog, /去缴费/).click()

    const cashier = page.locator('.cashier')
    const payee = cashier.locator('.pay-person')
    const checkPayee = async () => {
      await expect(payee).toHaveClass(/proxy/)
      await expect(payee).toContainText('家人代办')
      await expect(payee).toContainText(member.name)
      await expect(payee).toContainText('卡号 ' + member.card)
      await expect(payee).not.toContainText(owner.name)
    }
    await checkPayee()
    await checkNoHorizontalOverflow(page)
    await button(cashier, '创建支付单').click()
    await expect(cashier.locator('.pay-countdown')).toBeVisible()
    await checkPayee()
    await button(cashier, '模拟付款成功').click()
    await expect(cashier.locator('.ticket-box')).toContainText(member.name)
    await button(cashier, '完成').click()
    await expect(page.locator('.tag.BOOKED')).toBeVisible()

    const board = await apiOk(memberPage, 'patient', '/board')
    visitId = board.visits[0].id
    visitRevision = board.visits[0].bookingRevision

    // 改约同科陈嘉宁 ¥25 -> 需补差 ¥7.00
    await button(page, '改约时间').click()
    await expect(dialog).toBeVisible()
    await dialog.locator('.exchange-clinic button').filter({ hasText: '陈嘉宁' }).click()
    await expect(dialog.locator('.book-selected')).toContainText('陈嘉宁')
    await dialog.locator('.book-slots button:enabled:not(.wait-slot)').first().click()
    await expect(dialog.locator('.exchange-price')).toContainText('7.00')
    await button(dialog, /去补差/).click()
    await page.locator('.el-message-box .el-button--primary').click()

    await expect(cashier).toBeVisible()
    await expect(cashier.locator('.pay-amount')).toContainText('7.00')
    await expect(cashier.locator('.pay-amount')).toContainText('改约补差')
    // 覆盖 320/390 × 标准/大字 下补差收银台的就诊人核对与排版
    for (const view of [
      { width: 320, height: 667, large: true },
      { width: 320, height: 667, large: false },
      { width: 390, height: 844, large: true },
      { width: 390, height: 844, large: false },
    ]) {
      await page.setViewportSize({ width: view.width, height: view.height })
      await setLargeMode(page, cashier, view.large)
      await checkPayee()
      await checkNoHorizontalOverflow(page)
    }

    // 创建补差支付单后再核对一次就诊人与防误退提示
    await page.setViewportSize({ width: 320, height: 667 })
    await setLargeMode(page, cashier, true)
    await button(cashier, '创建支付单').click()
    await expect(cashier.locator('.pay-countdown')).toBeVisible()
    await checkPayee()
    await checkNoHorizontalOverflow(page)
    await button(cashier, '取消支付').click()
    await expect(cashier.locator('.pay-result')).toContainText('原预约')
    await button(cashier, '返回').click()
    await expect(cashier).toHaveCount(0)

    // 撤销家人授权前确认预约仍属于 member 且未被改变
    const afterBoard = await apiOk(memberPage, 'patient', '/board')
    expect(afterBoard.visits[0].doctorId).toBe(7)
    expect(afterBoard.visits[0].registrationFee).toBe(1800)
    visitRevision = afterBoard.visits[0].bookingRevision
  } catch (err) {
    await captureFailure(page, 'fail-family-exchange-payee.png')
    throw err
  } finally {
    if (visitId) {
      await cancelVisitIfActive(memberPage, visitId, visitRevision)
    }
    await memberPage.close()
  }
  expect(errors).toEqual([])
})
