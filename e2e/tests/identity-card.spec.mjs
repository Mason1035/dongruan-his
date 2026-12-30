import { test, expect } from '@playwright/test'
import {
  apiCall,
  apiOk,
  cancelVisitIfActive,
  issueAtWindow,
  loginViaUI,
  makeRequestKey,
  registerSamplePatient,
} from './helpers.mjs'

const button = (page, name) => page.getByRole('button', { name, exact: true })
const profile = (page) => page.getByRole('navigation').getByRole('link', { name: '我的' }).click()
const fits = async (page) => {
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth - innerWidth))
    .toBeLessThanOrEqual(0)
}

async function verifyMobile(page, purpose, card, name, mobile) {
  const number = page.locator('#' + purpose + '-mobile')
  await number.fill(mobile)
  await number.blur()
  await expect(number).toHaveValue(mobile.slice(0, 3) + '****' + mobile.slice(-4))
  await expect(button(page, '获取验证码')).toHaveCount(0)
  await page.locator('#' + purpose + '-otp').fill(await issueAtWindow(page, {purpose, card, name, mobile}))
}

async function visitCode(page, action) {
  const [response] = await Promise.all([
    page.waitForResponse((response) => response.url().endsWith('/api/account/card/issue')),
    button(page, action).click(),
  ])
  const { list } = await response.json()
  expect(list.code).toMatch(/^DRC-[a-zA-Z0-9_-]{32}$/)
  const qr = page.locator('.visit-code svg.pay-qr')
  await expect(qr).toBeVisible()
  const box = await qr.boundingBox()
  expect(box.height).toBeCloseTo(box.width, 0)
  // Decode actual QR pixels when the browser supports it. No camera or clipboard permission needed.
  const decoded = await qr.evaluate(async (svg) => {
    if (!window.BarcodeDetector || !(await window.BarcodeDetector.getSupportedFormats()).includes('qr_code'))
      return null
    const copy = svg.cloneNode(true)
    copy.setAttribute('width', '370')
    copy.setAttribute('height', '370')
    const image = new Image()
    image.src =
      'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(new XMLSerializer().serializeToString(copy))
    await image.decode()
    const results = await new BarcodeDetector({ formats: ['qr_code'] }).detect(image)
    return results[0]?.rawValue || ''
  })
  if (decoded !== null) expect(decoded).toBe(list.code)
  return list.code
}

test('模拟手机号补绑与重置密码、电子码核验报到、实体卡核验和解绑', async ({ page, context }) => {
  test.setTimeout(120000)
  context.setDefaultTimeout(16000)
  const errors = []
  const monitor = (p) => p.on('pageerror', (e) => errors.push(e.message))
  monitor(page)
  context.on('page', monitor)
  await page.setViewportSize({ width: 320, height: 667 })
  const mobile = '139' + String(Date.now()).slice(-8)
  const password = 'Phone-Demo-22', updated = 'Phone-Revised-39'
  const { card, name } = await registerSamplePatient(page, { name: '模拟读卡', password })
  await expect(page.locator('.patient-card')).not.toContainText(name)
  await button(page, '大字模式').click()
  await fits(page)
  await profile(page)
  await button(page, '绑定手机号').click()
  await verifyMobile(page, 'bind', card, name, mobile)
  await page.getByLabel('本人就诊卡密码').fill(password)
  await page.locator('.phone-consent input').check()
  await fits(page)
  await button(page, '确认绑定').click()
  await expect(page.locator('.phone-settings')).toContainText('139****' + mobile.slice(-4))
  await button(page, '退出登录').click()
  await context.clearCookies()
  await page.reload()
  await expect(button(page, '手机号登录')).toHaveCount(0)
  await button(page, '忘记密码').click()
  await verifyMobile(page, 'reset', card, name, mobile)
  await fits(page)
  await page.locator('#entry-password').fill(updated)
  await page.getByLabel('确认新密码').fill(updated)
  await button(page, '重置密码').click()
  await expect(page.locator('.reset-success')).toContainText('密码已重置')
  await expect(page.locator('[autocomplete=username]')).toHaveValue(String(card))
  await expect(page.locator('#entry-password')).toHaveValue('')
  await page.locator('#entry-password').fill(updated)
  await button(page, '登录').click()
  await expect(page.locator('.patient-card')).toBeVisible()
  const board = await apiOk(page, 'patient', '/board')
  expect(board.profile.id).toBe(card)
  const [today] = await apiOk(page, 'patient', '/appointments/week')
  const doctor = today.doctors.find((d) => d.slots.some((s) => s.code === 'WALK_IN' && s.remaining > 0))
  expect(doctor).toBeTruthy()
  const payment = await apiOk(page, 'patient', '/payments', {
    method: 'POST',
    body: {
      requestKey: makeRequestKey('demo-phone'),
      channel: 'WECHAT',
      registration: {
        cardId: card,
        doctorId: doctor.id,
        day: today.day,
        slot: 'WALK_IN',
        expectedFee: doctor.fee,
      },
    },
  })
  const paid = await apiOk(page, 'patient', '/payments/' + payment.trade.tradeNo + '/simulate', {
    method: 'POST',
    body: { result: 'SUCCESS' },
  })
  const id = paid.trade.registerId
  try {
    await page.reload()
    await expect(page.locator('.visit-card .tag.BOOKED')).toBeVisible()
    await expect(button(page, '我已到院，报到')).toBeVisible()
    const cashier = await context.newPage()
    await cashier.setViewportSize({ width: 390, height: 844 })
    await loginViaUI(cashier, '/workbench', 'R001', 'Demo-2026-R001')
    const first = await visitCode(page, '出示就诊码')
    const second = await visitCode(page, '换码')
    expect(first).not.toBe(second)
    await expect(page.locator('.visit-pass')).not.toContainText(name)
    await fits(page)
    const read = (code) =>
      apiCall(cashier, 'workbench', '/account/card/read', { method: 'POST', body: { code } })
    expect((await read(first)).status).toBe(409)
    await button(cashier, '读卡报到').click()
    const form = cashier.locator('.reader-body')
    await form.getByLabel('电子码', { exact: true }).fill(second)
    await button(form, '读取电子码').click()
    await expect(form.locator('.verified-holder')).toContainText('模＊')
    expect((await read(second)).status).toBe(409)
    await fits(cashier)
    await form.getByRole('checkbox').check()
    // Hold the real background list refresh while the clerk closes the receipt.
    let resume
    const release = new Promise(resolve => { resume = resolve })
    let refreshStarted = false
    const holdBoard = async route => {
      refreshStarted = true
      await release
      await route.continue()
    }
    await cashier.route('**/api/board*', holdBoard)
    try {
      await button(form, '确认报到').click()
      await expect(form.locator('.arrival-receipt')).toContainText('报到成功')
      await expect.poll(() => refreshStarted).toBe(true)
      await button(form, '完成').click()
      await expect(form).toHaveCount(0)
    } finally {
      resume()
      await cashier.unrouteAll({ behavior: 'wait' })
    }
    await page.bringToFront()
    await expect(page.locator('.visit-pass')).toContainText('已报到')
    await button(page.locator('.visit-pass'), '关闭').click()
    await expect(page.locator('.visit-card .tag.WAITING')).toBeVisible()
    await button(cashier, '读卡报到').click()
    await button(form, '卡号与姓名').click()
    await form.getByLabel('就诊卡号').fill(String(card))
    await form.getByLabel('就诊人姓名').fill(name)
    await form.getByRole('checkbox').check()
    await button(form, '核验就诊卡').click()
    await expect(form).toContainText('今天没有待报到的预约')
    await button(form, '结束核验').click()
    await profile(page)
    await button(page, '解绑').click()
    await page.getByLabel('本人就诊卡密码').fill(updated)
    await page.locator('.phone-consent input').check()
    await button(page, '确认解绑').click()
    await expect(page.locator('.phone-settings')).toContainText('已解绑')
    expect(errors).toEqual([])
  } finally {
    await cancelVisitIfActive(page, id, 1)
  }
})
