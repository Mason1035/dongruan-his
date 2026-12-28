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
  testIdentity,
} from './helpers.mjs'

const button = (scope, name) =>
  scope.getByRole('button', { name, exact: typeof name === 'string' })

const SHOT_DIR = process.env.HIS_SHOT_DIR || resolve('test-results/r4-shots')

async function captureFailure(page, fileName) {
  mkdirSync(SHOT_DIR, { recursive: true })
  await page.screenshot({ path: resolve(SHOT_DIR, fileName), fullPage: false })
}

/** 查询某医生在目标日期的排班行（包含 closureRevision、scheduleRevision、booked、quota） */
async function getDoctorRow(mgrPage, day, doctorId) {
  const rows = await apiOk(mgrPage, 'admin', `/doctors?day=${day}`)
  return rows.find((d) => d.id === doctorId)
}

/** 仅用普通管理员工号 M001 调整排班限额 */
async function setDoctorQuota(mgrPage, day, doctorId, quota, previousRevision) {
  const body = { id: doctorId, day, quota, morningQuota: null }
  if (previousRevision !== undefined) body.previousRevision = previousRevision
  return apiOk(mgrPage, 'admin', '/schedule', { method: 'PUT', body })
}

/** 从 /api/appointments/week 找到某天某医生的第 N 个可用分时时段（避开 today 和午夜） */
function findFreeTimedSlots(week, day, doctorId, count = 2) {
  const plan = week.find((p) => p.day === day)
  if (!plan) return []
  const doc = plan.doctors.find((d) => d.id === doctorId)
  if (!doc || doc.suspended) return []
  return doc.slots
    .filter((s) => s.code !== 'WALK_IN' && !s.elapsed && s.offered !== false && s.remaining > 0)
    .slice(0, count)
    .map((s) => ({ doctor: doc, code: s.code }))
}

/** 通过真实业务 API 完成挂号支付并获取就诊 ID（不 mock、不绕过支付网关） */
async function bookAndPayViaApi(page, portal, { doctor, day, slot, channel = 'WECHAT', profile, waitId }) {
  const registration = {
    doctorId: doctor.id,
    day,
    slot,
    realName: profile.realName,
    ...(!profile.id ? { idNumber: testIdentity(profile.age, profile.gender) } : {}),
    age: profile.age,
    gender: profile.gender,
    cardId: profile.id || undefined,
    expectedFee: doctor.fee,
    expectedDoctor: doctor.name,
    expectedDepartment: doctor.department,
  }
  if (waitId) registration.waitId = waitId
  const opened = await apiOk(page, portal, '/payments', {
    method: 'POST',
    body: { requestKey: makeRequestKey('r4book'), channel, registration },
  })
  const settled = await apiOk(page, portal, `/payments/${opened.trade.tradeNo}/simulate`, {
    method: 'POST',
    body: { result: 'SUCCESS' },
  })
  expect(settled.trade.payState).toBe('SUCCESS')
  return { tradeNo: settled.trade.tradeNo, visitId: settled.trade.registerId }
}

/** 获取指定就诊的当前 revision（不存在或非本人返回 undefined） */
async function getVisit(page, portal, visitId) {
  const res = await apiCall(page, portal, `/visits/${visitId}`)
  if (res.status !== 200) return null
  return res.data
}

/** 在真实管理员排班页切到目标未来日期 */
async function switchManagerDay(mgrPage, day) {
  const dateInput = mgrPage.getByLabel('管理日期')
  // Date.fill already sends change. A second event can select the old date during the board refresh.
  await dateInput.fill(day)
  await expect(mgrPage.getByRole('button', { name: '刷新当前工作日' })).toBeEnabled()
  await expect(dateInput).toHaveValue(day)
  await expect(mgrPage.locator('.staff-schedule tbody tr').first()).toBeVisible({ timeout: 12_000 })
}

/**
 * 综合独立验收（仅使用 2 名自助建卡新患者 + R001 + D001 + D007 + M001，绝不使用 ROOT）。
 * 动态选择未来日期（week[1]..week[5]），避开本机午夜跨日。
 * 结束后完整清理预约、候补与排班状态，支持独立复跑及与任意测试文件乱序执行。
 */
const realtime=process.env.HIS_WAIT_EXPIRY==='1'
test(realtime?'候补保留自然到期，下一人收到名额并挂号':'两名新患者与跨岗位异常闭环：临时停诊、改约补差重试、降价退款、净收归零、末号竞争、候补顺延、重复提交', async ({
  context,
  page: patientA,
}) => {
  test.setTimeout(realtime ? 770_000:120_000)
  const runTag = String(Date.now()).slice(-5)

  // 注册两位独立新虚构患者（不打印密码或恢复码）
  await patientA.setViewportSize({ width: 390, height: 844 })
  const infoA = await registerSamplePatient(patientA, {
    name: `验收甲${runTag}`,
    gender: '女',
    age: 28,
    password: `R4-Pat-A-${runTag}`,
  })
  const patientB = await context.newPage()
  await patientB.setViewportSize({ width: 390, height: 844 })
  const infoB = await registerSamplePatient(patientB, {
    name: `验收乙${runTag}`,
    gender: '男',
    age: 31,
    password: `R4-Pat-B-${runTag}`,
  })

  const regPage = await context.newPage()
  const doc1Page = await context.newPage()
  const doc7Page = await context.newPage()
  const mgrPage = await context.newPage()
  await mgrPage.setViewportSize({ width: 1440, height: 900 })
  await doc1Page.setViewportSize({ width: 1280, height: 800 })
  await doc7Page.setViewportSize({ width: 1280, height: 800 })

  await loginViaUI(regPage, '/workbench', 'R001', 'Demo-2026-R001')
  await loginViaUI(doc1Page, '/workbench', 'D001', 'Demo-2026-D001')
  await loginViaUI(doc7Page, '/workbench', 'D007', 'Demo-2026-D007')
  await loginViaUI(mgrPage, '/admin', 'M001', 'Demo-2026-M001')

  // 读取两位患者的完整档案信息（用于 API 建数）
  const profileA = (await apiOk(patientA, 'patient', '/board')).profile
  const profileB = (await apiOk(patientB, 'patient', '/board')).profile
  expect(profileA.id).toBe(infoA.card)
  expect(profileB.id).toBe(infoB.card)

  // 动态选取未来日期（避开 today 与本机午夜，并确保目标医生在该日确实出诊且有余号）
  const week = await apiOk(patientA, 'patient', '/appointments/week')
  expect(week.length).toBeGreaterThanOrEqual(7)
  const hasTimed = (plan, doctorId) => {
    const doc = plan.doctors.find((d) => d.id === doctorId)
    return (
      !!doc &&
      !doc.suspended &&
      doc.slots.some((s) => s.code !== 'WALK_IN' && !s.elapsed && s.offered !== false && s.remaining > 0)
    )
  }
  const d7RowsByDay = new Map()
  for (const plan of week.slice(1)) {
    d7RowsByDay.set(plan.day, await getDoctorRow(mgrPage, plan.day, 7))
  }
  // Allocate the constrained days together so a weekly day off cannot be
  // consumed by a more flexible scenario and invalidate a later one.
  const isOpen=(p)=>hasTimed(p,7) && !d7RowsByDay.get(p.day)?.temporaryClosure
  const shared=(p)=>hasTimed(p,1)&&isOpen(p)
  const canQueue=(p)=>isOpen(p)&&d7RowsByDay.get(p.day).booked===0
  const goals=realtime?[canQueue]:[canQueue,shared,shared,(p)=>hasTimed(p,1),isOpen,(p)=>hasTimed(p,1)||isOpen(p)]
  function solve(selected=[]){
    if(selected.length===goals.length) return selected
    for (const p of week.slice(realtime?2:1)) {
      if (selected.includes(p.day)||!goals[selected.length](p))continue
      const result=solve([...selected,p.day])
      if(result)return result
    }
  }
  const days=solve()
  expect(days,'请用独立样例实例，确保护士窗口与两名医生未来排班尚未被占满').toBeTruthy()
  const [dayWait, daySusp, dayEx, dayOther, dayRace, dayDup] = days
  const dupDoctorId = !realtime && hasTimed(week.find((p)=>p.day===dayDup),1)?1:7

  // 记录需要清理/恢复的资源
  const createdVisits = [] // { page, portal, id }
  const createdWaitlists = [] // { page, id }
  const quotaBackups = [] // { day, doctorId, quota }
  let suspendedBackup = null // { day, doctorId }

  const cleanup = async () => {
    try {
      // 1. 先取消未完成的候补，避免 scheduleChanging 因保留号拒绝恢复限额
      for (const w of createdWaitlists) {
        if (!w.page.isClosed()) {
          await apiCall(w.page, 'patient', `/appointments/waitlist/${w.id}`, { method: 'DELETE' }).catch(
            () => {},
          )
        }
      }
      // 2. 取消所有仍处于可取消状态的测试预约
      for (const v of createdVisits) {
        if (v.page.isClosed()) continue
        const detail = await getVisit(v.page, v.portal, v.id).catch(() => null)
        const visit = detail?.visit
        if (visit && ['BOOKED', 'WAITING', 'CALLED'].includes(visit.visitState)) {
          await cancelVisitIfActive(v.page, visit.id, visit.bookingRevision).catch(() => {})
        }
      }
      // 3. 如处于停诊状态，先恢复出诊
      if (suspendedBackup && !mgrPage.isClosed()) {
        const row = await getDoctorRow(mgrPage, suspendedBackup.day, suspendedBackup.doctorId).catch(
          () => null,
        )
        if (row?.temporaryClosure) {
          await apiCall(mgrPage, 'admin', '/appointments/closure', {
            method: 'PUT',
            body: {
              day: suspendedBackup.day,
              doctorId: suspendedBackup.doctorId,
              suspended: false,
              substituteId: null,
              reason: '验收后恢复出诊',
              revision: row.closureRevision || 0,
            },
          }).catch(() => {})
        }
      }
      // 4. 恢复调整过的医生限额
      for (const q of [...quotaBackups].reverse()) {
        if (mgrPage.isClosed()) break
        const row = await getDoctorRow(mgrPage, q.day, q.doctorId).catch(() => null)
        if (row && row.quota !== q.quota && q.quota >= row.booked) {
          await apiCall(mgrPage, 'admin', '/schedule', {
            method: 'PUT',
            body: {
              id: q.doctorId,
              day: q.day,
              quota: q.quota,
              morningQuota: q.morningQuota ?? null,
              previousRevision: row.scheduleRevision,
            },
          }).catch(() => {})
        }
      }
    } catch {
      // 清理阶段不覆盖主测试错误
    }
  }

  try {
    // =========================================================================
    // 场景 1：临时停诊（M001 UI 操作）、影响对象、原号保护、重复停诊与通知数量
    // =========================================================================
    if (!realtime) await test.step('场景1：临时停诊影响对象、原号保护、重复停诊保护与通知数', async () => {
      const slotA = findFreeTimedSlots(week, daySusp, 1, 1)[0] // D001 陈嘉宁 daySusp
      const slotB1 = findFreeTimedSlots(week, daySusp, 7, 1)[0] // D007 徐亦安 daySusp
      const slotB2 = findFreeTimedSlots(week, dayOther, 1, 1)[0] // D001 陈嘉宁 dayOther
      expect(slotA && slotB1 && slotB2).toBeTruthy()

      const vA = await bookAndPayViaApi(patientA, 'patient', {
        doctor: slotA.doctor,
        day: daySusp,
        slot: slotA.code,
        profile: profileA,
      })
      createdVisits.push({ page: patientA, portal: 'patient', id: vA.visitId })

      const vB1 = await bookAndPayViaApi(patientB, 'patient', {
        doctor: slotB1.doctor,
        day: daySusp,
        slot: slotB1.code,
        profile: profileB,
      })
      createdVisits.push({ page: patientB, portal: 'patient', id: vB1.visitId })

      const vB2 = await bookAndPayViaApi(patientB, 'patient', {
        doctor: slotB2.doctor,
        day: dayOther,
        slot: slotB2.code,
        profile: profileB,
      })
      createdVisits.push({ page: patientB, portal: 'patient', id: vB2.visitId })

      // 确认 D001 与 D007 同科隔离
      const doc1Board = await apiOk(doc1Page, 'workbench', `/board?day=${daySusp}`)
      const doc7Board = await apiOk(doc7Page, 'workbench', `/board?day=${daySusp}`)
      expect(doc1Board.visits.some((v) => v.id === vA.visitId)).toBe(true)
      expect(doc1Board.visits.some((v) => v.id === vB1.visitId)).toBe(false)
      expect(doc7Board.visits.some((v) => v.id === vB1.visitId)).toBe(true)
      expect(doc7Board.visits.some((v) => v.id === vA.visitId)).toBe(false)

      const beforeRow = await getDoctorRow(mgrPage, daySusp, 1)
      const oldClosureRev = beforeRow.closureRevision || 0

      // 通过 M001 真实排班 UI 对陈嘉宁临时停诊并推荐同科徐亦安替诊
      await mgrPage.getByRole('link', { name: '出诊排班' }).click({ timeout: 12_000 })
      await switchManagerDay(mgrPage, daySusp)
      const docRowUi = mgrPage.locator('.staff-schedule tbody tr').filter({ hasText: '陈嘉宁' })
      await expect(docRowUi).toHaveCount(1)
      await button(docRowUi, '临时停诊').click({ timeout: 12_000 })
      const dialog = mgrPage.locator('.el-dialog:visible')
      await expect(dialog.locator('h3')).toContainText(daySusp)
      await dialog.getByLabel('停诊原因（仅内部留存）').fill('教学排班临时调整演练')
      await dialog.getByLabel('推荐同科替诊医生').selectOption('7')
      suspendedBackup = { day: daySusp, doctorId: 1 }
      await button(dialog, '停诊并通知').click({ timeout: 12_000 })
      await mgrPage.locator('.el-message-box .el-button--primary').click({ timeout: 12_000 })
      await expect(docRowUi.locator('.cell-status')).toContainText('临时停诊')
      await expect(button(docRowUi, '恢复出诊')).toBeVisible()

      // 核对受影响对象（患者甲 D001/daySusp）：原号保护（仍为 BOOKED），标记 SUSPENDED + 替诊 D007
      const detailA = await getVisit(patientA, 'patient', vA.visitId)
      expect(detailA.visit.visitState).toBe('BOOKED')
      expect(detailA.visit.arrivalStatus).toBe('SUSPENDED')
      expect(detailA.visit.substituteId).toBe(7)
      const noticesA = detailA.events.filter(
        (e) => e.actor === '门诊通知' && e.activity.includes('临时停诊'),
      )
      expect(noticesA, '受影响患者应精确收到 1 条停诊通知').toHaveLength(1)

      // 患者甲首页 UI 可见「临时停诊」与「选择替诊或改期」
      await patientA.reload({ waitUntil: 'domcontentloaded' })
      const cardA = patientA.locator('.visit-card').filter({ hasText: '陈嘉宁' })
      await expect(cardA).toContainText('临时停诊')
      await expect(cardA).toContainText('建议改约 徐亦安医生')
      await expect(button(cardA, '选择替诊或改期')).toBeVisible()

      // 核对未受影响对象：同日徐亦安 & 另一日陈嘉宁均无停诊状态与停诊通知
      const detailB1 = await getVisit(patientB, 'patient', vB1.visitId)
      const detailB2 = await getVisit(patientB, 'patient', vB2.visitId)
      expect(detailB1.visit.arrivalStatus).not.toBe('SUSPENDED')
      expect(detailB2.visit.arrivalStatus).not.toBe('SUSPENDED')
      expect(
        detailB1.events.filter((e) => e.actor === '门诊通知' && e.activity.includes('临时停诊')),
      ).toHaveLength(0)
      expect(
        detailB2.events.filter((e) => e.actor === '门诊通知' && e.activity.includes('临时停诊')),
      ).toHaveLength(0)

      // 重复停诊保护：旧 revision 与已停诊状态下重复提交均须返回 409，且不新增通知
      const dupStale = await apiCall(mgrPage, 'admin', '/appointments/closure', {
        method: 'PUT',
        body: {
          day: daySusp,
          doctorId: 1,
          suspended: true,
          substituteId: 7,
          reason: '重复提交演练',
          revision: oldClosureRev,
        },
      })
      expect(dupStale.status).toBe(409)
      const afterRow = await getDoctorRow(mgrPage, daySusp, 1)
      const dupSame = await apiCall(mgrPage, 'admin', '/appointments/closure', {
        method: 'PUT',
        body: {
          day: daySusp,
          doctorId: 1,
          suspended: true,
          substituteId: 7,
          reason: '重复提交演练2',
          revision: afterRow.closureRevision,
        },
      })
      expect(dupSame.status).toBe(409)
      const detailAAfter = await getVisit(patientA, 'patient', vA.visitId)
      expect(
        detailAAfter.events.filter((e) => e.actor === '门诊通知' && e.activity.includes('临时停诊')),
      ).toHaveLength(1)

      // 恢复出诊并退号清理场景 1 预约（避免干扰后续场景）
      await button(docRowUi, '恢复出诊').click()
      await button(mgrPage.locator('.el-dialog:visible'), '恢复出诊').click()
      await mgrPage.locator('.el-message-box .el-button--primary').click()
      await expect(docRowUi.locator('.cell-status')).not.toContainText('临时停诊')
      await expect(button(docRowUi, '临时停诊')).toBeVisible()
      suspendedBackup = null

      // 验证恢复出诊后原号仍受保护（未停诊状态可正常退号）
      const restoredA = await getVisit(patientA, 'patient', vA.visitId)
      expect(restoredA.visit.visitState).toBe('BOOKED')
      expect(restoredA.visit.arrivalStatus).toBe('FUTURE')
      await cancelVisitIfActive(patientA, vA.visitId, restoredA.visit.bookingRevision)
      await cancelVisitIfActive(patientB, vB1.visitId, detailB1.visit.bookingRevision)
      await cancelVisitIfActive(patientB, vB2.visitId, detailB2.visit.bookingRevision)
    })

    // =========================================================================
    // 场景 2、3、4：同科改约失败与补差重试 + 降价退款 + 最终退号净收为 0
    // =========================================================================
    if (!realtime) await test.step('场景2/3/4：同科改约补差失败重试、降价退款与最终退号净收归零', async () => {
      const slotEx7 = findFreeTimedSlots(week, dayEx, 7, 1)[0]
      expect(slotEx7).toBeTruthy()
      const initial = await bookAndPayViaApi(patientA, 'patient', {
        doctor: slotEx7.doctor,
        day: dayEx,
        slot: slotEx7.code,
        profile: profileA,
      })
      createdVisits.push({ page: patientA, portal: 'patient', id: initial.visitId })
      await patientA.reload({ waitUntil: 'domcontentloaded' })

      const card = patientA.locator('.visit-card').filter({ hasText: '徐亦安' }).first()
      await expect(card).toBeVisible()

      // 同科改约：徐亦安 ¥18 -> 陈嘉宁 ¥25（需补差 +¥7.00），先模拟失败
      await button(card, '改约时间').click()
      const dialog = patientA.locator('.booking-dialog')
      await dialog.locator('.exchange-clinic button').filter({ hasText: '陈嘉宁' }).click()
      await dialog.locator('.book-slots button:enabled:not(.wait-slot)').first().click()
      await expect(dialog.locator('.exchange-price')).toContainText('7.00')
      await button(dialog, /去补差/).click()
      await patientA.locator('.el-message-box .el-button--primary').click()

      const cashier = patientA.locator('.cashier')
      await expect(cashier).toBeVisible()
      await expect(cashier.locator('.pay-amount')).toContainText('7.00')
      await button(cashier, '创建支付单').click()
      await button(cashier, '模拟失败').click()
      await expect(cashier.locator('.no-charge')).toContainText('未变更原预约')

      // 断言失败后原预约完全未变，且仅存在 1 笔 +1800 流水
      const afterFail = await getVisit(patientA, 'patient', initial.visitId)
      expect(afterFail.visit.doctorId).toBe(7)
      expect(afterFail.visit.registrationFee).toBe(1800)
      expect(afterFail.receipts.filter((r) => r.orderId === 0)).toHaveLength(1)

      // 重试补差成功
      await button(cashier, '重新支付').click()
      await button(cashier, '创建支付单').click()
      await button(cashier, '模拟付款成功').click()
      await expect(cashier.locator('.el-dialog__title')).toContainText('改约成功')
      await button(cashier, '完成').click()

      const afterTopUp = await getVisit(patientA, 'patient', initial.visitId)
      expect(afterTopUp.visit.doctorId).toBe(1)
      expect(afterTopUp.visit.registrationFee).toBe(2500)
      expect(
        afterTopUp.receipts
          .filter((r) => r.orderId === 0)
          .map((r) => r.amount)
          .sort((a, b) => a - b),
      ).toEqual([700, 1800])

      // 验证 D001 可见、D007 不可见
      const d1Ex = await apiOk(doc1Page, 'workbench', `/board?day=${dayEx}`)
      const d7Ex = await apiOk(doc7Page, 'workbench', `/board?day=${dayEx}`)
      expect(d1Ex.visits.some((v) => v.id === initial.visitId)).toBe(true)
      expect(d7Ex.visits.some((v) => v.id === initial.visitId)).toBe(false)

      // 降价退款：陈嘉宁 ¥25 -> 徐亦安 ¥18（自动退 -¥7.00，不进收银台）
      const cardAfterUp = patientA.locator('.visit-card').filter({ hasText: '陈嘉宁' }).first()
      await button(cardAfterUp, '改约时间').click()
      await dialog.locator('.exchange-clinic button').filter({ hasText: '徐亦安' }).click()
      await dialog.locator('.book-slots button:enabled:not(.wait-slot)').first().click()
      await expect(dialog.locator('.exchange-price')).toContainText('原路退回')
      await expect(dialog.locator('.exchange-price')).toContainText('7.00')
      await button(dialog, '确认改约').click()
      await patientA.locator('.el-message-box .el-button--primary').click()
      await expect(dialog).toHaveCount(0)

      const afterDrop = await getVisit(patientA, 'patient', initial.visitId)
      expect(afterDrop.visit.doctorId).toBe(7)
      expect(afterDrop.visit.registrationFee).toBe(1800)
      const dropRegReceipts = afterDrop.receipts.filter((r) => r.orderId === 0)
      expect(dropRegReceipts.some((r) => r.amount === -700 && r.method === '改约退差价')).toBe(true)

      // 最终退号：净收严格归零（+1800 +700 -700 -1800 = 0）
      const cardBack = patientA.locator('.visit-card').filter({ hasText: '徐亦安' }).first()
      await button(cardBack, '退号').click()
      await button(patientA, '确认退号').click()
      await expect.poll(async () => (await getVisit(patientA, 'patient', initial.visitId)).visit.visitState).toBe(
        'CANCELLED',
      )

      const finalPat = await getVisit(patientA, 'patient', initial.visitId)
      const patRegReceipts = finalPat.receipts.filter((r) => r.orderId === 0)
      expect(patRegReceipts).toHaveLength(4)
      expect(patRegReceipts.reduce((sum, r) => sum + r.amount, 0)).toBe(0)

      // R001 收费台账侧交叉核对
      const today = (await apiOk(regPage, 'workbench', '/board')).today
      const ledger = await apiOk(regPage, 'workbench', `/receipts?day=${today}`)
      const visitLedger = ledger.filter((r) => r.registerId === initial.visitId && r.orderId === 0)
      expect(visitLedger).toHaveLength(4)
      expect(visitLedger.reduce((sum, r) => sum + r.amount, 0)).toBe(0)
    })

    // =========================================================================
    // 场景 5：末号竞争（两位新患者同时确认最后 1 个号，严格 1 成 1 败）
    // =========================================================================
    if (!realtime) await test.step('场景5：末号竞争（1 成功 1 失败，仅 1 笔有效流水）', async () => {
      const origRow = await getDoctorRow(mgrPage, dayRace, 7)
      quotaBackups.push({
        day: dayRace,
        doctorId: 7,
        quota: origRow.quota,
        morningQuota: origRow.morningQuota,
      })
      await setDoctorQuota(mgrPage, dayRace, 7, origRow.booked + 1, origRow.scheduleRevision)

      const freshWeek = await apiOk(patientA, 'patient', '/appointments/week')
      const raceSlot = findFreeTimedSlots(freshWeek, dayRace, 7, 1)[0]
      expect(raceSlot).toBeTruthy()

      const openA = await apiOk(patientA, 'patient', '/payments', {
        method: 'POST',
        body: {
          requestKey: makeRequestKey('r4raceA'),
          channel: 'WECHAT',
          registration: {
            doctorId: 7,
            day: dayRace,
            slot: raceSlot.code,
            realName: profileA.realName,
            age: profileA.age,
            gender: profileA.gender,
            cardId: profileA.id,
            expectedFee: raceSlot.doctor.fee,
            expectedDoctor: raceSlot.doctor.name,
            expectedDepartment: raceSlot.doctor.department,
          },
        },
      })
      const openB = await apiOk(patientB, 'patient', '/payments', {
        method: 'POST',
        body: {
          requestKey: makeRequestKey('r4raceB'),
          channel: 'ALIPAY',
          registration: {
            doctorId: 7,
            day: dayRace,
            slot: raceSlot.code,
            realName: profileB.realName,
            age: profileB.age,
            gender: profileB.gender,
            cardId: profileB.id,
            expectedFee: raceSlot.doctor.fee,
            expectedDoctor: raceSlot.doctor.name,
            expectedDepartment: raceSlot.doctor.department,
          },
        },
      })

      const [resA, resB] = await Promise.all([
        apiOk(patientA, 'patient', `/payments/${openA.trade.tradeNo}/simulate`, {
          method: 'POST',
          body: { result: 'SUCCESS' },
        }),
        apiOk(patientB, 'patient', `/payments/${openB.trade.tradeNo}/simulate`, {
          method: 'POST',
          body: { result: 'SUCCESS' },
        }),
      ])
      const states = [resA.trade.payState, resB.trade.payState].sort()
      expect(states, '末号竞争必须严格 1 成功 1 失败').toEqual(['FAILED', 'SUCCESS'])
      const winner = resA.trade.payState === 'SUCCESS' ? { p: patientA, id: resA.trade.registerId } : { p: patientB, id: resB.trade.registerId }
      createdVisits.push({ page: winner.p, portal: 'patient', id: winner.id })

      const loser = resA.trade.payState === 'FAILED' ? resA : resB
      expect(loser.trade.reason).toBeTruthy()
      const winnerDetail = await getVisit(winner.p, 'patient', winner.id)
      expect(winnerDetail.receipts.filter((r) => r.orderId === 0 && r.amount > 0)).toHaveLength(1)
      await cancelVisitIfActive(winner.p, winner.id, winnerDetail.visit.bookingRevision)
    })

    // =========================================================================
    // 场景 6：候补顺延（占位释放 -> 患者甲 OFFERED -> 主动放弃 -> 患者乙顺延 OFFERED）
    // HIS_WAIT_EXPIRY=1 启用 10 分钟真实计时，常规回归使用主动退出路径。
    // =========================================================================
    await test.step(realtime?'候补自然到期后第二位顺延':'场景6：候补顺延（第一位主动放弃触发第二位顺延）', async () => {
      const origWaitRow = await getDoctorRow(mgrPage, dayWait, 7)
      quotaBackups.push({
        day: dayWait,
        doctorId: 7,
        quota: origWaitRow.quota,
        morningQuota: origWaitRow.morningQuota,
      })
      const freshWeekWait = await apiOk(regPage, 'workbench', '/appointments/week')
      const target = findFreeTimedSlots(freshWeekWait, dayWait, 7, 1)[0]
      expect(target).toBeTruthy()

      // R001 窗口用现金占位（初诊虚构患者，不耗自助建卡限流，也不碰预置卡 1）
      const placeholder = await bookAndPayViaApi(regPage, 'workbench', {
        doctor: target.doctor,
        day: dayWait,
        slot: target.code,
        channel: 'CASH',
        profile: { realName: `占位虚构${runTag}`, gender: '女', age: 29, id: 0 },
      })
      createdVisits.push({ page: regPage, portal: 'workbench', id: placeholder.visitId })

      // M001 将当日限额收紧到当前已挂数，使 target 时段处于已满可候补状态
      const midRow = await getDoctorRow(mgrPage, dayWait, 7)
      await setDoctorQuota(mgrPage, dayWait, 7, midRow.booked, midRow.scheduleRevision)

      // 确认 target 时段确实为 offered=true, remaining=0
      const fullWeek = await apiOk(patientA, 'patient', '/appointments/week')
      const fullSlot = fullWeek
        .find((p) => p.day === dayWait)
        .doctors.find((d) => d.id === 7)
        .slots.find((s) => s.code === target.code)
      expect(fullSlot.offered).toBe(true)
      expect(fullSlot.remaining).toBe(0)

      // 患者甲、患者乙依次加入同一时段候补
      const waitA = await apiOk(patientA, 'patient', '/appointments/waitlist', {
        method: 'POST',
        body: { doctorId: 7, day: dayWait, slot: target.code },
      })
      createdWaitlists.push({ page: patientA, id: waitA.id })
      const waitB = await apiOk(patientB, 'patient', '/appointments/waitlist', {
        method: 'POST',
        body: { doctorId: 7, day: dayWait, slot: target.code },
      })
      createdWaitlists.push({ page: patientB, id: waitB.id })

      await patientA.reload({ waitUntil: 'domcontentloaded' })
      await patientB.reload({ waitUntil: 'domcontentloaded' })
      await expect(patientA.locator('.waiting-list')).toContainText('前方 0 人')
      await expect(patientB.locator('.waiting-list')).toContainText('前方 1 人')

      // R001 取消占位预约 -> 触发 promote，患者甲变为 OFFERED，患者乙仍为 WAITING
      const phDetail = await getVisit(regPage, 'workbench', placeholder.visitId)
      await apiOk(regPage, 'workbench', `/visits/${placeholder.visitId}/transition`, {
        method: 'POST',
        body: { action: 'cancel', revision: phDetail.visit.bookingRevision },
      })

      const checkWait = async (page, id) =>
        (await apiOk(page, 'patient', '/appointments/waitlist')).find((w) => w.id === id)
      expect((await checkWait(patientA, waitA.id)).state).toBe('OFFERED')
      expect((await checkWait(patientB, waitB.id)).state).toBe('WAITING')

      await patientA.reload({ waitUntil: 'domcontentloaded' })
      await expect(patientA.locator('.waiting-list')).toContainText('候补有号了')

      if(realtime){
        const seconds=(await checkWait(patientA,waitA.id)).remainingSeconds
        expect(seconds).toBeGreaterThan(555)
        console.log('候补保留开始，剩余秒数',seconds)
        const start=Date.now()
        await expect.poll(async()=> (await checkWait(patientB,waitB.id)).state,{intervals:[15000],timeout:670000}).toBe('OFFERED')
        expect((Date.now()-start)/1000).toBeGreaterThanOrEqual(seconds-1)
        expect((await checkWait(patientA,waitA.id)).state).toBe('EXPIRED')
        console.log('已自动释放并顺延，实测经过秒数',Math.floor((Date.now()-start)/1000))
      }else{
      // 患者甲在真实页面主动点击「取消候补」-> 立即顺延患者乙为 OFFERED
      await button(patientA.locator('.waiting-list'), '取消候补').click()
      await button(patientA, '确认取消').click()
      await expect(patientA.locator('.waiting-list')).toHaveCount(0)
      }

      await expect.poll(async () => (await checkWait(patientB, waitB.id)).state).toBe('OFFERED')

      // 患者乙通过真实页面完成候补付款
      await patientB.reload({ waitUntil: 'domcontentloaded' })
      await expect(patientB.locator('.waiting-list')).toContainText('候补有号了')
      await button(patientB.locator('.waiting-list'), /去挂号/).click()
      const cashierB = patientB.locator('.cashier')
      await button(cashierB, '创建支付单').click()
      await button(cashierB, '模拟付款成功').click()
      await expect(cashierB.locator('.el-dialog__title')).toContainText('挂号成功')
      await button(cashierB, '完成').click()

      const boardB = await apiOk(patientB, 'patient', '/board')
      const waitVisit = boardB.visits.find((v) => v.doctorId === 7 && v.visitDay === dayWait && v.visitState === 'BOOKED')
      expect(waitVisit).toBeTruthy()
      createdVisits.push({ page: patientB, portal: 'patient', id: waitVisit.id })
      await cancelVisitIfActive(patientB, waitVisit.id, waitVisit.bookingRevision)
    })

    // =========================================================================
    // 场景 7：重复提交的流水和消息数量（同 requestKey 并发下单 + 6 次并发确认）
    // =========================================================================
    if (!realtime) await test.step('场景7：重复提交幂等（同 requestKey 与 6 并发模拟成功仅 1 笔流水与 1 条建号事件）', async () => {
      const dupWeek = await apiOk(patientA, 'patient', '/appointments/week')
      const dupSlot = findFreeTimedSlots(dupWeek, dayDup, dupDoctorId, 1)[0]
      expect(dupSlot).toBeTruthy()

      const key = makeRequestKey('r4dup')
      const openPayload = {
        requestKey: key,
        channel: 'WECHAT',
        registration: {
          doctorId: dupDoctorId,
          day: dayDup,
          slot: dupSlot.code,
          realName: profileA.realName,
          age: profileA.age,
          gender: profileA.gender,
          cardId: profileA.id,
          expectedFee: dupSlot.doctor.fee,
          expectedDoctor: dupSlot.doctor.name,
          expectedDepartment: dupSlot.doctor.department,
        },
      }
      const opens = await Promise.all([
        apiOk(patientA, 'patient', '/payments', { method: 'POST', body: openPayload }),
        apiOk(patientA, 'patient', '/payments', { method: 'POST', body: openPayload }),
        apiOk(patientA, 'patient', '/payments', { method: 'POST', body: openPayload }),
      ])
      const tradeNos = new Set(opens.map((o) => o.trade.tradeNo))
      expect(tradeNos.size, '同 requestKey 并发下单只能生成 1 个支付单').toBe(1)
      const tradeNo = opens[0].trade.tradeNo

      const confirms = await Promise.all(
        Array.from({ length: 6 }, () =>
          apiOk(patientA, 'patient', `/payments/${tradeNo}/simulate`, {
            method: 'POST',
            body: { result: 'SUCCESS' },
          }),
        ),
      )
      expect(confirms.every((c) => c.trade.payState === 'SUCCESS')).toBe(true)
      const visitIds = new Set(confirms.map((c) => c.trade.registerId))
      expect(visitIds.size).toBe(1)
      const visitId = confirms[0].trade.registerId
      createdVisits.push({ page: patientA, portal: 'patient', id: visitId })

      const detail = await getVisit(patientA, 'patient', visitId)
      const posRegReceipts = detail.receipts.filter((r) => r.orderId === 0 && r.amount > 0)
      expect(posRegReceipts, '6 并发确认后只能生成 1 笔正额挂号流水').toHaveLength(1)
      // RegistrationService.admit 正常建号精确写入 3 条不同事件，6 并发确认后不应重复
      expect(
        detail.events.filter((e) => e.activity === '挂号费已到账'),
        '「挂号费已到账」事件必须精确为 1 条',
      ).toHaveLength(1)
      expect(
        detail.events.filter((e) => e.activity.startsWith('挂号成功 · ')),
        '「挂号成功」事件必须精确为 1 条',
      ).toHaveLength(1)
      expect(
        detail.events.filter((e) => e.activity.startsWith('预约成功 · ')),
        '「预约成功」事件必须精确为 1 条',
      ).toHaveLength(1)
      expect(detail.events, '6 并发确认后审计事件总数应精确为 3 条').toHaveLength(3)

      // 台账侧交叉验证
      const today = (await apiOk(regPage, 'workbench', '/board')).today
      const ledger = await apiOk(regPage, 'workbench', `/receipts?day=${today}`)
      expect(
        ledger.filter((r) => r.registerId === visitId && r.orderId === 0 && r.amount > 0),
      ).toHaveLength(1)
    })
  } catch (err) {
    await captureFailure(patientA, 'fail-multi-account-flow.png')
    throw err
  } finally {
    await cleanup()
  }
})
