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
