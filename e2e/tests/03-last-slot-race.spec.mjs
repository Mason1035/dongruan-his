import { test, expect } from '@playwright/test'
import { apiCall, apiOk, cancelVisitIfActive, loginViaUI, makeRequestKey } from './helpers.mjs'

test.describe('两个患者并发争抢最后一个号', () => {
  test('仅剩最后 1 个号时两位患者同时确认支付：严格 1 成功 1 失败且无重复流水', async ({ context }) => {
    const pAdmin = await context.newPage()
    const pReg = await context.newPage()
    const pA = await context.newPage()
    const pB = await context.newPage()

    await loginViaUI(pAdmin, '/admin', 'M001', 'Demo-2026-M001')
    await loginViaUI(pReg, '/workbench', 'R001', 'Demo-2026-R001')
    await loginViaUI(pA, '/patient', '1', 'Sample-2026-1')
    await loginViaUI(pB, '/patient', '2', 'Sample-2026-2')

    const boardA = await apiOk(pA, 'patient', '/board')
    const boardB = await apiOk(pB, 'patient', '/board')
    const today = boardA.today

    // 使用 M001 查找未来某天（默认 doctorId=8 叶舒），避开患者 1/2 当日已有预约
    const weekA = await apiOk(pA, 'patient', '/appointments/week')
    const targetDoctorId = 8
    const hasActiveVisit = (board, docId, day) =>
      board.visits.some(
        (v) =>
          v.doctorId === docId &&
          v.visitDay === day &&
          !['CANCELLED', 'FINISHED', 'NO_SHOW', 'EXPIRED'].includes(v.visitState),
      )

    let targetDay = ''
    let originalQuota = 0
    let targetDoc = null
    for (let i = 1; i < weekA.length; i++) {
      const plan = weekA[i]
      if (
        hasActiveVisit(boardA, targetDoctorId, plan.day) ||
        hasActiveVisit(boardB, targetDoctorId, plan.day)
      )
        continue
      const docs = await apiOk(pAdmin, 'admin', `/doctors?day=${plan.day}`)
      const doc = docs.find((d) => d.id === targetDoctorId)
      if (!doc) continue
      targetDay = plan.day
      originalQuota = doc.quota
      targetDoc = doc
      break
    }
    expect(targetDay, 'Should find a future day without conflicting appointments for doctor 8').toBeTruthy()

    let winnerPage = null
    let winnerVisitId = 0
    let winnerRevision = 0

    try {
      // M001 将目标医生当日限额精准调至 booked + 1（全天仅剩最后 1 个号）
      const lastQuota = targetDoc.booked + 1
      await apiOk(pAdmin, 'admin', '/schedule', {
        method: 'PUT',
        body: { id: targetDoctorId, day: targetDay, quota: lastQuota },
      })

      // 从 /api/appointments/week 获取唯一仍有余量的那个分时时段
      const updatedWeek = await apiOk(pA, 'patient', '/appointments/week')
      const dayPlan = updatedWeek.find((d) => d.day === targetDay)
      const docAvail = dayPlan.doctors.find((d) => d.id === targetDoctorId)
      expect(docAvail.remaining).toBe(1)
      const lastSlot = docAvail.slots.find((s) => s.code !== 'WALK_IN' && s.remaining === 1)
      expect(lastSlot, 'Should locate the single remaining timed slot').toBeTruthy()

      const makeRegPayload = (profile) => ({
        requestKey: makeRequestKey('race'),
        channel: 'WECHAT',
        registration: {
          doctorId: targetDoctorId,
          day: targetDay,
          slot: lastSlot.code,
          realName: profile.realName,
          age: profile.age,
          gender: profile.gender,
          cardId: profile.id,
          expectedFee: docAvail.fee,
          expectedDoctor: docAvail.name,
          expectedDepartment: docAvail.department,
        },
      })

      // 验证「下单不锁号」：两位患者都能成功创建 PENDING 支付单
      const [payA, payB] = await Promise.all([
        apiOk(pA, 'patient', '/payments', { method: 'POST', body: makeRegPayload(boardA.profile) }),
        apiOk(pB, 'patient', '/payments', { method: 'POST', body: makeRegPayload(boardB.profile) }),
      ])
      expect(payA.trade.payState).toBe('PENDING')
      expect(payB.trade.payState).toBe('PENDING')

      // 真正并发触发两笔支付单确认结算
      const [resA, resB] = await Promise.all([
        apiCall(pA, 'patient', `/payments/${payA.trade.tradeNo}/simulate`, {
          method: 'POST',
          body: { result: 'SUCCESS' },
        }),
        apiCall(pB, 'patient', `/payments/${payB.trade.tradeNo}/simulate`, {
          method: 'POST',
          body: { result: 'SUCCESS' },
        }),
      ])
      expect(resA.status).toBe(200)
      expect(resB.status).toBe(200)

      const states = [resA.data.trade.payState, resB.data.trade.payState].sort()
      expect(states).toEqual(['FAILED', 'SUCCESS'])

      const winner = resA.data.trade.payState === 'SUCCESS' ? resA.data.trade : resB.data.trade
      const loser = resA.data.trade.payState === 'FAILED' ? resA.data.trade : resB.data.trade
      winnerPage = resA.data.trade.payState === 'SUCCESS' ? pA : pB
      winnerVisitId = winner.registerId
      expect(loser.reason).toMatch(/已满|停诊|更换/)

      // 通过 R001 核对：目标医生该时段只新增 1 条有效挂号记录，且仅 1 笔成功收款流水
      const regBoard = await apiOk(pReg, 'workbench', `/board?day=${targetDay}`)
      const slotVisits = regBoard.visits.filter(
        (v) => v.doctorId === targetDoctorId && v.slotCode === lastSlot.code && v.visitState !== 'CANCELLED',
      )
      expect(slotVisits.length).toBe(1)
      expect(slotVisits[0].id).toBe(winnerVisitId)
      winnerRevision = slotVisits[0].bookingRevision

      const receipts = await apiOk(pReg, 'workbench', `/receipts?day=${today}`)
      const winReceipts = receipts.filter((r) => r.registerId === winnerVisitId && r.orderId === 0)
      expect(winReceipts.length).toBe(1)
      expect(winReceipts[0].amount).toBe(docAvail.fee)

      const loserReceipts = receipts.filter(
        (r) => r.tradeNo === loser.tradeNo || (loser.registerId > 0 && r.registerId === loser.registerId),
      )
      expect(loserReceipts.length).toBe(0)
    } finally {
      // 清理胜出预约并恢复排班限额，确保脚本可重复运行
      if (winnerPage && winnerVisitId) {
        await cancelVisitIfActive(winnerPage, winnerVisitId, winnerRevision)
      }
      if (targetDay) {
        await apiCall(pAdmin, 'admin', '/schedule', {
          method: 'PUT',
          body: { id: targetDoctorId, day: targetDay, quota: originalQuota },
        })
      }
    }
  })
})
