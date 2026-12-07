import { KNOWN_PERMISSION_CODES } from './permissions'

export type HelpAreaId =
  | 'start-here'
  | 'catalog-stock'
  | 'selling'
  | 'online-orders'
  | 'suppliers-money'
  | 'people-settings'

export type HelpDiagramId =
  | 'stock-movement'
  | 'online-order-life'
  | 'sales-profit-cash'
  | 'who-sees-what'
  | 'payment-flow'

export interface HelpArea {
  id: HelpAreaId
  title: string
  description: string
}

export interface HelpGotcha {
  mistake: string
  screenSays: string
  fix: string
  errorCode?: string
}

export interface HelpTopic {
  id: string
  area: HelpAreaId
  title: string
  /** Friendly one-line description (< 160 chars). */
  summary: string
  /** Why this feature exists (1 to 3 sentences). */
  why: string
  /** Roles in plain English that typically use this screen/workflow. */
  who: string[]
  /** Action-first ordered steps (each starting with a verb). */
  steps: string[]
  /** Short bullets of rules & tips. */
  goodToKnow: string[]
  /** Common mistakes linked to real error messages. */
  gotchas: HelpGotcha[]
  /** Permission codes (at least one lets a non-owner open the screen; 'OWNER' = owner only; empty = all signed-in users). */
  permissions: string[]
  /** Target application route (must exist in App.tsx). */
  route: string
  /** Other topic ids shown under "Related topics". */
  related: string[]
  /** Words people might search. */
  keywords: string[]
  /** Alternate terms / abbreviations / Bengali-retail terms people might type. */
  synonyms: string[]
  /** Built-in SVG diagram id. */
  diagram?: HelpDiagramId
  /** Optional extra paragraphs collapsed behind "Show more". */
  body?: string[]
  /** Optional sidebar URLs covered by this topic (used by completeness tests). */
  sidebarRoutes?: string[]
}

export interface GlossaryTerm {
  term: string
  meaning: string
  topicId: string
}

export interface FaqItem {
  id: string
  question: string
  answer: string
  topicId: string
  popular?: boolean
}

export interface TourStep {
  title: string
  description: string
  route: string
  screenLabel: string
}

export interface HelpTour {
  id: string
  title: string
  goal: string
  steps: TourStep[]
}

export interface RoleGuide {
  id: string
  role: string
  summary: string
  topicIds: string[]
}

export interface ErrorCodeEntry {
  code: string
  message: string
  meaning: string
  fix: string
  topicId: string
}

const VALID_DIAGRAM_IDS = new Set<HelpDiagramId>([
  'stock-movement',
  'online-order-life',
  'sales-profit-cash',
  'who-sees-what',
  'payment-flow',
])

export function countTopicVisibleWords(topic: HelpTopic): number {
  const parts = [
    topic.title,
    topic.summary,
    topic.why,
    ...topic.who,
    ...topic.steps,
    ...topic.goodToKnow,
    ...topic.gotchas.flatMap((g) => [g.mistake, g.screenSays, g.fix]),
  ]
  return parts
    .join(' ')
    .trim()
    .split(/\s+/)
    .filter(Boolean).length
}

/**
 * Validates the entire help catalog at build/test time so broken links, invalid routes,
 * unknown permission codes, duplicate ids, or oversized topics fail fast.
 */
export function validateHelpCatalog(input: {
  areas: readonly HelpArea[]
  topics: readonly HelpTopic[]
  glossary: readonly GlossaryTerm[]
  faq: readonly FaqItem[]
  tours: readonly HelpTour[]
  roles: readonly RoleGuide[]
  errorCodes: readonly ErrorCodeEntry[]
  validAppRoutes: readonly string[]
}): string[] {
  const errors: string[] = []
  const areaIds = new Set(input.areas.map((a) => a.id))
  const topicIds = new Set<string>()
  const appRoutes = new Set(input.validAppRoutes)

  function matchesValidRoute(target: string): boolean {
    const clean = target.split('?')[0]
    return appRoutes.has(clean) || appRoutes.has(target)
  }

  for (const topic of input.topics) {
    if (topicIds.has(topic.id)) {
      errors.push(`Duplicate topic id: ${topic.id}`)
    }
    topicIds.add(topic.id)

    if (!areaIds.has(topic.area)) {
      errors.push(`Topic ${topic.id} references unknown area: ${topic.area}`)
    }
    if (!topic.summary.trim()) {
      errors.push(`Topic ${topic.id} has empty summary`)
    } else if (topic.summary.length >= 160) {
      errors.push(`Topic ${topic.id} summary >= 160 chars (${topic.summary.length})`)
    }
    if (!topic.why.trim()) {
      errors.push(`Topic ${topic.id} has empty why`)
    }
    if (topic.steps.length === 0 || topic.steps.some((s) => !s.trim())) {
      errors.push(`Topic ${topic.id} has empty steps`)
    }
    if (!matchesValidRoute(topic.route)) {
      errors.push(`Topic ${topic.id} route does not match App.tsx: ${topic.route}`)
    }
    for (const perm of topic.permissions) {
      if (perm !== 'OWNER' && !KNOWN_PERMISSION_CODES.has(perm)) {
        errors.push(`Topic ${topic.id} references unknown permission code: ${perm}`)
      }
    }
    if (topic.diagram && !VALID_DIAGRAM_IDS.has(topic.diagram)) {
      errors.push(`Topic ${topic.id} references unknown diagram: ${topic.diagram}`)
    }
    const words = countTopicVisibleWords(topic)
    if (words >= 300) {
      errors.push(`Topic ${topic.id} visible word count >= 300 (${words})`)
    }
  }

  for (const topic of input.topics) {
    for (const rel of topic.related) {
      if (!topicIds.has(rel)) {
        errors.push(`Topic ${topic.id} references unknown related topic: ${rel}`)
      }
    }
  }

  const glossaryNames = new Set<string>()
  for (const term of input.glossary) {
    const key = term.term.toLowerCase()
    if (glossaryNames.has(key)) {
      errors.push(`Duplicate glossary term: ${term.term}`)
    }
    glossaryNames.add(key)
    if (!topicIds.has(term.topicId)) {
      errors.push(`Glossary term "${term.term}" references unknown topic: ${term.topicId}`)
    }
  }

  const faqIds = new Set<string>()
  for (const item of input.faq) {
    if (faqIds.has(item.id)) {
      errors.push(`Duplicate FAQ id: ${item.id}`)
    }
    faqIds.add(item.id)
    if (!topicIds.has(item.topicId)) {
      errors.push(`FAQ ${item.id} references unknown topic: ${item.topicId}`)
    }
  }

  const tourIds = new Set<string>()
  for (const tour of input.tours) {
    if (tourIds.has(tour.id)) {
      errors.push(`Duplicate tour id: ${tour.id}`)
    }
    tourIds.add(tour.id)
    for (const step of tour.steps) {
      if (!matchesValidRoute(step.route)) {
        errors.push(`Tour ${tour.id} step route invalid: ${step.route}`)
      }
    }
  }

  for (const role of input.roles) {
    for (const tid of role.topicIds) {
      if (!topicIds.has(tid)) {
        errors.push(`Role guide ${role.id} references unknown topic: ${tid}`)
      }
    }
  }

  for (const ec of input.errorCodes) {
    if (!topicIds.has(ec.topicId)) {
      errors.push(`Error code ${ec.code} references unknown topic: ${ec.topicId}`)
    }
  }

  return errors
}
