import test from 'node:test'
import assert from 'node:assert/strict'
import { registerHooks } from 'node:module'
import { existsSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { resolve, dirname } from 'node:path'

// 允许 Node 原生 TS 运行无后缀相对导入（与 Vite / vue-tsc 一致），零外部依赖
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

const { buildPatientTasks } = await import('../src/views/journey/tasks.ts')

const services = [
  { id: 1, name: '胸部影像检查', kind: 'CHECK', price: 12800, destination: '2F · 检查区' },
  { id: 5, name: '血常规', kind: 'LAB', price: 2400, destination: '2F · 检验区' },
  { id: 9, name: '门诊换药', kind: 'TREAT', price: 3500, destination: '2F · 处置区' },
]

const doctor = { id: 2, name: '林敬文', department: '消化内科', title: '副主任医师', room: '3F · 302' }

const baseVisit = (overrides = {}) => ({
  id: 100,
  patientId: 10,
  doctorId: 2,
  queueNo: 5,
  visitDay: '2026-12-27',
  visitState: 'IN_VISIT',
  ...overrides,
})

const makeItem = (overrides) => ({
  id: 1,
  registerId: 100,
  kind: 'CHECK',
  itemId: 1,
  itemName: '胸部影像检查',
  quantity: 1,
  unitPrice: 12800,
  orderState: 'PAID',
  report: null,
  instruction: '',
  createdAt: '2026-12-27T09:00:00',
  updatedAt: '2026-12-27T09:00:00',
  ...overrides,
})

test('严格按 visit.id 过滤，绝不混入其他就诊或家人医嘱', () => {
  const result = buildPatientTasks(
    baseVisit({ id: 100 }),
    [
      makeItem({ id: 1, registerId: 100, itemName: '本人检查', orderState: 'UNPAID' }),
      makeItem({ id: 2, registerId: 999, itemName: '他人检查', orderState: 'UNPAID' }),
    ],
    doctor,
    services,
  )
  assert.equal(result.action.length, 1)
  assert.equal(result.action[0].title, '本人检查')
  assert.equal(result.unpaidCount, 1)
  assert.equal(result.unpaidTotalFen, 12800)
})

test('三项医技仅出一份报告：区分复核退回、标本已采、已完成，且绝不提前提示回诊', () => {
  const result = buildPatientTasks(
    baseVisit(),
    [
      makeItem({
        id: 1,
        kind: 'CHECK',
        itemId: 1,
        orderState: 'PAID',
        progress: { stage: 'REWORK', revision: 2, updatedAt: '2026-12-27T09:10:00' },
      }),
      makeItem({
        id: 2,
        kind: 'LAB',
        itemId: 5,
        itemName: '血常规',
        orderState: 'PAID',
        progress: {
          stage: 'COLLECTED',
          sampleType: '模拟全血',
          barcode: '202612270001',
          revision: 2,
          updatedAt: '2026-12-27T09:11:00',
        },
      }),
      makeItem({
        id: 3,
        kind: 'TREAT',
        itemId: 9,
        itemName: '门诊换药',
        orderState: 'DONE',
        report: '已换药',
      }),
    ],
    doctor,
    services,
  )
  assert.equal(result.partialReports, true)
  assert.equal(result.readyToReturn, false)
  assert.equal(result.doneTechCount, 1)
  assert.equal(result.totalTechCount, 3)
  assert.match(result.headline, /部分报告已出/)
  assert.equal(result.action.some((t) => t.tag === 'RETURN_DOCTOR'), false)
  assert.deepEqual(
    result.waiting.map((t) => t.tag),
    ['REWORK', 'COLLECTED'],
  )
  assert.equal(result.waiting[0].badge, '复核退回')
  assert.equal(result.waiting[1].badge, '标本已采')
  assert.match(result.waiting[1].meta, /202612270001/)
  assert.equal(result.done.length, 1)
})

test('必要报告全部出齐才提示回原诊室，且写明无需重复挂号', () => {
  const result = buildPatientTasks(
    baseVisit(),
    [
      makeItem({ id: 1, kind: 'CHECK', itemId: 1, orderState: 'DONE', report: '正常' }),
      makeItem({ id: 2, kind: 'LAB', itemId: 5, itemName: '血常规', orderState: 'DONE', report: '正常' }),
      makeItem({ id: 3, kind: 'TREAT', itemId: 9, itemName: '门诊换药', orderState: 'VOID' }),
    ],
    doctor,
    services,
  )
  assert.equal(result.readyToReturn, true)
  assert.equal(result.partialReports, false)
  assert.equal(result.action[0].tag, 'RETURN_DOCTOR')
  assert.match(result.action[0].detail, /无需重复挂号/)
  assert.equal(result.action[0].guideClinic, 2)
  assert.equal(result.action[0].location, '前往 3F · 302')
})

test('处置签到、处方待取、退药、审方驳回与未知地点不猜', () => {
  const result = buildPatientTasks(
    baseVisit(),
    [
      makeItem({
        id: 1,
        kind: 'TREAT',
        itemId: 999,
        itemName: '未录入地点超长处置项目名称示例'.repeat(3),
        orderState: 'PAID',
        progress: { stage: 'SIGNED_IN', revision: 1, updatedAt: '2026-12-27T09:05:00' },
      }),
      makeItem({ id: 2, kind: 'RX', itemId: 1, itemName: '清风片', orderState: 'PAID', rxStage: 'READY' }),
      makeItem({
        id: 3,
        kind: 'RX',
        itemId: 2,
        itemName: '已退药示例',
        orderState: 'RETURNED',
        document: { decision: 'RETURNED', reason: '教学退药', readings: [] },
      }),
      makeItem({
        id: 4,
        kind: 'RX',
        itemId: 3,
        itemName: '被驳回处方',
        orderState: 'REFUNDED',
        document: { decision: 'REJECTED', reason: '用法待核对', readings: [] },
      }),
    ],
    undefined,
    services,
  )
  assert.equal(result.readyToReturn, false)
  const signedIn = result.waiting.find((t) => t.itemId === 1)
  assert.equal(signedIn.badge, '处置签到')
  assert.equal(signedIn.locationKnown, false)
  assert.equal(signedIn.location, '请向导诊台确认地点')
  assert.equal(signedIn.guideTo, undefined)

  const rxReady = result.action.find((t) => t.itemId === 2)
  assert.equal(rxReady.badge, '处方待取')
  assert.equal(rxReady.guideTo, '1F · 门诊药房')

  const rxRejected = result.action.find((t) => t.itemId === 4)
  assert.equal(rxRejected.badge, '审方驳回')
  assert.match(rxRejected.detail, /无需重复挂号/)
  assert.doesNotMatch(rxRejected.location, /取药/)

  const returned = result.done.find((t) => t.itemId === 3)
  assert.equal(returned.badge, '已退药')
  assert.match(returned.location, /无需取药/)
})

test('诊室不属于本次就诊时不引到别的医生，只有已付待取才指引药房', () => {
  const done = makeItem({orderState:'DONE',report:'教学结果'})
  const other = {...doctor, id: 999}
  const result = buildPatientTasks(baseVisit(), [done], other, services)
  assert.equal(result.readyToReturn,true)
  assert.equal(result.action[0].guideClinic,undefined)
  assert.equal(result.action[0].locationKnown,false)
  const unpaid = makeItem({kind:'RX',orderState:'UNPAID'})
  const rx=buildPatientTasks(baseVisit(),[unpaid],doctor,services)
  assert.doesNotMatch(rx.action[0].location,/取药/)
})

test('已退药、取消检查等终止项不提示重新回诊或已完成全部检查', () => {
  const refunded = makeItem({kind:'RX',orderState:'RETURNED'})
  const complete = makeItem({id:2, orderState:'DONE',report:'示例报告'})
  assert.equal(buildPatientTasks(baseVisit(),[refunded,complete],doctor,services).readyToReturn,false)
  const inactive=buildPatientTasks(baseVisit(),[makeItem({orderState:'VOID'}),refunded],doctor,services)
  assert.doesNotMatch(inactive.headline,/全部完成|报告已出/)
})

test('未缴项目按分合计，已付款、作废以及其他就诊都不能进入本次合并单', () => {
  const charges = [
    makeItem({orderState:'UNPAID',quantity:2}),
    makeItem({id:2,kind:'LAB',orderState:'UNPAID',quantity:3,unitPrice:120}),
    makeItem({id:3,orderState:'VOID'}),
    makeItem({id:4,orderState:'PAID'}),
    makeItem({id:5,orderState:'UNPAID',registerId:101}),
  ]
  const result=buildPatientTasks(baseVisit(),charges,doctor,services)
  assert.equal(result.unpaidTotalFen,25960)
  assert.deepEqual(result.unpaidItems.map((o)=>o.id),[1,2])
  assert.equal(result.readyToReturn,false)
})

const { nextStep, openVisits, guideLink } = await import('../src/views/journey/patientGuide.ts')
const guideBoard = (fields={}) => ({
  actor: { role:'PATIENT', patientId:10, ownerId:10 }, profile: { id:10 },
  visits: [baseVisit()], orders: [], doctors:[doctor], services, ...fields,
})
test('助手只读当前卡，优先叫号，断网后隐藏号码和操作', () => {
  const other = baseVisit({id:198,patientId:20,visitState:'CALLED',queueNo:99})
  const waiting = baseVisit({id:101,visitState:'WAITING',skippedCount:1,ahead:0})
  const call = baseVisit({id:102,visitState:'CALLED',queueNo:9})
  const board = guideBoard({visits:[baseVisit(),other,waiting,call], orders:[makeItem({registerId:198,orderState:'UNPAID'})]})
  assert.deepEqual(openVisits(board.visits,board.orders,10).map(v => v.id),[102,101,100])
  assert.match(nextStep(board).title,/A009/)
  assert.match(nextStep(board,101).title,/过号/)
  assert.match(nextStep(board,100).title,/接诊/)
  assert.equal(nextStep(board,198),null)
  assert.equal(nextStep({...board,profile:{id:20}}),null)
  assert.equal(nextStep({...board,actor:{role:'REG',patientId:10}}),null)
  assert.equal(nextStep(board,102,true).target,null)
  assert.doesNotMatch(JSON.stringify(nextStep(board,102,true)),/A009|301/)
})
test('助手按付款、医技、部分报告、正式发布和结诊逐步推进', () => {
  const guide = (orders, v=baseVisit()) => nextStep(guideBoard({orders,visits:[v]}))
  assert.equal(guide([makeItem({orderState:'UNPAID'})]).target,'payment')
  assert.equal(guide([makeItem({})]).target,'home')
  const done = makeItem({orderState:'DONE',report:'模拟已发布'})
  for (const stage of ['REVIEW','REWORK','COLLECTED','SIGNED_IN']) {
    const summary=guide([done,makeItem({id:12,progress:{stage}})])
    assert.equal(summary.target,'reports')
    assert.match(summary.title,/部分报告/)
    assert.doesNotMatch(summary.title,/请回原诊室/)
  }
  assert.match(guide([done]).title,/请回原诊室/)
  assert.doesNotMatch(guide([done],baseVisit({visitState:'FINISHED'})).title,/回原诊室/)
  assert.equal(guide([makeItem({orderState:'REFUNDED'})]).target,'records')
})
test('药房仅在有待取处方时给取药路线，驳回、混合与退药分别提示', () => {
  const rx = (orderState='PAID',decision=null,id=32)=>makeItem({kind:'RX',id,orderState,rxStage:orderState==='PAID'?'READY':null,document:{decision}})
  const guide = (...orders)=>nextStep(guideBoard({orders}))
  assert.equal(guide(rx('UNPAID')).target,'payment')
  assert.equal(guide(rx()).target,'dispensary')
  assert.equal(guide(rx('DONE')).target,'pharmacy')
  assert.equal(guide(rx('RETURNED','RETURNED')).target,'pharmacy')
  const rejected = rx('REFUNDED','REJECTED')
  assert.match(guide(rejected).title,/驳回/)
  assert.match(guide(rejected,rx('PAID',null,33)).title,/分开核对/)
  assert.equal(guide(rejected,rx('PAID',null,33)).target,'pharmacy')
  assert.equal(guideLink('https://example.invalid'),undefined)
  assert.equal(guideLink('检验条码与采样'),'home')
  assert.equal(guideLink('断网时怎样核对进度'),'home')
  assert.equal(guideLink('并排查看历史检验值'),'health')
  assert.equal(guideLink('查看随访和回复'),'inbox')
  assert.equal(guideLink('回诊号与普通候诊号'),'home')
  assert.equal(guideLink('驳回后的新旧处方'),'pharmacy')
  assert.equal(guideLink('模拟收银台付款'),'payment')
  assert.equal(guideLink('检查前是否需要准备'),'records')
  assert.equal(guideLink('建卡与找回账号'),'profile')
})
test('助手区分新卡、候补、退号与历史记录', () => {
  assert.equal(nextStep(guideBoard({visits:[]})).target,'booking')
  assert.equal(nextStep(guideBoard({visits:[],waitlist:[{state:'OFFERED'}]})).target,'inbox')
  assert.match(nextStep(guideBoard({visits:[baseVisit({visitState:'CANCELLED'})]})).title,/退号/)
  assert.match(nextStep(guideBoard({visits:[baseVisit({visitState:'BOOKED',arrivalStatus:'SUSPENDED'})]})).title,/停诊/)
})

test('药房完成复核前只显示进度，关联重开与确认不重开均不再显示驳回待办', () => {
  const tasks = (...orders) => buildPatientTasks(baseVisit(), orders.map(o => makeItem({kind:'RX',...o})), doctor, services)
  for (const rxStage of [null,'REVIEW','PREPARING','CHECKING']) {
    const t = tasks({rxStage})
    assert.equal(t.waiting[0].tag, 'RX_PROCESSING')
    assert.equal(t.waiting[0].guideTo, undefined)
    assert.equal(t.action.length, 0)
    assert.match(t.headline,/等待药房处理/)
  }
  const original = {orderState:'REFUNDED',document:{decision:'REJECTED'}}
  assert.equal(tasks(original).action[0].tag,'RX_REJECTED')
  const changed = tasks({...original,rxStage:'REPLACED',replacedById:3},
    {id:3,replacesId:1,orderState:'UNPAID',rxStage:'ISSUED'})
  assert.deepEqual(changed.action.map(a=>a.tag),['UNPAID'])
  assert.equal(changed.done[0].tag,'RX_RESOLVED')
  assert.match(changed.done[0].detail,/#3/)
  const closed = tasks({...original,rxStage:'CLOSED',resolution:'教学说明'})
  assert.equal(closed.action.length,0)
  assert.match(closed.done[0].detail,/教学说明/)
})
