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
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth - innerWidth), label + ' 整页横向溢出')
    .toBeLessThanOrEqual(1)
  const overflow = await page
    .locator('.health-records, .patient-section .tabs')
    .evaluateAll((els) => els.map((e) => ({ cls: e.className, extra: e.scrollWidth - e.clientWidth })))
  expect(
    overflow.filter((x) => x.extra > 1),
    label + ' 健康档案或标签栏横向溢出',
  ).toEqual([])
}

async function assertTouchTargets(page, label) {
  const heights = await page
    .locator('.health-records button:visible, .health-records select:visible')
    .evaluateAll((els) => els.map((e) => Math.round(e.getBoundingClientRect().height)))
  expect(heights.length, label + ' 应存在可交互控件').toBeGreaterThan(0)
  expect(Math.min(...heights), label + ' 交互控件最小高度应 >= 44px').toBeGreaterThanOrEqual(44)
}

test.describe('真实 Java + H2 分岗联调（禁 ROOT）', () => {
  test('同名检验双次对照、复核退回草稿隔离、组合筛选、返回与家人切卡/撤权复位', async ({
    context,
    page: owner,
  }) => {
    test.setTimeout(150_000)
    const errors = []
    owner.on('pageerror', (e) => errors.push(e.message))
    await owner.setViewportSize({ width: 390, height: 844 })

    const tag = String(Date.now()).slice(-5)
    const ownerInfo = await registerSamplePatient(owner, {
      name: `档案本人${tag}`,
      gender: '女',
      age: 31,
      password: `R10-Own-${tag}`,
    })
    const familyPage = await context.newPage()
    familyPage.on('pageerror', (e) => errors.push(e.message))
    const familyInfo = await registerSamplePatient(familyPage, {
      name: `档案家人${tag}`,
      gender: '男',
      age: 58,
      password: `R10-Fam-${tag}`,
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
        requestKey: makeRequestKey('r10pay'),
      })
      const done = await post(p, 'patient', `/payments/${trade.tradeNo}/simulate`, { result: 'SUCCESS' })
      expect(done.trade.payState).toBe('SUCCESS')
      return done.trade
    }

    let visitId = 0
    let famVisitId = 0
    try {
      const ownReg = await pay(owner, {
        registration: {
          doctorId: idleDoc.id,
          day: today,
          slot: 'WALK_IN',
          realName: ownerInfo.name,
          age: 31,
          gender: '女',
          cardId: ownerInfo.card,
          expectedFee: idleDoc.fee,
          expectedDoctor: idleDoc.name,
          expectedDepartment: idleDoc.department,
        },
      })
      visitId = ownReg.registerId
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
        { revision: 0, complaint: '第十轮健康时间轴测试', history: '', allergy: '', diagnosis: '', advice: '' },
        'PUT',
      )

      const svcCheck = oBoard.services.find((s) => s.kind === 'CHECK')
      const svcLab = oBoard.services.find((s) => s.kind === 'LAB')
      const svcTreat = oBoard.services.find((s) => s.kind === 'TREAT')

      // 开立：检查 1 + 同名检验 2（同 itemId，构建真实 2 次历史对照） + 处置 1
      for (const svc of [svcCheck, svcLab, svcLab, svcTreat]) {
        await post(doc, 'workbench', `${visitPath}/orders`, {
          kind: svc.kind,
          itemId: svc.id,
          quantity: 1,
          requestKey: makeRequestKey('r10ord'),
        })
      }

      const orders = (await apiOk(owner, 'patient', visitPath)).orders
      expect(orders).toHaveLength(4)
      const checkOrder = orders.find((o) => o.kind === 'CHECK')
      const [lab1, lab2] = orders.filter((o) => o.kind === 'LAB').sort((a, b) => a.id - b.id)
      const treatOrder = orders.find((o) => o.kind === 'TREAT')
      await pay(owner, { registerId: visitId, orderIds: orders.map((o) => o.id) })

      // 家人另挂独立就诊（异卡数据隔离对照）
      const famReg = await pay(familyPage, {
        registration: {
          doctorId: idleDoc.id,
          day: today,
          slot: 'WALK_IN',
          realName: familyInfo.name,
          age: 58,
          gender: '男',
          cardId: familyInfo.card,
          expectedFee: idleDoc.fee,
          expectedDoctor: idleDoc.name,
          expectedDepartment: idleDoc.department,
        },
      })
      famVisitId = famReg.registerId
      const famTicket = await post(familyPage, 'patient', `/payments/${famReg.tradeNo}/ticket`, {})
      await post(familyPage, 'patient', `/appointments/${famVisitId}/check-in`, {
        revision: famTicket.visit.bookingRevision,
      })

      const wf = async (p, orderId, body, fetchAfter = false) => {
        const cur = await apiOk(p, 'workbench', `${visitPath}/orders/${orderId}/workflow`)
        await post(p, 'workbench', `${visitPath}/orders/${orderId}/workflow`, {
          ...body,
          revision: cur?.revision ?? 0,
        })
        return fetchAfter ? apiOk(p, 'workbench', `${visitPath}/orders/${orderId}/workflow`) : null
      }

      // 阶段 1：影像退回修改（草稿绝不可见）、两条同名检验均发布同指标同单位数值、处置完成
      const draftSecret = '内部初稿文字_R10_绝不可见'
      await wf(c1, checkOrder.id, { action: 'scheduleNow' })
      await wf(c1, checkOrder.id, { action: 'submit', text: draftSecret, imageCode: 'GRID' })
      await wf(c2, checkOrder.id, { action: 'reject', text: '请补充影像说明' })

      const bc1 = await wf(lab, lab1.id, { action: 'barcode', sampleType: '模拟全血' }, true)
      await wf(lab, lab1.id, { action: 'collect', barcode: bc1.barcode })
      await wf(lab, lab1.id, {
        action: 'labReport',
        text: '同名检验报告_ALPHA',
        readings: [
          { name: '血红蛋白示例', value: '128', unit: 'g/L', low: '115', high: '150' },
          { name: '单次样本指标', value: '5.4', unit: 'U/L', low: '1', high: '10' },
        ],
      })

      const bc2 = await wf(lab, lab2.id, { action: 'barcode', sampleType: '模拟全血' }, true)
      await wf(lab, lab2.id, { action: 'collect', barcode: bc2.barcode })
      await wf(lab, lab2.id, {
        action: 'labReport',
        text: '同名检验报告_BETA',
        readings: [{ name: '血红蛋白示例', value: '136', unit: 'g/L', low: '115', high: '150' }],
      })

      await wf(treat, treatOrder.id, { action: 'signIn' })
      await wf(treat, treatOrder.id, { action: 'record', text: '模拟处置完成说明' })
      await wf(treat, treatOrder.id, { action: 'complete' })

      // 进入就诊档案 -> 健康时间轴
      await owner.goto('/patient#/records', { waitUntil: 'domcontentloaded' })
      await owner.getByRole('button', { name: '健康时间轴', exact: true }).click()
      const hr = owner.locator('.health-records')
      await expect(hr).toBeVisible()
      await expect(hr).toContainText(ownerInfo.name)
      await expect(hr).toContainText(`#${ownerInfo.card}`)
      await expect(hr).not.toContainText(familyInfo.name)
      await expect(hr).not.toContainText(draftSecret)
      await expect(hr).toContainText('另有 1 项检查/检验/处置尚未发布报告')
      await expect(hr).toContainText('已发布报告（3）')

      // 两条同名检验带不同区分标记
      await expect(hr.locator(`[data-hr-item="${lab1.id}"] [data-testid="hr-disambig"]`)).toContainText(`#${lab1.id}`)
      await expect(hr.locator(`[data-hr-item="${lab2.id}"] [data-testid="hr-disambig"]`)).toContainText(`#${lab2.id}`)

      // 点击第 1 条同名检验 -> 精确置顶 ALPHA，打印按钮可用，浏览器返回关闭抽屉
      await hr.locator(`[data-hr-item="${lab1.id}"] button`).click()
      const drawer = owner.locator('.patient-detail')
      await expect(drawer.locator('.focused-order')).toContainText('同名检验报告_ALPHA')
      await expect(drawer.locator('.focused-order')).not.toContainText('同名检验报告_BETA')
      await expect(drawer.locator('.focused-order').getByRole('button', { name: '打印报告' })).toBeVisible()
      await owner.goBack()
      await expect(drawer).toHaveCount(0)
      await expect(hr).toBeVisible()

      // 点击第 2 条同名检验 -> 精确置顶 BETA
      await hr.locator(`[data-hr-item="${lab2.id}"] button`).click()
      await expect(drawer.locator('.focused-order')).toContainText('同名检验报告_BETA')
      await expect(drawer.locator('.focused-order')).not.toContainText('同名检验报告_ALPHA')
      await owner.goBack()
      await expect(drawer).toHaveCount(0)

      // 展开历史检验结果对照 -> 真实 2 次血红蛋白示例 + 单次样本指标提示
      await hr.locator('[data-testid="hr-lab-toggle"]').click()
      await expect(hr.locator('[data-hr-series="血红蛋白示例"]')).toContainText('128 g/L')
      await expect(hr.locator('[data-hr-series="血红蛋白示例"]')).toContainText('136 g/L')
      await expect(hr.locator('[data-testid="hr-lab-hints"]')).toContainText('单次样本指标')
      await expect(hr.locator('[data-testid="hr-lab-hints"]')).toContainText('仅有 1 次有效数值')
      await shot(owner, 'health-records-real-comparison')

      // 阶段 2：完成剩余影像、确诊开方、支付处方
      await wf(c1, checkOrder.id, { action: 'submit', text: '复核通过影像报告', imageCode: 'GRID' })
      await wf(c2, checkOrder.id, { action: 'approve' })
      await post(
        doc,
        'workbench',
        `${visitPath}/note`,
        {
          revision: 1,
          complaint: '第十轮健康时间轴测试',
          history: '',
          allergy: '',
          diagnosis: '上呼吸道示例症状',
          advice: '多饮水休息',
        },
        'PUT',
      )
      await post(doc, 'workbench', `${visitPath}/diagnosis`, { revision: 2 })
      const docBoard = await apiOk(doc, 'workbench', '/board')
      const drug = docBoard.drugs.find((d) => d.quantity > d.reservedQty + d.expiredQty + 2)
      expect(drug, '需要一个有库存的示例药品').toBeTruthy()
      await post(doc, 'workbench', `${visitPath}/orders`, {
        kind: 'RX',
        usage: {route:'模拟', dose:'课堂', frequency:'教学', days:1},
        noteRevision: (await apiOk(doc, 'workbench', visitPath)).note.revision,
        reviewed:true, expectedPriceFen:drug.priceFen,
        itemId: drug.id,
        quantity: 1,
        requestKey: makeRequestKey('r10rx'),
      })
      const afterOrders = (await apiOk(owner, 'patient', visitPath)).orders
      const rxOrder = afterOrders.find((o) => o.kind === 'RX')
      await pay(owner, { registerId: visitId, orderId: rxOrder.id })

      await owner.reload({ waitUntil: 'domcontentloaded' })
      await owner.getByRole('button', { name: '健康时间轴', exact: true }).click()
      await expect(hr).toContainText('已发布报告（4）')
      await expect(hr).toContainText('处方记录（1）')
      await expect(hr).toContainText('待审方')
      await expect(hr).not.toContainText('待取药')
      const pharmacist = await staff('P001')
      try {
        for (const action of ['reviewRx', 'prepareRx', 'checkRx']) {
          await post(pharmacist, 'workbench', visitPath+'/orders/'+rxOrder.id, { action })
        }
        await owner.bringToFront()
        await owner.reload({waitUntil:'domcontentloaded'})
        await button(owner,'健康时间轴').click()
        await expect(hr).toContainText('待取药')
      } finally {
        await pharmacist.close()
      }

      // 组合筛选：日期 + 科室 + 处方记录
      await hr.locator('[data-testid="hr-filter-date"]').selectOption(today)
      await hr.locator('[data-testid="hr-filter-dept"]').selectOption(idleDoc.department)
      await hr.locator('[data-testid="hr-filter-kind"]').selectOption('rx')
      await expect(hr.locator(`[data-hr-visit="${visitId}"]`)).toBeVisible()
      await hr.locator('[data-testid="hr-lab-toggle"]').click()
      await expect(hr.locator('[data-testid="hr-lab-toggle"]')).toHaveAttribute('aria-expanded', 'true')

      // 点击费用明细 -> 打开 Encounter 费用页（PatientBill 可见）
      await hr.locator(`[data-hr-visit="${visitId}"]`).getByRole('button', { name: /费用明细/ }).click()
      await expect(drawer.locator('.patient-bill')).toBeVisible()
      await drawer.locator('.el-drawer__close-btn').click()
      await expect(drawer).toHaveCount(0)

      // 切卡至家人 -> 筛选与折叠面板复位，本人记录不串单
      await owner.getByRole('navigation').getByRole('link', { name: '我的' }).click()
      await button(owner, '切换就诊人').click()
      await expect(owner.locator('.care-proxy')).toHaveText('家人代办')
      await owner.getByRole('navigation').getByRole('link', { name: '就诊档案' }).click()
      await owner.getByRole('button', { name: '健康时间轴', exact: true }).click()
      await expect(hr.locator('[data-testid="hr-filter-kind"]')).toHaveValue('all')
      await expect(hr.locator('[data-testid="hr-lab-toggle"]')).toHaveAttribute('aria-expanded', 'false')
      await expect(hr).toContainText(familyInfo.name)
      await expect(hr).not.toContainText(ownerInfo.name)
      await expect(hr).not.toContainText('血红蛋白示例')

      // 撤销家人授权后刷新退回登录页
      await apiOk(familyPage, 'patient', `/account/family/${ownerInfo.card}?trustee=true`, {
        method: 'DELETE',
        body: {},
      })
      await owner.reload({ waitUntil: 'domcontentloaded' })
      await expect(owner.locator('input[autocomplete=username]')).toBeVisible()
      await expect(owner.locator('.health-records')).toHaveCount(0)
    } finally {
      if (famVisitId) {
        const famDetail = await apiCall(familyPage, 'patient', `/visits/${famVisitId}`)
        if (famDetail.status === 200) {
          await cancelVisitIfActive(familyPage, famVisitId, famDetail.data.visit.bookingRevision)
        }
      }
      await Promise.all([familyPage, doc, c1, c2, lab, treat].map((p) => p.close()))
    }
    expect(errors).toEqual([])
  })
})

test.describe('模拟状态与四视口（intercept /api/board，非真机）', () => {
  test('混入他卡/不同单位/缺日期/非数值/草稿/退号退款/断网及四视口排版', async ({ page }) => {
    const tag = String(Date.now()).slice(-5)
    await registerSamplePatient(page, { name: `模拟档案${tag}`, password: `R10-Mock-${tag}` })
    const realBoard = await apiOk(page, 'patient', '/board')
    const pid = realBoard.profile.id
    const doc = realBoard.doctors[0]
    const today = realBoard.today

    const mockVisits = [
      {
        id: 9501,
        patientId: pid,
        doctorId: doc.id,
        realName: '同名模拟患者',
        gender: '女',
        age: 32,
        queueNo: 1,
        visitDay: today,
        slotCode: '09:00',
        visitState: 'FINISHED',
        arrivedAt: `${today}T08:30:00`,
        updatedAt: `${today}T10:00:00`,
      },
      {
        id: 9502,
        patientId: pid,
        doctorId: 99999,
        realName: '同名模拟患者',
        gender: '女',
        age: 32,
        queueNo: 2,
        visitDay: '',
        slotCode: '10:00',
        visitState: 'CANCELLED',
        arrivedAt: '',
        updatedAt: '',
      },
      {
        // 他卡同姓名记录，绝不可见
        id: 9599,
        patientId: pid + 888,
        doctorId: doc.id,
        realName: '同名模拟患者',
        gender: '女',
        age: 32,
        queueNo: 9,
        visitDay: today,
        slotCode: '11:00',
        visitState: 'FINISHED',
        arrivedAt: `${today}T10:00:00`,
        updatedAt: `${today}T11:00:00`,
      },
    ]

    const mockOrders = [
      {
        id: 9601,
        registerId: 9501,
        kind: 'LAB',
        itemId: 5,
        itemName: '血常规示例',
        quantity: 1,
        unitPrice: 2400,
        orderState: 'DONE',
        report: '已发布报告 A',
        instruction: '',
        createdAt: `${today}T08:40:00`,
        updatedAt: `${today}T09:10:00`,
        document: {
          readings: [
            { name: '血红蛋白', value: '126', unit: 'g/L', low: '115', high: '150', flag: 'NORMAL' },
            { name: '定性示例', value: '阴性', unit: '级', low: '', high: '' },
          ],
        },
      },
      {
        id: 9602,
        registerId: 9501,
        kind: 'LAB',
        itemId: 5,
        itemName: '血常规示例',
        quantity: 1,
        unitPrice: 2400,
        orderState: 'DONE',
        report: '已发布报告 B',
        instruction: '',
        createdAt: `${today}T08:40:00`,
        updatedAt: `${today}T09:50:00`,
        document: {
          readings: [{ name: '血红蛋白', value: '13', unit: 'mg/dL', low: '11', high: '15' }],
        },
      },
      {
        id: 9603,
        registerId: 9501,
        kind: 'CHECK',
        itemId: 1,
        itemName: '待复核检查项目',
        quantity: 1,
        unitPrice: 12000,
        orderState: 'PAID',
        report: '草稿密文_MOCK_不可见',
        instruction: '',
        createdAt: `${today}T08:45:00`,
        updatedAt: `${today}T09:20:00`,
        progress: { stage: 'REVIEW', revision: 1, draftText: '草稿密文_MOCK_不可见' },
      },
      {
        id: 9604,
        registerId: 9502,
        kind: 'LAB',
        itemId: 7,
        itemName: '缺日期检验项目',
        quantity: 1,
        unitPrice: 3000,
        orderState: 'DONE',
        report: '历史报告',
        instruction: '',
        createdAt: '',
        updatedAt: '',
        document: { readings: [{ name: '缺日期指标', value: '6.2', unit: 'U/L', low: '1', high: '10' }] },
      },
      {
        id: 9605,
        registerId: 9501,
        kind: 'RX',
        itemId: 2,
        itemName: '已驳回示例处方',
        quantity: 1,
        unitPrice: 1680,
        orderState: 'REFUNDED',
        report: null,
        instruction: '',
        createdAt: `${today}T09:00:00`,
        updatedAt: `${today}T09:40:00`,
        document: { readings: [], author: null, decision: 'REJECTED', reviewedBy: 'P001', reason: '驳回重开' },
      },
      {
        id: 9699,
        registerId: 9599,
        kind: 'LAB',
        itemId: 5,
        itemName: '他卡绝密检验_不可见',
        quantity: 1,
        unitPrice: 2400,
        orderState: 'DONE',
        report: '他卡报告内容_不可见',
        instruction: '',
        createdAt: `${today}T10:10:00`,
        updatedAt: `${today}T10:30:00`,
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
    await page.goto('/patient#/records', { waitUntil: 'domcontentloaded' })
    await page.getByRole('button', { name: '健康时间轴', exact: true }).click()
    const hr = page.locator('.health-records')
    await expect(hr).toBeVisible()
    await expect(hr).not.toContainText('他卡绝密检验_不可见')
    await expect(hr).not.toContainText('草稿密文_MOCK_不可见')
    await expect(hr).not.toContainText('undefined')
    await expect(hr).toContainText('已退号 · 已撤销')
    await expect(hr).toContainText('药房驳回并退款')
    await expect(hr).toContainText('就诊日期缺失')

    // 展开历史检验对照，确认不同单位 / 非数值 / 缺日期均给出明确提示且未误合并
    await hr.locator('[data-testid="hr-lab-toggle"]').click()
    const hints = hr.locator('[data-testid="hr-lab-hints"]')
    await expect(hints).toContainText('不同单位')
    await expect(hints).toContainText('g/L')
    await expect(hints).toContainText('mg/dL')
    await expect(hints).toContainText('非数值结果')
    await expect(hints).toContainText('缺少有效日期')

    // 320×667 大字模式
    await page.setViewportSize({ width: 320, height: 667 })
    await button(page, '大字模式').click()
    await expect(page.locator('html')).toHaveClass(/care-large/)
    await assertFits(page, '320×667 大字')
    await assertTouchTargets(page, '320×667 大字')
    await shot(page, 'health-records-320-large')
    await button(page, '大字模式').click()

    // 390×844 夜间模式
    await page.setViewportSize({ width: 390, height: 844 })
    await page.evaluate(() => document.documentElement.classList.add('dr-night'))
    const nodeBg = await hr.locator('.hr-node').first().evaluate((el) => getComputedStyle(el).backgroundColor)
    expect(nodeBg, '夜间模式时间轴卡片不应为纯白').not.toBe('rgb(255, 255, 255)')
    await assertFits(page, '390×844 夜间')
    await assertTouchTargets(page, '390×844 夜间')
    await shot(page, 'health-records-390-night')
    await page.evaluate(() => document.documentElement.classList.remove('dr-night'))

    // 430×932 标准模式
    await page.setViewportSize({ width: 430, height: 932 })
    await assertFits(page, '430×932 标准')
    await assertTouchTargets(page, '430×932 标准')
    await shot(page, 'health-records-430-standard')

    // 320×345 短视口
    await page.setViewportSize({ width: 320, height: 345 })
    await assertFits(page, '320×345 短视口')
    await assertTouchTargets(page, '320×345 短视口')

    // 断网模拟：通过浏览器上下文真实切换离线状态，显示提示条且禁用跳转按钮
    await page.context().setOffline(true)
    try {
      await expect(hr.locator('[data-testid="hr-offline"]')).toBeVisible()
      await expect(hr.locator('[data-hr-visit="9501"]').getByRole('button', { name: /费用明细/ })).toBeDisabled()
    } finally {
      await page.context().setOffline(false)
    }
  })
})
