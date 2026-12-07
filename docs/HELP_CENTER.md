# Merqo Help Center Authoring Guide

The built-in Help center lives inside `frontend/src/help/` and `frontend/src/pages/help/`, mounted lazily at `/about/*` in `App.tsx`. It is pure TypeScript data and React components with zero CMS or markdown parser dependencies, making it available both signed in (inside `AppShell`) and signed out (via `PublicHelpShell`, making zero API requests).

---

## Directory Layout

| Path | Responsibility |
| --- | --- |
| `frontend/src/help/types.ts` | Strongly typed interfaces (`HelpTopic`, `GlossaryTerm`, `FaqItem`, `HelpTour`, `RoleGuide`, `ErrorCodeEntry`) and `validateHelpCatalog` |
| `frontend/src/help/areas.ts` | 6 topic area categories matching `AreaIcon` in `HelpDiagrams.tsx` |
| `frontend/src/help/permissions.ts` | Authoritative 56-code permission labels mirroring `com.merqo.access.Permission` |
| `frontend/src/help/routeMap.ts` | `VALID_APP_ROUTES` (mirrors `App.tsx`) and `resolveTopicIdForRoute` for contextual `?` buttons |
| `frontend/src/help/search.ts` | Deterministic client-side search with multi-word matching, prefixes, synonyms, and 1-edit typos (words >= 5 chars) |
| `frontend/src/help/topics*.ts` | Topic modules split by area (`topicsStartHere.ts`, `topicsCatalogStock.ts`, `topicsSelling.ts`, `topicsOnlineOrders.ts`, `topicsSuppliersMoney.ts`, `topicsPeopleSettings.ts`) |
| `frontend/src/help/referenceData.ts` | `GLOSSARY_TERMS` (60+), `FAQ_ITEMS` (30+), `HELP_TOURS` (7), and `ROLE_GUIDES` (6) |
| `frontend/src/components/help/HelpDiagrams.tsx` | Hand-written accessible inline SVG diagrams (`<title>` + `<desc>`) |
| `frontend/src/components/help/HelpHint.tsx` | Inline field hints linking directly to help topics with `"Learn more"` |

---

## Content Rules (Enforced Automatically)

1. **Accuracy first:** Every claim must match real screens, routes, button labels, permissions, and error codes in `backend/src/` and `frontend/src/`. Never document unbuilt features.
2. **Unique & valid references:**
   - Every topic `id`, tour `id`, FAQ `id`, and glossary term must be unique.
   - `route` and tour step routes must match `VALID_APP_ROUTES` (`App.tsx`).
   - `permissions` codes must match `PERMISSION_CATALOG` (or `'OWNER'`).
   - Every `related`, glossary `topicId`, FAQ `topicId`, and error `topicId` must resolve to a real topic.
3. **Plain English & length bounds:**
   - Write in second person (`"you"`) at roughly 9th-grade reading level.
   - Start every step with an action verb; include small realistic Taka / Dhaka examples where helpful.
   - Keep `summary` under **160 characters** and visible text before `"Show more"` (`body`) under **300 words**.
   - Avoid emoji walls and marketing/pricing copy.
4. **Completeness:**
   - Every sidebar item in `AppShell.tsx` must appear in `topic.route` or `topic.sidebarRoutes`.
   - Every user-facing error code in `ErrorCodes.java` / `posErrors.ts` must appear in `ERROR_CODE_ENTRIES`.

---

## Adding or Editing a Topic

1. Open the matching `frontend/src/help/topics*.ts` file and add/update the `HelpTopic` object (or add a matching glossary/FAQ/error entry).
2. If you added a new route or tricky field, update `routeMap.ts` and place `<HelpHint />` near the control.
3. Run the integrity, search, and UI suite:

```bat
cd frontend
npm run lint
npm run typecheck
npx vitest run src/help/HelpCenter.test.tsx
npm run build
```

Verify that the lazy `HelpRoutes-*.js` chunk remains well below `150 KB` gzipped.
