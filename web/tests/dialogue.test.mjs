import test from 'node:test'
import assert from 'node:assert/strict'
import { related, resolveTurn } from '../src/views/journey/dialogue.ts'

test('简短追问只沿用本地上一个服务入口，清空上下文后不会续答', () => {
  assert.deepEqual(resolveTurn('那能退吗？','booking'),{question:'怎么退号？'})
  assert.deepEqual(resolveTurn('那能退吗？','pharmacy'),{question:'药能退吗'})
  assert.deepEqual(resolveTurn('那能退吗？'),{question:'那能退吗？'})
  assert.deepEqual(resolveTurn('那去哪里办？','reports'),{target:'reports'})
  assert.deepEqual(resolveTurn('那然后呢？','payment'),{current:true})
  assert.deepEqual(resolveTurn('我现在该去哪？'),{current:true})
  assert.deepEqual(resolveTurn('下一步'),{current:true})
  for (const target of ['reports','payment','dispensary','booking','home','profile','inbox','records','pharmacy','health'])
    for (const [label,query] of related(target)) assert.deepEqual(resolveTurn(label,target),{question:query})
})

test('临床、急诊和身份信息不能被改写成普通追问', () => {
  for (const text of ['我胸痛，然后呢','解读报告，在哪看','要带什么？呼吸困难','我怎么吃药','卡号123456，在哪看？'])
    assert.deepEqual(resolveTurn(text,'dispensary'),{question:text})
})
