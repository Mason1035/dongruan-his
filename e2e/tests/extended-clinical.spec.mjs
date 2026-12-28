import { test, expect } from '@playwright/test'
import { apiOk, loginViaUI, makeRequestKey, registerSamplePatient } from './helpers.mjs'

const button = (where, name) => where.getByRole('button', { name, exact: typeof name === 'string' })
const click = (where, name) => button(where, name).click({ timeout: 10000 })
const agree = (where) => where.locator('.el-message-box .el-button--primary').click()
const post = (page, portal, url, body, method = 'POST') => apiOk(page, portal, url, { method, body })
const closeChart = async (detail) => {
  await detail.locator('.el-drawer__close-btn').click()
  await expect(detail).toHaveCount(0)
}
async function fit(locator, label) {
  await expect(locator).toBeVisible()
  await locator.page().evaluate(() => Promise.all(document.getAnimations().filter((a) =>
    a.effect?.getComputedTiming().endTime < 1000).map((a) => a.finished.catch(() => {}))))
  const overflow = await locator.evaluate((node) => node.scrollWidth - node.clientWidth)
  expect(overflow, label).toBeLessThanOrEqual(1)
}

// Real loopback appointments, merged payment and role-scoped sessions. Never use production data.
test('临床分步执行 · 草稿与历史病历、双人审核、采样、处置、组合处方', async ({ page: patient, context }) => {
  test.setTimeout(150000)
  const errors = []
  const watch = (p) => p.on('pageerror', (e) => errors.push(e.message))
  watch(patient)
  context.on('page', watch)
  const name = '临床' + String(Date.now()).slice(-6)
  const staff = async (id, width = 1440) => {
    const p = await context.newPage()
    await p.setViewportSize({ width, height: 900 })
    await loginViaUI(p, '/workbench', id, 'Demo-2026-' + id)
    return p
  }
  await patient.setViewportSize({ width: 390, height: 844 })
  await registerSamplePatient(patient, { name, password: 'Clinical-Test-2026' })
  const doc = await staff('D004')
  const { today } = await apiOk(patient, 'patient', '/board')
  async function pay(body) {
    const { trade } = await post(patient, 'patient', '/payments', {
      ...body, channel: 'WECHAT', requestKey: makeRequestKey('clinical'),
    })
    const payment = '/payments/' + trade.tradeNo
    const paid = await post(patient, 'patient', payment + '/simulate', { result: 'SUCCESS' })
    expect(paid.trade.payState).toBe('SUCCESS')
    if (!body.registration) return
    const { visit } = await post(patient, 'patient', payment + '/ticket', {})
    await post(patient, 'patient', '/appointments/' + visit.id + '/check-in', { revision: visit.bookingRevision })
    return visit.id
  }
  const arrival = () => pay({ registration: {
    doctorId: 4, day: today, slot: 'WALK_IN', realName: name, age: 26, gender: '女',
  } })
  const prior = '/visits/' + (await arrival())
  await post(doc, 'workbench', prior + '/transition', { action: 'start' })
  await post(doc, 'workbench', prior + '/note', {
    revision: 0, complaint: '模拟首次就诊', history: '模拟首次病史', diagnosis: '教学示例',
  }, 'PUT')
  await post(doc, 'workbench', prior + '/diagnosis', { revision: 1 })
  await post(doc, 'workbench', prior + '/transition', { action: 'finish' })

  const registerId = await arrival(), path = '/visits/' + registerId
  await doc.reload()
  const search = () => doc.locator('.room-toolbar input').fill(name)
  const chart = doc.locator('.encounter')
  await search()
  await click(doc.locator('.consultation'), '开始接诊')
  await click(chart.locator('.tabs'), '既往就诊')
  await click(chart, '病历及医嘱详情')
  await expect(chart).toContainText('模拟首次病史')
  await fit(chart, 'history')
  await click(chart.locator('.tabs'), '门诊病历')
  const complaint = chart.getByPlaceholder('本次就诊的主要问题')
  await complaint.fill('仅工号可见的模拟草稿')
  await expect(chart).toContainText('草稿已保存')
  expect((await apiOk(patient, 'patient', path)).draft).toBeUndefined()
  await closeChart(chart)
  await click(doc.locator('.consultation'), '继续接诊')
  await expect(complaint).toHaveValue('仅工号可见的模拟草稿')
  const draft = await apiOk(doc, 'workbench', path + '/draft')
  await post(doc, 'workbench', path + '/draft', { ...draft, complaint: '其他页面的新草稿' }, 'PUT')
  await expect(chart).toContainText('其他页面已更改草稿')
  await expect(button(chart, '保存病历')).toBeDisabled()
  await click(chart, '载入最新版本')
  await agree(doc)
  await expect(complaint).toHaveValue('其他页面的新草稿')
  await click(chart, '清除草稿')
  await agree(doc)
  await expect(complaint).toHaveValue('')
  await complaint.fill('模拟复诊')
  await chart.getByLabel('诊断', { exact: true }).fill('模拟诊断')
  await click(chart, '保存病历')
  await expect(button(chart, '申请医技项目')).toBeVisible()
  await closeChart(chart)
  for (const [kind, itemId] of [['CHECK', 1], ['LAB', 5], ['TREAT', 9]]) {
    await post(doc, 'workbench', path + '/orders', { kind, itemId, quantity: 1, requestKey: makeRequestKey() })
  }
  const orders = (await apiOk(patient, 'patient', path)).orders
  await pay({ registerId, orderIds: orders.map((o) => o.id) })
  const openTask = async (id, width, action) => {
    const p = await staff(id, width)
    await p.locator('.workspace input[type=search]').fill(name)
    const row = p.locator('.workspace tbody tr').filter({ hasText: name })
    await expect(row).toHaveCount(1)
    await click(row, action)
    return { p, row, dialog: p.locator('.workflow-dialog') }
  }
  const check = await openTask('C001', 390, '预约检查')
  await click(check.dialog, '安排现在检查')
  await check.dialog.getByLabel('检查结果').fill('模拟影像结果')
  await check.dialog.getByLabel('模拟影像附件').selectOption('GRID')
  await fit(check.dialog, 'exam')
  await click(check.dialog, '提交报告审核')
  await expect(check.dialog).toContainText('本人提交的报告须由另一检查工号审核')
  await expect(button(check.row, '录入结果')).toHaveCount(0)
  expect(JSON.stringify(await apiOk(patient, 'patient', path))).not.toContain('模拟影像结果')
  const peer = await openTask('C002', 1024, '报告审核')
  await expect(peer.dialog).toContainText('模拟影像结果')
  await fit(peer.dialog, 'review')
  await click(peer.dialog, '退回修改')
  await peer.dialog.getByLabel('退回原因').fill('补充教学说明')
  await click(peer.dialog, '确认退回')
  await expect(peer.dialog).toContainText('补充教学说明')
  expect(JSON.stringify(await apiOk(patient, 'patient', path))).not.toContain('补充教学说明')
  await check.p.reload()
  await check.p.locator('.workspace input[type=search]').fill(name)
  await click(check.row, '修改报告')
  await expect(check.dialog).toContainText('补充教学说明')
  await check.dialog.getByLabel('检查结果').fill('模拟影像结果 · 补充完整')
  await click(check.dialog, '提交报告审核')
  await expect(check.dialog).toContainText('本人提交的报告须由另一检查工号审核')
  await check.p.close()
  await peer.p.reload()
  await peer.p.locator('.workspace input[type=search]').fill(name)
  await click(peer.row, '报告审核')
  await expect(peer.dialog).toContainText('补充完整')
  await click(peer.dialog, '审核通过并发布')
  await agree(peer.p)
  await expect(peer.row).toHaveCount(0)
  await peer.p.close()

  const lab = await openTask('L001', 320, '标本条码')
  await lab.dialog.getByLabel('标本类型').selectOption({ label: '模拟全血' })
  await click(lab.dialog, '生成标本条码')
  const code = await lab.dialog.locator('.specimen-code figcaption').innerText()
  expect(code).toMatch(/^\d{12,20}$/)
  await fit(lab.dialog, 'barcode')
  await lab.p.evaluate(() => {
    window.addEventListener('beforeprint', () => {
      const label = document.querySelector('body > .specimen-label')
      document.body.dataset.testLabel = label?.textContent || ''
    }, { once: true })
  })
  await click(lab.dialog, '打印条码')
  await expect(lab.p.locator('body')).toHaveAttribute('data-test-label', new RegExp('教学模拟.*' + code))
  await lab.dialog.getByLabel('核对标本条码').fill(code + '1')
  await expect(button(lab.dialog, '确认采样登记')).toBeDisabled()
  await lab.dialog.getByLabel('核对标本条码').fill(code)
  await click(lab.dialog, '确认采样登记')
  const fields = lab.dialog.locator('.test-input input')
  for (const [n, value] of ['模拟甲', 'U', '3.5', '1', '3'].entries()) await fields.nth(n).fill(value)
  await lab.dialog.getByLabel('检验结果').fill('模拟检验结果')
  await fit(lab.dialog, 'readings')
  await click(lab.dialog, '发布检验报告')
  await agree(lab.p)
  await expect(lab.row).toHaveCount(0)
  await lab.p.close()

  const treatment = await openTask('T001', 768, '处置签到')
  await click(treatment.dialog, '确认执行签到')
  await treatment.dialog.getByLabel('处置记录').fill('模拟处置记录')
  await click(treatment.dialog, '保存处置记录')
  await expect(treatment.dialog).toContainText('模拟处置记录')
  await fit(treatment.dialog, 'treatment')
  await click(treatment.dialog, '确认完成处置')
  await agree(treatment.p)
  await expect(treatment.row).toHaveCount(0)
  await treatment.p.close()

  await patient.reload()
  await click(patient.locator('.visit-card.priority'), '就诊详情')
  const detail = patient.locator('.patient-detail')
  await expect(detail).toContainText('检查报告已审核')
  await expect(detail).toContainText('↑ 偏高')
  await expect(detail).toContainText('模拟处置记录')
  await fit(detail, 'patient')
  await click(detail, '查看模拟影像')
  const image = patient.locator('.el-dialog').filter({ hasText: '检查附件' })
  await expect(image.locator('svg[role=img]')).toBeVisible()
  await fit(image, 'image')
  const download = patient.waitForEvent('download')
  await click(image, '下载模拟影像')
  const file = await download
  expect(file.suggestedFilename()).toContain('GRID.svg')
  let contents = ''
  for await (const part of await file.createReadStream()) contents += part.toString()
  const parsed = await patient.evaluate((source) => {
    const root = new DOMParser().parseFromString(source, 'image/svg+xml').documentElement
    return { type: root.localName, title: root.getAttribute('aria-label'), text: root.textContent }
  }, contents)
  expect(parsed.type).toBe('svg')
  expect(parsed.title).toContain('网格模体')
  expect(parsed.text).not.toContain(name)

  await doc.bringToFront()
  await doc.reload()
  await click(doc, /^接诊中/)
  await search()
  await click(doc.locator('.consultation'), '继续接诊')
  await click(chart, '确认诊断')
  await agree(doc)
  await click(chart, '开立处方')
  await click(chart, '常用处方组合')
  const groups = doc.locator('.rx-groups')
  await click(groups, '新建组合')
  const title = '模拟组合' + name
  await groups.getByLabel('组合名称').fill(title)
  for (const n of [0, 1]) {
    const line = groups.locator('.rx-line').nth(n)
    await line.getByLabel('药品').selectOption(String(n + 1))
    await line.getByLabel('用法').fill('模拟用法')
    await line.getByLabel('单次用量').fill('模拟用量')
    await line.getByLabel('使用频次').fill('模拟频次')
    await line.getByLabel('天数').fill('2')
  }
  await fit(groups, 'rx-form')
  await doc.setViewportSize({ width: 320, height: 844 })
  await fit(groups, 'rx-mobile')
  await click(groups, '保存组合')
  const issue = button(groups, /^确认开立组合/)
  await expect(issue).toBeDisabled()
  await groups.getByLabel(/已逐项核对药品/).check()
  await fit(groups, 'rx-check')
  await issue.click()
  await expect(groups).toHaveCount(0)
  const data = await apiOk(patient, 'patient', path)
  expect(data.orders.filter((item) => item.kind === 'RX' && item.orderState === 'UNPAID')).toHaveLength(2)
  expect(data.orders.filter((item) => item.progress?.stage === 'COMPLETED')).toHaveLength(3)
  const group = (await apiOk(doc, 'workbench', '/rx-groups')).find((g) => g.title === title)
  await apiOk(doc, 'workbench', '/rx-groups/' + group.id + '?revision=' + group.revision, { method: 'DELETE' })
  for (const item of data.orders.filter((o) => o.kind === 'RX')) {
    await post(doc, 'workbench', path + '/orders/' + item.id, { action: 'void' })
  }
  await post(doc, 'workbench', path + '/transition', { action: 'finish' })
  expect((await apiOk(patient, 'patient', path)).visit.visitState).toBe('FINISHED')
  expect(errors).toEqual([])
})
