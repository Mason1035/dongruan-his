import test from 'node:test'
import assert from 'node:assert/strict'
import { drugMatches } from '../src/drugSearch.ts'

const drug = { name: '阿莫西林胶囊', code: 'CN0005', spec: '0.25g×40粒', unit: '盒',
  mnemonicCode: 'AMXLJN', manufacturer: '华北制药股份有限公司', drugType: '西药' }
test('药品检索可组合名称、厂家、简码、规格和包装', () => {
  for (const key of ['amxl 华北', '西药 盒', 'ＣＮ０００５ 40粒', '0.25g*40粒', '阿莫西林 0.25g  华北制药']) {
    assert.ok(drugMatches(drug, key), key)
  }
  for (const key of ['阿莫西林 48粒', 'amxl 颗粒', '中成药', 'JN0.25g']) assert.ok(!drugMatches(drug, key))
})
test('旧目录缺少厂家和简码也可查询，微克和毫克互不混淆', () => {
  const simple = {name:'叶酸片', spec:'400μg×31片', code:'X7'}
  assert.ok(drugMatches(simple, '400ug'))
  assert.ok(!drugMatches(simple, '400mg'))
  assert.ok(drugMatches(simple, ' '))
  assert.ok(!drugMatches(simple, 'null'))
})
