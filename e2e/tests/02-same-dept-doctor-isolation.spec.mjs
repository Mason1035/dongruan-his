import { test, expect } from '@playwright/test'
import { apiCall, apiOk, loginViaUI, makeRequestKey, registerSamplePatient } from './helpers.mjs'

test.describe('同科医生数据与接口隔离', () => {
  test('呼吸内科 D001 接诊患者，同科室 D007 队列不可见且详情/病历/医嘱/历史全部 403', async ({ context }) => {
    const pPatient = await context.newPage()
    const pDoc1 = await context.newPage()
    const pDoc7 = await context.newPage()

    // 新建虚构患者，避免与样例数据中已有 D001 当日记录冲突
    const patientName = '隔离测试甲'
    await registerSamplePatient(pPatient, {
      name: patientName,
      gender: '男',
      age: 31,
      password: 'IsoTest-2026!a',
    })

    const hello = await apiOk(pPatient, 'patient', '/hello')
    const today = hello.today

    // 预约今日呼吸内科 D001（陈嘉宁）现场号并模拟付款 + 报到
    const week = await apiOk(pPatient, 'patient', '/appointments/week')
    const todayPlan = week.find((d) => d.day === today)
    const doc1 = todayPlan.doctors.find((d) => d.id === 1)
    expect(doc1, 'D001 should exist in today plan').toBeTruthy()
    const slot = doc1.slots.find((s) => s.code === 'WALK_IN' && s.remaining > 0)
    expect(slot, 'D001 WALK_IN slot should be available').toBeTruthy()

    const checkout = await apiOk(pPatient, 'patient', '/payments', {
      method: 'POST',
      body: {
        requestKey: makeRequestKey('iso-reg'),
        channel: 'WECHAT',
        registration: {
          doctorId: 1,
          day: today,
          slot: 'WALK_IN',
          realName: patientName,
          age: 31,
          gender: '男',
          expectedFee: doc1.fee,
          expectedDoctor: doc1.name,
          expectedDepartment: doc1.department,
        },
      },
    })
    const settled = await apiOk(pPatient, 'patient', `/payments/${checkout.trade.tradeNo}/simulate`, {
      method: 'POST',
      body: { result: 'SUCCESS' },
    })
    expect(settled.trade.payState).toBe('SUCCESS')
    const visitId = settled.trade.registerId
    expect(visitId).toBeGreaterThan(0)

    const ticket = await apiOk(pPatient, 'patient', `/payments/${checkout.trade.tradeNo}/ticket`, {
      method: 'POST',
      body: {},
    })
    await apiOk(pPatient, 'patient', `/appointments/${visitId}/check-in`, {
      method: 'POST',
      body: { revision: ticket.visit.bookingRevision },
    })

    // 同一浏览器上下文登录呼吸内科两位医生：D001（陈嘉宁）与 D007（徐亦安）
    await loginViaUI(pDoc1, '/workbench', 'D001', 'Demo-2026-D001')
    await loginViaUI(pDoc7, '/workbench', 'D007', 'Demo-2026-D007')

    const b1 = await apiOk(pDoc1, 'workbench', `/board?day=${today}`)
    const b7 = await apiOk(pDoc7, 'workbench', `/board?day=${today}`)

    expect(b1.actor.unit).toBe('呼吸内科')
    expect(b7.actor.unit).toBe('呼吸内科')

    // D001 可见该患者并可接诊；D007 队列和 carryVisits 均不可见该患者
    expect(b1.visits.some((v) => v.id === visitId)).toBe(true)
    expect(b7.visits.some((v) => v.id === visitId)).toBe(false)
    expect((b7.carryVisits || []).some((v) => v.id === visitId)).toBe(false)

    // D001 正常开始接诊并保存病历（若当前诊室正在叫号别人不影响直接接诊）
    await apiOk(pDoc1, 'workbench', `/visits/${visitId}/transition`, {
      method: 'POST',
      body: { action: 'start' },
    })
    await apiOk(pDoc1, 'workbench', `/visits/${visitId}/note`, {
      method: 'PUT',
      body: {
        complaint: '模拟咳嗽三天（E2E 隔离测试）',
        history: '',
        allergy: '无',
        diagnosis: '',
        advice: '',
        revision: 0,
      },
    })

    // D001 可读取详情
    const detail1 = await apiOk(pDoc1, 'workbench', `/visits/${visitId}`)
    expect(detail1.visit.id).toBe(visitId)

    // D007 直接猜 visitId 访问详情、写病历、开医嘱、状态流转、查既往史全部 403
    const attempts = [
      apiCall(pDoc7, 'workbench', `/visits/${visitId}`),
      apiCall(pDoc7, 'workbench', `/visits/${visitId}/note`, {
        method: 'PUT',
        body: { complaint: '越权修改', history: '', allergy: '', diagnosis: '', advice: '', revision: 1 },
      }),
      apiCall(pDoc7, 'workbench', `/visits/${visitId}/orders`, {
        method: 'POST',
        body: {
          kind: 'CHECK',
          itemId: 2,
          quantity: 1,
          instruction: '越权开单',
          requestKey: makeRequestKey('iso-evil'),
        },
      }),
      apiCall(pDoc7, 'workbench', `/visits/${visitId}/transition`, {
        method: 'POST',
        body: { action: 'finish' },
      }),
      apiCall(pDoc7, 'workbench', `/visits/${visitId}/history`),
    ]
    const results = await Promise.all(attempts)
    for (const r of results) {
      expect(r.status, `Expected 403 for D007 cross-doctor access, got ${r.status} (${r.msg})`).toBe(403)
    }

    // UI 层面验证 D007 工作台页面不包含该虚构患者姓名
    await pDoc7.reload({ waitUntil: 'domcontentloaded' })
    await pDoc7.locator('.staff-console').waitFor({ state: 'visible' })
    const bodyText = await pDoc7.locator('.staff-console').innerText()
    expect(bodyText).not.toContain(patientName)
  })
})
