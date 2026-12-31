import { expect, test } from '@playwright/test'
import { testIdentity } from './helpers.mjs'

const button = (page, name) => page.getByRole('button', { name, exact: true })
const endpoint = '/api/account/sample-card-code'
const open = async (page, width) => {
  await page.setViewportSize({width, height: width === 320 ? 667 : 844})
  const entry = await page.goto('/patient')
  expect(entry.headers()['cache-control']).toContain('no-store')
  await button(page, '自助建卡').click()
  await expect(page.getByText(/自动生成虚构资料|模拟访客/)).toHaveCount(0)
  return {
    name: page.getByPlaceholder('填写模拟姓名'),
    id: page.getByPlaceholder('请输入18位身份证号码'),
    phone: page.locator('#register-mobile'),
    code: page.locator('#register-otp'),
    get: button(page, '获取模拟验证码'),
  }
}
const fits = async page => expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
const shot = async (page, name) => {
  if (process.env.HIS_SHOT_DIR) await page.screenshot({ path: process.env.HIS_SHOT_DIR + '/' + name + '.png', fullPage: true })
}

test('手机大字模式手填姓名、证件、手机号后原位取码，保留密码，用原资料建卡并进入患者服务', async ({ page }) => {
  const form = await open(page, 320)
  await button(page, '大字模式').click()
  const name = '模拟云杉', mobile = '13100004211', idNumber = testIdentity(26, '女')
  const password = 'Teaching-test-127'
  await form.name.fill(name)
  await form.id.fill(idNumber)
  await form.phone.fill(mobile)
  await page.locator('#entry-password').fill(password)
  await page.locator('label.consent input').check()
  await button(page, '确认建卡').click()
  await expect(form.code).toBeFocused()
  await expect(form.get).toBeInViewport({ ratio: 1 })
  const response = page.waitForResponse(r => r.url().endsWith(endpoint))
  await form.get.click()
  const issued = await response
  const fields = { name, idNumber, age: 26, gender: '女', mobile }
  expect(issued.request().postDataJSON()).toEqual(fields)
  expect(issued.headers()['cache-control']).toContain('no-store')
  const { list } = await issued.json()
  expect(list).toEqual({code: expect.stringMatching(/^\d{8}$/), remainingSeconds: 300})
  await expect(form.code).toHaveValue(list.code)
  await expect(form.code).toBeInViewport({ratio:1})
  expect(await form.code.evaluate(e => getComputedStyle(e).webkitTextSecurity)).not.toBe('disc')
  await expect(form.name).toHaveValue(name)
  await expect(form.id).toHaveValue(idNumber)
  await expect(form.phone).toHaveValue('131****4211')
  await expect(page.locator('#entry-password')).toHaveValue(password)
  await expect(page.locator('label.consent input')).toBeChecked()
  await fits(page)
  await shot(page, 'large')
  const registration = page.waitForResponse(r => r.url().endsWith('/api/account/register'))
  await button(page, '确认建卡').click()
  const registered = await registration
  expect(registered.request().postDataJSON()).toMatchObject({ ...fields, simulated: true, code: list.code })
  expect((await registered.json()).list).toEqual({ card: expect.any(Number), masked: '131****4211' })
  await expect(page.locator('.card-keys b')).toHaveText(/^\d+$/)
  await expect(page.locator('section.entry-form')).toContainText('131****4211')
  await button(page, '进入患者服务').click()
  await expect(page.locator('.care-app')).toBeVisible()
})

test('取码前校验三项，改资料旧码失效，过期重取不丢资料，窗口码和找回密码仍独立', async ({ page }) => {
  await page.clock.install()
  const form = await open(page, 390)
  const requests = []
  page.on('request', r => { if (r.url().endsWith(endpoint)) requests.push(r.method()) })
  await form.get.click()
  await expect(page.locator('.issue-error')).toContainText('姓名')
  await form.name.fill('模拟青竹')
  await form.id.fill('1234')
  await form.get.click()
  await expect(page.locator('.issue-error')).toContainText('18位')
  const id = testIdentity(21, '男')
  await form.id.fill(id)
  await form.phone.fill('12300000001')
  await form.get.click()
  await expect(page.locator('.issue-error')).toContainText('手机号')
  expect(requests).toHaveLength(0)
  await form.phone.fill('13100004212')
  await form.phone.blur()
  await shot(page, 'entry')
  await form.get.click()
  await expect(form.code).toHaveValue(/^\d{8}$/)
  await shot(page, 'filled')
  for (const [field,value] of [[form.phone,'13100004213'],[form.name,'模拟青松'],[form.id,testIdentity(22,'女')]]) {
    await field.fill(value)
    await expect(form.code).toHaveValue('')
    await expect(page.locator('.issue-error')).toContainText('资料已变更')
    await form.get.click()
    await expect(form.code).toHaveValue(/^\d{8}$/)
  }
  await page.clock.fastForward(301000)
  await expect(form.code).toHaveValue('')
  await expect(page.locator('.issue-error')).toContainText('已过期')
  // The server's clock is independent of the browser clock.
  await page.route('**' + endpoint, route => route.fulfill({json:{status:200,list:{code:'01234567',remainingSeconds:300}}}))
  await form.get.click()
  await expect(form.code).toHaveValue('01234567')
  await expect(form.name).toHaveValue('模拟青松')
  await expect(form.phone).toHaveValue('131****4213')
  await button(page, '改用窗口码').click()
  await expect(form.code).toBeEditable()
  await expect(form.code).toHaveValue('')
  await expect(form.name).toHaveValue('模拟青松')
  await button(page, '返回登录').click()
  await button(page, '忘记密码').click()
  await expect(form.get).toHaveCount(0)
})

test('发码中编辑资料不会误填旧请求的验证码，网络异常可重试', async ({ page }) => {
  const form = await open(page, 390)
  await button(page, '夜间模式').click()
  await form.name.fill('模拟云影')
  await form.id.fill(testIdentity(28, '女'))
  await form.phone.fill('13100004216')
  let release
  const wait = new Promise(resolve => { release = resolve })
  let calls = 0
  await page.route('**' + endpoint, async route => {
    calls++
    if (calls === 1) await wait
    if (calls === 2) return route.abort()
    await route.fulfill({json:{status:200,list:{code:'01234567',remainingSeconds:300}}})
  })
  await form.get.click()
  await expect(button(page,'正在获取…')).toBeDisabled()
  await form.name.fill('模拟晨曦')
  release()
  await expect(form.get).toBeEnabled()
  await expect(form.code).toHaveValue('')
  await form.get.click()
  await expect(page.locator('.issue-error')).toBeVisible()
  await expect(form.get).toBeEnabled()
  await form.get.click()
  await expect(form.code).toHaveValue('01234567')
  await fits(page)
  await shot(page,'night')
})

test('取码失败后按服务器剩余秒数倒计时，保留资料且不会自动重复请求', async ({ page }) => {
  await page.clock.install()
  const form = await open(page, 393)
  const id = testIdentity(23, '女')
  await form.name.fill('模拟青禾')
  await form.id.fill(id)
  await form.phone.fill('13100004218')
  await page.locator('#entry-password').fill('Teaching-test-218')
  await page.locator('label.consent input').check()
  let calls = 0
  await page.route('**' + endpoint, route => {
    calls++
    if (calls === 1) return route.abort()
    if (calls === 2) return route.fulfill({
      status: 429, headers: { 'Retry-After': '12' }, json: { status: 429, msg: '请求较多' },
    })
    return route.continue()
  })
  await form.get.click()
  await expect(page.locator('.issue-error')).toBeVisible()
  await form.get.click()
  await expect(page.locator('.get-proof')).toBeDisabled()
  await expect(page.locator('.get-proof')).toHaveText(/秒后重试/)
  await expect(page.locator('#register-tip')).toContainText('已保留')
  await expect(form.code).toBeEditable()
  await expect(form.code).toHaveValue('')
  await expect(page.locator('.issue-error')).toHaveCount(0)
  await fits(page)
  await shot(page, 'retry')
  await page.clock.fastForward(13000)
  await expect(form.get).toBeEnabled()
  await expect(page.locator('#register-tip')).not.toContainText('请求较多')
  expect(calls).toBe(2)
  await form.get.click()
  await expect(form.code).toHaveValue(/^\d{8}$/)
  await expect(form.name).toHaveValue('模拟青禾')
  await expect(form.id).toHaveValue(id)
  await expect(form.phone).toHaveValue('131****4218')
  await expect(page.locator('#entry-password')).toHaveValue('Teaching-test-218')
  await expect(page.locator('label.consent input')).toBeChecked()
  expect(calls).toBe(3)
})
