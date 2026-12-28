import test from 'node:test'
import assert from 'node:assert/strict'
import { registerHooks } from 'node:module'
import { existsSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { resolve, dirname } from 'node:path'

// 允许 Node 原生 TS 运行无后缀相对导入，零新增依赖
registerHooks({
  resolve(specifier, context, nextResolve) {
    if (
      (specifier.startsWith('./') || specifier.startsWith('../')) &&
      !/\.[a-zA-Z0-9]+$/.test(specifier) &&
      context.parentURL?.startsWith('file://')
    ) {
      const candidate = resolve(dirname(fileURLToPath(context.parentURL)), specifier + '.ts')
      if (existsSync(candidate)) {
        return nextResolve(specifier + '.ts', context)
      }
    }
    return nextResolve(specifier, context)
  },
})

const { buildReportCenter, filterGroupEntries } = await import('../src/views/report-center/reports.ts')
const { buildPatientTasks } = await import('../src/views/journey/tasks.ts')

const doctors = [
  { id: 1, name: '陈嘉宁', department: '呼吸内科', title: '主任医师', room: '3F · 301', fee: 2500 },
]
const services = [
  { id: 1, name: '胸部影像检查', kind: 'CHECK', price: 12800, destination: '2F · 检查区' },
  { id: 5, name: '血常规', kind: 'LAB', price: 2400, destination: '2F · 检验区' },
  { id: 9, name: '门诊换药', kind: 'TREAT', price: 3500, destination: '2F · 处置区' },
]

const makeVisit = (overrides = {}) => ({
  id: 200,
  patientId: 10,
  doctorId: 1,
  realName: '模拟甲',
  gender: '女',
  age: 29,
  queueNo: 5,
  visitDay: '2026-12-27',
  slotCode: 'WALK_IN',
  visitState: 'IN_VISIT',
  createdAt: '2026-12-27T08:00:00',
  updatedAt: '2026-12-27T09:00:00',
  ...overrides,
})

const makeItem = (overrides = {}) => ({
  id: 1,
  registerId: 200,
  kind: 'LAB',
  itemId: 5,
  itemName: '血常规',
  quantity: 1,
  unitPrice: 2400,
  orderState: 'PAID',
  report: null,
  instruction: '',
  createdAt: '2026-12-27T09:00:00',
  updatedAt: '2026-12-27T09:05:00',
  ...overrides,
})

test('完成标记与复核进度不一致时，清单与报告中心均不可提前引导回诊', () => {
  const visit = makeVisit()
  for (const stage of ['REVIEW', 'REWORK', 'COLLECTED', 'UNKNOWN', 'COMPLETED']) {
    const item = makeItem({ orderState: 'DONE', progress: { stage }, report: stage === 'COMPLETED' ? '   ' : '未发布内容' })
    const model = buildReportCenter({ activePatientId: 10, visits: [visit], orders: [item], doctors, services })
    assert.equal(model.totalPublished, 0, stage)
    assert.equal(model.groups[0].returnStatus, 'NONE', stage)
    assert.equal(JSON.stringify(model).includes('未发布内容'), false, stage)
    const tasks = buildPatientTasks(visit, [item], doctors[0], services)
    assert.equal(tasks.readyToReturn, false, stage)
    assert.equal(tasks.waiting[0]?.tag, 'REPORT_PENDING', stage)
  }
})

test('正式报告支持回诊，断网与刚刚重连时隐藏回诊指引，无文本处置不计入已发布报告', () => {
  const order = makeItem({ orderState: 'DONE', progress: { stage: 'COMPLETED' }, report: '已复核' })
  const input = { activePatientId: 10, visits: [makeVisit()], orders: [order], doctors, services }
  assert.equal(buildReportCenter(input).groups[0].returnStatus, 'READY')
  for (const stale of [{ offline: true }, { syncing: true }]) {
    const group = buildReportCenter({ ...input, ...stale }).groups[0]
    assert.equal(group.returnStatus, 'NONE')
    assert.equal(group.returnText, '')
  }
  const done = buildReportCenter({ ...input, orders: [{ ...order, kind: 'TREAT', itemId: 9, report: null }] })
  assert.equal(done.totalPublished, 0)
  assert.match(done.groups[0].returnText, /处置已完成/)
  assert.doesNotMatch(done.groups[0].returnText, /报告已出齐/)
})

test('三层严格关联：剔除他卡就诊、他诊项目与处方，切卡后归零', () => {
  const model = buildReportCenter({
    activePatientId: 10,
    visits: [makeVisit({ id: 200, patientId: 10 }), makeVisit({ id: 300, patientId: 20 })],
    orders: [
      makeItem({ id: 1, registerId: 200, orderState: 'DONE', report: '本人已发布报告' }),
      makeItem({ id: 2, registerId: 300, orderState: 'DONE', report: '他人报告_禁止出现' }),
      makeItem({ id: 3, registerId: 999, orderState: 'DONE', report: '他诊报告_禁止出现' }),
      makeItem({ id: 4, registerId: 200, kind: 'RX', itemName: '清风片', orderState: 'DONE', report: null }),
    ],
    doctors,
    services,
  })
  assert.equal(model.groups.length, 1)
  assert.equal(model.totalPublished, 1)
  assert.equal(model.groups[0].entries.length, 1)
  assert.equal(model.groups[0].entries[0].itemId, 1)
  assert.equal(JSON.stringify(model).includes('他人报告'), false)
  assert.equal(JSON.stringify(model).includes('他诊报告'), false)

  const switched = buildReportCenter({
    activePatientId: null,
    visits: [makeVisit({ id: 200, patientId: 10 })],
    orders: [makeItem({ id: 1, registerId: 200, orderState: 'DONE', report: '本人已发布报告' })],
    doctors,
    services,
  })
  assert.equal(switched.groups.length, 0)
  assert.equal(switched.totalPublished, 0)
})

test('未发布阶段、无报告处置、已退费、已作废均不得列作已发布报告，也不泄露草稿', () => {
  const model = buildReportCenter({
    activePatientId: 10,
    visits: [makeVisit()],
    orders: [
      makeItem({
        id: 11,
        kind: 'CHECK',
        itemId: 1,
        itemName: '待复核检查',
        orderState: 'PAID',
        progress: { stage: 'REVIEW', revision: 2, draftText: '内部草稿_绝不可泄露' },
      }),
      makeItem({
        id: 12,
        kind: 'CHECK',
        itemId: 1,
        itemName: '退回重做检查',
        orderState: 'PAID',
        progress: { stage: 'REWORK', revision: 3, returnReason: '内部退回原因_不直接列报告' },
      }),
      makeItem({
        id: 13,
        kind: 'LAB',
        itemId: 5,
        itemName: '已采样检验',
        orderState: 'PAID',
        progress: { stage: 'COLLECTED', barcode: '000000000013', sampleType: '模拟全血', revision: 2 },
      }),
      makeItem({
        id: 14,
        kind: 'TREAT',
        itemId: 9,
        itemName: '已签到处置',
        orderState: 'PAID',
        progress: { stage: 'SIGNED_IN', revision: 1 },
      }),
      makeItem({
        id: 15,
        kind: 'TREAT',
        itemId: 9,
        itemName: '无报告已完成处置',
        orderState: 'DONE',
        report: '   ',
      }),
      makeItem({
        id: 16,
        kind: 'CHECK',
        itemId: 1,
        itemName: '已退费检查',
        orderState: 'REFUNDED',
        report: null,
      }),
      makeItem({
        id: 17,
        kind: 'LAB',
        itemId: 5,
        itemName: '已作废检验',
        orderState: 'VOID',
        report: null,
      }),
      makeItem({
        id: 18,
        kind: 'LAB',
        itemId: 5,
        itemName: '异常阶段但标DONE',
        orderState: 'DONE',
        report: '不应提前放行',
        progress: { stage: 'REVIEW', revision: 2 },
      }),
    ],
    doctors,
    services,
  })

  assert.equal(model.totalPublished, 0)
  assert.equal(model.totalWaiting, 4)
  assert.equal(model.totalOther, 4)
  assert.equal(JSON.stringify(model).includes('内部草稿_绝不可泄露'), false)
  assert.equal(filterGroupEntries(model.groups[0], 'published').length, 0)
})

test('部分出齐不提示回诊，全部出齐提示回诊且无需重复挂号，历史已结诊和已开处方均不提示回诊', () => {
  const partial = buildReportCenter({
    activePatientId: 10,
    visits: [makeVisit({ id: 201 })],
    orders: [
      makeItem({ id: 1, registerId: 201, kind: 'CHECK', itemId: 1, orderState: 'DONE', report: '影像正常' }),
      makeItem({
        id: 2,
        registerId: 201,
        kind: 'LAB',
        itemId: 5,
        orderState: 'PAID',
        progress: { stage: 'COLLECTED', revision: 2 },
      }),
    ],
    doctors,
    services,
  })
  assert.equal(partial.groups[0].returnStatus, 'PARTIAL')
  assert.ok(partial.groups[0].returnText.includes('暂无需回诊室'))

  const ready = buildReportCenter({
    activePatientId: 10,
    visits: [makeVisit({ id: 202 })],
    orders: [
      makeItem({ id: 3, registerId: 202, kind: 'CHECK', itemId: 1, orderState: 'DONE', report: '影像已审' }),
      makeItem({
        id: 4,
        registerId: 202,
        kind: 'LAB',
        itemId: 5,
        orderState: 'DONE',
        report: '检验完成',
        document: { readings: [{ name: '白细胞', value: '6.0', unit: 'U', low: '4', high: '10', flag: 'NORMAL' }] },
      }),
    ],
    doctors,
    services,
  })
  assert.equal(ready.groups[0].returnStatus, 'READY')
  assert.ok(ready.groups[0].returnText.includes('无需重复挂号'))
  assert.ok(ready.groups[0].entries.some((e) => e.objectiveMeta.includes('请由门诊医生结合病情解读')))

  const finished = buildReportCenter({
    activePatientId: 10,
    visits: [makeVisit({ id: 203, visitState: 'FINISHED' })],
    orders: [
      makeItem({ id: 5, registerId: 203, kind: 'LAB', itemId: 5, orderState: 'DONE', report: '历史报告' }),
    ],
    doctors,
    services,
  })
  assert.equal(finished.groups[0].returnStatus, 'NONE')
  assert.equal(finished.groups[0].returnText, '')

  const withRx = buildReportCenter({
    activePatientId: 10,
    visits: [makeVisit({ id: 204, visitState: 'IN_VISIT' })],
    orders: [
      makeItem({ id: 6, registerId: 204, kind: 'LAB', itemId: 5, orderState: 'DONE', report: '已出' }),
      makeItem({ id: 7, registerId: 204, kind: 'RX', itemId: 1, itemName: '清风片', orderState: 'PAID' }),
    ],
    doctors,
    services,
  })
  assert.equal(withRx.groups[0].returnStatus, 'NONE')
})

test('同名项目严格按 itemId 区分，不串单；断网禁用缴费；缺失医生和超长名安全降级', () => {
  const longName = '用于移动端多行换行测试的超长模拟检查检验项目名称'.repeat(4)
  const model = buildReportCenter({
    activePatientId: 10,
    visits: [makeVisit({ id: 205, doctorId: 9999 })],
    orders: [
      makeItem({
        id: 101,
        registerId: 205,
        itemName: '血常规',
        orderState: 'DONE',
        report: '第一份结果',
        updatedAt: '2026-12-27T09:10:00',
      }),
      makeItem({
        id: 102,
        registerId: 205,
        itemName: '血常规',
        orderState: 'PAID',
        progress: { stage: 'COLLECTED', barcode: '000000000102', revision: 2 },
        updatedAt: '2026-12-27T09:15:00',
      }),
      makeItem({
        id: 103,
        registerId: 205,
        kind: 'CHECK',
        itemId: 999,
        itemName: longName,
        orderState: 'UNPAID',
        updatedAt: '2026-12-27T09:20:00',
      }),
    ],
    doctors,
    services,
    offline: true,
  })

  const g = model.groups[0]
  assert.equal(g.department, '门诊信息待确认')
  assert.equal(g.roomKnown, false)
  assert.equal(JSON.stringify(model).includes('undefined'), false)
  assert.equal(model.stale, true)

  const same1 = g.entries.find((e) => e.itemId === 101)
  const same2 = g.entries.find((e) => e.itemId === 102)
  assert.equal(same1.duplicateName, true)
  assert.equal(same2.duplicateName, true)
  assert.ok(same1.disambiguator.includes('#101'))
  assert.ok(same2.disambiguator.includes('#102'))
  assert.ok(same2.disambiguator.includes('000000000102'))
  assert.notEqual(same1.ariaLabel, same2.ariaLabel)

  const unpaid = g.entries.find((e) => e.itemId === 103)
  assert.equal(unpaid.title, longName)
  assert.equal(unpaid.canPay, false, '断网时必须禁用缴费')
  assert.equal(unpaid.primaryAction, 'view')
})
