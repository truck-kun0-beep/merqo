import { Route, Routes } from 'react-router-dom'
import HelpHomePage from './HelpHomePage'
import HelpShell from './HelpShell'
import { HelpFaqPage, HelpGlossaryPage, HelpPrintPage, HelpToursPage } from './HelpSubPages'
import HelpTopicPage from './HelpTopicPage'

/**
 * Lazy-loaded route tree mounted at `/about/*`.
 * Keeps the entire Help center catalog, search index, and SVG diagrams out of the core bundle.
 */
export default function HelpRoutes() {
  return (
    <HelpShell>
      <Routes>
        <Route index element={<HelpHomePage />} />
        <Route path="glossary" element={<HelpGlossaryPage />} />
        <Route path="faq" element={<HelpFaqPage />} />
        <Route path="tours" element={<HelpToursPage />} />
        <Route path="print" element={<HelpPrintPage />} />
        <Route path=":topicId" element={<HelpTopicPage />} />
      </Routes>
    </HelpShell>
  )
}
