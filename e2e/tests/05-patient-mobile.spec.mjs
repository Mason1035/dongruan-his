import { resolve } from 'node:path'
const capture = async (page, name) => {
  if (!process.env.HIS_SHOT_DIR) return
  await page.screenshot({ path: resolve(process.env.HIS_SHOT_DIR, name+'.png'), animations: 'disabled' })
}
import { test, expect } from '@playwright/test'
import { apiOk, loginViaUI } from './helpers.mjs'
const sizes = [
  [320, 667],
  [360, 800],
  [390, 844],
  [430, 932],
]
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
for (const [width, height] of sizes) {
  test('访客查号、切换字号、组合搜索及刷新后保留分时选择 ' + width, async ({ page }) => {
    const errors = reportErrors(page)
    await page.setViewportSize({ width, height })
    await page.goto('/patient')
    await button(page, /先看号源/).click()
    const modal = page.locator('.booking-dialog')
    const departments = modal.locator('.book-depts button')
    const dates = modal.locator('.book-week button')
    await expect(dates).toHaveCount(7)
    await expect(departments.first()).toHaveText('全部科室')

    if (width === 390) await capture(page,'390-standard')
    const targets = await dates.evaluateAll((es) =>
      es.map((e) => Math.round(e.getBoundingClientRect().width)),
    )
    expect(Math.min(...targets)).toBeGreaterThanOrEqual(44)
    await button(modal, '大字模式').click()
    await expect(page.locator('html')).toHaveClass(/care-large/)
    const wraps = await departments.evaluateAll((es) =>
      es
        .filter((e) => {
          const range = document.createRange()
          range.selectNodeContents(e)
          return range.getClientRects().length > 1
        })
        .map((e) => e.innerText),
    )

    expect(wraps).toEqual([])
    await fits(page)
    const query = modal.getByRole('searchbox')
    await query.fill('心内')
    await expect(modal.locator('.book-doctor').first()).toContainText('心血管内科')
    await query.fill('呼吸科 陈')
    await expect(modal.locator('.book-doctor')).toHaveCount(1)
    await expect(modal.locator('.book-doctor')).toContainText('陈嘉宁')
    await dates.nth(1).click()
    const quick = modal.locator('.first-slot')
    await expect(quick).toContainText('从所选日期起')
    await quick.click()
    const time = await modal.locator('.book-slots [aria-pressed=true] b').innerText()
    const selected = await modal.locator('.book-confirm small').innerText()
    await expect(modal.locator('.book-selected')).toContainText('陈嘉宁')
    await expect(modal.locator('.book-name')).toHaveText('陈嘉宁')
    expect(
      await modal
        .locator('.book-name')
        .evaluate((el) => el.offsetHeight / parseFloat(getComputedStyle(el).lineHeight)),
    ).toBeLessThan(1.1)

    await fits(page)
    await page.reload()
    await expect(modal.locator('.book-confirm b')).toHaveText(time)
    await expect(modal.locator('.book-confirm small')).toHaveText(selected, { useInnerText: true })
    await expect(button(modal, '大字模式')).toHaveAttribute('aria-pressed', 'true')
    await button(modal, '登录后预约').click()
    await expect(page.locator('.selection-hint')).toContainText(time)
    await page.reload()
    await expect(page.locator('.selection-hint')).toContainText(time)
    await expect(page.locator('.selection-hint')).toContainText('陈嘉宁')
    await button(page, '取消选择').click()
    await page.reload()
    await expect(button(page, /先看号源/)).toBeVisible()
    await expect(page.locator('.selection-hint')).toHaveCount(0)
    expect(errors).toEqual([])
  })
}
test('低配额显示未安排号源，停诊优先同医生下一日分时号', async ({ page, context }) => {
  const admin = await context.newPage()
  await loginViaUI(admin, '/admin', 'M001', 'Demo-2026-M001')
  const week = await apiOk(admin, 'admin', '/appointments/week')
  const [a, b, c] = week.slice(3, 6)
  const rows = await Promise.all(
    [a, b, c].map(async (plan) =>
      (await apiOk(admin, 'admin', '/doctors?day=' + plan.day)).find((d) => d.id === 7),
    ),
  )
  expect(rows[1].booked).toBe(0)
  const set = (i, quota) =>
    apiOk(admin, 'admin', '/schedule', { method: 'PUT', body: { day: week[i + 3].day, id: 7, quota } })
  try {
    await set(0, 4)
    await set(1, 0)
    await set(2, 16)
    await page.setViewportSize({ width: 390, height: 844 })
    await page.goto('/patient')
    await button(page, /先看号源/).click()
    const dates = page.locator('.book-week button')
    await dates.nth(3).click()
    await page.locator('.book-doctor').filter({ hasText: '徐亦安' }).click()
    await expect(page.locator('.book-slots button')).toHaveCount(4)
    await expect(page.locator('.no-offer')).toContainText('未安排分时号')

    await dates.nth(4).click()
    await expect(page.locator('.book-empty')).toContainText('停诊')
    await button(page, /查看 徐亦安/).click()
    await expect(dates.nth(5)).toHaveAttribute('aria-pressed', 'true')
  } finally {
    for (const [i, row] of rows.entries()) await set(i, row.quota)
  }
})
