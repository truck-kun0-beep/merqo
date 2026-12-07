import type { FaqItem, GlossaryTerm, HelpTopic } from './types'

export interface HighlightSegment {
  text: string
  match: boolean
}

export interface TopicSearchResult {
  topic: HelpTopic
  score: number
  titleHighlight: HighlightSegment[]
  snippet: HighlightSegment[]
}

export interface GlossarySearchResult {
  entry: GlossaryTerm
  score: number
}

export interface FaqSearchResult {
  entry: FaqItem
  score: number
}

export interface HelpSearchResponse {
  query: string
  tokens: string[]
  topics: TopicSearchResult[]
  glossary: GlossarySearchResult[]
  faq: FaqSearchResult[]
}

/**
 * Bidirectional synonym expansion groups for everyday shopkeeper & Merqo terms.
 */
const SYNONYM_GROUPS: readonly (readonly string[])[] = [
  ['return', 'returns', 'refund', 'refunds', 'exchange', 'back'],
  ['trxid', 'reference', 'bkash', 'nagad', 'rocket', 'txid', 'transaction', 'approval'],
  ['barcode', 'scan', 'scanner', 'scanning', 'sku', 'gtin', 'upc'],
  ['cost', 'costs', 'expense', 'expenses', 'cogs', 'purchase', 'overhead'],
  ['profit', 'margin', 'pnl', 'earnings', 'net', 'gross'],
  ['cod', 'courier', 'pathao', 'steadfast', 'parcel', 'delivery', 'settlement'],
  ['till', 'drawer', 'register', 'cash', 'session', 'counter', 'pos'],
  ['pin', 'override', 'approve', 'approval', 'manager'],
  ['csv', 'import', 'upload', 'bulk', 'spreadsheet', 'excel'],
  ['branch', 'store', 'shop', 'warehouse', 'desk', 'location'],
  ['staff', 'employee', 'cashier', 'user', 'role', 'template', 'permission', 'access'],
  ['audit', 'append', 'history', 'backup', 'export', 'immutable'],
  ['stock', 'inventory', 'onhand', 'reserved', 'available', 'inspection', 'shortage'],
  ['transfer', 'dispatch', 'restock', 'move'],
  ['supplier', 'vendor', 'po', 'challan', 'invoice', 'payable', 'payables', 'advance'],
  ['error', 'failed', 'blocked', 'refused', '403', '404', '409', '422'],
  ['login', 'signin', 'password', 'locked', 'session', 'waking'],
]

const SYNONYM_LOOKUP = new Map<string, string[]>()
for (const group of SYNONYM_GROUPS) {
  for (const word of group) {
    SYNONYM_LOOKUP.set(word, group.filter((other) => other !== word))
  }
}

export function tokenizeQuery(raw: string): string[] {
  return raw
    .toLowerCase()
    .replace(/[^\p{L}\p{N}]+/gu, ' ')
    .trim()
    .split(/\s+/)
    .filter(Boolean)
}

function damerauLevenshteinWithinOne(a: string, b: string): boolean {
  if (a === b) return true
  const la = a.length
  const lb = b.length
  if (Math.abs(la - lb) > 1) return false

  if (la === lb) {
    let diff = -1
    for (let i = 0; i < la; i++) {
      if (a[i] !== b[i]) {
        if (diff === -1) {
          diff = i
        } else {
          // Check adjacent transposition
          if (i === diff + 1 && a[diff] === b[i] && a[i] === b[diff]) {
            const restSame = a.slice(i + 1) === b.slice(i + 1)
            return restSame
          }
          return false
        }
      }
    }
    return diff !== -1
  }

  // Length differs by 1 (insertion / deletion)
  const shorter = la < lb ? a : b
  const longer = la < lb ? b : a
  let i = 0
  let j = 0
  let skipped = false
  while (i < shorter.length && j < longer.length) {
    if (shorter[i] !== longer[j]) {
      if (skipped) return false
      skipped = true
      j++
    } else {
      i++
      j++
    }
  }
  return true
}

function tokenMatchStrength(queryToken: string, fieldTokens: string[]): number {
  let best = 0
  const synonyms = SYNONYM_LOOKUP.get(queryToken) ?? []

  for (const ft of fieldTokens) {
    if (ft === queryToken) {
      return 1
    }
    if (queryToken.length >= 3 && ft.startsWith(queryToken)) {
      best = Math.max(best, 0.85)
      continue
    }
    if (
      queryToken.length >= 5 &&
      Math.abs(ft.length - queryToken.length) <= 1 &&
      damerauLevenshteinWithinOne(queryToken, ft)
    ) {
      best = Math.max(best, 0.72)
    }
  }

  if (best < 0.7 && synonyms.length > 0) {
    for (const syn of synonyms) {
      for (const ft of fieldTokens) {
        if (ft === syn || (syn.length >= 4 && ft.startsWith(syn))) {
          best = Math.max(best, 0.65)
        }
      }
    }
  }

  return best
}

export function highlightMatches(text: string, tokens: string[]): HighlightSegment[] {
  if (!text || tokens.length === 0) {
    return [{ text, match: false }]
  }

  const expanded = new Set<string>(tokens)
  for (const t of tokens) {
    for (const s of SYNONYM_LOOKUP.get(t) ?? []) {
      expanded.add(s)
    }
  }

  const escaped = Array.from(expanded)
    .filter((w) => w.length >= 2)
    .sort((a, b) => b.length - a.length)
    .map((w) => w.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'))

  if (escaped.length === 0) {
    return [{ text, match: false }]
  }

  const regex = new RegExp(`(${escaped.join('|')})`, 'gi')
  const parts = text.split(regex)
  const lowerSet = new Set(Array.from(expanded).map((w) => w.toLowerCase()))

  return parts
    .filter((p) => p.length > 0)
    .map((part) => ({
      text: part,
      match:
        lowerSet.has(part.toLowerCase()) ||
        tokens.some((t) => t.length >= 3 && part.toLowerCase().startsWith(t)),
    }))
}

function buildSnippet(topic: HelpTopic, tokens: string[]): HighlightSegment[] {
  const candidates = [
    topic.summary,
    topic.why,
    ...topic.steps,
    ...topic.goodToKnow,
    ...topic.gotchas.map((g) => `${g.mistake} ${g.fix}`),
  ]

  let bestText = topic.summary
  let bestHits = -1

  for (const candidate of candidates) {
    const candidateTokens = tokenizeQuery(candidate)
    const hits = tokens.filter((qt) => tokenMatchStrength(qt, candidateTokens) > 0).length
    if (hits > bestHits) {
      bestHits = hits
      bestText = candidate
    }
  }

  const clipped = bestText.length > 150 ? `${bestText.slice(0, 147).trimEnd()}...` : bestText
  return highlightMatches(clipped, tokens)
}

interface IndexedTopic {
  topic: HelpTopic
  order: number
  titleTokens: string[]
  keywordTokens: string[]
  summaryTokens: string[]
  stepsTokens: string[]
  bodyTokens: string[]
  allTokens: string[]
}

export class HelpSearchIndex {
  private readonly indexedTopics: IndexedTopic[]
  private readonly glossary: Array<{ entry: GlossaryTerm; termTokens: string[]; allTokens: string[] }>
  private readonly faq: Array<{ entry: FaqItem; questionTokens: string[]; allTokens: string[] }>

  constructor(
    topics: readonly HelpTopic[],
    glossary: readonly GlossaryTerm[],
    faq: readonly FaqItem[],
  ) {
    const linkedGlossaryByTopic = new Map<string, string[]>()
    for (const g of glossary) {
      const list = linkedGlossaryByTopic.get(g.topicId) ?? []
      list.push(`${g.term} ${g.meaning}`)
      linkedGlossaryByTopic.set(g.topicId, list)
    }

    const linkedFaqByTopic = new Map<string, string[]>()
    for (const f of faq) {
      const list = linkedFaqByTopic.get(f.topicId) ?? []
      list.push(`${f.question} ${f.answer}`)
      linkedFaqByTopic.set(f.topicId, list)
    }

    this.indexedTopics = topics.map((topic, order) => {
      const titleTokens = tokenizeQuery(topic.title)
      const keywordTokens = tokenizeQuery([...topic.keywords, ...topic.synonyms].join(' '))
      const summaryTokens = tokenizeQuery(topic.summary)
      const stepsTokens = tokenizeQuery(
        [
          ...topic.steps,
          ...topic.gotchas.flatMap((g) => [g.mistake, g.screenSays, g.fix, g.errorCode ?? '']),
        ].join(' '),
      )
      const extraText = [
        topic.why,
        ...topic.who,
        ...topic.goodToKnow,
        ...(topic.body ?? []),
        ...(linkedGlossaryByTopic.get(topic.id) ?? []),
        ...(linkedFaqByTopic.get(topic.id) ?? []),
      ].join(' ')
      const bodyTokens = tokenizeQuery(extraText)
      const allTokens = [
        ...titleTokens,
        ...keywordTokens,
        ...summaryTokens,
        ...stepsTokens,
        ...bodyTokens,
      ]
      return {
        topic,
        order,
        titleTokens,
        keywordTokens,
        summaryTokens,
        stepsTokens,
        bodyTokens,
        allTokens,
      }
    })

    this.glossary = glossary.map((entry) => {
      const termTokens = tokenizeQuery(entry.term)
      const allTokens = [...termTokens, ...tokenizeQuery(entry.meaning)]
      return { entry, termTokens, allTokens }
    })

    this.faq = faq.map((entry) => {
      const questionTokens = tokenizeQuery(entry.question)
      const allTokens = [...questionTokens, ...tokenizeQuery(entry.answer)]
      return { entry, questionTokens, allTokens }
    })
  }

  search(rawQuery: string): HelpSearchResponse {
    const tokens = tokenizeQuery(rawQuery)
    if (tokens.length === 0) {
      return { query: rawQuery, tokens: [], topics: [], glossary: [], faq: [] }
    }

    const topicHits: TopicSearchResult[] = []

    for (const item of this.indexedTopics) {
      let matchesAll = true
      let score = 0

      for (const qt of tokens) {
        const titleStr = tokenMatchStrength(qt, item.titleTokens)
        const kwStr = tokenMatchStrength(qt, item.keywordTokens)
        const sumStr = tokenMatchStrength(qt, item.summaryTokens)
        const stepStr = tokenMatchStrength(qt, item.stepsTokens)
        const bodyStr = tokenMatchStrength(qt, item.bodyTokens)

        const bestTokenScore =
          titleStr * 12 + kwStr * 8 + sumStr * 6 + stepStr * 4 + bodyStr * 2

        if (bestTokenScore <= 0) {
          matchesAll = false
          break
        }
        score += bestTokenScore
      }

      if (matchesAll) {
        // Phrase bonus if exact normalized query appears inside title
        const normQuery = tokens.join(' ')
        if (item.topic.title.toLowerCase().includes(normQuery)) {
          score += 15
        }
        topicHits.push({
          topic: item.topic,
          score,
          titleHighlight: highlightMatches(item.topic.title, tokens),
          snippet: buildSnippet(item.topic, tokens),
        })
      }
    }

    topicHits.sort((a, b) => {
      if (b.score !== a.score) return b.score - a.score
      return a.topic.title.localeCompare(b.topic.title)
    })

    const glossaryHits: GlossarySearchResult[] = []
    for (const g of this.glossary) {
      let score = 0
      let matchesAll = true
      for (const qt of tokens) {
        const s =
          tokenMatchStrength(qt, g.termTokens) * 10 +
          tokenMatchStrength(qt, g.allTokens) * 3
        if (s <= 0) {
          matchesAll = false
          break
        }
        score += s
      }
      if (matchesAll) glossaryHits.push({ entry: g.entry, score })
    }
    glossaryHits.sort((a, b) => b.score - a.score)

    const faqHits: FaqSearchResult[] = []
    for (const f of this.faq) {
      let score = 0
      let matchesAll = true
      for (const qt of tokens) {
        const s =
          tokenMatchStrength(qt, f.questionTokens) * 9 +
          tokenMatchStrength(qt, f.allTokens) * 3
        if (s <= 0) {
          matchesAll = false
          break
        }
        score += s
      }
      if (matchesAll) faqHits.push({ entry: f.entry, score })
    }
    faqHits.sort((a, b) => b.score - a.score)

    return {
      query: rawQuery,
      tokens,
      topics: topicHits,
      glossary: glossaryHits,
      faq: faqHits,
    }
  }
}
