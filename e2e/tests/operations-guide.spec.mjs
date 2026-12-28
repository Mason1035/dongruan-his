import { test, expect } from '@playwright/test'
import { apiOk, loginViaUI } from './helpers.mjs'
const fit = async p => expect(await p.evaluate(() => document.documentElement.scrollWidth - innerWidth)).toBeLessThanOrEqual(0)
test('运营大屏 · 真实周报与日结核对，允许无样本，窄屏与桌面可读', async ({page})=>{
  await loginViaUI(page, '/admin', 'M001', 'Demo-2026-M001')
  await page.goto('/admin#/insights')
  const week = page.locator('.ops-board')
  await expect(week).toBeVisible()
  const end = await page.getByLabel('管理日期').inputValue()
  const board = await apiOk(page,'admin','/admin/operations/board?day='+end)
  expect(board.periodEnd).toEqual(end)
  const amounts = week.locator('.kpi-value')
  await expect(amounts.first()).toHaveText(board.summary.totalVisits.toLocaleString('zh-CN'))
  const net = board.summary.grossRevenueFen-board.summary.refundTotalFen
  expect(board.summary.netRevenueFen).toBe(net)
  expect(Math.round(100 * Number((await amounts.nth(1).innerText()).replace(/[¥,]/g,'')))).toBe(net)
  await fit(page)
  await page.setViewportSize({width:390,height:844})
  await fit(page)
  await page.getByRole('button',{name:'当日明细'}).click()
  const [daily]=await apiOk(page,'admin','/admin/operations?day='+end)
  await expect(page.locator('.daily .figures strong').first()).toHaveText(String(daily.visits))
  await fit(page)
  await page.getByLabel('管理日期').fill('2023-01-01')
  await expect(page.locator('.daily h2')).toContainText('2023-01-01')
  await page.getByRole('button',{name:'近七日'}).click()
  await expect(amounts.first()).toHaveText('0')
  await expect(week).not.toContainText(/NaN|Infinity|undefined/)
  await fit(page)
})
test('导览 · 无 WebGL 可切换位置和无障碍路线，未知地点保留人工指引', async ({page})=>{
  await page.addInitScript(()=>{
    const get = HTMLCanvasElement.prototype.getContext
    HTMLCanvasElement.prototype.getContext=function(type,...args) {
      if (/webgl/i.test(type)) return null
      return get.call(this,type,...args)
    }
  })
  await page.setViewportSize({width:360,height:780})
  await loginViaUI(page,'/workbench','R001','Demo-2026-R001')
  await page.goto('/workbench#/guide?to='+encodeURIComponent('呼吸内科'))
  await expect(page.locator('.fallback-banner')).toBeVisible()
  await expect(page.locator('.route-card h2')).toContainText('3F · 呼吸内科')
  await page.locator('.quick-flags button').first().click()
  await expect(page.locator('.route-card')).toContainText('直梯')
  await page.locator('.room-list button').filter({hasText:'检查区'}).click()
  await expect(page.locator('.route-card h2')).toContainText('2F · 检查区')
  await expect(page.locator('.plan-svg')).toBeVisible()
  await fit(page)
  await page.goto('/workbench#/guide?to='+encodeURIComponent('未配置楼栋'))
  await expect(page.locator('.directory-location')).toContainText('暂未收录')
  await expect(page.locator('.plan-svg')).toHaveCount(0)
})
