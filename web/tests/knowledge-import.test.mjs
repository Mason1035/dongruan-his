import { test } from 'node:test'
import assert from 'node:assert/strict'
import { batchProblem, parseKnowledge } from '../src/knowledgeImport.ts'

test('按 Markdown 同级标题分文档，保留下级内容，清理 BOM 和换行', () => {
  const entries = parseKnowledge('\uFEFF# 睡眠与疲劳\r\n第一段\r\n## 观察要点\r\n第二段\r\n# 就诊步骤\r\n第三段')
  assert.equal(entries.length, 2)
  assert.equal(entries[0].keywords, '睡眠 疲劳')
  assert.equal(entries[0].body, '第一段\n## 观察要点\n第二段')
  assert.equal(entries[1].title, '就诊步骤')
  assert.equal(batchProblem(entries), '')
})
test('粘贴纯文本可省略关键词，正文不丢失，批次检查重复、长度和上限', () => {
  const entries = parseKnowledge('静心阅读室\n入口在东门。\n---\n借伞请到西门。')
  assert.equal(entries[1].body, '借伞请到西门。')
  assert.match(batchProblem([...entries, ...entries]), /重复/)
  assert.match(batchProblem([{ ...entries[0], body: '文'.repeat(6001) }]), /6000/)
  assert.throws(() => parseKnowledge(Array(21).fill('文章').join('\n---\n')), /20/)
  assert.throws(() => parseKnowledge('\0'), /有效文本/)
})
