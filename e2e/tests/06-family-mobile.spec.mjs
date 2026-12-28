import { resolve } from 'node:path'
const capture = async (page, name) => {
  if (!process.env.HIS_SHOT_DIR) return
  await page.screenshot({ path: resolve(process.env.HIS_SHOT_DIR, name+'.png'), animations: 'disabled' })
}
import { test, expect } from '@playwright/test'
import { apiOk, registerSamplePatient } from './helpers.mjs'
const button = (page, name) => page.getByRole('button', { name, exact: typeof name === 'string' })
async function fits(page) {
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth - innerWidth))
    .toBeLessThanOrEqual(0)
  for (const selector of [
    '.booking-dialog',
    '.book-scroll',
    '.book-week',
    '.cashier .el-dialog__body',
    '.patient-detail .tabs',
    '.patient-detail .el-drawer__body',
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
function reportErrors(page) {
  const errors = []
  page.on('pageerror', (e) => errors.push(e.message))
  return errors
}
test('320 大字下为家人挂号、手动失败重试、刷新收银台、改约、查明细及撤销', async ({ context, page }) => {
  const member = await context.newPage()
  const errors = reportErrors(page)
  await page.setViewportSize({ width: 320, height: 667 })
  const patient = await registerSamplePatient(member, { name: '模拟小林', password: 'Demo-test-Member-92' })
  const proxy = await registerSamplePatient(page, { name: '模拟小江', password: 'Demo-test-Owner-91' })
  const invite = await apiOk(member, 'patient', '/account/invite', { method: 'POST', body: {} })
  await apiOk(page, 'patient', '/account/link', { method: 'POST', body: { code: invite } })
  await page.getByRole('navigation').getByRole('link', { name: '我的' }).click()
  await button(page, '切换就诊人').click()
  await expect(page.locator('.care-proxy')).toHaveText('家人代办')
  await expect(page.locator('.acting')).toHaveText('代办中')
  await button(page, '大字模式').click()

  const book = page.locator('.booking-dialog')
  await button(page, '预约挂号').click()
  const week = await apiOk(page, 'patient', '/appointments/week')
  const day = week.findIndex((d, i) => i > 0 && d.doctors.some((dr) =>
    dr.id === 1 && !dr.suspended && dr.remaining >= 2 && dr.slots.filter((s) => s.remaining > 0 && !s.elapsed && s.code !== 'WALK_IN').length >= 2))
  expect(day).toBeGreaterThan(0)
  await book.locator('.book-week button').nth(day).click()
  await book.locator('.book-doctor').filter({ hasText: '陈嘉宁' }).click()
  await expect(book.locator('select')).toHaveValue(String(patient.card))
  await book.locator('.book-slots button:enabled:not(.wait-slot)').first().click()
  const clock = await book.locator('.book-slots button[aria-pressed=true] b').innerText()
  await expect(book.locator('.book-family')).toHaveText('家人代办')

  await button(book, /去缴费/).click()
  const cashier = page.locator('.cashier')
  const payee = cashier.locator('.pay-person')
  const verifyWho = async () => {
    await expect(payee).toContainText(patient.name)
    await expect(payee).toContainText('卡号 ' + patient.card)
    await expect(payee).toContainText('家人代办')
    await expect(payee).not.toContainText(proxy.name)
  }
  await verifyWho()

  await button(cashier, '创建支付单').click()
  await expect(cashier.locator('.pay-countdown')).toBeVisible()
  await verifyWho()
  await expect(payee).toContainText(clock)
  await fits(page)

  await capture(page,'320-check')
  const boxes = await cashier
    .locator('.el-dialog__footer button')
    .evaluateAll((es) => es.map((e) => e.getBoundingClientRect().toJSON()))
  expect(boxes).toHaveLength(3)
  expect(boxes[0].y).toBeCloseTo(boxes[1].y, 0)
  expect(boxes[2].width).toBeGreaterThan(boxes[0].width * 2)
  expect(boxes[2].bottom).toBeLessThanOrEqual(667)
  await button(cashier, '模拟失败').click()
  await expect(cashier.locator('.no-charge')).toContainText('未占号')

  await button(cashier, '重新支付').click()
  await button(cashier, '创建支付单').click()
  await expect(cashier.locator('.pay-countdown')).toBeVisible()
  await page.reload()
  await expect(cashier.locator('.pay-countdown')).toBeVisible()
  await verifyWho()
  await expect(payee).toContainText(clock)
  await button(cashier, '大字模式').click()
  await expect(page.locator('html')).not.toHaveClass(/care-large/)
  await button(cashier, '大字模式').click()
  await button(cashier, '模拟付款成功').click()
  await expect(cashier.locator('.ticket-box')).toContainText(patient.name)

  await button(cashier, '完成').click()
  await expect(page.locator('.tag.BOOKED')).toBeVisible()

  await fits(page)
  await capture(page,'320-home')
  const startBooking = button(page, '预约挂号')
  const barTop = (await page.getByRole('navigation').boundingBox()).y
  const cta = await startBooking.boundingBox()
  expect(cta.y + cta.height, '主按钮应在底部导航上方').toBeLessThanOrEqual(barTop + 1)
  const [download] = await Promise.all([page.waitForEvent('download'), button(page, /添加日历/).click()])
  const ics = await (await import('node:fs/promises')).readFile(await download.path(), 'utf8')
  expect(download.suggestedFilename()).toMatch(/^门诊预约-.*\.ics$/)
  expect(ics).toContain('TRIGGER:-PT30M')
  expect(ics).toContain('CLASS:PRIVATE')
  expect(ics).not.toMatch(/模拟小|陈嘉宁|呼吸内科|就诊卡|MZ00|https?:\/\//)
  const visit = (await apiOk(member, 'patient', '/board')).visits[0]
  const date = new Date(visit.visitDay + 'T' + visit.slotCode + ':00+08:00')
  expect(ics).toContain('DTSTART:' + date.toISOString().slice(0, 19).replace(/[-:]/g, '') + 'Z')
  await button(page, '改约时间').click()
  await expect(book.locator('.current-slot')).toHaveCount(1)
  await expect(book.locator('.current-slot')).toBeDisabled()
  await expect(book.locator('.current-slot')).toContainText('原预约')
  await expect(book.locator('.current-slot')).toContainText(clock)
  await expect(book.locator('.move-note')).toContainText('请选其他时段')
  await expect(button(book, '确认改约')).toBeDisabled()
  await capture(page,'320-move')

  await book.locator('.book-slots button:enabled:not(.wait-slot)').first().click()
  const target = await book.locator('.book-slots button[aria-pressed=true] b').innerText()
  expect(target).not.toBe(clock)
  await button(book, '确认改约').click()
  await page.locator('.el-message-box .el-button--primary').click()
  await expect(page.locator('.visit-card')).toContainText(target)
  await button(page, '就诊详情').click()
  const detail = page.locator('.patient-detail')
  await expect(detail.locator('.tabs button:visible')).toHaveCount(4)
  await button(detail, '费用明细').click()
  await fits(page)

  await button(detail, '大字模式').click()
  await expect(page.locator('html')).not.toHaveClass(/care-large/)
  await detail.locator('.el-drawer__close-btn').click()
  await button(page, '退号').click()
  await button(page, '确认退号').click()
  await expect(page.locator('.tag.CANCELLED')).toBeVisible()
  const rows = await apiOk(member, 'patient', '/board')
  expect(rows.visits.length).toBe(1)
  const info = await apiOk(member, 'patient', '/visits/' + rows.visits[0].id)
  expect(info.receipts).toHaveLength(2)
  expect(info.receipts.reduce((n, r) => n + r.amount, 0)).toBe(0)
  await apiOk(member, 'patient', '/account/family/' + proxy.card + '?trustee=true', {
    method: 'DELETE',
    body: {},
  })
  await page.reload()
  await expect(page.locator('input[autocomplete=username]')).toBeVisible()
  await expect(page.locator('.care-app')).toHaveCount(0)
  expect(errors).toEqual([])
})
