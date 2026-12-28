// Local outpatient directory filter. No symptom or search history is sent or stored.
export const entryPoints = [
  { label: '眼部', dept: '眼科', words: /眼|视力/, side:'left', y:15 },
  { label: '呼吸', dept: '呼吸内科', words: /咳嗽|咽喉|呼吸/, side:'left', y:37 },
  { label: '胃肠', dept: '消化内科', words: /胃|消化|腹胀/, side:'left', y:59 },
  { label: '心内复诊', dept: '心血管内科', words: /心血管|心内科|心脏复诊/, side:'right', y:37 },
  { label: '外科复诊', dept: '普外科', words: /普外科|外科复诊|术后复诊/, side:'right', y:59 },
  { label: '儿童', dept: '儿科', words: /儿童|宝宝|小孩|孩子|婴儿|儿科/, side:'right', y:81 },
] as const

export function directoryHint(input: string, departments: string[]) {
  const text = input.replace(/[\s，。、“”！,!.]/gu, '')
  if (!text) return { kind: 'empty' } as const
  if (/胸痛|胸口.{0,2}[痛疼]|胸部.{0,2}[痛疼]|呼吸困难|喘不上气|大出血|失去意识|意识不清|昏迷|抽搐|急救|急诊|窒息/.test(text))
    return { kind: 'urgent' } as const
  if (/诊断|病因|什么病|治疗|怎么治|吃药|用药|药量|什么药|剂量|处方|几片|几次|他人病历/.test(text))
    return { kind: 'outside' } as const
  const hits = entryPoints.filter(d => d.words.test(text))
  const hit = hits.find(h => h.dept === '儿科') || (hits.length === 1 ? hits[0] : undefined)
  if (!hit || !departments.includes(hit.dept)) return { kind: 'unknown' } as const
  return { kind: 'directory', department: hit.dept } as const
}
