export const assistantBase = '/admin/assistant/'
export interface Reference {
  title: string
  source: string
  revision: number
  section: number
  excerpt: string
}
export interface AssistantReply {
  feedbackTicket?: string | null
  mode: string
  answer: string
  references: Reference[]
  sources: string[]
}
export interface AssistantSettings {
  enabled: boolean
  model: string
  models: string[]
  revision: number
  topK: number
  hasKey: boolean
  keySource: 'STORED' | 'SERVER' | 'NONE'
  hasServerKey: boolean
  canStoreKey: boolean
  keyError: boolean
  transientStore: boolean
  updatedAt: string | null
}
export interface AssistantDocument {
  id: number
  revision: number
  title: string
  keywords: string
  body: string
  published: boolean
  allowModel: boolean
}
export interface Library {
  total: number
  published: number
  manuals: number
  guides: number
  page: number
  size: number
  documents: AssistantDocument[]
}
