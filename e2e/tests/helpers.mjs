import { expect, test } from '@playwright/test'

/**
 * 在真实入口页面完成表单登录（patient / workbench / admin）。
 * 依赖真实后端 /api/login、X-Portal、per-tab X-Session 及 HttpOnly Cookie。
 */
export async function loginViaUI(page, portalPath, account, password) {
  await page.goto(portalPath, { waitUntil: 'domcontentloaded' })
  await page.locator('input[autocomplete="username"]').waitFor({ state: 'visible' })
  await page.locator('input[autocomplete="username"]').fill(String(account))
  await page.locator('#entry-password').fill(password)
  await page.locator('form.entry-form button[type="submit"]').click()

  if (portalPath === '/patient') {
    await page.locator('.care-app').waitFor({ state: 'visible' })
  } else if (portalPath === '/workbench') {
    await page.locator('.staff-console').waitFor({ state: 'visible' })
  } else if (portalPath === '/admin') {
    await page.locator('.ops').waitFor({ state: 'visible' })
  }
}

/** 读取当前标签页 sessionStorage 中的 X-Session selector */
export async function getTabSelector(page, portal) {
  return page.evaluate((p) => sessionStorage.getItem('dr-tab-' + p) || '', portal)
}

/**
 * 在指定标签页上下文内直接调用真实后端 /api/*。
 * 自动携带该标签页的 X-Portal、X-Session 与浏览器同域 HttpOnly Cookie。
 * 返回 { status, body, data, msg }，不做任何 mock。
 */
export async function apiCall(page, portal, url, { method = 'GET', body } = {}) {
  return page.evaluate(
    async ({ portalName, reqUrl, reqMethod, reqBody }) => {
      const selector = sessionStorage.getItem('dr-tab-' + portalName) || ''
      const headers = {
        'X-Portal': portalName,
        'X-Session': selector,
      }
      if (reqBody !== undefined) headers['Content-Type'] = 'application/json'
      const res = await fetch('/api' + reqUrl, {
        method: reqMethod,
        headers,
        body: reqBody !== undefined ? JSON.stringify(reqBody) : undefined,
        credentials: 'same-origin',
      })
      const json = await res.json().catch(() => null)
      return {
        status: res.status,
        body: json,
        data: json?.list,
        msg: json?.msg || '',
      }
    },
    { portalName: portal, reqUrl: url, reqMethod: method, reqBody: body },
  )
}

/** 断言 API 返回 HTTP 200 且业务 status === 200，并返回 list 数据 */
export async function apiOk(page, portal, url, opts) {
  const res = await apiCall(page, portal, url, opts)
  expect(res.status, `Expected ${opts?.method || 'GET'} ${url} -> 200, got ${res.status} (${res.msg})`).toBe(
    200,
  )
  expect(res.body?.status).toBe(200)
  return res.data
}

/** 生成满足 PaymentService 要求的唯一 requestKey（8-80 位字母数字_-） */
export function makeRequestKey(prefix = 'e2e') {
  const rand = Math.random().toString(36).slice(2, 10)
  return `${prefix}_${Date.now()}_${rand}`
}

/** 退号清理测试产生的未来预约，保持脚本可反复执行 */
export async function cancelVisitIfActive(patientPage, visitId, revision) {
  if (!visitId) return
  await apiCall(patientPage, 'patient', `/visits/${visitId}/transition`, {
    method: 'POST',
    body: { action: 'cancel', revision },
  })
}

// Non-issued 5199xx area code. Compute the check character independently of the app.
export function testIdentity(age = 26, gender = '女') {
  const today = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format(new Date())
  const birthday = age === 0 ? '0101' : String(1 + Math.floor(Math.random() * 12)).padStart(2, '0')
    + String(1 + Math.floor(Math.random() * 28)).padStart(2, '0')
  const birthYear = Number(today.slice(0, 4)) - age - Number(today.slice(5).replace('-', '') < birthday)
  const seq = (Math.floor(Math.random() * 499) + 1) * 2 - Number(gender === '男')
  const base = '5199' + (10 + Math.floor(Math.random() * 90)) + birthYear + birthday + String(seq).padStart(3, '0')
  const sum = [...base].reduce((s, digit) => (s + Number(digit)) * 2 % 11, 0)
  return base + '10X98765432'[sum]
}

/** Only the isolated local test instance has these teaching staff. Use a separate browser context. */
export async function issueAtWindow(page, {purpose = 'register', name, idNumber, mobile, card}) {
  const origin = new URL(page.url()).origin
  if (!/^http:\/\/127\.0\.0\.1:\d+$/.test(origin)) throw new Error('仅支持本机测试服务')
  const ctx = await page.context().browser().newContext({baseURL: origin, viewport: {width: 1366, height: 860}})
  try {
    const staff = await ctx.newPage()
    if (purpose === 'register') {
      await loginViaUI(staff, '/workbench', 'R001', 'Demo-2026-R001')
      await staff.getByRole('button', { name: '建卡核验', exact: true }).click()
    } else {
      await loginViaUI(staff, '/admin', 'ROOT', 'Demo-2026-ROOT')
      await staff.getByRole('link', { name: '就诊卡补发' }).click()
      await staff.getByRole('button', { name: '窗口核验' }).click()
      await staff.getByRole('combobox', { name: '办理事项' }).selectOption(purpose)
    }
    const pane = staff.getByRole('region', {name: '窗口核验'})
    await pane.getByLabel('就诊人姓名').fill(name)
    if (idNumber) await pane.getByPlaceholder('请输入18位身份证号码').fill(idNumber)
    if (card) await pane.getByLabel('原就诊卡号').fill(String(card))
    if (mobile) await pane.locator('#window-mobile').fill(mobile)
    const issue = pane.getByRole('button', { name: '签发核验码' })
    await expect(issue).toBeDisabled()
    await pane.getByRole('checkbox').check()
    await issue.click()
    const result = pane.getByTestId('window-code')
    await expect(result).toHaveText(/^[0-9]{8}$/)
    const code = await result.innerText()
    await pane.getByRole('button', { name: '完成交接并隐藏' }).click()
    await expect(result).toHaveCount(0)
    expect(await staff.evaluate(() => JSON.stringify([sessionStorage, localStorage]))).not.toContain(code)
    return code
  } finally {
    await ctx.close()
  }
}

/** 真实注册一张虚构患者卡（注意后端 /api/account/register IP 限流 10 次/分钟） */
export async function registerSamplePatient(page, { name, gender = '女', age = 26, password }) {
  await page.goto('/patient', { waitUntil: 'domcontentloaded' })
  await page.getByRole('button', { name: '自助建卡' }).click()
  await page.locator('input[placeholder="填写模拟姓名"]').fill(name)
  const idNumber = testIdentity(age, gender)
  await page.getByPlaceholder('请输入18位身份证号码').fill(idNumber)
  await page.locator('#register-otp').fill(await issueAtWindow(page, { name, idNumber }))
  await page.locator('#entry-password').fill(password)
  await page.locator('label.consent input[type="checkbox"]').check()
  // A long single-worker suite may reach the real ten-per-minute limit. Only retry
  // an explicit rejection, never a lost response that may already have created a card.
  const submit = async () => {
    const [response] = await Promise.all([
      page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === '/api/account/register'),
      page.locator('form.entry-form button[type="submit"]').click(),
    ])
    return response.status()
  }
  let status = await submit()
  if (status === 429) {
    const info = test.info()
    info.setTimeout(info.timeout + 65_000)
    info.annotations.push({ type: '限流', description: '建卡收到 429，满一分钟后重试一次' })
    console.info('自助建卡达到每分钟上限，将等待 61 秒后重试一次。')
    await page.waitForTimeout(61_000)
    status = await submit()
  }
  expect(status, '建卡接口状态').toBe(200)
  await expect(page.getByRole('heading', { name: '建卡成功' })).toBeVisible()
  const card = Number(await page.locator('.card-keys b').first().innerText())
  expect(card).toBeGreaterThan(0)
  await expect(page.locator('.card-keys b')).toHaveCount(1)
  await expect(page.locator('.entry-form')).not.toContainText('恢复码')
  await page.getByRole('button', { name: '进入患者服务', exact: true }).click()
  await page.locator('.care-app').waitFor({ state: 'visible' })
  return { card, name }
}

/** 从 /api/appointments/week 找到某医生在目标日期的首个可用分时时段（优先非 WALK_IN） */
export function pickTimedSlot(week, doctorId, minDayIndex = 1) {
  for (let i = minDayIndex; i < week.length; i++) {
    const plan = week[i]
    const doc = plan.doctors.find((d) => d.id === doctorId)
    if (!doc || doc.remaining <= 0) continue
    const slot = doc.slots.find((s) => s.code !== 'WALK_IN' && !s.elapsed && s.remaining > 0)
    if (slot) return { day: plan.day, doctor: doc, slot: slot.code }
  }
  return null
}
