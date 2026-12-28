import { expect, test } from '@playwright/test'
import { mkdirSync } from 'node:fs'
import { resolve } from 'node:path'
import { apiOk, cancelVisitIfActive, loginViaUI, makeRequestKey, registerSamplePatient } from './helpers.mjs'

const post = (page, portal, path, body) => apiOk(page, portal, path, { method: 'POST', body })
const arrive = page => page.getByRole('button', { name: '我已到院，报到' })
const confirm = page => page.locator('.el-message-box .el-button--primary')

async function snapshot(page, name) {
  if (!process.env.HIS_SHOT_DIR) return
  mkdirSync(process.env.HIS_SHOT_DIR, { recursive: true })
  await page.screenshot({ path: resolve(process.env.HIS_SHOT_DIR, name + '.png'), animations: 'disabled' })
}

// All mutations use a real patient or the staff member who owns this step.
// Find a live shift from the server. The browser's calendar may be in another time zone.
async function issue(page, profile, excluded = new Set()) {
  const { today } = await apiOk(page, 'patient', '/board')
  const week = await apiOk(page, 'patient', '/appointments/week')
  const clinic = week.find(d => d.day === today).doctors.find(d =>
    !d.suspended && !excluded.has(d.id) && d.slots.some(s => s.code === 'WALK_IN' && s.remaining > 0))
  expect(clinic, '需要至少一个可挂现场号的诊室').toBeTruthy()
  const { trade } = await post(page, 'patient', '/payments', {
    requestKey: makeRequestKey('arrival'), channel: 'WECHAT',
    registration: {
      day: today, slot: 'WALK_IN', doctorId: clinic.id, cardId: profile.card,
      realName: profile.name, age: 26, gender: '女', expectedFee: clinic.fee,
      expectedDoctor: clinic.name, expectedDepartment: clinic.department,
    },
  })
  const paid = await post(page, 'patient', '/payments/' + trade.tradeNo + '/simulate', { result: 'SUCCESS' })
  const path = '/visits/' + paid.trade.registerId
  const { visit } = await apiOk(page, 'patient', path)
  expect(visit.arrivalStatus).toBe('OPEN')
  return { visit, path, clinic }
}

test('窗口先报到，旧确认框不重复提交。断网隐藏叫号，普通刷新不重复播报，复叫更新一次', async ({ page, context }) => {
  await page.setViewportSize({ width: 320, height: 667 })
  const errors = []
  page.on('pageerror', error => errors.push(error.message))
  const patient = await registerSamplePatient(page, { name: '模拟晓晴', password: makeRequestKey('Demo') })
  const reg = await context.newPage()
  await loginViaUI(reg, '/workbench', 'R001', 'Demo-2026-R001')
  const board = await apiOk(reg, 'workbench', '/board')
  const occupied = new Set(board.visits.filter(v => v.visitState === 'CALLED').map(v => v.doctorId))
  const { visit, path, clinic } = await issue(page, patient, occupied)
  const doctor = await context.newPage()
  const id = 'D' + String(clinic.id).padStart(3, '0')
  await loginViaUI(doctor, '/workbench', id, 'Demo-2026-' + id)
  const check = '/appointments/' + visit.id + '/check-in'
  const writes = []
  page.on('request', request => {
    if (request.method() === 'POST' && new URL(request.url()).pathname.endsWith('/check-in')) writes.push(request.method())
  })
  try {
    await page.reload({ waitUntil: 'domcontentloaded' })
    await page.getByRole('button', { name: '大字模式' }).click()
    await expect(arrive(page)).toBeInViewport({ ratio: 1 })
    await snapshot(page, 'arrival-open-large')
    await arrive(page).click()
    await expect(confirm(page)).toBeVisible()
    await post(reg, 'workbench', check, { revision: visit.bookingRevision })
    const panel = page.locator('.arrival-panel')
    await expect(panel).toHaveAttribute('data-arrival-stage', 'WAITING')
    await confirm(page).click()
    await expect(page.locator('.el-message--success')).toContainText('已报到')
    expect(writes).toEqual([])
    const call = () => post(doctor, 'workbench', path + '/transition', { action: 'call' })
    await call()
    await expect(panel).toHaveAttribute('data-arrival-stage', 'CALLED')
    await expect(panel).toContainText(clinic.room)
    await expect(page.locator('.el-message')).toHaveCount(0)
    await snapshot(page, 'arrival-called-large')
    const live = panel.locator('[role=status]')
    await live.evaluate(el => {
      window.liveChanges = 0
      new MutationObserver(() => window.liveChanges++).observe(el, { childList: true, subtree: true, characterData: true })
    })
    // Wait for a normal server refresh. Do not inject a new board or change the clock.
    await page.waitForResponse(r => new URL(r.url()).pathname === '/api/board' && r.ok())
    await expect(panel).toContainText(clinic.room)
    expect(await page.evaluate(() => window.liveChanges)).toBe(0)
    await call()
    await expect.poll(() => page.evaluate(() => window.liveChanges)).toBe(1)
    await context.setOffline(true)
    await expect(panel).toContainText('网络已断开')
    await expect(panel).not.toHaveClass(/urgent/)
    await expect(panel).not.toContainText(clinic.room)
    await expect(page.locator('.visit-date')).toContainText('待同步')
    await snapshot(page, 'arrival-offline')
    await context.setOffline(false)
    await expect(panel).toContainText(clinic.room)
    expect((await apiOk(page, 'patient', path)).receipts).toHaveLength(1)
    expect(writes).toEqual([])
    expect(errors).toEqual([])
  } finally {
    await context.setOffline(false)
    await cancelVisitIfActive(page, visit.id, visit.bookingRevision)
  }
})

test('家人撤权时自动关闭已打开的报到确认框，原会话不再展示患者或提交报到', async ({ page, context }) => {
  const member = await context.newPage()
  const family = await registerSamplePatient(member, { name: '模拟安宁', password: makeRequestKey('Demo') })
  const proxy = await registerSamplePatient(page, { name: '模拟明月', password: makeRequestKey('Demo') })
  const { visit, path } = await issue(member, family)
  const code = await post(member, 'patient', '/account/invite', {})
  await post(page, 'patient', '/account/link', { code })
  await page.getByRole('navigation').getByRole('link', { name: '我的' }).click()
  await page.getByRole('button', { name: '切换就诊人', exact: true }).click()
  await expect(page.locator('.care-proxy')).toHaveText('家人代办')
  await page.getByRole('navigation').getByRole('link', { name: '首页' }).click()
  await arrive(page).click()
  await expect(page.locator('.el-message-box')).toContainText(family.name)
  await apiOk(member, 'patient', '/account/family/' + proxy.card + '?trustee=true', { method: 'DELETE', body: {} })
  await expect(page.locator('input[autocomplete=username]')).toBeVisible()
  await expect(page.locator('.el-message-box')).toHaveCount(0)
  await expect(page.locator('body')).not.toContainText(family.name)
  const detail = await apiOk(member, 'patient', path)
  expect(detail.visit.visitState).toBe('BOOKED')
  expect(detail.receipts).toHaveLength(1)
  await cancelVisitIfActive(member, visit.id, visit.bookingRevision)
})

