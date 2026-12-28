import { test } from 'node:test'
import assert from 'node:assert/strict'
import { directoryHint, entryPoints } from '../src/directoryHint.ts'
const all = entryPoints.map(e=>e.dept)
test('紧急、用药、多个部位与未开设科室均不导向普通门诊', () => {
  for (const words of ['呼吸困 难', '宝宝 抽搐', '胸口疼挂哪个科', '胸痛吃什么药', '意识不清']) {
    assert.deepEqual(directoryHint(words,all),{kind:'urgent'})
  }
  for (const words of ['胃胀吃什么药', '眼睛和胃都不舒服', '不知道挂什么科', '关节']) {
    assert.equal(directoryHint(words,all).department,undefined)
  }
  assert.equal(directoryHint('眼睛',[]).department,undefined)
})
test('儿童优先，图文按钮只映射在院科室', () => {
  assert.equal(directoryHint('孩子咳嗽',all).department,'儿科')
  for (const point of entryPoints) assert.equal(directoryHint(point.dept,all).department,point.dept)
})
