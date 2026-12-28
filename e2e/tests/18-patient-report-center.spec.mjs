import { test, expect } from '@playwright/test'
import { mkdirSync } from 'node:fs'
import { resolve } from 'node:path'
import {
  apiCall,
  apiOk,
  cancelVisitIfActive,
  loginViaUI,
  makeRequestKey,
  registerSamplePatient,
} from './helpers.mjs'

const SHOT_DIR = process.env.HIS_SHOT_DIR
const button = (scope, name) =>
  scope.getByRole('button', { name, exact: typeof name === 'string' })

async function shot(page, name) {
  if (!SHOT_DIR) return
  mkdirSync(SHOT_DIR, { recursive: true })
  await page.screenshot({ path: resolve(SHOT_DIR, name + '.png'), animations: 'disabled' })
}

async function assertFits(page, label) {
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth - innerWidth), label + ' 横向溢出')
    .toBeLessThanOrEqual(1)
  const overflow = await page
    .locator('.report-center')
    .evaluateAll((els) => els.map((e) => e.scrollWidth - e.clientWidth))
  expect(overflow.filter((n) => n > 1), label + ' 报告中心容器横向溢出').toEqual([])
}

async function assertTouchTargets(page, label) {
  const heights = await page
    .locator('.rc-filter-btn:visible, .rc-btn:visible, .rc-group-head:visible')
    .evaluateAll((els) => els.map((e) => Math.round(e.getBoundingClientRect().height)))
  expect(heights.length, label + ' 应有可点击按钮').toBeGreaterThan(0)
  expect(Math.min(...heights), label + ' 交互按钮高度应 >= 44px').toBeGreaterThanOrEqual(44)
}

test.describe('真实 Java + H2 分岗联调（禁 ROOT）', () => {
  test('影像复核退回、检验已采样、同名项目不串单、部分出齐 vs 全部出齐、指定结果定位与家人切卡/撤权', async ({
    context,
    page: owner,
  }) => {
    test.setTimeout(150_000)
    const errors = []
    owner.on('pageerror', (e) => errors.push(e.message))
    await owner.setViewportSize({ width: 390, height: 844 })

    const tag = String(Date.now()).slice(-5)
    const ownerInfo = await registerSamplePatient(owner, {
      name: `报告本人${tag}`,
      gender: '女',
      age: 29,
      password: `R9-Own-${tag}`,
    })
    const familyPage = await context.newPage()
    familyPage.on('pageerror', (e) => errors.push(e.message))
    const familyInfo = await registerSamplePatient(familyPage, {
      name: `报告家人${tag}`,
      gender: '男',
      age: 61,
      password: `R9-Fam-${tag}`,
    })

    const invite = await apiOk(familyPage, 'patient', '/account/invite', { method: 'POST', body: {} })
    await apiOk(owner, 'patient', '/account/link', { method: 'POST', body: { code: invite } })

    const staff = async (acc) => {
      const p = await context.newPage()
      await loginViaUI(p, '/workbench', acc, 'Demo-2026-' + acc)
      return p
    }
    const [c1, c2, lab, treat] = await Promise.all([
      staff('C001'),
      staff('C002'),
      staff('L001'),
      staff('T001'),
    ])

    const oBoard = await apiOk(owner, 'patient', '/board')
    const today = oBoard.today
    const screenRows = await apiOk(owner, '', '/screen')
    const busyRooms = new Set(screenRows.filter((r) => r.visitState === 'CALLED').map((r) => r.room))
    const idleDoc = oBoard.doctors.find(
      (d) => [1, 2, 4, 7].includes(d.id) && !d.temporaryClosure && d.remaining >= 2 && !busyRooms.has(d.room),
    )
    expect(idleDoc, '需要一位空闲医生').toBeTruthy()
    const doc = await staff('D' + String(idleDoc.id).padStart(3, '0'))

    const post = (p, portal, url, body, method = 'POST') => apiOk(p, portal, url, { method, body })
    const pay = async (p, body) => {
      const { trade } = await post(p, 'patient', '/payments', {
        ...body,
        channel: 'WECHAT',
        requestKey: makeRequestKey('r9pay'),
      })
      const done = await post(p, 'patient', `/payments/${trade.tradeNo}/simulate`, { result: 'SUCCESS' })
      expect(done.trade.payState).toBe('SUCCESS')
      return done.trade
    }

    // 本人挂号报到并开立：检查1项 + 同名检验2项 + 处置1项
    const ownReg = await pay(owner, {
      registration: {
        doctorId: idleDoc.id,
        day: today,
        slot: 'WALK_IN',
        realName: ownerInfo.name,
        age: 29,
        gender: '女',
        cardId: ownerInfo.card,
        expectedFee: idleDoc.fee,
        expectedDoctor: idleDoc.name,
        expectedDepartment: idleDoc.department,
      },
    })
    const visitId = ownReg.registerId
    const visitPath = `/visits/${visitId}`
    const ticketRes = await post(owner, 'patient', `/payments/${ownReg.tradeNo}/ticket`, {})
    await post(owner, 'patient', `/appointments/${visitId}/check-in`, {
      revision: ticketRes.visit.bookingRevision,
    })

    await post(doc, 'workbench', `${visitPath}/transition`, { action: 'start' })
    await post(
      doc,
      'workbench',
      `${visitPath}/note`,
      { revision: 0, complaint: '第九轮报告中心测试', history: '', allergy: '', diagnosis: '', advice: '' },
      'PUT',
    )

    const svcCheck = oBoard.services.find((s) => s.kind === 'CHECK')
    const svcLab = oBoard.services.find((s) => s.kind === 'LAB')
    const svcTreat = oBoard.services.find((s) => s.kind === 'TREAT')

    // 开立检查 1 + 同名检验 2 条 + 处置 1
    for (const svc of [svcCheck, svcLab, svcLab, svcTreat]) {
      await post(doc, 'workbench', `${visitPath}/orders`, {
        kind: svc.kind,
        itemId: svc.id,
        quantity: 1,
        requestKey: makeRequestKey('r9ord'),
      })
    }

    const orders = (await apiOk(owner, 'patient', visitPath)).orders
    expect(orders).toHaveLength(4)
    const checkOrder = orders.find((o) => o.kind === 'CHECK')
    const [lab1, lab2] = orders.filter((o) => o.kind === 'LAB').sort((a, b) => a.id - b.id)
    const treatOrder = orders.find((o) => o.kind === 'TREAT')
    expect(lab1.itemName).toBe(lab2.itemName)

    // 合并支付 4 项
    await pay(owner, { registerId: visitId, orderIds: orders.map((o) => o.id) })

    const wf = async (p, orderId, body, fetchAfter = false) => {
      const cur = await apiOk(p, 'workbench', `${visitPath}/orders/${orderId}/workflow`)
      await post(p, 'workbench', `${visitPath}/orders/${orderId}/workflow`, { ...body, revision: cur?.revision ?? 0 })
      return fetchAfter ? apiOk(p, 'workbench', `${visitPath}/orders/${orderId}/workflow`) : null
    }

    // 家人也挂一个独立就诊，稍后验证切卡隔离
    const famReg = await pay(familyPage, {
      registration: {
        doctorId: idleDoc.id,
        day: today,
        slot: 'WALK_IN',
        realName: familyInfo.name,
        age: 61,
        gender: '男',
        cardId: familyInfo.card,
        expectedFee: idleDoc.fee,
        expectedDoctor: idleDoc.name,
        expectedDepartment: idleDoc.department,
      },
    })
    const famVisitId = famReg.registerId
    const famTicket = await post(familyPage, 'patient', `/payments/${famReg.tradeNo}/ticket`, {})
    await post(familyPage, 'patient', `/appointments/${famVisitId}/check-in`, {
      revision: famTicket.visit.bookingRevision,
    })

    // 阶段 1：影像退回(REWORK)、第1条检验已采样(COLLECTED)、第2条同名检验已发布、处置已完成
    const draftSecret = '内部初稿文字_不得向患者展示'
    await wf(c1, checkOrder.id, { action: 'scheduleNow' })
    await wf(c1, checkOrder.id, { action: 'submit', text: draftSecret, imageCode: 'GRID' })
    await wf(c2, checkOrder.id, { action: 'reject', text: '请补充说明' })

    const bc1 = await wf(lab, lab1.id, { action: 'barcode', sampleType: '模拟全血' }, true)
    await wf(lab, lab1.id, { action: 'collect', barcode: bc1.barcode })

    const bc2 = await wf(lab, lab2.id, { action: 'barcode', sampleType: '模拟全血' }, true)
    await wf(lab, lab2.id, { action: 'collect', barcode: bc2.barcode })
    await wf(lab, lab2.id, {
      action: 'labReport',
      text: '第2条同名检验结果_BETA',
      readings: [{ name: '白细胞示例', value: '6.8', unit: 'U', low: '4', high: '10' }],
    })

    await wf(treat, treatOrder.id, { action: 'signIn' })
    await wf(treat, treatOrder.id, { action: 'record', text: '模拟处置已完成报告' })
    await wf(treat, treatOrder.id, { action: 'complete' })

    // 患者从首页点「查报告」进入报告中心
    await owner.reload({ waitUntil: 'domcontentloaded' })
    const reportLink = owner.getByRole('link', { name: '查报告' })
    await reportLink.evaluate(link => link.scrollIntoView({ block: 'center' }))
    await expect.poll(() => owner.evaluate(() => window.scrollY)).toBeGreaterThan(0)
    await reportLink.click()
    const rc = owner.locator('.report-center')
    await expect(rc).toBeVisible()
    await expect.poll(() => owner.evaluate(() => window.scrollY)).toBe(0)
    await expect(rc.locator('.rc-filters')).toBeInViewport({ ratio: 1 })
    await expect(rc.locator('[data-rc-return="PARTIAL"]')).toContainText('部分报告已出（2 / 4 项）')
    await expect(rc).not.toContainText('全部报告已出齐')
    await expect(rc).not.toContainText(draftSecret)

    // 核对各分桶：REWORK 与 COLLECTED 在等待结果，绝不在已发布
    await expect(rc.locator(`[data-rc-item="${checkOrder.id}"]`)).toHaveAttribute('data-rc-bucket', 'waiting')
    await expect(rc.locator(`[data-rc-item="${lab1.id}"]`)).toHaveAttribute('data-rc-bucket', 'waiting')
    await expect(rc.locator(`[data-rc-item="${lab2.id}"]`)).toHaveAttribute('data-rc-bucket', 'published')
    await expect(rc.locator(`[data-rc-item="${treatOrder.id}"]`)).toHaveAttribute('data-rc-bucket', 'published')
    await expect(rc.locator(`[data-rc-item="${treatOrder.id}"]`)).toContainText('已确认处置完成')

    // 两条同名检验均有区分标记
    await expect(rc.locator(`[data-rc-item="${lab1.id}"] [data-testid="rc-disambig"]`)).toContainText(`#${lab1.id}`)
    await expect(rc.locator(`[data-rc-item="${lab2.id}"] [data-testid="rc-disambig"]`)).toContainText(`#${lab2.id}`)
    await shot(owner, 'report-center-partial-real')

    // 筛选「已发布」应只显示 2 条
    await rc.locator('[data-rc-filter="published"]').click()
    await expect(rc.locator('.rc-item')).toHaveCount(2)
    await rc.locator('[data-rc-filter="all"]').click()

    // 阶段 2：完成剩余影像与第 1 条同名检验 -> 全部出齐提示回诊
    await wf(c1, checkOrder.id, { action: 'submit', text: '复核通过影像报告', imageCode: 'GRID' })
    await wf(c2, checkOrder.id, { action: 'approve' })
    await wf(lab, lab1.id, {
      action: 'labReport',
      text: '第1条同名检验结果_ALPHA',
      readings: [{ name: '血红蛋白示例', value: '132', unit: 'g/L', low: '115', high: '150' }],
    })

    await owner.goto('/patient', { waitUntil: 'domcontentloaded' })
    await owner.getByRole('link', { name: '查报告' }).click()
    await expect(rc.locator('[data-rc-return="READY"]')).toContainText('全部报告已出齐')
    await expect(rc.locator('[data-rc-return="READY"]')).toContainText('无需重复挂号')
    await shot(owner, 'report-center-ready-real')

    // 点击第 1 条同名检验 -> 精确置顶 ALPHA
    await owner.getByRole('navigation').getByRole('link', { name: '我的' }).click()
    await button(owner, '夜间模式').click()
    await owner.getByRole('navigation').getByRole('link', { name: '就诊档案' }).click()
    await expect(owner.locator('html')).toHaveClass(/dr-night/)
    await rc.locator(`[data-rc-item="${lab1.id}"] button`).click()
    const drawer = owner.locator('.patient-detail')
    const contrast = await drawer.locator('.summary').evaluate(card => {
      const luminance = rgb => rgb.match(/[\d.]+/g).slice(0, 3)
        .map(n => Number(n) / 255)
        .map(x => x <= 0.04045 ? x / 12.92 : ((x + 0.055) / 1.055) ** 2.4)
        .reduce((sum, x, i) => sum + x * [0.2126, 0.7152, 0.0722][i], 0)
      const bg = getComputedStyle(card)
      if (bg.backgroundImage !== 'none' || bg.backgroundColor === 'rgba(0, 0, 0, 0)') return 0
      const base = luminance(bg.backgroundColor)
      return Math.min(...['.patient-id h2', '.patient-id > span:first-child', '.encounter-place', '.id-strip small']
        .map(selector => luminance(getComputedStyle(card.querySelector(selector)).color))
        .map(fg => (Math.max(fg, base) + 0.05) / (Math.min(fg, base) + 0.05)))
    })
    expect(contrast, '夜间模式就诊人、候诊号、诊室和卡号的最小对比度').toBeGreaterThanOrEqual(4.5)
    await expect(drawer.locator('.focused-order')).toContainText('第1条同名检验结果_ALPHA')
    await expect(drawer.locator('.focused-order')).not.toContainText('第2条同名检验结果_BETA')
    await expect(drawer.locator('.focused-order').getByRole('button', { name: '打印报告' })).toBeVisible()
    await drawer.locator('.el-drawer__close-btn').click()
    await expect(drawer).toHaveCount(0)

    // 点击第 2 条同名检验 -> 精确置顶 BETA（同名不串单！）
    await rc.locator(`[data-rc-item="${lab2.id}"] button`).click()
    await expect(drawer.locator('.focused-order')).toContainText('第2条同名检验结果_BETA')
    await expect(drawer.locator('.focused-order')).not.toContainText('第1条同名检验结果_ALPHA')
    await drawer.locator('.el-drawer__close-btn').click()
    await expect(drawer).toHaveCount(0)

    // 切换至家人卡 -> 报告中心立刻清空前卡内容不串单
    await owner.getByRole('navigation').getByRole('link', { name: '我的' }).click()
    await button(owner, '切换就诊人').click()
    await expect(owner.locator('.care-proxy')).toHaveText('家人代办')
    await owner.getByRole('navigation').getByRole('link', { name: '首页' }).click()
    await owner.getByRole('link', { name: '查报告' }).click()
    await expect(rc).toContainText('暂无检查检验报告记录')
    await expect(rc).not.toContainText(lab1.itemName)
    await expect(rc).not.toContainText('全部报告已出齐')

    // 撤销家人授权后刷新退回登录页，无残留
    await apiOk(familyPage, 'patient', `/account/family/${ownerInfo.card}?trustee=true`, {
      method: 'DELETE',
      body: {},
    })
    await owner.reload({ waitUntil: 'domcontentloaded' })
    await expect(owner.locator('input[autocomplete=username]')).toBeVisible()
    await expect(owner.locator('.report-center')).toHaveCount(0)

    // 清理未接诊的家人就诊
    const famDetail = await apiCall(familyPage, 'patient', `/visits/${famVisitId}`)
    if (famDetail.status === 200) {
      await cancelVisitIfActive(familyPage, famVisitId, famDetail.data.visit.bookingRevision)
    }

    await Promise.all([familyPage, doc, c1, c2, lab, treat].map((p) => p.close()))
    expect(errors).toEqual([])
  })
})

test.describe('模拟状态 · 无报告处置/退款/待复核/历史结诊/长项目名与四视口（intercept /api/board）', () => {
  test('320 大字、390 夜间、430 标准、320 短视口排版、返回与底栏检查', async ({ page }) => {
    const tag = String(Date.now()).slice(-5)
    await registerSamplePatient(page, { name: `报告模拟${tag}`, password: `R9-Mock-${tag}` })
    const realBoard = await apiOk(page, 'patient', '/board')
    const today = realBoard.today
    const doc = realBoard.doctors[0]
    const longName = '用于检验移动端报告中心换行与对齐的超长模拟检查检验项目名称ABCDEFGH'

    const mockVisits = [
      {
        id: 9101,
        patientId: realBoard.profile.id,
        doctorId: doc.id,
        realName: '模拟患者',
        gender: '女',
        age: 30,
        queueNo: 1,
        visitDay: today,
        slotCode: 'WALK_IN',
        visitState: 'IN_VISIT',
        arrivedAt: `${today}T08:00:00`,
        updatedAt: `${today}T09:00:00`,
      },
      {
        id: 9102,
        patientId: realBoard.profile.id,
        doctorId: 9999,
        realName: '模拟患者',
        gender: '女',
        age: 30,
        queueNo: 2,
        visitDay: '2026-12-20',
        slotCode: '09:00',
        visitState: 'FINISHED',
        arrivedAt: '2026-12-20T09:00:00',
        updatedAt: '2026-12-20T10:00:00',
      },
    ]

    const mockOrders = [
      {
        id: 9201,
        registerId: 9101,
        kind: 'CHECK',
        itemId: 1,
        itemName: longName,
        quantity: 1,
        unitPrice: 12800,
        orderState: 'PAID',
        report: null,
        instruction: '',
        createdAt: `${today}T08:10:00`,
        updatedAt: `${today}T08:30:00`,
        progress: { stage: 'REVIEW', revision: 2, draftText: '模拟草稿不可见' },
      },
      {
        id: 9202,
        registerId: 9101,
        kind: 'TREAT',
        itemId: 9,
        itemName: '已完成但无文本报告处置',
        quantity: 1,
        unitPrice: 3500,
        orderState: 'DONE',
        report: null,
        instruction: '',
        createdAt: `${today}T08:10:00`,
        updatedAt: `${today}T08:40:00`,
      },
      {
        id: 9203,
        registerId: 9101,
        kind: 'LAB',
        itemId: 5,
        itemName: '已退费检验',
        quantity: 1,
        unitPrice: 2400,
        orderState: 'REFUNDED',
        report: null,
        instruction: '',
        createdAt: `${today}T08:10:00`,
        updatedAt: `${today}T08:45:00`,
      },
      {
        id: 9204,
        registerId: 9102,
        kind: 'LAB',
        itemId: 5,
        itemName: '历史已完成检验报告',
        quantity: 1,
        unitPrice: 2400,
        orderState: 'DONE',
        report: '历史报告结果',
        instruction: '',
        createdAt: '2026-12-20T09:05:00',
        updatedAt: '2026-12-20T09:50:00',
      },
    ]

    await page.route('**/api/board**', async (route) => {
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          list: { ...realBoard, visits: mockVisits, orders: mockOrders },
          totalCount: 1,
          msg: '',
          status: 200,
        }),
      })
    })

    await page.setViewportSize({ width: 390, height: 844 })
    await page.reload({ waitUntil: 'domcontentloaded' })
    await page.getByRole('link', { name: '查报告' }).click()
    const rc = page.locator('.report-center')
    await expect(rc).toBeVisible()
    await expect(rc).not.toContainText('模拟草稿不可见')
    await expect(rc).not.toContainText('undefined')
    await expect(rc.locator('[data-rc-item="9201"]')).toHaveAttribute('data-rc-bucket', 'waiting')
    await expect(rc.locator('[data-rc-item="9202"]')).toHaveAttribute('data-rc-bucket', 'other')
    await expect(rc.locator('[data-rc-item="9203"]')).toHaveAttribute('data-rc-bucket', 'other')
    await expect(rc.locator('[data-rc-item="9204"]')).toHaveAttribute('data-rc-bucket', 'published')
    // 历史结诊就诊绝不提示回诊
    await expect(rc.locator('[data-rc-visit="9102"] [data-rc-return]')).toHaveCount(0)

    // 320x667 大字
    await page.setViewportSize({ width: 320, height: 667 })
    await button(page, '大字模式').click()
    await expect(page.locator('html')).toHaveClass(/care-large/)
    await assertFits(page, '320×667 大字')
    await assertTouchTargets(page, '320×667 大字')
    await shot(page, 'report-center-320-large')
    await button(page, '大字模式').click()

    // 390x844 夜间
    await page.setViewportSize({ width: 390, height: 844 })
    await page.evaluate(() => document.documentElement.classList.add('dr-night'))
    const cardBg = await rc.locator('.rc-visit-card').first().evaluate((el) => getComputedStyle(el).backgroundColor)
    expect(cardBg, '夜间模式报告卡片不应为纯白').not.toBe('rgb(255, 255, 255)')
    await assertFits(page, '390×844 夜间')
    await assertTouchTargets(page, '390×844 夜间')
    await shot(page, 'report-center-390-night')
    await page.evaluate(() => document.documentElement.classList.remove('dr-night'))

    // 430x932 标准 & 320x345 短视口
    await page.setViewportSize({ width: 430, height: 932 })
    await assertFits(page, '430×932 标准')
    await assertTouchTargets(page, '430×932 标准')

    await page.setViewportSize({ width: 320, height: 345 })
    await assertFits(page, '320×345 短视口')
    await assertTouchTargets(page, '320×345 短视口')
  })
})
