import assert from 'node:assert/strict'
import test from 'node:test'
import * as appointment from '../src/appointments.ts'
import { buildArrivalView, checkInWindow } from '../src/views/arrival/arrival.ts'

const v = {
  id: 31, patientId: 42, doctorId: 3, queueNo: 10,
  visitDay: '2026-12-28', visitState: 'BOOKED', arrivalStatus: 'OPEN',
  slotCode: '09:30', bookingRevision: 2,
}
const self = { role: 'PATIENT', patientId: 42 }
const panel = (visit, extra = {}) => buildArrivalView({ visit: { ...v, ...visit }, activePatientId: 42, ...extra })

test('离线与恢复同步期间不拿上次的叫号、人数、时段指挥患者', () => {
  for (const connection of [{ offline: true }, { syncing: true }]) {
    for (const overrides of [
      { visitState: 'CALLED' }, { visitState: 'WAITING', ahead: 0 },
      { arrivalStatus: 'OPEN' }, { arrivalStatus: 'EARLY' }, { arrivalStatus: 'SUSPENDED' },
    ]) {
      const row = panel(overrides, connection)
      assert.equal(row.stale, true)
      assert.ok(!row.canCheckIn && !row.canReschedule && !row.canRemind && !row.urgent)
      assert.doesNotMatch([row.badge, row.meta, row.headline, row.nextStep, row.announceText].join(''), /请立即|排在队首|可报到|已叫到|前方 0 人|可自助报到/)
      assert.equal(row.announceText, row.staleNotice)
    }
  }
})

test('确认时校验就诊人与最新预约版本，只允许本人自助或窗口报到', () => {
  const issue = (changes, actor = self) => appointment.arrivalIssue(v, { ...v, ...changes }, actor)
  assert.equal(issue({}), '')
  for (const changed of [
    { id: 10 }, { bookingRevision: 4 }, { patientId: 12 }, { doctorId: 8 },
    { slotCode: '12:00' }, { visitDay: '2027-01-01' }, { visitState: 'CANCELLED' },
  ]) assert.ok(issue(changed))
  assert.ok(appointment.arrivalIssue(v, undefined, self))
  assert.ok(issue({}, { ...self, patientId: 7 }))
  assert.ok(issue({}, { role: 'DOCTOR' }))
  assert.match(issue({ arrivalStatus: 'SUSPENDED' }), /停诊/)
  assert.match(issue({ visitState: 'WAITING' }), /已报到/)
  assert.match(issue({ arrivalStatus: 'LATE' }), /窗口/)
  const late = { ...v, arrivalStatus: 'LATE' }
  assert.equal(appointment.arrivalIssue(late, late, { role: 'REG' }), '')
  assert.ok(appointment.arrivalIssue(late, late, self))
})

test('异常时段不拼假时间或生成提醒，人数异常不显示负数', () => {
  for (const code of ['99:99', '13:99', '00:05', '23:59', 'WALK_IN', '']) {
    assert.equal(checkInWindow(code), '')
    assert.equal(panel({ arrivalStatus: 'FUTURE', slotCode: code }).canRemind, false)
  }
  assert.equal(appointment.slotText('99:99'), '')
  assert.equal(panel({ visitState: 'WAITING', ahead: -1 }).meta, '前方人数待更新')
})

test('改约能触发新提示，同一临床事件只读一次凭证号', () => {
  const first = panel({ arrivalStatus: 'EARLY' })
  const second = panel({ arrivalStatus: 'EARLY', slotCode: '10:30' })
  assert.notEqual(first.announceKey, second.announceKey)
  const called = panel({ visitState: 'CALLED' }, { doctor: { id: 3, room: '3F · 301' } })
  assert.equal(called.announceText.split('A010').length, 2)
  assert.equal(called.announceText.split('301').length, 2)
})
