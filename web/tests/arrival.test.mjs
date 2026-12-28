import test from 'node:test'
import assert from 'node:assert/strict'

const { buildArrivalView, checkInWindow, formatTicket } = await import(
  '../src/views/arrival/arrival.ts'
)

const doctor = (overrides = {}) => ({
  id: 1,
  name: '陈嘉宁',
  department: '呼吸内科',
  title: '主任医师',
  room: '3F · 301',
  fee: 2500,
  quota: 20,
  booked: 1,
  remaining: 19,
  morningQuota: null,
  morningBooked: 0,
  scheduleRevision: 1,
  ...overrides,
})

const subDoctor = doctor({ id: 7, name: '徐亦安', room: '3F · 305', fee: 1800 })

const visit = (overrides = {}) => ({
  id: 501,
  patientId: 88,
  doctorId: 1,
  realName: '模拟甲',
  gender: '女',
  age: 29,
  queueNo: 12,
  visitDay: '2026-12-27',
  slotCode: '09:00',
  checkedInAt: null,
  ahead: null,
  queueRank: 12,
  skippedCount: 0,
  registrationFee: 2500,
  bookingRevision: 1,
  channelName: 'PATIENT',
  substituteId: null,
  arrivalStatus: 'OPEN',
  visitState: 'BOOKED',
  arrivedAt: '2026-12-27T08:00:00',
  calledAt: null,
  startedAt: null,
  endedAt: null,
  updatedAt: '2026-12-27T08:00:00',
  ...overrides,
})

test('基础工具函数：凭证号补零与分时窗口严格遵循 -30/+60 分钟规则', () => {
  assert.equal(formatTicket(5), 'A005')
  assert.equal(formatTicket(12), 'A012')
  assert.equal(formatTicket(123), 'A123')
  assert.equal(checkInWindow('09:00'), '08:30–10:00')
  assert.equal(checkInWindow('13:30'), '13:00–14:30')
})

test('覆盖 FUTURE、EARLY、OPEN(分时/现场)、LATE、NO_SHOW、EXPIRED、CANCELLED、FINISHED', () => {
  const future = buildArrivalView({
    visit: visit({ visitDay: '2026-12-28', arrivalStatus: 'FUTURE', slotCode: '09:00' }),
    doctor: doctor(),
    activePatientId: 88,
  })
  assert.equal(future.stage, 'FUTURE')
  assert.equal(future.canCheckIn, false)
  assert.equal(future.canRemind, true)
  assert.ok(future.headline.includes('就诊当天 08:30–10:00'))

  const early = buildArrivalView({
    visit: visit({ arrivalStatus: 'EARLY', slotCode: '14:00' }),
    doctor: doctor(),
    activePatientId: 88,
  })
  assert.equal(early.stage, 'EARLY')
  assert.equal(early.canCheckIn, false)
  assert.equal(early.canRemind, true)
  assert.ok(early.headline.includes('今天 13:30–15:00'))

  const openTimed = buildArrivalView({
    visit: visit({ arrivalStatus: 'OPEN', slotCode: '09:00' }),
    doctor: doctor(),
    activePatientId: 88,
  })
  assert.equal(openTimed.stage, 'OPEN')
  assert.equal(openTimed.canCheckIn, true)
  assert.equal(openTimed.checkInLabel, '我已到院，报到')
  assert.ok(openTimed.meta.includes('08:30–10:00'))

  const openWalkIn = buildArrivalView({
    visit: visit({ arrivalStatus: 'OPEN', slotCode: 'WALK_IN' }),
    doctor: doctor(),
    activePatientId: 88,
  })
  assert.equal(openWalkIn.stage, 'OPEN')
  assert.equal(openWalkIn.canCheckIn, true)
  assert.equal(openWalkIn.canRemind, false)
  assert.equal(openWalkIn.meta, '当日现场号')
  assert.equal(/–/.test(openWalkIn.headline + openWalkIn.nextStep), false, '现场号不得虚构时间窗口')
  assert.ok(openWalkIn.nextStep.includes('不会重复收费'))

  const late = buildArrivalView({
    visit: visit({ arrivalStatus: 'LATE', slotCode: '09:00' }),
    doctor: doctor(),
    activePatientId: 88,
  })
  assert.equal(late.stage, 'LATE')
  assert.equal(late.urgent, true)
  assert.equal(late.canCheckIn, false)
  assert.ok(late.nextStep.includes('一楼挂号窗口'))

  const noShow = buildArrivalView({
    visit: visit({ visitState: 'NO_SHOW', arrivalStatus: null }),
    doctor: doctor(),
    activePatientId: 88,
  })
  assert.equal(noShow.stage, 'NO_SHOW')
  assert.equal(noShow.canCheckIn, false)

  const expired = buildArrivalView({
    visit: visit({ visitState: 'EXPIRED', arrivalStatus: null }),
    doctor: doctor(),
    activePatientId: 88,
  })
  assert.equal(expired.stage, 'EXPIRED')
  assert.ok(expired.headline.includes('已报到'))

  const cancelled = buildArrivalView({
    visit: visit({ visitState: 'CANCELLED', arrivalStatus: null }),
    doctor: doctor(),
    activePatientId: 88,
  })
  assert.equal(cancelled.stage, 'CANCELLED')
  assert.equal(cancelled.canCheckIn, false)
  assert.ok(cancelled.headline.includes('已退号'))

  const finished = buildArrivalView({
    visit: visit({ visitState: 'FINISHED', arrivalStatus: null }),
    doctor: doctor(),
    activePatientId: 88,
  })
  assert.equal(finished.visible, false)
})

test('临时停诊优先级最高，即使 WALK_IN 或 OPEN 也不得显示可报到', () => {
  const suspWalkIn = buildArrivalView({
    visit: visit({
      visitState: 'BOOKED',
      arrivalStatus: 'SUSPENDED',
      slotCode: 'WALK_IN',
      substituteId: 7,
    }),
    doctor: doctor(),
    substitute: subDoctor,
    activePatientId: 88,
  })
  assert.equal(suspWalkIn.stage, 'SUSPENDED')
  assert.equal(suspWalkIn.urgent, true)
  assert.equal(suspWalkIn.canCheckIn, false)
  assert.equal(suspWalkIn.canReschedule, true)
  assert.equal(suspWalkIn.rescheduleLabel, '选择替诊或改期')
  assert.ok(suspWalkIn.substituteText.includes('建议改约 徐亦安医生'))

  const suspOffline = buildArrivalView({
    visit: visit({ visitState: 'BOOKED', arrivalStatus: 'SUSPENDED', slotCode: '09:00' }),
    doctor: doctor(),
    activePatientId: 88,
    offline: true,
  })
  assert.equal(suspOffline.canReschedule, false)
  assert.equal(suspOffline.stale, true)
})

test('WAITING 严格区分 null、0、正数，过号重排提示无需重新挂号且不推算分钟数', () => {
  const unknown = buildArrivalView({
    visit: visit({ visitState: 'WAITING', arrivalStatus: null, ahead: null, queueNo: 99 }),
    doctor: doctor(),
    activePatientId: 88,
  })
  assert.equal(unknown.stage, 'WAITING')
  assert.equal(unknown.meta, '前方人数待更新')
  assert.equal(/分钟|99/.test(unknown.headline), false)

  const head = buildArrivalView({
    visit: visit({ visitState: 'WAITING', arrivalStatus: null, ahead: 0 }),
    doctor: doctor(),
    activePatientId: 88,
  })
  assert.equal(head.meta, '前方 0 人')
  assert.ok(head.nextStep.includes('仍需等待医生叫号'))

  const queued = buildArrivalView({
    visit: visit({ visitState: 'WAITING', arrivalStatus: null, ahead: 3, queueNo: 50 }),
    doctor: doctor(),
    activePatientId: 88,
  })
  assert.equal(queued.meta, '前方 3 人')
  assert.ok(queued.headline.includes('前方还有 3 人'))
  assert.equal(queued.headline.includes('分钟'), false)

  const requeued = buildArrivalView({
    visit: visit({ visitState: 'WAITING', arrivalStatus: null, ahead: 1, skippedCount: 1 }),
    doctor: doctor(),
    activePatientId: 88,
  })
  assert.equal(requeued.stage, 'REQUEUED')
  assert.equal(requeued.badge, '过号已重排')
  assert.equal(requeued.urgent, true)
  assert.ok(requeued.headline.includes('无需重新挂号'))
  assert.ok(requeued.headline.includes('前方还有 1 人'))
})

test('CALLED 突出本人凭证号与已知诊室，诊室缺失时不猜楼层也不出现 undefined', () => {
  const called = buildArrivalView({
    visit: visit({
      visitState: 'CALLED',
      arrivalStatus: null,
      queueNo: 7,
      skippedCount: 1,
      calledAt: '2026-12-27T09:10:00',
    }),
    doctor: doctor({ room: '3F · 301' }),
    activePatientId: 88,
  })
  assert.equal(called.stage, 'CALLED')
  assert.equal(called.urgent, true)
  assert.ok(called.headline.includes('A007'))
  assert.ok(called.headline.includes('3F · 301'))
  assert.equal(called.headline.includes('过号已重排'), false)

  const noRoom = buildArrivalView({
    visit: visit({ visitState: 'CALLED', arrivalStatus: null, queueNo: 7, calledAt: '2026-12-27T09:10:00' }),
    doctor: undefined,
    activePatientId: 88,
  })
  assert.equal(noRoom.headline.includes('undefined'), false)
  assert.equal(noRoom.nextStep.includes('undefined'), false)
  assert.equal(/[1-9]F/.test(noRoom.headline + noRoom.nextStep), false, '诊室缺失不得猜测楼层')
  assert.ok(noRoom.nextStep.includes('现场大屏'))

  const inVisitBare = buildArrivalView({
    visit: visit({ visitState: 'IN_VISIT', arrivalStatus: null, skippedCount: 2 }),
    doctor: doctor(),
    activePatientId: 88,
    hasOrders: false,
  })
  assert.equal(inVisitBare.visible, true)
  assert.equal(inVisitBare.stage, 'IN_VISIT')
  assert.equal(inVisitBare.headline.includes('过号'), false)
  assert.equal(inVisitBare.headline.includes('叫号'), false)

  const inVisitWithOrders = buildArrivalView({
    visit: visit({ visitState: 'IN_VISIT', arrivalStatus: null }),
    doctor: doctor(),
    activePatientId: 88,
    hasOrders: true,
  })
  assert.equal(inVisitWithOrders.visible, false)
})

test('断网、恢复同步、重复刷新去重、复叫触发新播报、切卡隔离与同日两诊互不串态', () => {
  const off = buildArrivalView({
    visit: visit({ arrivalStatus: 'OPEN' }),
    doctor: doctor(),
    activePatientId: 88,
    offline: true,
  })
  assert.equal(off.stale, true)
  assert.equal(off.canCheckIn, false)
  assert.ok(off.staleNotice.includes('网络已断开'))

  const syncing = buildArrivalView({
    visit: visit({ arrivalStatus: 'OPEN' }),
    doctor: doctor(),
    activePatientId: 88,
    syncing: true,
  })
  assert.equal(syncing.stale, true)
  assert.equal(syncing.canCheckIn, false)
  assert.ok(syncing.staleNotice.includes('正在重新同步'))

  const mismatch = buildArrivalView({
    visit: visit({ patientId: 88, arrivalStatus: 'OPEN' }),
    doctor: doctor(),
    activePatientId: 99,
  })
  assert.equal(mismatch.visible, false)
  assert.equal(mismatch.canCheckIn, false)

  // 同日两诊完全独立
  const v1 = buildArrivalView({
    visit: visit({ id: 1, doctorId: 1, queueNo: 3, visitState: 'WAITING', arrivalStatus: null, ahead: 0 }),
    doctor: doctor({ id: 1, room: '3F · 301' }),
    activePatientId: 88,
  })
  const v2 = buildArrivalView({
    visit: visit({ id: 2, doctorId: 7, queueNo: 8, visitState: 'BOOKED', arrivalStatus: 'OPEN' }),
    doctor: subDoctor,
    activePatientId: 88,
  })
  assert.equal(v1.stage, 'WAITING')
  assert.equal(v2.stage, 'OPEN')
  assert.notEqual(v1.announceKey, v2.announceKey)

  // 重复相同响应 announceKey 不变；复叫 calledAt 更新则触发新 announceKey
  const c1 = buildArrivalView({
    visit: visit({ id: 1, visitState: 'CALLED', arrivalStatus: null, calledAt: '2026-12-27T09:00:00' }),
    doctor: doctor(),
    activePatientId: 88,
  })
  const c1Dup = buildArrivalView({
    visit: visit({ id: 1, visitState: 'CALLED', arrivalStatus: null, calledAt: '2026-12-27T09:00:00' }),
    doctor: doctor(),
    activePatientId: 88,
  })
  const c1Recall = buildArrivalView({
    visit: visit({ id: 1, visitState: 'CALLED', arrivalStatus: null, calledAt: '2026-12-27T09:02:00' }),
    doctor: doctor(),
    activePatientId: 88,
  })
  assert.equal(c1.announceKey, c1Dup.announceKey)
  assert.notEqual(c1.announceKey, c1Recall.announceKey)
})
