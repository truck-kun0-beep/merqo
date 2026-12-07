import { useState } from 'react'
import { Link } from 'react-router-dom'
import { HelpDiagram } from '../../components/help/HelpDiagrams'
import {
  ALL_HELP_TOPICS,
  ERROR_CODE_ENTRIES,
  FAQ_ITEMS,
  GLOSSARY_TERMS,
  HELP_AREAS,
  HELP_TOURS,
  topicsInArea,
} from '../../help'

export function HelpGlossaryPage() {
  const [filter, setFilter] = useState('')
  const items = filter.trim()
    ? GLOSSARY_TERMS.filter((g) => {
        const q = filter.trim().toLowerCase()
        return g.term.toLowerCase().includes(q) || g.meaning.toLowerCase().includes(q)
      })
    : GLOSSARY_TERMS

  return (
    <div className="space-y-5">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-slate-900">
            Merqo Glossary ({GLOSSARY_TERMS.length} terms)
          </h1>
          <p className="mt-1 text-sm text-slate-600">
            Everyday retail, stock, shipping, and finance words explained plainly.
          </p>
        </div>
        <div className="w-full sm:w-72">
          <label htmlFor="glossary-filter" className="sr-only">
            Filter glossary terms
          </label>
          <input
            id="glossary-filter"
            type="search"
            value={filter}
            onChange={(e) => setFilter(e.target.value)}
            placeholder="Filter terms..."
            className="min-h-10 w-full rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm text-slate-900"
          />
        </div>
      </div>

      <div className="grid gap-3 md:grid-cols-2">
        {items.map((item) => (
          <div
            key={item.term}
            className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs space-y-1.5"
          >
            <div className="flex items-start justify-between gap-2">
              <h2 className="text-sm font-semibold text-slate-900">{item.term}</h2>
              <Link
                to={`/about/${item.topicId}`}
                className="shrink-0 text-xs font-semibold text-merqo-700 hover:underline"
              >
                Guide →
              </Link>
            </div>
            <p className="text-xs leading-relaxed text-slate-600">{item.meaning}</p>
          </div>
        ))}
      </div>
    </div>
  )
}

export function HelpFaqPage() {
  const [filter, setFilter] = useState('')
  const items = filter.trim()
    ? FAQ_ITEMS.filter((f) => {
        const q = filter.trim().toLowerCase()
        return f.question.toLowerCase().includes(q) || f.answer.toLowerCase().includes(q)
      })
    : FAQ_ITEMS

  return (
    <div className="space-y-5">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-slate-900">
            Frequently Asked Questions ({FAQ_ITEMS.length})
          </h1>
          <p className="mt-1 text-sm text-slate-600">
            Quick answers to real day-to-day questions asked by shopkeepers and staff.
          </p>
        </div>
        <div className="w-full sm:w-72">
          <label htmlFor="faq-filter" className="sr-only">
            Search FAQ
          </label>
          <input
            id="faq-filter"
            type="search"
            value={filter}
            onChange={(e) => setFilter(e.target.value)}
            placeholder="Filter questions..."
            className="min-h-10 w-full rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm text-slate-900"
          />
        </div>
      </div>

      <div className="space-y-3">
        {items.map((item) => (
          <article
            key={item.id}
            className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs space-y-1.5"
          >
            <h2 className="text-sm font-semibold text-slate-900">{item.question}</h2>
            <p className="text-xs leading-relaxed text-slate-700">{item.answer}</p>
            <Link
              to={`/about/${item.topicId}`}
              className="inline-block pt-1 text-xs font-semibold text-merqo-700 hover:underline"
            >
              Read full guide →
            </Link>
          </article>
        ))}
      </div>
    </div>
  )
}

export function HelpToursPage() {
  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold tracking-tight text-slate-900">
          Guided Workflow Tours ({HELP_TOURS.length})
        </h1>
        <p className="mt-1 text-sm text-slate-600">
          Step-by-step checklists linking directly to the exact Merqo screens in order.
        </p>
      </div>

      <div className="space-y-5">
        {HELP_TOURS.map((tour) => (
          <section
            key={tour.id}
            aria-labelledby={`tour-${tour.id}`}
            className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-4"
          >
            <div>
              <h2 id={`tour-${tour.id}`} className="text-base font-semibold text-slate-900">
                {tour.title}
              </h2>
              <p className="mt-0.5 text-xs text-slate-600">{tour.goal}</p>
            </div>
            <ol className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
              {tour.steps.map((step) => (
                <li
                  key={step.title}
                  className="flex flex-col justify-between rounded-lg border border-slate-200 bg-slate-50/70 p-3.5"
                >
                  <div>
                    <p className="text-xs font-semibold text-slate-900">{step.title}</p>
                    <p className="mt-1 text-xs text-slate-600">{step.description}</p>
                  </div>
                  <Link
                    to={step.route}
                    className="mt-3 inline-block text-xs font-semibold text-merqo-700 hover:underline"
                  >
                    Open {step.screenLabel} →
                  </Link>
                </li>
              ))}
            </ol>
          </section>
        ))}
      </div>
    </div>
  )
}

export function HelpPrintPage() {
  return (
    <div className="space-y-8">
      <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs">
        <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
          <div>
            <h1 className="text-2xl font-semibold tracking-tight text-slate-900">
              Merqo Complete Operations Guide
            </h1>
            <p className="mt-1 text-sm text-slate-600">
              Every help topic, workflow diagram, glossary term, and error code ({ALL_HELP_TOPICS.length}{' '}
              topics). Use browser Print → Save as PDF for an offline manual.
            </p>
          </div>
          <button
            type="button"
            onClick={() => window.print()}
            className="help-no-print inline-flex min-h-10 shrink-0 items-center rounded-lg bg-merqo-700 px-4 py-2 text-xs font-semibold text-white hover:bg-merqo-800 print:hidden"
          >
            Print / Save as PDF
          </button>
        </div>
      </div>

      {/* Table of Contents */}
      <section aria-labelledby="toc-heading" className="rounded-xl border border-slate-200 bg-white p-5">
        <h2 id="toc-heading" className="text-base font-semibold text-slate-900">
          Table of contents
        </h2>
        <div className="mt-3 grid gap-4 md:grid-cols-2 lg:grid-cols-3">
          {HELP_AREAS.map((area) => (
            <div key={area.id}>
              <h3 className="text-xs font-semibold tracking-wide text-merqo-800 uppercase">
                {area.title}
              </h3>
              <ul className="mt-1.5 space-y-1 text-xs">
                {topicsInArea(area.id).map((t) => (
                  <li key={t.id}>
                    <a href={`#topic-${t.id}`} className="text-slate-700 hover:text-merqo-700 hover:underline">
                      {t.title}
                    </a>
                  </li>
                ))}
              </ul>
            </div>
          ))}
        </div>
      </section>

      {/* Every Topic in Order */}
      {HELP_AREAS.map((area) => (
        <section key={area.id} className="help-print-break space-y-4">
          <h2 className="border-b border-slate-300 pb-2 text-lg font-bold text-slate-900">
            {area.title}
          </h2>
          {topicsInArea(area.id).map((topic) => (
            <article
              key={topic.id}
              id={`topic-${topic.id}`}
              className="help-print-section rounded-xl border border-slate-200 bg-white p-5 space-y-3"
            >
              <h3 className="text-base font-semibold text-slate-900">{topic.title}</h3>
              <p className="text-sm font-medium text-slate-700">{topic.summary}</p>
              <p className="text-xs text-slate-600">
                <strong>Why:</strong> {topic.why}
              </p>
              {topic.diagram ? <HelpDiagram diagramId={topic.diagram} /> : null}
              <ol className="list-decimal space-y-1 pl-5 text-xs text-slate-800">
                {topic.steps.map((s) => (
                  <li key={s}>{s}</li>
                ))}
              </ol>
              {topic.goodToKnow.length > 0 ? (
                <ul className="list-disc space-y-1 pl-5 text-xs text-slate-600">
                  {topic.goodToKnow.map((tip) => (
                    <li key={tip}>{tip}</li>
                  ))}
                </ul>
              ) : null}
              {topic.body && topic.body.length > 0 ? (
                <div className="space-y-1 border-t border-slate-100 pt-2 text-xs text-slate-700">
                  {topic.body.map((p) => (
                    <p key={p}>{p}</p>
                  ))}
                </div>
              ) : null}
            </article>
          ))}
        </section>
      ))}

      {/* Print Glossary & Error codes */}
      <section id="print-glossary" className="help-print-break space-y-3">
        <h2 className="border-b border-slate-300 pb-2 text-lg font-bold text-slate-900">
          Glossary ({GLOSSARY_TERMS.length} terms)
        </h2>
        <div className="grid gap-2 md:grid-cols-2">
          {GLOSSARY_TERMS.map((g) => (
            <div key={g.term} className="help-print-section rounded border border-slate-200 bg-white p-3 text-xs">
              <strong className="text-slate-900">{g.term}:</strong>{' '}
              <span className="text-slate-700">{g.meaning}</span>
            </div>
          ))}
        </div>
      </section>

      <section id="print-errors" className="help-print-break space-y-3">
        <h2 className="border-b border-slate-300 pb-2 text-lg font-bold text-slate-900">
          Error codes ({ERROR_CODE_ENTRIES.length})
        </h2>
        <table className="min-w-full divide-y divide-slate-200 rounded border border-slate-200 bg-white text-xs">
          <thead className="bg-slate-50 font-semibold text-slate-700">
            <tr>
              <th className="px-3 py-2 text-left">Code</th>
              <th className="px-3 py-2 text-left">Meaning</th>
              <th className="px-3 py-2 text-left">Fix</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100">
            {ERROR_CODE_ENTRIES.map((ec) => (
              <tr key={ec.code}>
                <td className="px-3 py-1.5 font-mono font-semibold">{ec.code}</td>
                <td className="px-3 py-1.5 text-slate-700">{ec.meaning}</td>
                <td className="px-3 py-1.5 text-slate-800">{ec.fix}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </section>
    </div>
  )
}
