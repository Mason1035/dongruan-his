import { test, expect } from '@playwright/test'
import {
  apiCall,
  apiOk,
  cancelVisitIfActive,
  loginViaUI,
  makeRequestKey,
  pickTimedSlot,
  registerSamplePatient,
} from './helpers.mjs'

test.describe('重复付款幂等与单笔流水验证', () => {
  test('同一挂号支付单幂等重开 + 6 路并发确认，严格只有 1 笔收款流水', async ({ context }) => {
    const pPat = await context.newPage()
    const pReg = await context.newPage()
    await loginViaUI(pPat, '/patient', '1', 'Sample-2026-1')
    await loginViaUI(pReg, '/workbench', 'R001', 'Demo-2026-R001')

    const board = await apiOk(pPat, 'patient', '/board')
    const today = board.today
    const week = await apiOk(pPat, 'patient', '/appointments/week')

    // 选一个未来可用且患者 1 未预约的医生分时号
    let picked = null
    for (const docId of [2, 3, 4, 5, 6, 7]) {
      const candidate = pickTimedSlot(week, docId, 1)
      if (!candidate) continue
      const conflict = board.visits.some(
        (v) =>
          v.doctorId === docId &&
          v.visitDay === candidate.day &&
          !['CANCELLED', 'FINISHED', 'NO_SHOW', 'EXPIRED'].includes(v.visitState),
      )
      if (!conflict) {
        picked = candidate
        break
      }
    }
    expect(picked, 'Should find a free future slot for duplicate payment test').toBeTruthy()

    const reqKey = makeRequestKey('dup-reg')
    const payload = {
      requestKey: reqKey,
      channel: 'WECHAT',
      registration: {
        doctorId: picked.doctor.id,
        day: picked.day,
        slot: picked.slot,
        realName: board.profile.realName,
        age: board.profile.age,
        gender: board.profile.gender,
        cardId: board.profile.id,
        expectedFee: picked.doctor.fee,
        expectedDoctor: picked.doctor.name,
        expectedDepartment: picked.doctor.department,
      },
    }

    // 同一 requestKey 连续两次建单 -> 必须返回完全相同的 tradeNo
    const open1 = await apiOk(pPat, 'patient', '/payments', { method: 'POST', body: payload })
    const open2 = await apiOk(pPat, 'patient', '/payments', { method: 'POST', body: payload })
    expect(open2.trade.tradeNo).toBe(open1.trade.tradeNo)

    const tradeNo = open1.trade.tradeNo
    const scanKey = open1.scanKey
    let visitId = 0
    let revision = 0

    try {
      // 模拟 6 路并发确认（含 1 路独立扫码页 /api/simulator/submit）
      const calls = Array.from({ length: 5 }, () =>
        apiCall(pPat, 'patient', `/payments/${tradeNo}/simulate`, {
          method: 'POST',
          body: { result: 'SUCCESS' },
        }),
      )
      calls.push(
        apiCall(pPat, 'patient', '/simulator/submit', {
          method: 'POST',
          body: { token: scanKey, result: 'SUCCESS' },
        }),
      )
      const responses = await Promise.all(calls)
      for (const r of responses) {
        expect(r.status).toBe(200)
        const state = r.data.trade ? r.data.trade.payState : r.data.state
        expect(state).toBe('SUCCESS')
      }

      const settled = await apiOk(pPat, 'patient', `/payments/${tradeNo}`)
      visitId = settled.trade.registerId
      expect(visitId).toBeGreaterThan(0)

      const detail = await apiOk(pPat, 'patient', `/visits/${visitId}`)
      revision = detail.visit.bookingRevision
      const positive = detail.receipts.filter((r) => r.orderId === 0 && r.amount > 0)
      expect(positive.length).toBe(1)
      expect(positive[0].amount).toBe(picked.doctor.fee)

      // 窗口 R001 流水核对：该挂号单严格只有 1 笔挂号收款
      const receipts = await apiOk(pReg, 'workbench', `/receipts?day=${today}`)
      const ledgerRows = receipts.filter((r) => r.registerId === visitId && r.orderId === 0 && r.amount > 0)
      expect(ledgerRows.length).toBe(1)
      expect(ledgerRows[0].tradeNo).toBe(tradeNo)
    } finally {
      if (visitId) {
        await cancelVisitIfActive(pPat, visitId, revision)
        // 核对退号后净额归零，严格 1 笔正向 + 1 笔负向流水
        const afterCancel = await apiOk(pPat, 'patient', `/visits/${visitId}`)
        const net = afterCancel.receipts.reduce((sum, r) => sum + r.amount, 0)
        expect(net).toBe(0)
        expect(afterCancel.receipts.length).toBe(2)
      }
    }
  })

  test('同一医嘱支付单 6 路并发确认，严格只有 1 笔收款流水', async ({ context }) => {
    const pPat = await context.newPage()
    const pDoc1 = await context.newPage()
    const pReg = await context.newPage()

    // 新建虚构患者并完成当日 D001 挂号 → 报到 → 接诊 → 保存未确诊病历
    const patientName = '重复付测试乙'
    await registerSamplePatient(pPat, {
      name: patientName,
      gender: '女',
      age: 29,
      password: 'DupTest-2026!b',
    })
    await loginViaUI(pDoc1, '/workbench', 'D001', 'Demo-2026-D001')
    await loginViaUI(pReg, '/workbench', 'R001', 'Demo-2026-R001')

    const boardPat = await apiOk(pPat, 'patient', '/board')
    const today = boardPat.today
    const week = await apiOk(pPat, 'patient', '/appointments/week')
    const doc1 = week.find((d) => d.day === today).doctors.find((d) => d.id === 1)
    const regOpen = await apiOk(pPat, 'patient', '/payments', {
      method: 'POST',
      body: {
        requestKey: makeRequestKey('dup-ord-reg'),
        channel: 'WECHAT',
        registration: {
          doctorId: 1,
          day: today,
          slot: 'WALK_IN',
          realName: patientName,
          age: 29,
          gender: '女',
          expectedFee: doc1.fee,
          expectedDoctor: doc1.name,
          expectedDepartment: doc1.department,
        },
      },
    })
    const regPaid = await apiOk(pPat, 'patient', `/payments/${regOpen.trade.tradeNo}/simulate`, {
      method: 'POST',
      body: { result: 'SUCCESS' },
    })
    const visitId = regPaid.trade.registerId
    const ticket = await apiOk(pPat, 'patient', `/payments/${regOpen.trade.tradeNo}/ticket`, {
      method: 'POST',
      body: {},
    })
    await apiOk(pPat, 'patient', `/appointments/${visitId}/check-in`, {
      method: 'POST',
      body: { revision: ticket.visit.bookingRevision },
    })
    await apiOk(pDoc1, 'workbench', `/visits/${visitId}/transition`, {
      method: 'POST',
      body: { action: 'start' },
    })
    await apiOk(pDoc1, 'workbench', `/visits/${visitId}/note`, {
      method: 'PUT',
      body: {
        complaint: '模拟咽痛（E2E 重复付款测试）',
        history: '',
        allergy: '无',
        diagnosis: '',
        advice: '',
        revision: 0,
      },
    })

    // 由 D001 开立 1 项检查（心电图检查，id=2，45.00 元）
    const boardDoc = await apiOk(pDoc1, 'workbench', `/board?day=${today}`)
    const ecg =
      boardDoc.services.find((s) => s.kind === 'CHECK' && s.id === 2) ||
      boardDoc.services.find((s) => s.kind === 'CHECK')
    expect(ecg).toBeTruthy()

    await apiOk(pDoc1, 'workbench', `/visits/${visitId}/orders`, {
      method: 'POST',
      body: {
        kind: ecg.kind,
        itemId: ecg.id,
        quantity: 1,
        instruction: 'E2E 重复付款测试项目',
        requestKey: makeRequestKey('dup-ord-create'),
      },
    })

    const detailBefore = await apiOk(pPat, 'patient', `/visits/${visitId}`)
    const unpaid = detailBefore.orders
      .filter((o) => o.orderState === 'UNPAID' && o.instruction === 'E2E 重复付款测试项目')
      .sort((a, b) => b.id - a.id)[0]
    expect(unpaid).toBeTruthy()

    const open = await apiOk(pPat, 'patient', '/payments', {
      method: 'POST',
      body: {
        requestKey: makeRequestKey('dup-ord-pay'),
        channel: 'ALIPAY',
        registerId: visitId,
        orderId: unpaid.id,
      },
    })
    const tradeNo = open.trade.tradeNo
    const scanKey = open.scanKey

    const responses = await Promise.all([
      ...Array.from({ length: 5 }, () =>
        apiCall(pPat, 'patient', `/payments/${tradeNo}/simulate`, {
          method: 'POST',
          body: { result: 'SUCCESS' },
        }),
      ),
      apiCall(pPat, 'patient', '/simulator/submit', {
        method: 'POST',
        body: { token: scanKey, result: 'SUCCESS' },
      }),
    ])
    for (const r of responses) {
      expect(r.status).toBe(200)
      const state = r.data.trade ? r.data.trade.payState : r.data.state
      expect(state).toBe('SUCCESS')
    }

    const detailAfter = await apiOk(pPat, 'patient', `/visits/${visitId}`)
    const orderAfter = detailAfter.orders.find((o) => o.id === unpaid.id)
    expect(orderAfter.orderState).toBe('PAID')
    const orderReceipts = detailAfter.receipts.filter((r) => r.orderId === unpaid.id && r.amount > 0)
    expect(orderReceipts.length).toBe(1)
    expect(orderReceipts[0].amount).toBe(ecg.price)

    // 窗口退费收尾，确保反复运行不会累积未执行项目
    await apiOk(pReg, 'workbench', `/visits/${visitId}/orders/${unpaid.id}`, {
      method: 'POST',
      body: { action: 'refund' },
    })
    const finalDetail = await apiOk(pPat, 'patient', `/visits/${visitId}`)
    const finalForOrder = finalDetail.receipts.filter((r) => r.orderId === unpaid.id)
    expect(finalForOrder.length).toBe(2)
    expect(finalForOrder.reduce((s, r) => s + r.amount, 0)).toBe(0)
  })
})
