import { test, expect } from '@playwright/test'
import { apiOk, testIdentity, issueAtWindow } from './helpers.mjs'

const btn = (p, name) => p.getByRole('button', { name, exact: true })

test('同一张卡可用身份证、绑定手机号和卡号登录，验证码不能登录，失焦脱敏不影响提交', async ({ browser, page, baseURL }) => {
  // Simulated numbers only. Pick an X suffix to exercise both mobile keyboard entry and normalization.
  const identity = Array.from({length: 300}, () => testIdentity(31, '男')).find(value => value.endsWith('X'))
  expect(identity).toBeTruthy()
  const mobile = '135' + String(Date.now()).slice(-8)
  const password = 'Test-Teaching-127'
  await page.goto('/patient')
  await btn(page, '自助建卡').click()
  await page.getByPlaceholder('填写模拟姓名').fill('模拟青竹')
  await page.getByPlaceholder('请输入18位身份证号码').fill(identity)
  await page.locator('#register-mobile').fill(mobile)
  const code = await issueAtWindow(page, { name:'模拟青竹', idNumber:identity, mobile })
  await page.locator('#register-otp').fill(code)
  await page.locator('#entry-password').fill(password)
  await page.locator('label.consent input').check()
  await btn(page, '确认建卡').click()
  const card = (await page.locator('.card-keys b').innerText()).trim()
  await expect(page.locator('section.entry-form')).toContainText('登录')
  await expect(page.locator('section.entry-form')).not.toContainText('仅用于找回')
  const cases = [
    [mobile, mobile.slice(0, 3) + '****' + mobile.slice(-4), 320],
    [identity.toLowerCase(), identity.slice(0, 3) + '***********' + identity.slice(-4), 390],
    [card, card, 1280],
  ]
  for (const [account, visible, width] of cases) {
    const ctx = await browser.newContext({baseURL, viewport: {width, height: width === 320 ? 667 : 844},
      isMobile: width < 600, hasTouch: width < 600})
    try {
      const p = await ctx.newPage()
      const errors = []
      p.on('pageerror', e => errors.push(e.name))
      await p.goto('/patient')
      const input = p.getByLabel('身份证号 / 手机号 / 就诊卡号', {exact: true})
      await expect(input).toHaveAttribute('inputmode', 'text')
      await expect(p.locator('#entry-password')).toHaveAttribute('type', 'password')
      await expect(btn(p, '获取验证码')).toHaveCount(0)
      if (width === 320) {
        await btn(p, '大字模式').click()
        await input.fill('13100000001')
        await input.blur()
        await expect(input).toHaveValue('131****0001')
        await input.focus()
        await p.keyboard.type(mobile)
        await expect(input).toHaveValue(mobile)
        await p.locator('#entry-password').fill(code)
        await btn(p, '登录').click()
        await expect(p.getByRole('alert')).toContainText('账号或密码不正确')
        await expect(p.locator('.care-app')).toHaveCount(0)
        await expect(input).toHaveValue(visible)
      }
      if (width === 390) {
        await btn(p, '夜间模式').click()
        await input.fill(identity.slice(0, 17) + '2')
        await p.locator('#entry-password').fill(password)
        await btn(p, '登录').click()
        await expect(p.getByRole('alert')).toContainText('校验位')
      }
      await input.fill(account)
      await input.blur()
      await expect(input).toHaveValue(visible)
      expect(await p.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
      await p.locator('#entry-password').fill(password)
      const auth = p.waitForResponse(r => r.url().endsWith('/api/login'))
      await p.locator('#entry-password').press('Enter')
      const response = await auth
      expect(response.status()).toBe(200)
      expect(response.request().postDataJSON().account).toBe(account.toUpperCase())
      const body = await response.json()
      expect(body.list.actor.account).toBe(card)
      await expect(p.locator('.care-app')).toBeVisible()
      expect(String((await apiOk(p, 'patient', '/board')).profile.id)).toBe(card)
      const local = await p.evaluate(() => JSON.stringify([localStorage, sessionStorage, location.href]))
      for (const secret of [mobile, identity, password]) {
        expect(local).not.toContain(secret)
        expect(JSON.stringify(body)).not.toContain(secret)
      }
      expect(errors).toEqual([])
    } finally {
      await ctx.close()
    }
  }
})
