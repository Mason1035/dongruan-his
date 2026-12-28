import test from 'node:test'
import assert from 'node:assert/strict'

const { buildPatientBill, formatFen } = await import('../src/views/patient-bill/bill.ts')

const visit = (id = 101, patientId = 10) => ({ id, patientId })

const makeOrder = (overrides) => ({
  id: 1,
  registerId: 101,
  kind: 'CHECK',
  itemId: 1,
  itemName: '胸部影像检查',
  quantity: 1,
  unitPrice: 12800,
  orderState: 'DONE',
  report: null,
  instruction: '',
  createdAt: '2026-12-27T09:00:00',
  updatedAt: '2026-12-27T09:10:00',
  ...overrides,
})

const makeReceipt = (overrides) => ({
  id: 1,
  registerId: 101,
  orderId: 0,
  amount: 1800,
  method: '挂号收款',
  actor: '示例窗口 · R001',
  sourceActor: null,
  realName: '模拟患者甲',
  itemName: '挂号费',
  payChannel: 'WECHAT',
  tradeNo: 'TR-100001',
  gatewayNo: 'GW-SECRET-100001',
  bundleNo: null,
  originalNo: null,
  createdAt: '2026-12-27T08:00:00',
  ...overrides,
})

test('formatFen 输出整数分对应的两位小数金额（负数为 -¥x.xx）', () => {
  assert.equal(formatFen(0), '¥0.00')
  assert.equal(formatFen(1800), '¥18.00')
  assert.equal(formatFen(18700), '¥187.00')
  assert.equal(formatFen(123456), '¥1,234.56')
  assert.equal(formatFen(-1680), '-¥16.80')
  assert.equal(formatFen(-700), '-¥7.00')
})

test('空流水数组与全额退款严格区分，绝不将全额退款提示为未付款', () => {
  const empty = buildPatientBill(visit(101), [], [])
  assert.equal(empty.overallStatus, 'NO_RECEIPTS')
  assert.equal(empty.statusText, '暂无已入账费用')
  assert.equal(empty.paidFen, 0)
  assert.equal(empty.refundedFen, 0)
  assert.equal(empty.netFen, 0)
  assert.equal(empty.entries.length, 0)

  const refunded = buildPatientBill(
    visit(101),
    [
      makeReceipt({ id: 1, amount: 1800, tradeNo: 'TR-REG-1' }),
      makeReceipt({
        id: 2,
        amount: -1800,
        method: '退号退款',
        tradeNo: 'RF-REG-1',
        originalNo: 'TR-REG-1',
        createdAt: '2026-12-27T08:20:00',
      }),
    ],
    [],
  )
  assert.equal(refunded.overallStatus, 'FULL_REFUND')
  assert.equal(refunded.statusText, '已全额退款')
  assert.equal(refunded.paidFen, 1800)
  assert.equal(refunded.refundedFen, 1800)
  assert.equal(refunded.netFen, 0)
  assert.equal(refunded.headline.includes('未付款'), false)
  assert.equal(refunded.statusText.includes('未付款'), false)
  assert.equal(refunded.entries.length, 1)
  assert.equal(refunded.entries[0].refunds.length, 1)
  assert.equal(refunded.unmatchedRefunds.length, 0)
})

test('挂号 1800 → 改约补差 700 → 降价退差 700 → 退号 1800 逐步核算精确到分', () => {
  const regPay = makeReceipt({
    id: 1,
    amount: 1800,
    method: '挂号收款',
    payChannel: 'WECHAT',
    tradeNo: 'TR-A1',
    createdAt: '2026-12-27T08:00:00',
  })
  const topUp = makeReceipt({
    id: 2,
    amount: 700,
    method: '改约补差',
    payChannel: 'ALIPAY',
    tradeNo: 'TR-A2',
    createdAt: '2026-12-27T08:05:00',
  })
  const dropRefund = makeReceipt({
    id: 3,
    amount: -700,
    method: '改约退差价',
    payChannel: 'WECHAT',
    tradeNo: 'RF-A1',
    originalNo: 'TR-A1',
    createdAt: '2026-12-27T08:10:00',
  })
  const cancelPart1 = makeReceipt({
    id: 4,
    amount: -1100,
    method: '退号退款',
    payChannel: 'WECHAT',
    tradeNo: 'RF-A2',
    originalNo: 'TR-A1',
    createdAt: '2026-12-27T08:15:00',
  })
  const cancelPart2 = makeReceipt({
    id: 5,
    amount: -700,
    method: '退号退款',
    payChannel: 'ALIPAY',
    tradeNo: 'RF-A3',
    originalNo: 'TR-A2',
    createdAt: '2026-12-27T08:15:01',
  })

  const s1 = buildPatientBill(visit(101), [regPay], [])
  assert.equal(s1.netFen, 1800)
  assert.equal(s1.paidFen, 1800)
  assert.equal(s1.refundedFen, 0)

  const s2 = buildPatientBill(visit(101), [regPay, topUp], [])
  assert.equal(s2.netFen, 2500)
  assert.equal(s2.paidFen, 2500)
  assert.equal(s2.refundedFen, 0)

  const s3 = buildPatientBill(visit(101), [regPay, topUp, dropRefund], [])
  assert.equal(s3.netFen, 1800)
  assert.equal(s3.paidFen, 2500)
  assert.equal(s3.refundedFen, 700)
  assert.equal(s3.overallStatus, 'PARTIAL_REFUND')

  const s4 = buildPatientBill(visit(101), [regPay, topUp, dropRefund, cancelPart1, cancelPart2], [])
  assert.equal(s4.netFen, 0)
  assert.equal(s4.paidFen, 2500)
  assert.equal(s4.refundedFen, 2500)
  assert.equal(s4.paymentCount, 2)
  assert.equal(s4.refundCount, 3)
  assert.equal(s4.overallStatus, 'FULL_REFUND')
  assert.equal(s4.unmatchedRefunds.length, 0)

  const wechatEntry = s4.entries.find((e) => e.channelText.includes('微信'))
  const alipayEntry = s4.entries.find((e) => e.channelText.includes('支付宝'))
  assert.equal(wechatEntry.refunds.length, 2)
  assert.equal(wechatEntry.refundedFen, 1800)
  assert.equal(alipayEntry.refunds.length, 1)
  assert.equal(alipayEntry.refundedFen, 700)
})

test('合并支付三项只计一次，且仅退其中一项时金额精确扣减', () => {
  const orders = [
    makeOrder({ id: 11, kind: 'CHECK', itemName: '胸部影像检查', unitPrice: 12800 }),
    makeOrder({ id: 12, kind: 'LAB', itemName: '血常规', unitPrice: 2400 }),
    makeOrder({ id: 13, kind: 'TREAT', itemName: '门诊换药', unitPrice: 3500 }),
  ]
  const bundleRows = [
    makeReceipt({
      id: 21,
      orderId: 11,
      amount: 12800,
      method: '患者缴费',
      itemName: '胸部影像检查',
      payChannel: 'ALIPAY',
      tradeNo: 'GP1001-01',
      bundleNo: 'GP1001',
      createdAt: '2026-12-27T09:10:00',
    }),
    makeReceipt({
      id: 22,
      orderId: 12,
      amount: 2400,
      method: '患者缴费',
      itemName: '血常规',
      payChannel: 'ALIPAY',
      tradeNo: 'GP1001-02',
      bundleNo: 'GP1001',
      createdAt: '2026-12-27T09:10:00',
    }),
    makeReceipt({
      id: 23,
      orderId: 13,
      amount: 3500,
      method: '患者缴费',
      itemName: '门诊换药',
      payChannel: 'ALIPAY',
      tradeNo: 'GP1001-03',
      bundleNo: 'GP1001',
      createdAt: '2026-12-27T09:10:00',
    }),
  ]

  const paid = buildPatientBill(visit(101), bundleRows, orders)
  assert.equal(paid.paidFen, 18700)
  assert.equal(paid.refundedFen, 0)
  assert.equal(paid.netFen, 18700)
  assert.equal(paid.paymentCount, 1)
  assert.equal(paid.mergedGroupCount, 1)
  assert.equal(paid.entries.length, 1)
  assert.equal(paid.entries[0].isMerged, true)
  assert.equal(paid.entries[0].items.length, 3)
  assert.equal(paid.entries[0].summary, '这次合并支付含 3 个项目，共 ¥187.00')

  const partial = buildPatientBill(
    visit(101),
    [
      ...bundleRows,
      makeReceipt({
        id: 24,
        orderId: 13,
        amount: -3500,
        method: '项目退费',
        itemName: '门诊换药',
        payChannel: 'ALIPAY',
        tradeNo: 'RF-24',
        bundleNo: 'GP1001',
        originalNo: 'GP1001-03',
        createdAt: '2026-12-27T09:20:00',
      }),
    ],
    orders,
  )
  assert.equal(partial.paidFen, 18700)
  assert.equal(partial.refundedFen, 3500)
  assert.equal(partial.netFen, 15200)
  assert.equal(partial.paymentCount, 1)
  assert.equal(partial.refundCount, 1)
  assert.equal(partial.entries[0].status, 'PARTIAL_REFUND')
  assert.equal(partial.entries[0].summary, '这次合并支付含 3 个项目，共 ¥187.00，其中已退 1 项 ¥35.00，实付 ¥152.00')
  assert.equal(partial.unmatchedRefunds.length, 0)
  const treat = partial.entries[0].items.find((i) => i.title === '门诊换药')
  assert.equal(treat.status, 'FULL_REFUND')
  assert.equal(treat.netFen, 0)
  assert.equal(treat.refunds.length, 1)
  const check = partial.entries[0].items.find((i) => i.title === '胸部影像检查')
  assert.equal(check.status, 'PAID')
  assert.equal(check.netFen, 12800)
})

test('兼容后端 LEGACY-<id> 原单匹配规则', () => {
  const result = buildPatientBill(
    visit(101),
    [
      makeReceipt({ id: 77, tradeNo: null, payChannel: 'LEGACY', amount: 2500 }),
      makeReceipt({
        id: 78,
        tradeNo: 'RF-LEG-1',
        payChannel: 'LEGACY',
        amount: -2500,
        method: '退号退款',
        originalNo: 'LEGACY-77',
        createdAt: '2026-12-27T08:30:00',
      }),
    ],
    [],
  )
  assert.equal(result.overallStatus, 'FULL_REFUND')
  assert.equal(result.unmatchedRefunds.length, 0)
  assert.equal(result.entries[0].refunds.length, 1)
  assert.equal(result.netFen, 0)
})

test('混入其他 registerId、乱序输入、未成功状态均正确隔离与排序', () => {
  const rows = [
    makeReceipt({ id: 90, registerId: 999, amount: 50000, tradeNo: 'TR-OTHER' }),
    makeReceipt({ id: 91, registerId: 101, amount: 9999, tradeNo: 'TR-FAIL', payState: 'FAILED' }),
    makeReceipt({ id: 92, registerId: 101, amount: 8888, tradeNo: 'TR-CANCEL', payState: 'CANCELLED' }),
    makeReceipt({ id: 93, registerId: 101, amount: 7777, tradeNo: 'TR-PEND', payState: 'PENDING' }),
    makeReceipt({
      id: 30,
      orderId: 2,
      amount: -1680,
      method: '退药退款',
      itemName: '处方甲',
      payChannel: 'CASH',
      tradeNo: 'RF-RX',
      originalNo: 'TR-RX',
      createdAt: '2026-12-27T10:20:00',
    }),
    makeReceipt({
      id: 29,
      orderId: 2,
      amount: 1680,
      method: '窗口收款',
      itemName: '处方甲',
      payChannel: 'CASH',
      tradeNo: 'TR-RX',
      createdAt: '2026-12-27T10:00:00',
    }),
    makeReceipt({
      id: 28,
      orderId: 0,
      amount: 2500,
      method: '挂号收款',
      payChannel: 'WECHAT',
      tradeNo: 'TR-REG',
      createdAt: '2026-12-27T08:00:00',
    }),
  ]
  const otherOrders = [makeOrder({ id: 2, registerId: 999, itemName: '他人处方' })]
  const result = buildPatientBill(visit(101), rows, otherOrders)
  assert.equal(result.paidFen, 4180)
  assert.equal(result.refundedFen, 1680)
  assert.equal(result.netFen, 2500)
  assert.equal(result.unmatchedRefunds.length, 0)
  assert.equal(result.entries[0].title, '处方甲')
  assert.equal(result.entries[1].title, '挂号费')
  assert.equal(JSON.stringify(result).includes('他人处方'), false)
})

test('缺失原单与同额不同渠道绝不猜测匹配，仍计入已退款并提示核对', () => {
  const result = buildPatientBill(
    visit(101),
    [
      makeReceipt({ id: 1, amount: 1800, payChannel: 'WECHAT', tradeNo: 'TR-W1' }),
      makeReceipt({
        id: 2,
        amount: -1800,
        method: '退号退款',
        payChannel: 'ALIPAY',
        tradeNo: 'RF-DIFF-CH',
        originalNo: 'TR-W1',
        createdAt: '2026-12-27T08:10:00',
      }),
      makeReceipt({
        id: 3,
        amount: -500,
        method: '历史退费',
        payChannel: 'CASH',
        tradeNo: 'RF-NO-ORIG',
        originalNo: null,
        createdAt: '2026-12-27T08:12:00',
      }),
    ],
    [],
  )
  assert.equal(result.paidFen, 1800)
  assert.equal(result.refundedFen, 2300)
  assert.equal(result.netFen, -500)
  assert.equal(result.overallStatus, 'REFUND_ONLY')
  assert.equal(result.unmatchedRefunds.length, 2)
  assert.ok(result.unmatchedRefunds.every((u) => u.hint.includes('收费窗口核对')))
})

test('超长项目名正常保留，且返回模型绝不泄露经办人、内部编号或完整交易号', () => {
  const longName = '用于检验移动端换行表现的超长模拟检查检验处置项目名称'.repeat(5)
  const result = buildPatientBill(
    visit(101, 55),
    [
      makeReceipt({
        id: 8888,
        orderId: 99,
        amount: 12800,
        actor: '敏感窗口员工 · R001',
        sourceActor: '敏感原收款人 · D001',
        itemName: longName,
        tradeNo: 'SECRET-TRADE-NO-123456',
        gatewayNo: 'SECRET-GW-NO-654321',
        bundleNo: 'SECRET-BUNDLE-9999',
        originalNo: null,
      }),
    ],
    [makeOrder({ id: 99, registerId: 101, itemName: longName })],
  )
  assert.equal(result.entries[0].title, longName)
  const serialized = JSON.stringify(result)
  for (const forbidden of [
    'R001',
    'D001',
    '敏感窗口员工',
    '敏感原收款人',
    'SECRET-TRADE-NO-123456',
    'SECRET-GW-NO-654321',
    'SECRET-BUNDLE-9999',
    '#8888',
  ]) {
    assert.equal(serialized.includes(forbidden), false, `不应泄露 ${forbidden}`)
  }
})

test('收退合计为零但原单不明或渠道不匹配时不能显示已全额退款', () => {
  for (const change of [{originalNo: null}, {payChannel: 'ALIPAY'}, {orderId: 88}]) {
    const r = buildPatientBill(visit(), [makeReceipt({}),
      makeReceipt({id: 9, amount: -1800, originalNo: 'TR-100001', tradeNo: 'RF-9', ...change})], [])
    assert.equal(r.netFen, 0)
    assert.equal(r.unmatchedRefunds.length, 1)
    assert.match(r.statusText, /待核对/)
    assert.doesNotMatch(r.headline, /全部退回|全额退/)
  }
})

test('单笔超退不抵消其他收款，明细不误报全部退回，账面净额仍按原数显示', () => {
  const r = buildPatientBill(visit(), [
    makeReceipt({id: 1, tradeNo: 'TR-X', amount: 1700}),
    makeReceipt({id: 2, tradeNo: 'TR-Y', amount: 100}),
    makeReceipt({id: 3, originalNo: 'TR-X', tradeNo: 'RF-X', amount: -1800}),
  ], [])
  assert.equal(r.netFen, 0)
  assert.match(r.statusText, /待核对/)
  assert.ok(r.entries.every((entry) => entry.status !== 'FULL_REFUND'))
  assert.equal(r.unmatchedRefunds.length, 1)
})

test('同一原单分两次退款，在总额内金额和笔数一致', () => {
  const rows = [makeReceipt({id: 1, tradeNo: 'TR-X', amount: 2500}),
    makeReceipt({id: 2, tradeNo: 'RF1', originalNo: 'TR-X', amount: -700}),
    makeReceipt({id: 3, tradeNo: 'RF2', originalNo: 'TR-X', amount: -1800})]
  const bill = buildPatientBill(visit(), rows.reverse(), [])
  assert.equal(bill.netFen, 0)
  assert.equal(bill.overallStatus, 'FULL_REFUND')
  assert.equal(bill.entries[0].refunds.length, 2)
  assert.equal(bill.unmatchedRefunds.length, 0)
})

