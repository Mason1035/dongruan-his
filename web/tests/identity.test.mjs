import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readIdentity } from '../src/identity.ts'

test('建卡按医院日期识别闰日、末位 x 与顺序码性别', () => {
  const sample = '51999920000229001X'
  assert.deepEqual(readIdentity(sample.toLowerCase(), '2025-02-28'), { idNumber: sample, gender: '男', age: 24 })
  assert.equal(readIdentity(sample, '2025-03-01').age, 25)
  assert.equal(readIdentity('51999920000229028X', '2024-02-29').gender, '女')
})
test('缺失、长短错误、地址码、生日、顺序码和校验位不合格不能提交', () => {
  for (const input of ['', '51999920000229001', '51999920000229001X9', '99010120000229001X', '51990020000229001X',
    '51999920010229001X', '51999920770101001X', '51999920000229000X', '519999200002290012']) {
    assert.ok(readIdentity(input, '2026-12-28').error)
  }
})
