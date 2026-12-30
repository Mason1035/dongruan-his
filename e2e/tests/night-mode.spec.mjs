import {test,expect} from '@playwright/test'
import {randomUUID} from 'node:crypto'
import {loginViaUI, registerSamplePatient} from './helpers.mjs'

test('挂号凭证在夜间模式和打印配色下均可读', async ({page}) => {
  await page.setViewportSize({width: 390, height: 844})
  const click = (root, name) => root.getByRole('button', {name, exact: typeof name === 'string'}).click()
  await page.goto('/patient')
  await click(page, '夜间模式')
  await registerSamplePatient(page, {name: '凭证测试', password: 'Qa-' + randomUUID().slice(0, 10) + '2p'})
  await click(page, '预约挂号')
  await page.locator('.book-doctor').filter({hasText: '陈嘉宁'}).click()
  await click(page, /今天就诊/)
  await click(page, /去缴费/)
  const dialog = page.locator('.cashier')
  for (const name of ['支付宝', '创建支付单', '模拟付款成功']) await click(dialog, name)
  const slip = dialog.locator('.ticket-box')
  await expect(slip).toContainText('陈嘉宁')
  for (const media of ['screen', 'print']) {
    await page.emulateMedia({media})
    const contrast = await slip.evaluate((box) => {
      // Check both ends of the gradient, including the smaller labels.
      const luminance = (color) => {
        const [r, g, b] = color.match(/[\d.]+/g).map((n) => {
          const v = Number(n) / 255
          return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4
        })
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
      }
      const style = getComputedStyle(box)
      const stops = (style.backgroundImage.match(/rgb\([^)]+\)/g) || [style.backgroundColor]).map(luminance)
      return [...box.querySelectorAll('span,strong,h2,dt,dd')].map((field) => {
        const fg = luminance(getComputedStyle(field).color)
        return Math.min(...stops.map((bg) => (Math.max(fg, bg) + 0.05) / (Math.min(fg, bg) + 0.05)))
      })
    })
    expect(Math.min(...contrast), media).toBeGreaterThanOrEqual(4.5)
  }
})

test('夜间模式 · 入口记忆互相独立，弹窗同步，打印和候诊大屏维持原配色',async ({page})=>{
  await page.setViewportSize({width:320,height:640})
  await page.goto('/patient')
  const mode=page.getByRole('button',{name:'夜间模式',exact:true})
  const night=async () => page.evaluate(()=>getComputedStyle(document.documentElement).colorScheme)
  await mode.click()
  await expect(mode).toHaveAttribute('aria-pressed','true')
  await page.reload()
  await expect(mode).toHaveAttribute('aria-pressed','true')
  expect(await night()).toBe('dark')
  await page.getByRole('button',{name:'大字模式'}).click()
  await page.locator('.preview-slots').click()
  await expect(page.locator('.booking-dialog')).toBeVisible()
  expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBe(320)
  await page.emulateMedia({media:'print'})
  expect(await night()).not.toBe('dark')
  await page.emulateMedia({media:'screen'})
  await loginViaUI(page,'/workbench','R001','Demo-2026-R001')
  expect(await night()).not.toBe('dark')
  await page.getByLabel('账号与岗位',{exact:true}).click()
  await mode.click()
  expect(await night()).toBe('dark')
  await loginViaUI(page,'/admin','M001','Demo-2026-M001')
  expect(await night()).not.toBe('dark')
  await page.getByLabel('管理账号',{exact:true}).click()
  await mode.click()
  expect(await night()).toBe('dark')
  await page.goto('/#/screen')
  expect(await night()).not.toBe('dark')
})
