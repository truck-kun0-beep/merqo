import { useContext, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { AreaIcon, HelpDiagram } from '../../components/help/HelpDiagrams'
import {
  canUserUseTopic,
  ERROR_CODE_ENTRIES,
  formatNeedsPermission,
  getHelpTopic,
  HELP_AREAS,
  topicsInArea,
} from '../../help'
import { SessionContext } from '../../session/sessionContext'

export default function HelpTopicPage() {
  const { topicId } = useParams<{ topicId: string }>()
  const sessionCtx = useContext(SessionContext)
  const user = sessionCtx?.user
  const signedIn = Boolean(user && !user.mustChangePassword)

  const [showMore, setShowMore] = useState(false)
  const [copied, setCopied] = useState(false)
  const [errorFilter, setErrorFilter] = useState('')

  const topic = getHelpTopic(topicId)
  if (!topic) {
    return (
      <div className="rounded-xl border border-slate-200 bg-white p-6 shadow-xs space-y-3">
        <h1 className="text-xl font-semibold text-slate-900">Help topic not found</h1>
        <p className="text-sm text-slate-600">
          That help section does not exist or moved. Browse all topics from Help home.
        </p>
        <Link
          to="/about"
          className="inline-flex min-h-9 items-center rounded-lg bg-merqo-700 px-3.5 py-1.5 text-xs font-semibold text-white hover:bg-merqo-800"
        >
          Back to Help home
        </Link>
      </div>
    )
  }

  const area = HELP_AREAS.find((a) => a.id === topic.area)
  const areaTopics = topicsInArea(topic.area)
  const currentIdx = areaTopics.findIndex((t) => t.id === topic.id)
  const prevTopic = currentIdx > 0 ? areaTopics[currentIdx - 1] : undefined
  const nextTopic =
    currentIdx >= 0 && currentIdx < areaTopics.length - 1 ? areaTopics[currentIdx + 1] : undefined

  const canOpenScreen = signedIn && canUserUseTopic(user, topic.permissions)
  const permissionReason =
    signedIn && !canOpenScreen ? formatNeedsPermission(topic.permissions) : ''

  async function handleCopyLink() {
    try {
      if (typeof navigator !== 'undefined' && navigator.clipboard?.writeText) {
        await navigator.clipboard.writeText(window.location.href)
      }
      setCopied(true)
      setTimeout(() => setCopied(false), 2000)
    } catch {
      setCopied(true)
    }
  }

  const filteredErrors = errorFilter.trim()
    ? ERROR_CODE_ENTRIES.filter((ec) => {
        const q = errorFilter.trim().toLowerCase()
        return (
          ec.code.toLowerCase().includes(q) ||
          ec.message.toLowerCase().includes(q) ||
          ec.meaning.toLowerCase().includes(q) ||
          ec.fix.toLowerCase().includes(q)
        )
      })
    : ERROR_CODE_ENTRIES

  return (
    <article className="space-y-6">
      {/* Header & actions */}
      <div className="rounded-2xl border border-slate-200 bg-white p-5 shadow-xs sm:p-6">
        <nav aria-label="Breadcrumb" className="mb-2 flex flex-wrap items-center gap-1.5 text-xs text-slate-500">
          <Link to="/about" className="font-medium text-merqo-700 hover:underline">
            Help center
          </Link>
          <span aria-hidden="true">/</span>
          <span>{area?.title ?? topic.area}</span>
          <span aria-hidden="true">/</span>
          <span className="text-slate-700">{topic.title}</span>
        </nav>

        <div className="flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between">
          <div className="flex items-start gap-3">
            <div className="mt-0.5 flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-merqo-50 text-merqo-700">
              <AreaIcon area={topic.area} />
            </div>
            <div>
              <h1 className="text-2xl font-semibold tracking-tight text-slate-900">
                {topic.title}
              </h1>
              <p className="mt-1 text-sm text-slate-700">{topic.summary}</p>
            </div>
          </div>

          <div className="flex shrink-0 flex-wrap items-center gap-2">
            {signedIn ? (
              canOpenScreen ? (
                <Link
                  to={topic.route}
                  className="inline-flex min-h-9 items-center rounded-lg bg-merqo-700 px-3.5 py-1.5 text-xs font-semibold text-white transition-colors hover:bg-merqo-800 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-merqo-500"
                >
                  Open this screen
                </Link>
              ) : (
                <button
                  type="button"
                  disabled
                  aria-describedby="topic-permission-reason"
                  className="inline-flex min-h-9 cursor-not-allowed items-center rounded-lg border border-slate-200 bg-slate-100 px-3.5 py-1.5 text-xs font-semibold text-slate-500"
                >
                  Open this screen
                </button>
              )
            ) : null}

            <button
              type="button"
              onClick={() => void handleCopyLink()}
              className="inline-flex min-h-9 items-center rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs font-semibold text-slate-700 hover:bg-slate-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-merqo-500"
            >
              {copied ? 'Link copied' : 'Copy link'}
            </button>
          </div>
        </div>

        {permissionReason ? (
          <p
            id="topic-permission-reason"
            className="mt-3 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs font-medium text-amber-950"
          >
            {permissionReason}
          </p>
        ) : null}
      </div>

      {/* Why + Who */}
      <div className="grid gap-4 md:grid-cols-3">
        <section
          aria-labelledby="why-heading"
          className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs md:col-span-2"
        >
          <h2 id="why-heading" className="text-sm font-semibold text-slate-900">
            Why this matters
          </h2>
          <p className="mt-1.5 text-sm leading-relaxed text-slate-700">{topic.why}</p>
        </section>

        <section
          aria-labelledby="who-heading"
          className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs"
        >
          <h2 id="who-heading" className="text-sm font-semibold text-slate-900">
            Who uses it
          </h2>
          <ul className="mt-2 flex flex-wrap gap-1.5">
            {topic.who.map((role) => (
              <li
                key={role}
                className="rounded-full bg-merqo-50 px-2.5 py-1 text-xs font-medium text-merqo-800"
              >
                {role}
              </li>
            ))}
          </ul>
        </section>
      </div>

      {/* Built-in SVG Diagram */}
      {topic.diagram ? <HelpDiagram diagramId={topic.diagram} /> : null}

      {/* Steps & Good to know */}
      <div className="grid gap-4 lg:grid-cols-2">
        <section
          aria-labelledby="steps-heading"
          className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs"
        >
          <h2 id="steps-heading" className="text-sm font-semibold text-slate-900">
            Step by step
          </h2>
          <ol className="mt-3 space-y-2.5 text-sm text-slate-700">
            {topic.steps.map((step, index) => (
              <li key={step} className="flex gap-3">
                <span className="flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-merqo-100 text-xs font-bold text-merqo-800">
                  {index + 1}
                </span>
                <span>{step}</span>
              </li>
            ))}
          </ol>
        </section>

        <section
          aria-labelledby="tips-heading"
          className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs"
        >
          <h2 id="tips-heading" className="text-sm font-semibold text-slate-900">
            Good to know
          </h2>
          <ul className="mt-3 list-disc space-y-2 pl-5 text-sm text-slate-700">
            {topic.goodToKnow.map((tip) => (
              <li key={tip}>{tip}</li>
            ))}
          </ul>
        </section>
      </div>

      {/* Gotchas */}
      {topic.gotchas.length > 0 ? (
        <section
          aria-labelledby="gotchas-heading"
          className="rounded-xl border border-amber-200 bg-amber-50/60 p-5 shadow-xs space-y-3"
        >
          <h2 id="gotchas-heading" className="text-sm font-semibold text-amber-950">
            Common mistakes &amp; screen messages
          </h2>
          <div className="grid gap-3 md:grid-cols-2">
            {topic.gotchas.map((g) => (
              <div key={g.mistake} className="rounded-lg border border-amber-200 bg-white p-3.5 text-xs space-y-1">
                <p className="font-semibold text-slate-900">{g.mistake}</p>
                <p className="text-rose-800">
                  <span className="font-medium">Screen says:</span> {g.screenSays}{' '}
                  {g.errorCode ? (
                    <code className="ml-1 rounded bg-rose-50 px-1 py-0.5 font-mono text-[11px]">
                      {g.errorCode}
                    </code>
                  ) : null}
                </p>
                <p className="text-emerald-900">
                  <span className="font-medium">How to fix:</span> {g.fix}
                </p>
              </div>
            ))}
          </div>
        </section>
      ) : null}

      {/* Special Error Codes Reference Table */}
      {topic.id === 'error-codes-reference' ? (
        <section
          aria-labelledby="error-table-heading"
          className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-3"
        >
          <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
            <h2 id="error-table-heading" className="text-sm font-semibold text-slate-900">
              All Merqo error codes ({filteredErrors.length})
            </h2>
            <input
              type="search"
              aria-label="Filter error codes"
              value={errorFilter}
              onChange={(e) => setErrorFilter(e.target.value)}
              placeholder="Filter by code, message, or fix..."
              className="min-h-9 w-full rounded-lg border border-slate-300 px-3 py-1.5 text-xs text-slate-900 sm:w-72"
            />
          </div>

          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-slate-200 text-xs">
              <thead className="bg-slate-50 font-semibold text-slate-600 uppercase">
                <tr>
                  <th className="px-3 py-2 text-left">Code</th>
                  <th className="px-3 py-2 text-left">Plain meaning</th>
                  <th className="px-3 py-2 text-left">What to do</th>
                  <th className="px-3 py-2 text-left">Guide</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {filteredErrors.map((ec) => (
                  <tr key={ec.code}>
                    <td className="px-3 py-2 align-top font-mono font-semibold text-slate-900">
                      {ec.code}
                      <span className="mt-0.5 block font-sans font-normal text-slate-500">
                        {ec.message}
                      </span>
                    </td>
                    <td className="px-3 py-2 align-top text-slate-700">{ec.meaning}</td>
                    <td className="px-3 py-2 align-top text-slate-800">{ec.fix}</td>
                    <td className="px-3 py-2 align-top">
                      <Link
                        to={`/about/${ec.topicId}`}
                        className="font-semibold text-merqo-700 hover:underline"
                      >
                        Read guide
                      </Link>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>
      ) : null}

      {/* Extra details collapsed under "Show more" */}
      {topic.body && topic.body.length > 0 ? (
        <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-2">
          <button
            type="button"
            aria-expanded={showMore}
            onClick={() => setShowMore((v) => !v)}
            className="text-xs font-semibold text-merqo-700 hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-merqo-500"
          >
            {showMore ? 'Show less' : 'Show more'}
          </button>
          {showMore ? (
            <div className="space-y-2 pt-1 text-sm text-slate-700">
              {topic.body.map((paragraph) => (
                <p key={paragraph}>{paragraph}</p>
              ))}
            </div>
          ) : null}
        </section>
      ) : null}

      {/* Related topics */}
      {topic.related.length > 0 ? (
        <section aria-labelledby="related-heading" className="space-y-2">
          <h2 id="related-heading" className="text-sm font-semibold text-slate-900">
            Related topics
          </h2>
          <div className="flex flex-wrap gap-2">
            {topic.related.map((relId) => {
              const rel = getHelpTopic(relId)
              if (!rel) return null
              return (
                <Link
                  key={relId}
                  to={`/about/${rel.id}`}
                  className="rounded-lg border border-slate-200 bg-white px-3 py-2 text-xs font-semibold text-merqo-800 shadow-xs hover:border-merqo-400"
                >
                  {rel.title}
                </Link>
              )
            })}
          </div>
        </section>
      ) : null}

      {/* Previous & Next within area */}
      <nav
        aria-label="Previous and next topic"
        className="flex flex-wrap items-center justify-between gap-3 border-t border-slate-200 pt-4 text-xs"
      >
        <div>
          {prevTopic ? (
            <Link
              to={`/about/${prevTopic.id}`}
              className="font-semibold text-merqo-700 hover:underline"
            >
              ← Previous: {prevTopic.title}
            </Link>
          ) : (
            <Link to="/about" className="font-semibold text-slate-600 hover:underline">
              ← Help home
            </Link>
          )}
        </div>
        <div>
          {nextTopic ? (
            <Link
              to={`/about/${nextTopic.id}`}
              className="font-semibold text-merqo-700 hover:underline"
            >
              Next: {nextTopic.title} →
            </Link>
          ) : null}
        </div>
      </nav>
    </article>
  )
}
