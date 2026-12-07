import { useContext, useEffect, useMemo, useRef, useState, type KeyboardEvent } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { AreaIcon } from '../../components/help/HelpDiagrams'
import {
  ALL_HELP_TOPICS,
  canUserUseTopic,
  FAQ_ITEMS,
  formatNeedsPermission,
  getHelpSearchIndex,
  getHelpTopic,
  GLOSSARY_TERMS,
  HELP_AREAS,
  HELP_TOURS,
  ROLE_GUIDES,
  topicsInArea,
  type HighlightSegment,
} from '../../help'
import { SessionContext } from '../../session/sessionContext'

const SUGGESTED_CHIPS = ['POS', 'Returns', 'TrxID', 'Transfer', 'Shipping', 'Monthly costs', 'Error codes']

function HighlightText({ segments }: { segments: HighlightSegment[] }) {
  return (
    <>
      {segments.map((seg, i) =>
        seg.match ? (
          <mark key={i} className="rounded bg-amber-200/80 px-0.5 text-slate-950">
            {seg.text}
          </mark>
        ) : (
          <span key={i}>{seg.text}</span>
        ),
      )}
    </>
  )
}

export default function HelpHomePage() {
  const sessionCtx = useContext(SessionContext)
  const user = sessionCtx?.user
  const signedIn = Boolean(user && !user.mustChangePassword)
  const navigate = useNavigate()

  const searchInputRef = useRef<HTMLInputElement>(null)
  const [query, setQuery] = useState('')
  const [activeIndex, setActiveIndex] = useState(0)
  const [onlyMyAccess, setOnlyMyAccess] = useState(false)
  const [selectedRoleId, setSelectedRoleId] = useState<string>('owner')

  const searchIndex = useMemo(() => getHelpSearchIndex(), [])
  const hasQuery = query.trim().length > 0

  const searchResult = useMemo(() => searchIndex.search(query), [searchIndex, query])

  const filteredSearchTopics = useMemo(() => {
    if (!signedIn || !onlyMyAccess) return searchResult.topics
    return searchResult.topics.filter((hit) => canUserUseTopic(user, hit.topic.permissions))
  }, [searchResult.topics, signedIn, onlyMyAccess, user])

  const visibleTopicCountByArea = useMemo(() => {
    const out = new Map<string, ReturnType<typeof topicsInArea>>()
    for (const area of HELP_AREAS) {
      const list = topicsInArea(area.id).filter(
        (t) => !signedIn || !onlyMyAccess || canUserUseTopic(user, t.permissions),
      )
      out.set(area.id, list)
    }
    return out
  }, [signedIn, onlyMyAccess, user])

  const selectedRole = useMemo(
    () => ROLE_GUIDES.find((r) => r.id === selectedRoleId) ?? ROLE_GUIDES[0],
    [selectedRoleId],
  )
  const popularQuestions = useMemo(() => FAQ_ITEMS.filter((f) => f.popular), [])

  // Keyboard shortcut "/" anywhere outside inputs jumps to search
  useEffect(() => {
    function onKeyDown(event: globalThis.KeyboardEvent) {
      if (event.key !== '/' || event.ctrlKey || event.metaKey || event.altKey) return
      const target = event.target as HTMLElement | null
      const tag = target?.tagName
      if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return
      event.preventDefault()
      searchInputRef.current?.focus()
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [])

  function handleSearchKeyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (event.key === 'Escape') {
      event.preventDefault()
      setQuery('')
      setActiveIndex(0)
      return
    }
    if (!hasQuery || filteredSearchTopics.length === 0) return

    if (event.key === 'ArrowDown') {
      event.preventDefault()
      setActiveIndex((prev) => (prev + 1) % filteredSearchTopics.length)
    } else if (event.key === 'ArrowUp') {
      event.preventDefault()
      setActiveIndex((prev) => (prev - 1 + filteredSearchTopics.length) % filteredSearchTopics.length)
    } else if (event.key === 'Enter') {
      event.preventDefault()
      const chosen = filteredSearchTopics[activeIndex] ?? filteredSearchTopics[0]
      if (chosen) {
        navigate(`/about/${chosen.topic.id}`)
      }
    }
  }

  return (
    <div className="space-y-8">
      {/* Search hero */}
      <section
        aria-labelledby="help-hero-heading"
        className="rounded-2xl border border-merqo-200 bg-white p-5 shadow-xs sm:p-6"
      >
        <div className="max-w-3xl space-y-2">
          <h1 id="help-hero-heading" className="text-2xl font-semibold tracking-tight text-slate-900">
            Merqo Help Center
          </h1>
          <p className="text-sm text-slate-600">
            Plain-English guides for counter checkout, online orders, stock transfers, suppliers,
            costs, and troubleshooting ({ALL_HELP_TOPICS.length} topics).
          </p>
        </div>

        <div className="mt-4 flex flex-col gap-3 sm:flex-row sm:items-center">
          <div className="relative flex-1">
            <label htmlFor="help-search-input" className="sr-only">
              Search help topics, glossary, and error codes
            </label>
            <input
              ref={searchInputRef}
              id="help-search-input"
              type="search"
              autoFocus
              value={query}
              onChange={(e) => {
                setQuery(e.target.value)
                setActiveIndex(0)
              }}
              onKeyDown={handleSearchKeyDown}
              placeholder="Search anything (e.g. return, TrxID, barcode, courier, rent, profit)..."
              className="min-h-11 w-full rounded-xl border border-slate-300 bg-slate-50 px-4 py-2.5 text-sm text-slate-900 placeholder:text-slate-400 focus:border-merqo-600 focus:bg-white focus:outline-none focus:ring-2 focus:ring-merqo-500"
            />
          </div>

          {signedIn ? (
            <label className="inline-flex cursor-pointer items-center gap-2 rounded-xl border border-slate-200 bg-slate-50 px-3.5 py-2.5 text-xs font-medium text-slate-700 hover:bg-slate-100">
              <input
                type="checkbox"
                checked={onlyMyAccess}
                onChange={(e) => setOnlyMyAccess(e.target.checked)}
                className="h-4 w-4 rounded border-slate-300 text-merqo-700 focus:ring-merqo-500"
              />
              Only things I can do
            </label>
          ) : null}
        </div>

        <div className="mt-2 flex flex-wrap items-center gap-2 text-xs text-slate-500">
          <span>Try:</span>
          {SUGGESTED_CHIPS.map((chip) => (
            <button
              key={chip}
              type="button"
              onClick={() => {
                setQuery(chip)
                setActiveIndex(0)
                searchInputRef.current?.focus()
              }}
              className="rounded-full border border-slate-200 bg-slate-50 px-2.5 py-0.5 font-medium text-slate-700 hover:border-merqo-300 hover:text-merqo-800"
            >
              {chip}
            </button>
          ))}
        </div>

        <div aria-live="polite" className="sr-only">
          {hasQuery
            ? filteredSearchTopics.length === 0
              ? `No matching help topics for ${query}`
              : `${filteredSearchTopics.length} matching help topics found`
            : ''}
        </div>

        {hasQuery ? (
          <div className="mt-5 space-y-4 border-t border-slate-100 pt-4">
            {filteredSearchTopics.length === 0 &&
            searchResult.glossary.length === 0 &&
            searchResult.faq.length === 0 ? (
              <div className="rounded-xl border border-amber-200 bg-amber-50 p-4 text-sm text-amber-950">
                <p className="font-semibold">No help topics matched &ldquo;{query}&rdquo;.</p>
                <p className="mt-1 text-xs">
                  Try a simpler keyword like <code className="font-mono">return</code>,{' '}
                  <code className="font-mono">TrxID</code>,{' '}
                  <code className="font-mono">barcode</code>,{' '}
                  <code className="font-mono">transfer</code>, or browse the areas below.
                </p>
              </div>
            ) : (
              <>
                {filteredSearchTopics.length > 0 ? (
                  <div className="space-y-2">
                    <h2 className="text-xs font-semibold tracking-wider text-slate-500 uppercase">
                      Topics ({filteredSearchTopics.length})
                    </h2>
                    <ul className="divide-y divide-slate-100 rounded-xl border border-slate-200 bg-white">
                      {filteredSearchTopics.map((hit, idx) => {
                        const permitted =
                          !signedIn || canUserUseTopic(user, hit.topic.permissions)
                        return (
                          <li key={hit.topic.id}>
                            <Link
                              to={`/about/${hit.topic.id}`}
                              className={[
                                'block px-4 py-3 transition-colors hover:bg-slate-50',
                                idx === activeIndex ? 'bg-merqo-50/70' : '',
                              ].join(' ')}
                            >
                              <div className="flex flex-wrap items-center justify-between gap-2">
                                <p className="text-sm font-semibold text-merqo-800">
                                  <HighlightText segments={hit.titleHighlight} />
                                </p>
                                {!permitted ? (
                                  <span className="rounded-full bg-amber-50 px-2 py-0.5 text-[11px] font-medium text-amber-900">
                                    {formatNeedsPermission(hit.topic.permissions)}
                                  </span>
                                ) : null}
                              </div>
                              <p className="mt-1 text-xs text-slate-600">
                                <HighlightText segments={hit.snippet} />
                              </p>
                            </Link>
                          </li>
                        )
                      })}
                    </ul>
                  </div>
                ) : null}

                {searchResult.glossary.length > 0 ? (
                  <div className="space-y-2">
                    <h2 className="text-xs font-semibold tracking-wider text-slate-500 uppercase">
                      Glossary matches ({searchResult.glossary.length})
                    </h2>
                    <div className="grid gap-2 sm:grid-cols-2">
                      {searchResult.glossary.slice(0, 4).map((g) => (
                        <Link
                          key={g.entry.term}
                          to={`/about/${g.entry.topicId}`}
                          className="rounded-lg border border-slate-200 bg-slate-50 p-3 text-xs hover:border-merqo-300"
                        >
                          <p className="font-semibold text-slate-900">{g.entry.term}</p>
                          <p className="mt-0.5 text-slate-600">{g.entry.meaning}</p>
                        </Link>
                      ))}
                    </div>
                  </div>
                ) : null}
              </>
            )}
          </div>
        ) : null}
      </section>

      {/* Role Start Here Paths */}
      <section aria-labelledby="role-paths-heading" className="space-y-3">
        <div className="flex flex-wrap items-baseline justify-between gap-2">
          <h2 id="role-paths-heading" className="text-base font-semibold text-slate-900">
            I am a...
          </h2>
          <p className="text-xs text-slate-500">Pick your role for a quick start path</p>
        </div>

        <div className="flex flex-wrap gap-2">
          {ROLE_GUIDES.map((guide) => {
            const selected = guide.id === selectedRole.id
            return (
              <button
                key={guide.id}
                type="button"
                aria-pressed={selected}
                onClick={() => setSelectedRoleId(guide.id)}
                className={[
                  'min-h-9 rounded-full px-3.5 py-1.5 text-xs font-semibold transition-colors',
                  'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-merqo-500',
                  selected
                    ? 'bg-merqo-700 text-white'
                    : 'border border-slate-300 bg-white text-slate-700 hover:bg-slate-50',
                ].join(' ')}
              >
                {guide.role}
              </button>
            )
          })}
        </div>

        <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs space-y-3">
          <div>
            <h3 className="text-sm font-semibold text-slate-900">
              Start here for {selectedRole.role}
            </h3>
            <p className="text-xs text-slate-600">{selectedRole.summary}</p>
          </div>
          <ol className="grid gap-2 sm:grid-cols-2 lg:grid-cols-3">
            {selectedRole.topicIds.map((topicId, idx) => {
              const t = getHelpTopic(topicId)
              if (!t) return null
              return (
                <li key={topicId}>
                  <Link
                    to={`/about/${t.id}`}
                    className="flex h-full flex-col rounded-lg border border-slate-200 bg-slate-50/70 p-3 hover:border-merqo-400 hover:bg-merqo-50/40"
                  >
                    <span className="text-[11px] font-semibold text-merqo-700 uppercase">
                      Step {idx + 1}
                    </span>
                    <span className="mt-0.5 text-sm font-semibold text-slate-900">{t.title}</span>
                    <span className="mt-1 text-xs text-slate-600">{t.summary}</span>
                  </Link>
                </li>
              )
            })}
          </ol>
        </div>
      </section>

      {/* Topic cards grouped by area */}
      <section aria-labelledby="all-areas-heading" className="space-y-6">
        <h2 id="all-areas-heading" className="text-base font-semibold text-slate-900">
          Browse topics by area
        </h2>
        <div className="space-y-6">
          {HELP_AREAS.map((area) => {
            const areaTopics = visibleTopicCountByArea.get(area.id) ?? []
            if (areaTopics.length === 0) return null
            return (
              <div
                key={area.id}
                className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-4"
              >
                <div className="flex items-start gap-3 border-b border-slate-100 pb-3">
                  <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-merqo-50 text-merqo-700">
                    <AreaIcon area={area.id} />
                  </div>
                  <div>
                    <h3 className="text-sm font-semibold text-slate-900">{area.title}</h3>
                    <p className="text-xs text-slate-600">{area.description}</p>
                  </div>
                </div>

                <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
                  {areaTopics.map((topic) => {
                    const permitted = !signedIn || canUserUseTopic(user, topic.permissions)
                    return (
                      <Link
                        key={topic.id}
                        to={`/about/${topic.id}`}
                        className="flex flex-col justify-between rounded-xl border border-slate-200 p-4 transition hover:border-merqo-400 hover:bg-slate-50/70 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-merqo-500"
                      >
                        <div>
                          <p className="text-sm font-semibold text-slate-900">{topic.title}</p>
                          <p className="mt-1 text-xs text-slate-600">{topic.summary}</p>
                        </div>
                        {!permitted ? (
                          <p className="mt-3 rounded bg-amber-50 px-2 py-1 text-[11px] font-medium text-amber-900">
                            {formatNeedsPermission(topic.permissions)}
                          </p>
                        ) : null}
                      </Link>
                    )
                  })}
                </div>
              </div>
            )
          })}
        </div>
      </section>

      {/* Popular questions & Guided tours & Glossary strip */}
      <div className="grid gap-6 lg:grid-cols-2">
        <section
          aria-labelledby="popular-faq-heading"
          className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-3"
        >
          <div className="flex items-center justify-between gap-2">
            <h2 id="popular-faq-heading" className="text-sm font-semibold text-slate-900">
              Popular questions
            </h2>
            <Link to="/about/faq" className="text-xs font-semibold text-merqo-700 hover:underline">
              All {FAQ_ITEMS.length} FAQs →
            </Link>
          </div>
          <ul className="divide-y divide-slate-100">
            {popularQuestions.map((faq) => (
              <li key={faq.id} className="py-2.5 first:pt-0 last:pb-0">
                <Link
                  to={`/about/${faq.topicId}`}
                  className="text-xs font-semibold text-merqo-800 hover:underline"
                >
                  {faq.question}
                </Link>
                <p className="mt-0.5 text-xs text-slate-600">{faq.answer}</p>
              </li>
            ))}
          </ul>
        </section>

        <section
          aria-labelledby="tours-glossary-heading"
          className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-4"
        >
          <div className="flex items-center justify-between gap-2">
            <h2 id="tours-glossary-heading" className="text-sm font-semibold text-slate-900">
              Guided tours &amp; Glossary
            </h2>
            <Link
              to="/about/tours"
              className="text-xs font-semibold text-merqo-700 hover:underline"
            >
              All {HELP_TOURS.length} tours →
            </Link>
          </div>
          <div className="grid gap-2 sm:grid-cols-2">
            {HELP_TOURS.slice(0, 4).map((tour) => (
              <Link
                key={tour.id}
                to="/about/tours"
                className="rounded-lg border border-slate-200 bg-slate-50 p-3 hover:border-merqo-300"
              >
                <p className="text-xs font-semibold text-slate-900">{tour.title}</p>
                <p className="mt-0.5 text-[11px] text-slate-600">{tour.steps.length} steps</p>
              </Link>
            ))}
          </div>
          <div className="flex flex-wrap items-center justify-between gap-2 border-t border-slate-100 pt-3">
            <Link
              to="/about/glossary"
              className="text-xs font-semibold text-merqo-700 hover:underline"
            >
              Open Glossary ({GLOSSARY_TERMS.length} retail &amp; finance terms) →
            </Link>
            <Link
              to="/about/print"
              className="text-xs font-semibold text-slate-600 hover:text-slate-900 hover:underline"
            >
              Printable full guide / PDF
            </Link>
          </div>
        </section>
      </div>
    </div>
  )
}
