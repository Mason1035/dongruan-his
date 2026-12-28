export interface KnowledgeEntry {
  title: string
  keywords: string
  body: string
}

// Only literal text is imported. File names, Markdown HTML and links are never used as renderable content.
export function parseKnowledge(source: string): KnowledgeEntry[] {
  const content = source.replace(/^\uFEFF/, '').replace(/\r\n?/g, '\n').trim()
  if (!content || content.includes('\0')) throw new Error('内容为空或不是有效文本，请检查文件。')
  if (content.length > 65000) throw new Error('文本过长，请拆成多批导入。')
  const entries: KnowledgeEntry[] = []
  for (const part of content.split(/^---[ \t]*$/m)) {
    const text = part.trim()
    if (!text) continue
    // A Markdown heading starts an article. Lower-level headings stay with their parent.
    const level = text.match(/^(#{1,3})[ \t]+[^\n]/m)?.[1]
    const sections = level ? text.split(new RegExp('(?=^' + level + '[ \\t]+[^\\n])', 'm')) : [text]
    for (const section of sections) {
      const [first = '', ...rest] = section.trim().split('\n')
      const headline = first.replace(/^#{1,3}[ \t]+/, '').trim()
      const headed = headline.length >= 2 && headline.length <= 60 && rest.join('').trim() !== ''
      const label = (headed ? headline : headline.split(/[。！？；]/)[0] || headline).trim()
      const title = Array.from(label).slice(0, 30).join('')
      const body = (headed ? rest.join('\n') : section).trim()
      if (!body) continue
      const words = title.split(/[，。、？！：\s,;!?|；·与及和]/).filter(t => t.length >= 2 && t.length <= 18)
      entries.push({ title: headed ? headline : title, keywords: [...new Set(words)].join(' '), body })
      if (entries.length > 20) throw new Error('每批最多导入 20 篇，请分批处理。')
    }
  }
  if (!entries.length) throw new Error('没有读到文档正文。')
  return entries
}

export function batchProblem(items: KnowledgeEntry[]) {
  if (items.length < 1 || items.length > 20) return '每批可导入 1 至 20 篇，请调整数量。'
  const titles = new Set<string>()
  let count = 0
  for (const [index, item] of items.entries()) {
    const where = '第 ' + (index + 1) + ' 篇'
    const title = item.title.trim().normalize('NFKC').toLowerCase()
    if (title.length < 2 || title.length > 60) return where + '的标题需有 2 至 60 字。'
    if (titles.has(title)) return where + '的标题与本批其他文档重复。'
    titles.add(title)
    const body = item.body.trim()
    if (!body || body.length > 6000) return where + '的正文需有 1 至 6000 字，请拆分长文。'
    if (item.keywords.length > 160) return where + '的关键词超过 160 字。'
    count += body.length
  }
  return count > 60000 ? '正文合计超过 6 万字，请分批处理。' : ''
}
