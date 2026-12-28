import { test, expect } from '@playwright/test'
import { apiOk, loginViaUI, makeRequestKey, registerSamplePatient } from './helpers.mjs'

const submit = (page, portal, url, body, method = 'POST') => apiOk(page, portal, url, { method, body })
const button = (scope, name) => scope.getByRole('button', { name, exact: true })
const close = async chart => {
  await chart.locator('.el-drawer__close-btn').click()
  await expect(chart).toHaveCount(0)
}
async function fits(x) {
  await expect(x).toBeVisible()
  expect(await x.evaluate(n => n.scrollWidth - n.clientWidth)).toBeLessThanOrEqual(1)
}
async function capture(locator, name) {
  if (process.env.HIS_INTAKE_SHOTS) await locator.screenshot({ path: process.env.HIS_INTAKE_SHOTS + '/' + name + '.png' })
}

test('患者手机填报，接诊医生看病情和历史，撤回立即停止共享其他医生摘要', async ({ page, context }) => {
  test.setTimeout(105000)
  const errors = []
  const watch = p => p.on('pageerror', e => errors.push(e.message))
  watch(page)
  context.on('page', watch)
  await page.setViewportSize({ width: 390, height: 844 })
  const name = '复诊' + String(Date.now()).slice(-6)
  await registerSamplePatient(page, { name, password: 'Virtual-Visit-2026' })
  const staff = async num => {
    const d = await context.newPage()
    await d.setViewportSize({ width: 1440, height: 950 })
    await loginViaUI(d, '/workbench', 'D00' + num, 'Demo-2026-D00' + num)
    return d
  }
  const doctor = await staff(4)
  const other = await staff(2)
  const { today } = await apiOk(page, 'patient', '/board')
  async function visit(doctorId) {
    const { trade } = await submit(page, 'patient', '/payments', {
      registration: { doctorId, day: today, slot: 'WALK_IN', realName: name, age: 26, gender: '女' },
      channel: 'WECHAT', requestKey: makeRequestKey('intake'),
    })
    const payment = '/payments/' + trade.tradeNo
    const paid = await submit(page, 'patient', payment + '/simulate', { result: 'SUCCESS' })
    expect(paid.trade.payState).toBe('SUCCESS')
    return (await submit(page, 'patient', payment + '/ticket', {})).visit
  }
  const arrive = v => submit(page, 'patient', '/appointments/' + v.id + '/check-in', { revision: v.bookingRevision })
  async function finish(d, v, title) {
    const base = '/visits/' + v.id
    await submit(d, 'workbench', base + '/note', {
      complaint: title, history: '上次接诊的现病史', diagnosis: '模拟复查', allergy: '需核对', revision: 0,
    }, 'PUT')
    await submit(d, 'workbench', base + '/diagnosis', { revision: 1 })
    await submit(d, 'workbench', base + '/transition', { action: 'finish' })
  }
  for (const [worker, id, label] of [[doctor, 4, '同一医生既往主诉'], [other, 2, '其他医生既往主诉']]) {
    const v = await visit(id)
    await arrive(v)
    await submit(worker, 'workbench', '/visits/' + v.id + '/transition', { action: 'start' })
    await finish(worker, v, label)
  }
  const v = await visit(4)
  await page.reload()
  await page.locator('.intake-launch').first().click()
  const intake = page.locator('.patient-intake')
  await expect(intake).toContainText(name)
  await expect(intake.locator('input[type=checkbox]')).not.toBeChecked()
  await intake.locator('textarea').nth(0).fill('本次换药复查，左手不适两天')
  await intake.locator('textarea').nth(1).fill('已带上次的就诊资料')
  await intake.locator('textarea').nth(2).fill('不清楚，请当面核对')
  await button(intake, '保存病情').click()
  await expect(intake.locator('.pi-ok')).toBeVisible()
  await fits(intake)
  await capture(intake, 'patient-390')
  await arrive(v)
  await doctor.reload()
  await doctor.locator('.room-toolbar input').fill(name)
  const clinic = doctor.locator('.consultation')
  const panel = clinic.locator('.clinical-context')
  await expect(panel).toContainText('本次换药复查')
  await expect(panel).toContainText('同一医生既往主诉')
  await expect(panel).not.toContainText('其他医生既往主诉')
  await capture(clinic, 'doctor-queue')
  await button(clinic, '开始接诊').click()
  const chart = doctor.locator('.encounter')
  await expect(chart.locator('.clinical-context')).toContainText('不清楚，请当面核对')
  await expect(chart.getByPlaceholder('本次就诊的主要问题')).toHaveValue('')
  await chart.locator('.cc-open').click()
  const hist = chart.locator('.visit-history')
  await expect(hist).toContainText('上次接诊的现病史')
  await expect(hist).not.toContainText('其他医生既往主诉')
  await button(hist, '病历及医嘱详情').click()
  await expect(hist.locator('.history-body')).toContainText('过敏史')
  await intake.locator('input[type=checkbox]').check()
  await button(intake, '保存病情').click()
  await expect(hist.locator('.shared-summary')).toContainText('其他医生既往主诉', { timeout: 15000 })
  await expect(hist.locator('.shared-summary button')).toHaveCount(0)
  await capture(hist, 'history-shared')
  await intake.locator('input[type=checkbox]').uncheck()
  await button(intake, '保存病情').click()
  await expect(hist.locator('.shared-summary')).toHaveCount(0, { timeout: 15000 })
  await expect(hist).toContainText('同一医生既往主诉')
  await page.setViewportSize({ width: 320, height: 667 })
  await fits(intake)
  await expect(intake.locator('textarea').first()).toHaveValue('本次换药复查，左手不适两天')
  await close(chart)
  await finish(doctor, v, '本次医生核对的主诉')
  expect((await apiOk(doctor, 'workbench', '/visits/' + v.id)).sharedHistory).toBeUndefined()
  expect(errors).toEqual([])
})

test('初始样例接诊列表有病情来源、上次主诉及可展开病历', async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 880 })
  await loginViaUI(page, '/workbench', 'D007', 'Demo-2026-D007')
  await page.locator('.roster .tabs button').filter({ hasText: '接诊中' }).click()
  await page.locator('.room-toolbar input').fill('周沐阳')
  const panel = page.locator('.consultation .clinical-context')
  await expect(panel).toContainText('教学样例')
  await expect(panel.locator('.cc-preview')).toBeVisible()
  await expect(panel).not.toContainText('undefined')
  await panel.locator('.cc-open').click()
  await expect(page.locator('.visit-history .timeline > li').first()).toContainText('主诉')
  await page.setViewportSize({ width: 390, height: 844 })
  await fits(page.locator('.visit-history'))
  await capture(page.locator('.encounter'), 'doctor-mobile')
})
