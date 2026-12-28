export type TemplateKind = 'NOTE' | 'RX'
export interface CatalogDrug {
  id: number
  code: string
  name: string
  spec: string
  unit: string
  manufacturer?: string | null
}
export interface NoteFields {
  complaint: string
  history: string
  advice: string
}
export interface RxFields {
  drugId: number
  quantity: number
  instruction: string
  usage: { route: string; dose: string; frequency: string; days: number }
}
export interface TemplateBase {
  id?: number
  revision: number
  title: string
  enabled: boolean
}
export type Preset = TemplateBase & ({ kind: 'NOTE'; fields: NoteFields } | { kind: 'RX'; fields: RxFields })
export function describe(p: Preset, drugs: CatalogDrug[]) {
  if (p.kind === 'NOTE')
    return (
      [
        ['主诉', p.fields.complaint],
        ['现病史', p.fields.history],
        ['处理意见', p.fields.advice],
      ] as const
    )
      .filter(([, v]) => v)
      .map(([k, v]) => k + ' · ' + v)
      .join(' / ')
  const f = p.fields,
    d = drugs.find((x) => x.id === f.drugId)
  const u = f.usage
  return [
    d ? d.name + ' ' + d.spec + ' × ' + f.quantity + d.unit : '药品信息待核对',
    u.route,
    u.dose,
    u.frequency,
    u.days + ' 天',
    f.instruction,
  ]
    .filter(Boolean)
    .join(' · ')
}
