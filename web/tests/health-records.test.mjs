import { test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, readFileSync } from 'node:fs'
import { createRequire, registerHooks } from 'node:module'
import { fileURLToPath } from 'node:url'
import { dirname, resolve } from 'node:path'

// 允许 Node 原生加载无后缀的相对 .ts 导入（与 Vite / TypeScript 写法一致，跳过 node_modules）
registerHooks({
  resolve(specifier, context, nextResolve) {
    if (
      (specifier.startsWith('./') || specifier.startsWith('../')) &&
      !/\.(?:[cm]?js|ts|vue|json)$/.test(specifier) &&
      context.parentURL?.startsWith('file:') &&
      !context.parentURL.includes('/node_modules/')
    ) {
      const candidate = resolve(dirname(fileURLToPath(context.parentURL)), specifier + '.ts')
      if (existsSync(candidate)) {
        return nextResolve(new URL('file://' + candidate).href, context)
      }
    }
    return nextResolve(specifier, context)
  },
})

const { buildHealthRecords, filterHealthTimeline } = await import(
  '../src/views/health-records/records.ts'
)

const doctorA = {
  id: 1,
  name: '陈嘉宁',
  department: '呼吸内科',
  title: '主任医师',
  room: '3F · 301',
  fee: 1800,
  quota: 20,
  booked: 1,
  remaining: 19,
  morningQuota: 10,
  morningBooked: 1,
  scheduleRevision: 1,
}

const doctorB = {
  ...doctorA,
  id: 2,
  name: '林致远',
  department: '心内科',
  room: '4F · 402',
}

function makeVisit(overrides = {}) {
  return {
    id: 101,
    patientId: 11,
    doctorId: 1,
    realName: '测试本人',
    gender: '女',
    age: 30,
    queueNo: 1,
    visitDay: '2026-12-27',
    slotCode: '09:00',
    checkedInAt: null,
    ahead: null,
    queueRank: 1,
    skippedCount: 0,
    registrationFee: 1800,
    bookingRevision: 1,
    channelName: null,
    arrivalStatus: null,
    visitState: 'FINISHED',
    arrivedAt: '2026-12-27T08:30:00',
    calledAt: null,
    startedAt: '2026-12-27T09:00:00',
    endedAt: '2026-12-27T09:40:00',
    updatedAt: '2026-12-27T09:40:00',
    ...overrides,
  }
}

function makeOrder(overrides = {}) {
  return {
    id: 1001,
    registerId: 101,
    kind: 'LAB',
    itemId: 5,
    itemName: '血常规',
    quantity: 1,
    unitPrice: 2400,
    orderState: 'DONE',
    report: '已发布检验报告',
    instruction: '',
    createdAt: '2026-12-27T09:05:00',
    updatedAt: '2026-12-27T09:30:00',
    document: null,
    progress: null,
    ...overrides,
  }
}

test('严格三层隔离：同名异卡就诊、他卡医嘱与无就诊卡均不泄露', () => {
  const empty = buildHealthRecords({
    patientId: null,
    visits: [makeVisit()],
    orders: [makeOrder()],
    doctors: [doctorA],
  })
  assert.equal(empty.hasCard, false)
  assert.equal(empty.timeline.length, 0)
  assert.equal(empty.comparisons.length, 0)

  const model = buildHealthRecords({
    patientId: 11,
    visits: [
      makeVisit({ id: 101, patientId: 11, realName: '同名患者' }),
      makeVisit({ id: 202, patientId: 99, realName: '同名患者', visitDay: '2026-12-28' }),
    ],
    orders: [
      makeOrder({ id: 1001, registerId: 101, itemName: '本人血常规' }),
      makeOrder({ id: 2001, registerId: 202, itemName: '他卡绝密检查', report: '绝密报告' }),
      makeOrder({ id: 3001, registerId: 999, itemName: '孤立医嘱', report: '孤立报告' }),
    ],
    doctors: [doctorA],
  })

  assert.equal(model.hasCard, true)
  assert.equal(model.timeline.length, 1)
  assert.equal(model.timeline[0].id, 101)
  const serialized = JSON.stringify(model)
  assert.doesNotMatch(serialized, /他卡绝密检查|绝密报告|孤立医嘱|孤立报告/)
})

test('时间倒序排序与缺失日期/缺失医生安全兜底（无 undefined/NaN）', () => {
  const model = buildHealthRecords({
    patientId: 11,
    visits: [
      makeVisit({ id: 1, visitDay: '2026-12-20', doctorId: 1 }),
      makeVisit({ id: 2, visitDay: '', doctorId: 999, realName: '' }),
      makeVisit({ id: 3, visitDay: '2026-12-27', doctorId: 2 }),
      makeVisit({ id: 4, visitDay: '2026-02-30', doctorId: 1 }), // 非法日期应按缺失处理
    ],
    orders: [],
    doctors: [doctorA, doctorB],
  })

  assert.deepEqual(
    model.timeline.map((v) => v.id),
    [3, 1, 4, 2],
  )
  const missingDoc = model.timeline.find((v) => v.id === 2)
  assert.equal(missingDoc.department, '科室信息待确认')
  assert.equal(missingDoc.doctorName, '医生信息待确认')
  assert.equal(missingDoc.dateLabel, '就诊日期缺失')
  assert.equal(missingDoc.dateMissing, true)
  assert.equal(model.timeline.find((v) => v.id === 4).dateMissing, true)
  assert.doesNotMatch(JSON.stringify(model), /undefined|NaN/)
})

test('草稿与未发布阶段严禁进入已发布报告或泄露内容', () => {
  const secretDraft = '内部草稿密文_绝不可见'
  const orders = [
    makeOrder({
      id: 1,
      kind: 'CHECK',
      orderState: 'PAID',
      report: secretDraft,
      progress: { stage: 'REVIEW', revision: 1, draftText: secretDraft, returnReason: '内部退回原因' },
    }),
    makeOrder({
      id: 2,
      kind: 'CHECK',
      orderState: 'PAID',
      report: null,
      progress: { stage: 'REWORK', revision: 2, draftText: secretDraft, returnReason: secretDraft },
    }),
    makeOrder({
      id: 3,
      kind: 'LAB',
      orderState: 'PAID',
      report: secretDraft,
      progress: { stage: 'COLLECTED', revision: 1 },
      document: { readings: [{ name: '白细胞', value: '9.9', unit: 'U/L', low: '4', high: '10' }] },
    }),
    makeOrder({ id: 4, kind: 'LAB', orderState: 'PAID', report: null, progress: { stage: 'BARCODED', revision: 1 } }),
    makeOrder({ id: 5, kind: 'CHECK', orderState: 'PAID', report: null, progress: { stage: 'SCHEDULED', revision: 1 } }),
    makeOrder({ id: 6, kind: 'TREAT', orderState: 'PAID', report: null, progress: { stage: 'SIGNED_IN', revision: 1 } }),
    makeOrder({ id: 7, kind: 'TREAT', orderState: 'PAID', report: secretDraft, progress: { stage: 'RECORDED', revision: 1 } }),
    makeOrder({ id: 8, kind: 'LAB', orderState: 'UNPAID', report: secretDraft }),
    makeOrder({ id: 9, kind: 'TREAT', orderState: 'DONE', report: '' }), // 无正文 DONE
    makeOrder({ id: 10, kind: 'LAB', orderState: 'DONE', report: '正式已发布报告' }),
  ]

  const model = buildHealthRecords({
    patientId: 11,
    visits: [makeVisit()],
    orders,
    doctors: [doctorA],
  })

  assert.equal(model.timeline[0].publishedReports.length, 1)
  assert.equal(model.timeline[0].publishedReports[0].id, 10)
  assert.equal(model.timeline[0].pendingTechCount, 8) // DONE 处置无报告，不应让人继续等
  assert.match(model.timeline[0].pendingTechHint, /8 项/)
  assert.doesNotMatch(JSON.stringify(model), /内部草稿密文_绝不可见|内部退回原因|白细胞/)
})

test('同名项目区分、撤销/退费/驳回/退药状态与三重组合筛选', () => {
  const model = buildHealthRecords({
    patientId: 11,
    visits: [
      makeVisit({ id: 101, visitDay: '2026-12-27', doctorId: 1, visitState: 'FINISHED' }),
      makeVisit({ id: 102, visitDay: '2026-12-26', doctorId: 2, visitState: 'CANCELLED' }),
    ],
    orders: [
      makeOrder({ id: 11, registerId: 101, kind: 'LAB', itemName: '血常规' }),
      makeOrder({ id: 12, registerId: 101, kind: 'LAB', itemName: '血常规', updatedAt: '2026-12-27T10:15:00' }),
      makeOrder({
        id: 21,
        registerId: 101,
        kind: 'RX',
        itemName: '阿莫西林胶囊',
        orderState: 'REFUNDED',
        document: { readings: [], author: null, decision: 'REJECTED', reviewedBy: 'P001', reason: '需重开' },
      }),
      makeOrder({
        id: 22,
        registerId: 101,
        kind: 'RX',
        itemName: '阿莫西林胶囊',
        orderState: 'DONE',
      }),
      makeOrder({
        id: 23,
        registerId: 101,
        kind: 'RX',
        itemName: '退药示例',
        orderState: 'RETURNED',
        document: { readings: [], author: null, decision: 'RETURNED', reviewedBy: 'P001', reason: '退药' },
      }),
      makeOrder({ id: 31, registerId: 101, kind: 'CHECK', itemName: '胸部正位', orderState: 'REFUNDED', report: null }),
    ],
    doctors: [doctorA, doctorB],
  })

  const v101 = model.timeline.find((v) => v.id === 101)
  assert.equal(v101.publishedReports.every((r) => r.duplicateName), true)
  assert.match(v101.publishedReports.find((r) => r.id === 11).disambiguator, /#11/)
  assert.match(v101.publishedReports.find((r) => r.id === 12).disambiguator, /#12/)
  assert.equal(v101.prescriptions.find((r) => r.id === 21).badge, '药房驳回并退款')
  assert.equal(v101.prescriptions.find((r) => r.id === 22).badge, '已发药')
  assert.equal(v101.prescriptions.find((r) => r.id === 23).badge, '已退药并退款')
  assert.equal(v101.exceptionItems.some((e) => e.id === 31 && e.badge.includes('已退费')), true)
  assert.equal(model.timeline.find((v) => v.id === 102).visitStateLabel, '已退号 · 已撤销')

  // 组合筛选：日期 × 科室 × 记录种类
  assert.deepEqual(
    filterHealthTimeline(model.timeline, { date: '2026-12-27', department: '呼吸内科', kind: 'reports' }).map((v) => v.id),
    [101],
  )
  assert.deepEqual(
    filterHealthTimeline(model.timeline, { date: '2026-12-27', department: '心内科', kind: 'all' }).map((v) => v.id),
    [],
  )
  assert.deepEqual(
    filterHealthTimeline(model.timeline, { date: 'all', department: 'all', kind: 'exception' }).map((v) => v.id),
    [101, 102],
  )
})

test('历史检验对照：仅比较同项目同指标同单位已发布数值，严防误合并与虚构', () => {
  const model = buildHealthRecords({
    patientId: 11,
    visits: [
      makeVisit({ id: 1, visitDay: '2026-12-20' }),
      makeVisit({ id: 2, visitDay: '2026-12-27' }),
      makeVisit({ id: 3, visitDay: '' }),
    ],
    orders: [
      // 合法可对照序列：itemId=5, 血红蛋白, g/L, 2 次
      makeOrder({
        id: 101,
        registerId: 1,
        itemId: 5,
        itemName: '血常规',
        updatedAt: '2026-12-20T09:00:00',
        document: {
          readings: [
            { name: '血红蛋白', value: '120', unit: 'g/L', low: '115', high: '150', flag: 'NORMAL' },
            { name: '尿蛋白定性', value: '阴性', unit: '级', low: '', high: '' },
            { name: '白细胞单次', value: '6.2', unit: '10^9/L', low: '4', high: '10', flag: 'NORMAL' },
            { name: '无单位指标', value: '4.5', unit: '', low: '', high: '' },
          ],
        },
      }),
      makeOrder({
        id: 102,
        registerId: 2,
        itemId: 5,
        itemName: '血常规',
        updatedAt: '2026-12-27T09:00:00',
        document: {
          readings: [
            { name: '血红蛋白', value: '138', unit: 'g/L', low: '115', high: '150', flag: 'NORMAL' },
          ],
        },
      }),
      // 同项目同指标但单位不同（mg/dL） -> 不得合并进 g/L 序列！
      makeOrder({
        id: 103,
        registerId: 2,
        itemId: 5,
        itemName: '血常规',
        updatedAt: '2026-12-27T10:00:00',
        document: {
          readings: [{ name: '血红蛋白', value: '14', unit: 'mg/dL', low: '11', high: '15' }],
        },
      }),
      // 同名指标但不同 itemId=99 -> 不得混入 itemId=5
      makeOrder({
        id: 104,
        registerId: 2,
        itemId: 99,
        itemName: '另一项血检',
        updatedAt: '2026-12-27T11:00:00',
        document: {
          readings: [{ name: '血红蛋白', value: '155', unit: 'g/L', low: '115', high: '150', flag: 'HIGH' }],
        },
      }),
      // 缺少有效日期 -> 跳过并提示
      makeOrder({
        id: 105,
        registerId: 3,
        itemId: 5,
        itemName: '血常规',
        updatedAt: '',
        document: {
          readings: [{ name: '缺失日期指标', value: '8.1', unit: 'U/L', low: '1', high: '10' }],
        },
      }),
      // 未发布草稿 & 退费 -> 严禁进入对照
      makeOrder({
        id: 106,
        registerId: 2,
        itemId: 5,
        orderState: 'PAID',
        report: null,
        progress: { stage: 'COLLECTED', revision: 1 },
        document: { readings: [{ name: '血红蛋白', value: '999', unit: 'g/L', low: '115', high: '150' }] },
      }),
      makeOrder({
        id: 107,
        registerId: 2,
        itemId: 5,
        orderState: 'REFUNDED',
        report: '已退费',
        document: { readings: [{ name: '血红蛋白', value: '888', unit: 'g/L', low: '115', high: '150' }] },
      }),
    ],
    doctors: [doctorA],
  })

  assert.equal(model.comparisons.length, 1)
  const hb = model.comparisons[0]
  assert.equal(hb.itemId, 5)
  assert.equal(hb.metricName, '血红蛋白')
  assert.equal(hb.unit, 'g/L')
  assert.deepEqual(
    hb.points.map((p) => p.numericValue),
    [120, 138],
  )
  assert.doesNotMatch(JSON.stringify(model.comparisons), /999|888|155|mg\/dL/)

  const hintText = model.uncomparableHints.map((h) => `${h.metricName}:${h.reason}`).join('\n')
  assert.match(hintText, /血红蛋白:.*不同单位.*g\/L.*mg\/dL/)
  assert.match(hintText, /尿蛋白定性:.*非数值/)
  assert.match(hintText, /白细胞单次:.*仅有 1 次/)
  assert.match(hintText, /无单位指标:.*缺少单位/)
  assert.match(hintText, /缺失日期指标:.*缺少有效日期/)
})

test('HealthRecords.vue 切卡清空筛选与展开项，断网禁止触发 view 事件', async () => {
  const requireWeb = createRequire(new URL('../package.json', import.meta.url))
  const { parse, compileScript } = requireWeb('vue/compiler-sfc')
  const { defineComponent, reactive, nextTick, createRenderer, h } = requireWeb('vue')
  const ts = requireWeb('typescript')

  const compileSfc = (relPath, id, extraImports = {}) => {
    const filename = fileURLToPath(new URL(relPath, import.meta.url))
    const descriptor = parse(readFileSync(filename, 'utf8'), { filename }).descriptor
    const { content } = compileScript(descriptor, { id, inlineTemplate: true })
    const js = ts.transpileModule(content, {
      compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
    }).outputText
    const exports = {}
    new Function('require', 'exports', js)((reqId) => {
      if (reqId === 'vue') return requireWeb('vue')
      if (reqId in extraImports) return extraImports[reqId]
      throw new Error('Unexpected import: ' + reqId)
    }, exports)
    return exports.default
  }

  const recordsMod = await import('../src/views/health-records/records.ts')
  const LabComparison = compileSfc('../src/views/health-records/LabComparison.vue', 'test-lab-cmp', {
    './records': recordsMod,
  })
  const HealthRecords = compileSfc('../src/views/health-records/HealthRecords.vue', 'test-hr', {
    './records': recordsMod,
    './LabComparison.vue': { __esModule: true, default: LabComparison },
  })

  const node = (type, text = '') => {
    const listeners = new Map()
    return {
      type,
      text,
      children: [],
      props: {},
      style: {},
      options: [],
      multiple: false,
      value: '',
      addEventListener(evt, fn) {
        const list = listeners.get(evt) ?? []
        list.push(fn)
        listeners.set(evt, list)
      },
      removeEventListener(evt, fn) {
        const list = listeners.get(evt)
        if (!list) return
        listeners.set(evt, list.filter((x) => x !== fn))
      },
      dispatch(evt, eventObj) {
        for (const fn of listeners.get(evt) ?? []) fn(eventObj)
      },
    }
  }
  const remove = (el) => {
    if (!el.parent) return
    const i = el.parent.children.indexOf(el)
    if (i >= 0) el.parent.children.splice(i, 1)
  }
  const renderer = createRenderer({
    createText: (text) => node('text', text),
    createComment: () => node('comment'),
    createElement: (type) => node(type),
    setElementText(el, text) { el.text = text; el.children = [] },
    setText(el, text) { el.text = text },
    patchProp(el, key, _old, value) { el.props[key] = value },
    insert(el, parent, anchor) {
      remove(el)
      el.parent = parent
      if (!anchor) parent.children.push(el)
      else parent.children.splice(parent.children.indexOf(anchor), 0, el)
    },
    remove,
    parentNode: (el) => el.parent,
    nextSibling: (el) => el.parent?.children[el.parent.children.indexOf(el) + 1],
  })

  const emitted = []
  const state = reactive({
    patientId: 11,
    offline: false,
    visits: [makeVisit({ id: 101, patientId: 11 })],
    orders: [makeOrder({ id: 1001, registerId: 101 })],
    doctors: [doctorA],
  })
  const Root = defineComponent({
    setup() {
      return () =>
        h(HealthRecords, {
          patientId: state.patientId,
          visits: state.visits,
          orders: state.orders,
          doctors: state.doctors,
          offline: state.offline,
          onView: (payload) => emitted.push(payload),
        })
    },
  })
  const root = node('root')
  const app = renderer.createApp(Root)
  app.component('I', defineComponent({ render: () => null }))
  app.mount(root)

  const all = (n) => [n, ...n.children.flatMap(all)]
  const findTestId = (id) => all(root).find((n) => n.props['data-testid'] === id)
  const text = () => all(root).map((n) => n.text).join('')

  try {
    const findButtonByText = (label) =>
      all(root).find((n) => n.type === 'button' && all(n).map((c) => c.text).join('').trim() === label)

    // 展开历史检验对照 & 修改筛选条件
    const toggle = findTestId('hr-lab-toggle')
    assert.equal(toggle.props['aria-expanded'], false)
    toggle.props.onClick()
    await nextTick()
    assert.equal(findTestId('hr-lab-toggle').props['aria-expanded'], true)

    assert.equal(findButtonByText('清空筛选'), undefined)
    const kindSelect = findTestId('hr-filter-kind')
    kindSelect.value = 'reports'
    kindSelect.dispatch('change', { target: kindSelect })
    await nextTick()
    assert.ok(findButtonByText('清空筛选'), '筛选生效后应显示清空筛选按钮')

    // 断网后显示提示且点击查看报告不触发 view
    state.offline = true
    await nextTick()
    assert.ok(findTestId('hr-offline'))
    const reportBtn = findButtonByText('查看报告')
    assert.equal(reportBtn.props.disabled, true)
    reportBtn.props.onClick()
    assert.equal(emitted.length, 0)

    // 恢复联网后正常触发 view
    state.offline = false
    await nextTick()
    const liveBtn = findButtonByText('查看报告')
    assert.equal(liveBtn.props.disabled, false)
    liveBtn.props.onClick()
    assert.deepEqual(emitted, [{ visitId: 101, itemId: 1001, tab: 'orders' }])

    // 切卡后立即清空筛选并收起折叠面板，且不再显示前卡数据
    state.patientId = 12
    await nextTick()
    await nextTick()
    assert.equal(findButtonByText('清空筛选'), undefined, '切卡后应立即清空筛选')
    assert.equal(findTestId('hr-lab-toggle').props['aria-expanded'], false)
    assert.doesNotMatch(text(), /血常规/)
  } finally {
    app.unmount()
  }
})

const lab=(n,extras={})=>({
  id:n,registerId:100+n%2,kind:'LAB',itemId:80,itemName:'模拟检验套餐',orderState:'DONE',
  updatedAt:'2026-11-'+(10+n)+'T13:12:00',report:'已核发',document:{readings:[{name:'模拟指标',unit:'au',value:n+'.0'}]},...extras,
})
const props={
  patientId:7,visits:[
    {id:100,patientId:7,doctorId:1,visitDay:'2026-11-02',visitState:'FINISHED'},
    {id:101,patientId:7,doctorId:2,visitDay:'2026-11-03',visitState:'FINISHED'},
    {id:102,patientId:8,doctorId:3,visitDay:'2026-11-03',visitState:'FINISHED'},
    {id:103,patientId:7,doctorId:9,visitDay:'2026-11-05',visitState:'CANCELLED'},
  ],doctors:[{id:1,department:'甲'},{id:2,department:'乙'}],
  orders:[lab(2),lab(3),lab(4,{registerId:102}),lab(5,{progress:{stage:'REVIEW'}}),
    lab(6,{orderState:'REFUNDED'}),lab(7,{report:' '}),lab(8,{kind:'RX',orderState:'RETURNED'})]
}
const f={from:'',to:'',kind:'all',department:'all',date:'all'}
function healthEntries(props){return buildHealthRecords(props).timeline}
const filterEntries=filterHealthTimeline
test('按就诊卡关联，保留无在职医生的退号，忽略混入其他患者的记录',()=>{
  const groups=healthEntries(props)
  assert.deepEqual(groups.map(g=>g.id),[103,101,100])
  assert.equal(groups[0].department,'科室信息待确认')
  assert.deepEqual(groups.flatMap(g=>g.publishedReports.map(r=>r.id)),[3,2])
  assert.equal(healthEntries({...props,patientId:null}).length,0)
  assert.equal(healthEntries({...props,patientId:8}).length,1)
  assert.equal(healthEntries({...props,visits:[...props.visits,{...props.visits[0],patientId:8}]}).length,2)
  assert.equal(buildHealthRecords({...props,orders:[...props.orders,lab(2)]}).comparisons.length,0)
})
test('档案科室、日期、项目筛选取交集，取消、退费、退药不漏',()=>{
  const rows=healthEntries(props)
  assert.deepEqual(filterEntries(rows,{...f,department:'乙',from:'2026-11-01',kind:'reports'}).map(g=>g.id),[101])
  assert.deepEqual(filterEntries(rows,{...f,kind:'exception'}).map(g=>g.id),[103,100])
  assert.deepEqual(filterEntries(rows,{...f,kind:'rx'}).map(g=>g.id),[100])
  assert.equal(filterEntries(rows,{...f,from:'2026-11-03',to:'2026-11-02'}).length,0)
})
test('只比较同项目、指标、单位的两份已发布数值，保留原精度',()=>{
  const series=buildHealthRecords(props).comparisons
  assert.equal(series.length,1)
  assert.deepEqual(series[0].points.toReversed().map(x=>[x.orderId,x.rawValue]),[[3,'3.0'],[2,'2.0']])
  const a={name:'模拟指标',value:'2.4',unit:'au'}
  for(const invalid of [
    {itemId:null},{itemName:' '},{updatedAt:'2026-11-01非法'},{updatedAt:'2026-02-29'},{updatedAt:''},{itemId:92},{itemName:'不同套餐'},{orderState:'VOID'},{updatedAt:'昨天'},
    {progress:{stage:'REWORK'}},{kind:'RX'},{document:{readings:[a,a]}},
    ...[{unit:'AU'},{name:'指标B'},{unit:''},{value:'>33'},{value:'未检出'},{value:''}].map(item=>({document:{readings:[{...a,...item}]}}))
  ])assert.equal(buildHealthRecords({...props,orders:[lab(1),lab(2,invalid)]}).comparisons.length,0)
})

test('待审方、调配、复核不可提前取药，原方关联后仍保留退款记录',()=>{
  for(const [stage,text] of [[null,'待审方'],['REVIEW','待审方'],['PREPARING','待调配'],['CHECKING','待复核'],['READY','待取药'],['REPLACED','已重开 · 原方已退款'],['CLOSED','已处理 · 不重开 · 原方已退款']]){
    const refunded=stage==='REPLACED'||stage==='CLOSED'
    const item=lab(1,{kind:'RX',orderState:refunded?'REFUNDED':'PAID',rxStage:stage,document:refunded?{decision:'REJECTED'}:null})
    const entry=buildHealthRecords({...props,orders:[item]}).timeline.find(x=>x.id===101)
    assert.equal(entry.prescriptions[0].badge,text)
    assert.equal(entry.hasException,refunded)
  }
  assert.equal(buildHealthRecords({...props,patientId:7.1}).hasCard,false)
  assert.equal(buildHealthRecords({...props,orders:[lab(1),lab(1,{registerId:102})]}).totalPublishedReports,0)
})

test('同一指标对照条以零为基准，保留接近值、负值与全零读数之间的真实比例',()=>{
  const chart = (...values) => buildHealthRecords({...props,
    orders:values.map((n,i)=>lab(i+1,{document:{readings:[{name:'模拟指标',unit:'AU',value:String(n)}]}}))
  }).comparisons[0]
  const near=chart(128,136)
  assert.ok(Math.abs(near.points[0].barPercent/near.points[1].barPercent-128/136)<0.0001)
  const mixed=chart(-3,1)
  assert.equal(mixed.zeroPercent,75)
  assert.deepEqual(mixed.points.map(p=>[p.barStart,p.barPercent]),[[0,75],[75,25]])
  assert.deepEqual(chart(0,0).points.map(p=>p.barPercent),[0,0])
})
