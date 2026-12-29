import { test, expect } from '@playwright/test'
import { loginViaUI } from './helpers.mjs'

const button = (scope, name) => scope.getByRole('button', { name, exact: true })
const heading = (page) => page.locator('.route-card h2')
const floorTitle = (page) => page.locator('.floor-title')
const directory = (page) => page.locator('.destination-index')

async function checkFit(page) {
  const excess = await page.locator('.wayfinder').evaluate((guide) => {
    const right = guide.getBoundingClientRect().right
    const controls = guide.querySelectorAll('button, input, summary')
    return Math.max(
      document.documentElement.scrollWidth - innerWidth,
      guide.scrollWidth - guide.clientWidth,
      ...Array.from(controls, (b) => b.getBoundingClientRect().right - right),
    )
  })
  expect(excess).toBeLessThanOrEqual(1)
}

async function visibleLabels(page) {
  await expect
    .poll(() =>
      page.locator('.model .nameplate').evaluateAll((items) => {
        if (items.length !== 3 || items.some((item) => getComputedStyle(item).visibility !== 'visible'))
          return false
        const r = items.map((item) => item.getBoundingClientRect())
        return r.every((a, i) =>
          r
            .slice(i + 1)
            .every((b) => a.right <= b.left || a.left >= b.right || a.bottom <= b.top || a.top >= b.bottom),
        )
      }),
    )
    .toBe(true)
}

test('管理端 · 按诊室查找，预览跨楼层路线，切换无障碍和目的地', async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 })
  await loginViaUI(page, '/admin', 'M001', 'Demo-2026-M001')
  await page.goto('/admin#/guide')
  await expect(heading(page)).toContainText('1F · 候诊大厅')
  const field = page.getByLabel('搜索科室、医生、诊室或项目')
  await field.fill('不存在的地点')
  await expect(directory(page)).toContainText('未找到')
  await field.press('Escape')
  await field.fill('３０１')
  await expect(directory(page).locator('.matches button')).toContainText('呼吸内科')
  await field.press('Enter')
  await expect(field).toHaveValue('')
  await expect(heading(page)).toContainText('3F · 呼吸内科')
  await expect(page.locator('.consultations')).toContainText('301')
  await expect(page.locator('.route-card')).toContainText('东侧扶梯')
  await button(page, '无障碍').click()
  await expect(page.locator('.route-card')).toContainText('直梯')
  await page.locator('.route-card li button').first().click()
  await expect(floorTitle(page)).toContainText('1F')
  await expect(heading(page)).toContainText('3F · 呼吸内科')
  await button(page, '返回 3F · 呼吸内科').click()
  await expect(floorTitle(page)).toContainText('3F')
  await button(directory(page), '检查区').click()
  await expect(heading(page)).toContainText('2F · 检查区')
  await expect(button(page, '无障碍')).toHaveAttribute('aria-pressed', 'true')
  await checkFit(page)
})

test('患者端 · 320px 大字、平面图与目录同一目的地，未收录的地点不画路线', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 667 })
  await loginViaUI(page, '/patient', '1', 'Sample-2026-1')
  await button(page, '大字模式').click()
  await page.goto('/patient#/guide?to=' + encodeURIComponent('心血管内科'))
  await expect(button(page, '大字模式')).toHaveAttribute('aria-pressed', 'true')
  await expect(heading(page)).toContainText('3F · 心血管内科')
  const plan = page.locator('.floor-sheet')
  await expect(page.locator('.model.ready canvas, .fallback-banner')).toBeVisible()
  if (await page.locator('.model canvas').isVisible()) {
    await visibleLabels(page)
    await checkFit(page)
    await button(page, '平面图').click()
  }
  await expect(button(plan, '心血管内科')).toHaveAttribute('aria-pressed', 'true')
  await expect
    .poll(() => button(plan, '心血管内科').evaluate((el) => el.scrollWidth - el.clientWidth))
    .toBeLessThanOrEqual(1)
  await button(plan, '消化内科').click()
  await expect(button(directory(page), '消化内科')).toHaveAttribute('aria-pressed', 'true')
  await expect(heading(page)).toContainText('3F · 消化内科')
  await checkFit(page)
  await page.goto('/patient#/guide?clinic=9999999&to=' + encodeURIComponent('候诊大厅'))
  await expect(page.locator('.directory-location')).toContainText('暂未收录')
  await expect(page.locator('.wayfinder')).toHaveCount(0)
})

test('三维视角、快捷键及渲染中断后保留原目的地和路线', async ({ page }) => {
  await loginViaUI(page, '/workbench', 'R001', 'Demo-2026-R001')
  await page.goto('/workbench#/guide')
  await expect(heading(page)).toContainText('候诊大厅')
  test.skip(!(await page.evaluate(() => !!document.createElement('canvas').getContext('webgl2'))), '需要 WebGL 2')
  const canvas = page.locator('.model canvas')
  await expect(canvas).toBeVisible()
  await visibleLabels(page)
  const frame = page.locator('.map-frame')
  const compass = () => page.locator('.north i').evaluate((el) => getComputedStyle(el).transform)
  const initial = await compass()
  await frame.press('ArrowLeft')
  await expect.poll(compass).not.toBe(initial)
  await frame.press('4')
  await expect(floorTitle(page)).toContainText('4F')
  await button(frame, '儿科').click()
  await frame.press('e')
  await expect(page.locator('.route-card')).toContainText('无障碍直梯')
  await button(page, '平面图').click()
  await expect(page.locator('.plan-svg')).toBeVisible()
  await button(page, '3D 导览').click()
  await expect(canvas).toBeVisible()
  await canvas.dispatchEvent('webglcontextlost')
  await expect(page.locator('.fallback-banner')).toContainText('中断')
  await expect(page.locator('.plan-svg')).toBeVisible()
  await expect(heading(page)).toContainText('4F · 儿科')
  await expect(page.locator('.route-card')).toContainText('无障碍直梯')
  await checkFit(page)
})

for (const [portal, account, password, query, destination] of [
  ['/admin', 'M001', 'Demo-2026-M001', '', '1F · 候诊大厅'],
  ['/workbench', 'D001', 'Demo-2026-D001', '?clinic=1&to=门诊药房', '3F · 呼吸内科'],
  ['/patient', '1', 'Sample-2026-1', '?to=心血管内科', '3F · 心血管内科'],
]) {
  test(`导览直达 · ${portal} 登录后仍在指定地点`, async ({ page }) => {
    await loginViaUI(page, portal + '#/guide' + encodeURI(query), account, password)
    await expect(heading(page)).toHaveText(destination)
    if (portal !== '/patient') {
      await page.locator('.desk-profile').click()
      await button(page, '退出登录').click()
      await expect(page.locator('form.entry-form')).toBeVisible()
      await expect(page).not.toHaveURL(/#\/guide/)
    }
  })
}

test('通过导览链接先查号源，登录后优先确认已选择的时段', async ({ page }) => {
  await page.goto('/patient#/guide')
  await page.locator('.preview-slots').click()
  const dialog = page.locator('.booking-dialog')
  await dialog.getByRole('searchbox').fill('呼吸科 陈')
  await dialog.locator('.book-week button').nth(1).click()
  await dialog.locator('.first-slot').click()
  const time = await dialog.locator('.book-confirm b').innerText()
  await button(dialog, '登录后预约').click()
  await expect(page.locator('.selection-hint')).toContainText(time)
  await page.locator('input[autocomplete="username"]').fill('1')
  await page.locator('#entry-password').fill('Sample-2026-1')
  await page.locator('form.entry-form button[type="submit"]').click()
  await expect(page.locator('.care-app')).toBeVisible()
  await expect(dialog.locator('.book-confirm b')).toHaveText(time)
  await expect(page.locator('.wayfinder')).toHaveCount(0)
})

test.describe('患者触屏', () => {
  test.use({ hasTouch: true, viewport: { width: 320, height: 667 } })

  async function expectAboveTabs(locator) {
    await expect.poll(() => locator.evaluate((el) => {
      const { top, bottom } = el.getBoundingClientRect()
      return top >= 0 && bottom <= document.querySelector('.care-app nav').getBoundingClientRect().top + 1
    }), { timeout: 2500 }).toBe(true)
  }

  test('大字导览说明可读可操作，选中的三维标签不能盖住说明', async ({ page }) => {
    await loginViaUI(page, '/patient', '1', 'Sample-2026-1')
    await button(page, '大字模式').tap()
    await page.getByRole('link', { name: '院内导览' }).tap()
    await expect(page.locator('.model.ready canvas, .fallback-banner')).toBeVisible()
    await button(directory(page), '心血管内科').tap()
    await expect(heading(page)).toContainText('心血管内科')
    // A floor transition temporarily creates its own stacking context.
    await page.locator('.map-frame').evaluate((el) => Promise.all(el.getAnimations().map((a) => a.finished)))
    await page.locator('.guide-help summary').tap()
    const help = page.locator('.guide-help > div')
    await expect(help).toBeVisible()
    await expect.poll(() => help.evaluate((el) => {
      const rect = el.getBoundingClientRect()
      for (let x = rect.left + 8; x < rect.right - 8; x += 10)
        for (let y = rect.top + 8; y < rect.bottom - 8; y += 10)
          if (!el.contains(document.elementFromPoint(x, y))) return false
      return true
    }), { timeout: 2500 }).toBe(true)
    const reduced = help.getByRole('checkbox', { name: '减少动效' })
    await reduced.tap()
    await expect(reduced).toBeChecked()
    await page.keyboard.press('Escape')
    await expect(help).toBeHidden()
    await expect(heading(page)).toContainText('心血管内科')

    await page.setViewportSize({ width: 320, height: 345 })
    await page.locator('.guide-help summary').tap()
    await expect(help).toBeVisible()
    await expectAboveTabs(help)
    await reduced.tap()
    await expect(reduced).not.toBeChecked()
  })

  test('窄屏触控宽度与短视口多结果搜索，底栏不能挡住列表或定位后的楼层图', async ({ page }) => {
    await loginViaUI(page, '/patient', '1', 'Sample-2026-1')
    await page.getByRole('link', { name: '院内导览' }).tap()
    await expect(page.locator('.model.ready canvas, .fallback-banner')).toBeVisible()
    await button(directory(page), '儿科').tap()
    const input = page.getByLabel('搜索科室、医生、诊室或项目')
    await input.tap()
    await input.fill('科')
    await expect(button(page, '清空搜索')).toBeVisible()
    const widths = await page.locator('.map-mode button:visible, .nameplate:visible, .finder-field button').evaluateAll(
      (buttons) => buttons.map((el) => el.getBoundingClientRect().width),
    )
    expect.soft(Math.min(...widths)).toBeGreaterThanOrEqual(44)
    await page.setViewportSize({ width: 320, height: 345 })
    const list = page.locator('.matches')
    await expectAboveTabs(list)
    await list.getByRole('button', { name: /眼科/ }).tap()
    await expect(heading(page)).toContainText('4F · 眼科')
    await expect(input).toHaveValue('')
    const mapInView = () => expectAboveTabs(page.locator('.map-frame'))
    await mapInView()
    await page.locator('.route-card li button').first().tap()
    await expect(floorTitle(page)).toContainText('1F')
    await mapInView()
    await button(page, '返回 4F · 眼科').tap()
    await expect(floorTitle(page)).toContainText('4F')
    await mapInView()
    await checkFit(page)

    await page.setViewportSize({ width: 667, height: 320 })
    await button(page, '大字模式').tap()
    await button(directory(page), '心血管内科').tap()
    if (await button(page, '平面图').isVisible()) await button(page, '平面图').tap()
    const room = button(page.locator('.floor-sheet'), '心血管内科')
    await expect(room).toHaveAttribute('aria-pressed', 'true')
    await mapInView()
    await expect.poll(() => room.evaluate((el) => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1)
    await checkFit(page)

    // The patient tabs stay fixed through 900px, even when the map has room for two columns.
    await page.setViewportSize({ width: 896, height: 414 })
    await input.tap()
    await input.fill('科')
    await expectAboveTabs(list)
    await list.getByRole('button', { name: /儿科/ }).tap()
    await expect(heading(page)).toContainText('4F · 儿科')
    await mapInView()
    await checkFit(page)
  })
})
