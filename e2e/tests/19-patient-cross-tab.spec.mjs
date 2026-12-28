import { test, expect } from '@playwright/test'
import {
  apiCall,
  apiOk,
  cancelVisitIfActive,
  loginViaUI,
  makeRequestKey,
  registerSamplePatient,
} from './helpers.mjs'

const button = (scope, name) =>
  scope.getByRole('button', { name, exact: typeof name === 'string' })

test.describe('真实 Java + H2 跨页回归（A4）', () => {
  test('首页/档案/消息切换叫号条、断网持续隐藏、切卡不残留前卡信息', async ({
    context,
    page: owner,
  }) => {
    test.setTimeout(120_000)
    const errors = []
    owner.on('pageerror', (e) => errors.push(e.message))
    await owner.setViewportSize({ width: 390, height: 844 })

    const tag = String(Date.now()).slice(-5)
    const own = await registerSamplePatient(owner, {
      name: `跨页本人${tag}`,
      gender: '女',
      age: 28,
      password: `R9-CTOwn-${tag}`,
    })
    const familyPage = await context.newPage()
    const fam = await registerSamplePatient(familyPage, {
      name: `跨页家人${tag}`,
      gender: '男',
      age: 58,
      password: `R9-CTFam-${tag}`,
    })

    const invite = await apiOk(familyPage, 'patient', '/account/invite', { method: 'POST', body: {} })
    await apiOk(owner, 'patient', '/account/link', { method: 'POST', body: { code: invite } })

    const oBoard = await apiOk(owner, 'patient', '/board')
    const today = oBoard.today
    const screenRows = await apiOk(owner, '', '/screen')
    const busyRooms = new Set(screenRows.filter((r) => r.visitState === 'CALLED').map((r) => r.room))
    const clinic = oBoard.doctors.find(
      (d) => [1, 2, 4, 7].includes(d.id) && !d.temporaryClosure && d.remaining > 0 && !busyRooms.has(d.room),
    )
    expect(clinic, '需要一位空闲出诊医生').toBeTruthy()
    const doc = await context.newPage()
    await loginViaUI(doc, '/workbench', 'D' + String(clinic.id).padStart(3, '0'), 'Demo-2026-D' + String(clinic.id).padStart(3, '0'))

    const post = (p, portal, url, body) => apiOk(p, portal, url, { method: 'POST', body })
    const reg = await post(owner, 'patient', '/payments', {
      requestKey: makeRequestKey('r9ct'),
      channel: 'WECHAT',
      registration: {
        doctorId: clinic.id,
        day: today,
        slot: 'WALK_IN',
        realName: own.name,
        age: 28,
        gender: '女',
        cardId: own.card,
        expectedFee: clinic.fee,
        expectedDoctor: clinic.name,
        expectedDepartment: clinic.department,
      },
    })
    const paid = await post(owner, 'patient', `/payments/${reg.trade.tradeNo}/simulate`, { result: 'SUCCESS' })
    const visitId = paid.trade.registerId
    const ticketRes = await post(owner, 'patient', `/payments/${paid.trade.tradeNo}/ticket`, {})
    await post(owner, 'patient', `/appointments/${visitId}/check-in`, { revision: ticketRes.visit.bookingRevision })
    await post(doc, 'workbench', `/visits/${visitId}/transition`, { action: 'call' })

    try {
      await owner.reload({ waitUntil: 'domcontentloaded' })
      // 首页展示 ArrivalPanel，不重复展示跨页 callout
      await expect(owner.locator('.arrival-panel')).toHaveAttribute('data-arrival-stage', 'CALLED')
      await expect(owner.locator('.callout')).toHaveCount(0)

      // 切到就诊档案 -> 显示跨页叫号 callout
      await owner.getByRole('navigation').getByRole('link', { name: '就诊档案' }).click()
      await expect(owner.locator('.callout')).toBeVisible()
      await expect(owner.locator('.callout')).toContainText(clinic.room)

      // 切到消息 -> callout 仍可见
      await owner.getByRole('navigation').getByRole('link', { name: '消息' }).click()
      await expect(owner.locator('.callout')).toBeVisible()
      await expect(owner.locator('.callout')).toContainText(clinic.room)

      // 断网 -> 立即隐藏叫号并在多个 tab 间保持隐藏
      await context.setOffline(true)
      try {
        await expect(owner.locator('.callout')).toHaveCount(0)
        await expect(owner.getByRole('status').filter({ hasText: '连接暂时中断' })).toBeVisible()
        await owner.getByRole('navigation').getByRole('link', { name: '就诊档案' }).click()
        await expect(owner.locator('.callout')).toHaveCount(0)
        await owner.getByRole('navigation').getByRole('link', { name: '首页' }).click()
        await expect(owner.locator('.arrival-panel')).toContainText('网络已断开')
        await expect(owner.locator('.arrival-panel')).not.toContainText(clinic.room)
      } finally {
        await context.setOffline(false)
      }
      await expect(owner.locator('.arrival-panel')).toContainText(clinic.room)

      // 切卡到家人 -> 不残留前卡 callout 或记录
      await owner.getByRole('navigation').getByRole('link', { name: '我的' }).click()
      await button(owner, '切换就诊人').click()
      await expect(owner.locator('.care-proxy')).toHaveText('家人代办')
      await expect(owner.locator('.callout')).toHaveCount(0)
      await owner.getByRole('navigation').getByRole('link', { name: '就诊档案' }).click()
      await expect(owner.locator('.callout')).toHaveCount(0)
      await expect(owner.locator('.file-row')).toHaveCount(0)
      await expect(owner.locator('main')).not.toContainText(own.name)
      await expect(owner.locator('.care-app > header')).toContainText(fam.name)

      expect(errors).toEqual([])
    } finally {
      await context.setOffline(false)
      // Restore owner card in case the session was left on family card, then release the CALLED slot.
      const switched = await apiCall(owner, 'patient', '/account/switch', { method: 'POST', body: { card: own.card } })
      if (switched.status === 200 && switched.data?.token) {
        await owner.evaluate((tok) => sessionStorage.setItem('dr-tab-patient', tok), switched.data.token)
      }
      const info = await apiCall(owner, 'patient', `/visits/${visitId}`)
      if (info.status === 200) await cancelVisitIfActive(owner, visitId, info.data.visit.bookingRevision)
      await Promise.all([familyPage, doc].map((p) => p.close()))
    }
  })
})

test.describe('模拟网络延迟与诊室缺失（intercept /api/board）', () => {
  test('重连期间先等待新数据不显示旧叫号，诊室缺失提示现场核对且无 undefined', async ({ context, page }) => {
    const tag = String(Date.now()).slice(-5)
    await registerSamplePatient(page, { name: `跨页模拟${tag}`, password: `R9-CTMock-${tag}` })
    const realBoard = await apiOk(page, 'patient', '/board')
    const today = realBoard.today
    const doc = realBoard.doctors[0]

    const calledMissingRoom = {
      id: 9501,
      patientId: realBoard.profile.id,
      doctorId: 9999,
      realName: '模拟患者',
      gender: '女',
      age: 30,
      queueNo: 18,
      visitDay: today,
      slotCode: 'WALK_IN',
      visitState: 'CALLED',
      arrivedAt: `${today}T08:00:00`,
      calledAt: `${today}T09:00:00`,
      updatedAt: `${today}T09:00:00`,
    }

    let holdRefresh = false
    let releaseRefresh = null

    await page.route('**/api/board**', async (route) => {
      if (holdRefresh) {
        await new Promise((r) => {
          releaseRefresh = r
        })
      }
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          list: { ...realBoard, visits: [calledMissingRoom], orders: [] },
          totalCount: 1,
          msg: '',
          status: 200,
        }),
      })
    })

    await page.setViewportSize({ width: 390, height: 844 })
    await page.reload({ waitUntil: 'domcontentloaded' })
    await page.getByRole('navigation').getByRole('link', { name: '就诊档案' }).click()

    // 诊室缺失时应提示现场大屏或导诊台，且绝不出现 undefined 或猜测楼层
    const callout = page.locator('.callout')
    await expect(callout).toBeVisible()
    await expect(callout).toContainText('A018')
    await expect(callout).toContainText('现场大屏')
    await expect(callout).not.toContainText('undefined')
    await expect(callout).not.toContainText(/[1-9]F/)

    // 断网 -> 重连但延迟响应：必须保持「正在重新同步」且不提前显示旧 callout
    holdRefresh = true
    await context.setOffline(true)
    await expect(callout).toHaveCount(0)
    await context.setOffline(false)
    await expect(page.getByRole('status').filter({ hasText: '正在重新同步' })).toBeVisible()
    await expect(callout).toHaveCount(0)

    // 释放新响应后才恢复 callout
    holdRefresh = false
    if (releaseRefresh) releaseRefresh()
    await expect(callout).toBeVisible()
    await expect(callout).toContainText('A018')
    // Restore clean board with known room
    doc && (await expect(page.locator('.file-row')).toHaveCount(1))
  })
})
