import { HELP_AREAS } from './areas'
import { FAQ_ITEMS, GLOSSARY_TERMS, HELP_TOURS, ROLE_GUIDES } from './referenceData'
import { VALID_APP_ROUTES } from './routeMap'
import { HelpSearchIndex } from './search'
import { CATALOG_STOCK_TOPICS } from './topicsCatalogStock'
import { ONLINE_ORDERS_TOPICS } from './topicsOnlineOrders'
import { ERROR_CODE_ENTRIES, PEOPLE_SETTINGS_TOPICS } from './topicsPeopleSettings'
import { SELLING_TOPICS } from './topicsSelling'
import { START_HERE_TOPICS } from './topicsStartHere'
import { SUPPLIERS_MONEY_TOPICS } from './topicsSuppliersMoney'
import { validateHelpCatalog, type HelpAreaId, type HelpTopic } from './types'

export { HELP_AREAS } from './areas'
export { FAQ_ITEMS, GLOSSARY_TERMS, HELP_TOURS, ROLE_GUIDES } from './referenceData'
export { ERROR_CODE_ENTRIES } from './topicsPeopleSettings'
export { resolveTopicIdForRoute, VALID_APP_ROUTES } from './routeMap'
export { canUserUseTopic, formatNeedsPermission, KNOWN_PERMISSION_CODES, permissionPlainName, PERMISSION_CATALOG } from './permissions'
export {
  HelpSearchIndex,
  highlightMatches,
  tokenizeQuery,
  type HighlightSegment,
} from './search'
export * from './types'

export const ALL_HELP_TOPICS: readonly HelpTopic[] = [
  ...START_HERE_TOPICS,
  ...CATALOG_STOCK_TOPICS,
  ...SELLING_TOPICS,
  ...ONLINE_ORDERS_TOPICS,
  ...SUPPLIERS_MONEY_TOPICS,
  ...PEOPLE_SETTINGS_TOPICS,
]

export const HELP_TOPIC_BY_ID: ReadonlyMap<string, HelpTopic> = new Map(
  ALL_HELP_TOPICS.map((t) => [t.id, t]),
)

export function topicsInArea(areaId: HelpAreaId): HelpTopic[] {
  return ALL_HELP_TOPICS.filter((t) => t.area === areaId)
}

export function getHelpTopic(topicId: string | undefined): HelpTopic | undefined {
  return topicId ? HELP_TOPIC_BY_ID.get(topicId) : undefined
}

let cachedSearchIndex: HelpSearchIndex | null = null

export function getHelpSearchIndex(): HelpSearchIndex {
  if (!cachedSearchIndex) {
    cachedSearchIndex = new HelpSearchIndex(ALL_HELP_TOPICS, GLOSSARY_TERMS, FAQ_ITEMS)
  }
  return cachedSearchIndex
}

export function runCatalogIntegrityCheck(): string[] {
  return validateHelpCatalog({
    areas: HELP_AREAS,
    topics: ALL_HELP_TOPICS,
    glossary: GLOSSARY_TERMS,
    faq: FAQ_ITEMS,
    tours: HELP_TOURS,
    roles: ROLE_GUIDES,
    errorCodes: ERROR_CODE_ENTRIES,
    validAppRoutes: VALID_APP_ROUTES,
  })
}

if (import.meta.env.DEV) {
  const integrityErrors = runCatalogIntegrityCheck()
  if (integrityErrors.length > 0) {
    throw new Error(`Help center catalog integrity errors:\n- ${integrityErrors.join('\n- ')}`)
  }
}
