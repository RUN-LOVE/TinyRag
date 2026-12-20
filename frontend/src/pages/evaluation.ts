export type Score = {
  hits: number
  total: number
  mrr: number
  covered: number
  required: number
  complete: number
}

export type Summary = {
  hybrid: Score
  vector: Score
  lexical: Score
  errors: number
  skipped: number
  refused: number
  refusalTotal: number
  matchedCitations: number
  citations: number
  answersWithEvidence: number
  answersChecked: number
  retrievalP95Ms: number
}

export type Hit = {
  chunkId: string
  document: string
  chunk: number
  location: string | null
  similarity: number | null
  bm25: number
  score: number
  evidence: number[]
}

type Ranking = { firstRank: number; covered: number; hits: Hit[] }
type Answer = { text: string; citations: number[]; refused: boolean; elapsedMs: number }
type Question = {
  id: string
  question: string
  answerable: boolean
  evidence: { document: string; quote: string }[]
  scene: string
}

export type Result = {
  input: Question
  status: 'PASS' | 'FAIL' | 'SKIP' | 'ERROR'
  note: string
  lexical: Ranking | null
  hybrid: Ranking | null
  vector: Ranking | null
  candidates: Hit[]
  answer: Answer | null
  retrievalMs: number
}

type Snapshot = {
  id: string
  name: string
  kind: string
  sha256: string
  chunks: number
  indexedAt: string | null
  dimensions: number
}

type Model = { embedding: string; chat: string | null }
export type Report = {
  id: string
  status: 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'PARTIAL' | 'FAILED'
  config: Model & {
    name: string
    workspace: string
    dataset: string
    answers: boolean
    fingerprint: string
    recallLimit: number
    vectorWeight: number
    minSimilarity: number
    topK: number
    questionCount: number
    documents: Snapshot[]
  }
  createdAt: string
  finishedAt: string | null
  error: string | null
  processed: number
  summary: Summary | null
  results: Result[]
  previous: Model & { id: string; finishedAt: string; summary: Summary } | null
}

export function downloadReport(run: Report) {
  const file = new Blob([JSON.stringify(run, null, 2)], { type: 'application/json' })
  const link = document.createElement('a')
  link.href = URL.createObjectURL(file)
  link.download = 'tinyrag-' + run.id + '.json'
  link.click()
  window.setTimeout(() => URL.revokeObjectURL(link.href), 1000)
}
