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
  await expect(amounts).toHaveCount(6)
  await expect(amounts.first()).toHaveText(board.summary.totalVisits.toLocaleString('zh-CN'))
  const net = board.summary.grossRevenueFen-board.summary.refundTotalFen
  expect(board.summary.netRevenueFen).toBe(net)
  expect(Math.round(100 * Number((await amounts.nth(1).innerText()).replace(/[¥,]/g,'')))).toBe(net)
  const rate = (n, d) => d ? (n / d * 100).toFixed(1) + '%' : '—'
  const { summary, waitTime, refunds, dailyTrend, departments } = board
  await expect(amounts.nth(2)).toHaveText(rate(summary.arrivedVisits, summary.scheduledVisits))
  await expect(amounts.nth(3)).toHaveText(rate(summary.noShowVisits, summary.scheduledVisits))
  await expect(amounts.nth(4)).toHaveText(waitTime.sampleCount ? waitTime.avgMinutes.toFixed(1) + ' 分钟' : '—')
  await expect(amounts.nth(5)).toHaveText(refunds.anomalyCount.toLocaleString('zh-CN') + ' 项')
  if (waitTime.sampleCount && waitTime.buckets?.length) {
    const segments = week.locator('.segments')
    const widths = await segments.evaluate(el => [...el.children].map(item =>
      item.getBoundingClientRect().width / el.getBoundingClientRect().width))
    expect(widths).toHaveLength(waitTime.buckets.length)
    waitTime.buckets.forEach((bucket, i) => expect(widths[i]).toBeCloseTo(bucket.count / waitTime.sampleCount, 3))
    await expect(week.locator('.wait-highlight strong')).toHaveText(
      rate(waitTime.buckets[0].count + waitTime.buckets[1].count, waitTime.sampleCount))
  }
  const chart = week.getByRole('slider')
  await chart.press('ArrowLeft')
  const previous = dailyTrend.at(-2)
  await expect(week.locator('.detail-strip time')).toHaveAttribute('datetime', previous.day)
  await expect(week.locator('.readout')).toHaveText(previous.visits.toLocaleString('zh-CN') + ' 人次')
  await week.getByRole('button', {name:'净收金额', exact:true}).click()
  const income = await week.locator('.readout').innerText()
  expect(Math.round(Number(income.replace(/[¥,]/g,'')) * 100)).toBe(previous.netRevenueFen)
  const rank = week.getByRole('table', {name:'科室排名'})
  if (departments.length) {
    const order = week.getByLabel('切换科室排名维度')
    for (const key of ['visits', 'netRevenueFen', 'avgWaitMinutes']) {
      await order.selectOption(key)
      const sorted = [...departments].sort((a,b) => (b[key] ?? -1) - (a[key] ?? -1))
      await expect(rank.locator('tbody th')).toHaveText(sorted.map(d => d.departmentName))
    }
    await rank.locator('tbody button').first().click()
    await expect(rank.locator('.rank-extra')).toContainText('爽约率')
  }
  await week.getByRole('button', {name:'医生工作量', exact:true}).click()
  await expect(week.getByRole('region', {name:'医生工作量明细', exact:true})).toBeVisible()
  await week.getByRole('button', {name:'科室排名', exact:true}).click()
  if (departments.length) await expect(week.getByLabel('切换科室排名维度')).toHaveValue('avgWaitMinutes')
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
  await expect(amounts.nth(4)).toHaveText('—')
  await week.getByRole('button', {name:'候诊时长', exact:true}).click()
  await expect(week.locator('.trend-panel')).toContainText('本期还没有已接诊的候诊样本')
  await page.setViewportSize({width:320,height:667})
  await page.locator('.calendar summary').click()
  await expect(page.getByLabel('管理日期')).toBeVisible()
  await fit(page)
  await page.getByRole('button', {name:'今天', exact:true}).click()
  await expect(page.getByLabel('管理日期')).toHaveValue(end)
  await expect(amounts.first()).toHaveText(summary.totalVisits.toLocaleString('zh-CN'))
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
