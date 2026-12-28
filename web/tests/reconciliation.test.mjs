import test from 'node:test'
import assert from 'node:assert/strict'
import { breakdown } from '../src/reconciliation.ts'

const mine = '示例窗口 · R001'
const pharmacy = '药房 · P001'
const self = '患者自助'
const row = (actor, amount, sourceActor, payChannel = 'CASH') => ({ actor, amount, sourceActor, payChannel })
const net = (rows) => rows.reduce((a, r) => a + r.amount, 0)

test('药房代退与窗口代退方向相反，现金与线上退款分开', () => {
  const receipts = [row(mine, 1800), row(mine, 1680), row(pharmacy, -1680, mine)]
  const first = breakdown(receipts, 'R001')
  assert.equal(net(first.mine), 3480)
  assert.equal(net(first.original), 1800)
  assert.deepEqual(first.byOthers, { count: 1, cash: 1680, total: 1680 })
  const both = breakdown([...receipts, row(mine, -700, self, 'WECHAT'), row(mine, -2500, '同名 · R0010')], 'R001')
  assert.deepEqual(both.forOthers, { count: 2, cash: 2500, total: 3200 })
  assert.equal(net(both.mine), 280)
  assert.equal(net(both.original), 1800)
})

test('历史缺失原单时保留实际经办，禁止猜测归属或误计代退', () => {
  const rows = [row(mine, 1800), row(mine, -300, mine), row(mine, -500, null), row(pharmacy, -700)]
  const result = breakdown(rows, 'R001')
  assert.equal(net(result.mine), 1000)
  assert.equal(net(result.original), 1500)
  assert.deepEqual(result.unknown, { count: 1, cash: 500, total: 500 })
  assert.equal(result.missingCount, 2)
  assert.equal(result.byOthers.count, 0)
  assert.equal(result.forOthers.count, 0)
  assert.equal(rows.length, 4)
})
