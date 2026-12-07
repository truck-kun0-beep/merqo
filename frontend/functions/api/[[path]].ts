/**
 * The Cloudflare Pages Function that makes the API same-origin.
 *
 * The browser on Cloudflare Pages and the backend on Render live on two
 * different hosts. If the browser called the backend directly, the session
 * cookie would be a third party cookie and would be blocked by Chrome, Edge,
 * Firefox and Safari in their default settings.
 *
 * This function forwards every `/api/*` request to the backend and returns the
 * answer unchanged. Because the browser only ever talks to its own origin,
 * the session cookie stays a first party cookie and login works in every
 * browser, also with third party cookies blocked.
 *
 * **The headers are the security boundary of this function.** The browser is
 * not allowed to say where the request came from. It may send any
 * `X-Forwarded-For` it likes, and the backend writes that value into the audit
 * log and counts it in the login throttle. So every forwarded header the
 * browser sent is dropped here, and the address Cloudflare saw is written
 * instead. Cloudflare overwrites `CF-Connecting-IP` on every request, so the
 * value that reaches the backend is the address of the real caller and never
 * one the caller chose.
 *
 * The answers are never cached. A cached answer would be handed to the next
 * caller, and the answers carry the session of the person who asked.
 *
 * The backend origin is read from the environment variable `BACKEND_ORIGIN`
 * configured in Cloudflare Pages (falling back to `API_BASE_URL` for legacy
 * configurations or `https://merqo.onrender.com` when unset).
 */

export interface Env {
  BACKEND_ORIGIN?: string
  API_BASE_URL?: string
}

export const DEFAULT_BACKEND_ORIGIN = 'https://merqo.onrender.com'

export type BackendOriginResult =
  | { ok: true; origin: string }
  | { ok: false; detail: string }

/**
 * Resolves and validates the upstream backend origin.
 *
 * When `BACKEND_ORIGIN` is unset (`undefined`), falls back to a configured
 * `API_BASE_URL` (if non-blank) or {@link DEFAULT_BACKEND_ORIGIN}. When set, it
 * must be an `https://` bare origin with no path, query, fragment, trailing
 * slash, or credentials.
 */
export function resolveBackendOrigin(
  rawBackendOrigin?: string,
  legacyApiBaseUrl?: string,
): BackendOriginResult {
  const candidate =
    rawBackendOrigin !== undefined
      ? rawBackendOrigin
      : legacyApiBaseUrl && legacyApiBaseUrl.trim().length > 0
        ? legacyApiBaseUrl
        : DEFAULT_BACKEND_ORIGIN

  const trimmed = candidate.trim()
  if (!trimmed) {
    return {
      ok: false,
      detail: 'BACKEND_ORIGIN is empty. Set an https:// bare origin (for example https://api.example.com).',
    }
  }

  let parsed: URL
  try {
    parsed = new URL(trimmed)
  } catch {
    return {
      ok: false,
      detail: 'BACKEND_ORIGIN is not a valid URL. Use an https:// bare origin.',
    }
  }

  if (parsed.protocol !== 'https:') {
    return {
      ok: false,
      detail: 'BACKEND_ORIGIN must use https://.',
    }
  }

  if (parsed.username || parsed.password) {
    return {
      ok: false,
      detail: 'BACKEND_ORIGIN must not include credentials.',
    }
  }

  if (!parsed.hostname || trimmed !== parsed.origin) {
    return {
      ok: false,
      detail: 'BACKEND_ORIGIN must be a bare https:// origin with no trailing slash, path, query, or fragment.',
    }
  }

  return { ok: true, origin: parsed.origin }
}

/** How long the backend is given to answer before the function gives up. */
const BACKEND_TIMEOUT_MS = 30_000

/** How long the browser is told to wait before it tries again. */
const RETRY_AFTER_SECONDS = 10

/**
 * The headers the browser must never be able to pass on.
 *
 * The first group belongs to a single hop and is dropped by every proxy. The
 * second group tells the backend where the request came from, and the browser
 * is not allowed to decide that. The third group is for Cloudflare and means
 * nothing to the backend.
 */
const DROPPED_REQUEST_HEADERS = [
  'connection',
  'keep-alive',
  'proxy-authenticate',
  'proxy-authorization',
  'te',
  'trailer',
  'transfer-encoding',
  'upgrade',
  'host',
  'x-forwarded-for',
  'x-forwarded-host',
  'x-forwarded-port',
  'x-forwarded-proto',
  'x-real-ip',
  'forwarded',
  'true-client-ip',
  'client-ip',
  'cf-connecting-ip',
  'cf-ipcountry',
  'cf-visitor',
  'cf-worker',
]

/** The headers that must never come back from the backend to the browser. */
const DROPPED_RESPONSE_HEADERS = [
  'connection',
  'keep-alive',
  'proxy-authenticate',
  'proxy-authorization',
  'te',
  'trailer',
  'transfer-encoding',
  'upgrade',
]

/**
 * Conservative CSP shared across API proxy answers and static SPA pages.
 * Allows same-origin scripts/requests, inline styles (for print/SVG/utility styles),
 * local/data fonts & images, and denies framing, plugins, and external origins.
 */
export const SECURITY_HEADERS: Record<string, string> = {
  'X-Content-Type-Options': 'nosniff',
  'Referrer-Policy': 'strict-origin-when-cross-origin',
  'X-Frame-Options': 'DENY',
  'Content-Security-Policy':
    "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; font-src 'self' data:; img-src 'self' data:; connect-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'",
}

function applySecurityHeaders(headers: Headers): void {
  for (const [name, value] of Object.entries(SECURITY_HEADERS)) {
    if (!headers.has(name)) {
      headers.set(name, value)
    }
  }
}

/** The status codes that mean the backend is not able to answer right now. */
const GATEWAY_STATUSES = [502, 503, 504]

export async function onRequest(context: { request: Request; env: Env }): Promise<Response> {
  const incomingUrl = new URL(context.request.url)
  const correlationIdFromReq = context.request.headers.get('X-Correlation-Id') ?? 'unknown'
  const originResolution = resolveBackendOrigin(
    context.env.BACKEND_ORIGIN,
    context.env.API_BASE_URL,
  )

  if (!originResolution.ok) {
    return problemResponse(
      503,
      'INVALID_BACKEND_ORIGIN',
      originResolution.detail,
      incomingUrl.pathname,
      correlationIdFromReq,
    )
  }

  const targetUrl = buildTargetUrl(originResolution.origin, incomingUrl)
  const headers = buildUpstreamHeaders(context.request, incomingUrl)
  const correlationId = headers.get('X-Correlation-Id') ?? 'unknown'

  const controller = new AbortController()
  const timeout = setTimeout(() => controller.abort(), BACKEND_TIMEOUT_MS)

  try {
    const upstreamResponse = await fetch(targetUrl.toString(), {
      method: context.request.method,
      headers,
      body:
        context.request.method === 'GET' || context.request.method === 'HEAD'
          ? undefined
          : context.request.body,
      redirect: 'manual',
      signal: controller.signal,
    })

    if (GATEWAY_STATUSES.includes(upstreamResponse.status)) {
      // The backend is asleep or busy and answered with its own gateway error.
      // The answer is replaced with a problem detail, so the browser always
      // gets the same shape and can show the waking screen.
      await upstreamResponse.body?.cancel()
      return problemResponse(
        upstreamResponse.status,
        'BACKEND_UNAVAILABLE',
        'The backend is not available right now. It may still be waking up.',
        incomingUrl.pathname,
        correlationId,
      )
    }

    const responseHeaders = buildResponseHeaders(upstreamResponse.headers)

    return new Response(upstreamResponse.body, {
      status: upstreamResponse.status,
      statusText: upstreamResponse.statusText,
      headers: responseHeaders,
    })
  } catch (error) {
    const isTimeout = error instanceof Error && error.name === 'AbortError'
    return problemResponse(
      503,
      isTimeout ? 'BACKEND_TIMEOUT' : 'BACKEND_UNREACHABLE',
      isTimeout
        ? 'The backend did not answer in time. It may still be waking up.'
        : 'The backend could not be reached. It may still be waking up.',
      incomingUrl.pathname,
      correlationId,
    )
  } finally {
    clearTimeout(timeout)
  }
}

/**
 * Builds the address of the backend.
 *
 * The host comes from the configured backend and never from the request, so
 * the function cannot be used to reach another host. The path of the request
 * is appended to the path of the backend, so a backend that lives under a
 * prefix keeps it.
 *
 * @param backendUrl the configured backend URL
 * @param incomingUrl the URL of the browser request
 * @returns the address of the backend
 */
function buildTargetUrl(backendUrl: string, incomingUrl: URL): URL {
  const backend = new URL(backendUrl)
  const basePath = backend.pathname.replace(/\/+$/, '')
  const target = new URL(backend.origin)
  target.pathname = `${basePath}${incomingUrl.pathname}`
  target.search = incomingUrl.search
  return target
}

/**
 * Builds the headers of the request to the backend.
 *
 * Every header the browser sent is kept except the ones that would let the
 * browser lie about the origin of the request. The address Cloudflare saw
 * replaces the one the browser sent.
 *
 * @param request the request of the browser
 * @param incomingUrl the URL of the browser request
 * @returns the headers of the request to the backend
 */
function buildUpstreamHeaders(request: Request, incomingUrl: URL): Headers {
  const headers = new Headers(request.headers)

  for (const name of DROPPED_REQUEST_HEADERS) {
    headers.delete(name)
  }

  headers.set('x-forwarded-host', incomingUrl.host)
  headers.set('x-forwarded-proto', incomingUrl.protocol.replace(':', ''))

  // Cloudflare overwrites this header on every request, so it holds the
  // address of the real caller. When it is missing the header is left out, so
  // the backend falls back to the address of the socket.
  const clientIp = request.headers.get('cf-connecting-ip')?.trim()
  if (clientIp) {
    headers.set('x-forwarded-for', clientIp)
  }

  return headers
}

/**
 * Builds the headers of the answer to the browser.
 *
 * The answer is never stored by the browser and never by the edge, because it
 * carries the session of the person who asked.
 *
 * @param upstreamHeaders the headers of the answer of the backend
 * @returns the headers of the answer to the browser
 */
function buildResponseHeaders(upstreamHeaders: Headers): Headers {
  const headers = new Headers()

  // Every Set-Cookie header is copied on its own. The answer of a sign in
  // carries two of them: the session cookie and the CSRF cookie. If they were
  // joined into one header, the browser would keep only the first one and
  // every request that changes something would be refused with a 403.
  const setCookies = upstreamHeaders.getSetCookie()
  for (const cookie of setCookies) {
    headers.append('Set-Cookie', cookie)
  }

  // Every other header is copied as it is.
  upstreamHeaders.forEach((value, name) => {
    const lower = name.toLowerCase()
    if (lower === 'set-cookie') {
      return
    }
    if (DROPPED_RESPONSE_HEADERS.includes(lower)) {
      return
    }
    headers.append(name, value)
  })

  headers.set('cache-control', 'no-store')
  // The browser must be able to read the correlation id for support requests.
  headers.set('Access-Control-Expose-Headers', 'X-Correlation-Id, Content-Type, Location')
  applySecurityHeaders(headers)

  return headers
}

/**
 * Builds a problem detail.
 *
 * @param status the status of the answer
 * @param errorCode the stable code of the problem
 * @param detail the sentence the reader sees
 * @param instance the path of the request
 * @param correlationId the id that ties the answer to the logs
 * @returns the answer
 */
function problemResponse(
  status: number,
  errorCode: string,
  detail: string,
  instance: string,
  correlationId: string,
): Response {
  return new Response(
    JSON.stringify({
      type: 'about:blank',
      title: 'Backend Unavailable',
      status,
      detail,
      instance,
      errorCode,
      correlationId,
      timestamp: new Date().toISOString(),
      fieldErrors: {},
      errors: [],
    }),
    {
      status,
      headers: {
        'Content-Type': 'application/problem+json',
        'Cache-Control': 'no-store',
        'Retry-After': String(RETRY_AFTER_SECONDS),
        ...SECURITY_HEADERS,
      },
    },
  )
}
