import type { PatientLink } from './patientGuide'

/** Only the current card and the most recent *public* service topic are relevant to a follow-up.
 * Never concatenate previous messages, chart fields, or generated model text into the HTTP request. */
export interface Turn {
  question?: string
  current?: true
  target?: PatientLink
}

const followUps: Partial<Record<PatientLink, readonly [string, string][]>> = {
  booking: [['没号了呢？','挂不上号怎么办'], ['改约失败呢？','改约失败原来的号还在吗']],
  home: [['过号了呢？','我过号了还要重新挂号吗'], ['叫到我了呢？','叫到我了去哪']],
  inbox: [['能保留多久？','候补有号后保留多久？'], ['怎么付？','候补成功怎么付款']],
  payment: [['已经付过了呢？','我已经交过钱了还要再交吗'], ['能一起付吗？','医生开了好几项能一起付吗']],
  health: [['怎么看报告？','在哪里看检查报告？'], ['如何回诊？','报告都出来了，还要重新挂号吗']],
  reports: [['只出了一份呢？','化验只出了一份怎么办'], ['出齐后呢？','报告都出来了，还要重新挂号吗']],
  pharmacy: [['被退回了呢？','处方被退回了'], ['在哪里查看？','怎么查看电子处方？']],
  dispensary: [['要带什么？','取药带什么'], ['领完以后呢？','取完药还要做什么']],
  records: [['怎么核对费用？','一共花了多少钱'], ['结诊后呢？','结诊后想再看病']],
  profile: [['切错了呢？','切错卡了怎么切回本人'], ['忘记密码呢？','忘记密码了']],
}
export function related(target?: PatientLink) {
  return (target ? followUps[target] : undefined) ?? []
}

const clean = (question: string) => question.normalize('NFKC').replace(/[\s？?!！。]+/gu,'').replace(/^(?:请问一下|请问|那)/u, '')
export function resolveTurn(question: string, previous?: PatientLink): Turn {
  const q = clean(question)
  // Deliberately match the whole question. Anything else must pass the server's safety and scope checks.
  if (/^我?(现在|接下来|下一步|然后)?(该|应该|要)?(去哪[里儿]?|干嘛|做什么|干什么|怎么办|到哪一步了|下一步)$/.test(q)
    || /^(然后呢|接下来呢|下一步呢|我现在呢|我这次呢|我该怎么办呢|现在呢)$/.test(q)) return { current:true }
  if (!previous) return { question }
  if (/^(在哪里办|在哪办|在哪看|入口在哪|怎么打开|从哪里进|去哪里办|点哪里|在哪儿办)$/.test(q))
    return { target: previous }
  const pair = related(previous).find(([label]) => q === clean(label))
  if (pair) return { question:pair[1] }
  if (previous === 'booking' && /^(能退吗|能取消吗|怎么取消|能退掉吗)$/.test(q)) return {question:'怎么退号？'}
  if (previous === 'reports' && /^(要等齐吗|还要再挂号吗|还用挂号吗)$/.test(q)) return {question:'报告还没出齐可以回诊了吗'}
  if (previous === 'inbox' && /^(还剩多久|多久过期|能留多久)$/.test(q)) return {question:'候补有号后保留多久？'}
  if ((previous === 'pharmacy' || previous === 'dispensary') && /^(能退吗|可以退吗|怎么退)$/.test(q)) return {question:'药能退吗'}
  return { question }
}
