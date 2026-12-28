import type { Drug } from './types'

function fold(text: string) {
  return text.normalize('NFKC').toLowerCase().replace(/[×*]/g, 'x').replace(/[μµ]g/g, 'ug').replace(/\s+/g, '')
}

// Interpret space-separated terms as AND across fields, without matching across field boundaries.
export function drugMatches(drug: Drug, query: string) {
  if (!query.trim()) return true
  const fields = [drug.code, drug.name, drug.mnemonicCode, drug.spec, drug.manufacturer,
    drug.drugType, drug.drugDosage, drug.unit].map(value => fold(value ?? ''))
  return query.trim().split(/\s+/).every(term => {
    const key = fold(term)
    return fields.some(field => field.includes(key))
  })
}
