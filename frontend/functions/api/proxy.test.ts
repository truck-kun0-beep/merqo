// @vitest-environment node
import { readFileSync } from 'node:fs'
import { describe, expect, it, vi } from 'vitest'
import { DEFAULT_BACKEND_ORIGIN, onRequest, resolveBackendOrigin, type Env } from './[[path]]'

/**
 * Default environment uses unset BACKEND_ORIGIN -> falls back to demo backend.
 */
const DEFAULT_ENV: Env = {}

function browserRequest(headers: Record<string, string> = {}, method = 'GET'): Request {
  return new Request('https://merqo.pages.dev/api/v1/auth/login?x=1', {
    method,
    headers,
  })
}

async function run(
  upstream: { status?: number; headers?: Record<string, string> } | Error,
  request: Request = browserRequest(),
  env: Env = DEFAULT_ENV,
): Promise<{ response: Response; upstreamRequest: Request | undefined }> {
  const upstreamRequest = { value: undefined as Request | undefined }

  const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    upstreamRequest.value = new Request(String(input), init)
    if (upstream instanceof Error) {
      throw upstream
    }
    return new Response(JSON.stringify({ status: 'UP' }), {
      status: upstream.status ?? 200,
      headers: { 'Content-Type': 'application/json', ...(upstream.headers ?? {}) },
    })
  })

  vi.stubGlobal('fetch', fetchMock)

  try {
    const response = await onRequest({ request, env })
    return { response, upstreamRequest: upstreamRequest.value }
  } finally {
    vi.unstubAllGlobals()
  }
}

describe('the Cloudflare proxy', () => {
  it('drops the forwarded address the browser sent and writes the real one', async () => {
    const { upstreamRequest } = await run(
      { status: 200 },
      browserRequest({
        'x-forwarded-for': '1.2.3.4',
        'x-real-ip': '5.6.7.8',
        forwarded: 'for=9.10.11.12',
        'cf-connecting-ip': '203.0.113.7',
      }),
    )

    expect(upstreamRequest?.headers.get('x-forwarded-for')).toBe('203.0.113.7')
    expect(upstreamRequest?.headers.get('x-real-ip')).toBeNull()
    expect(upstreamRequest?.headers.get('forwarded')).toBeNull()
  })

  it('leaves the forwarded address out when Cloudflare did not send one', async () => {
    const { upstreamRequest } = await run(
      { status: 200 },
      browserRequest({ 'x-forwarded-for': '1.2.3.4' }),
    )

    expect(upstreamRequest?.headers.get('x-forwarded-for')).toBeNull()
  })

  it('falls back to the default Merqo demo origin when BACKEND_ORIGIN is unset', async () => {
    expect(resolveBackendOrigin(undefined)).toEqual({ ok: true, origin: DEFAULT_BACKEND_ORIGIN })
    const { upstreamRequest } = await run({ status: 200 })

    expect(upstreamRequest?.url).toBe('https://merqo.onrender.com/api/v1/auth/login?x=1')
  })

  it('forwards to custom BACKEND_ORIGIN and never lets client headers pick the upstream host', async () => {
    const customOrigin = 'https://monoform-api.onrender.com'
    expect(resolveBackendOrigin(customOrigin)).toEqual({ ok: true, origin: customOrigin })

    const { upstreamRequest } = await run(
      { status: 200 },
      browserRequest({ 'x-forwarded-host': 'evil.example.com' }),
      { BACKEND_ORIGIN: customOrigin },
    )

    expect(upstreamRequest?.url).toBe(`${customOrigin}/api/v1/auth/login?x=1`)
    expect(upstreamRequest?.headers.get('x-forwarded-host')).toBe('merqo.pages.dev')
  })

  it('rejects invalid BACKEND_ORIGIN values with a clean 503 problem body and never calls fetch', async () => {
    const invalidValues = [
      '',
      '   ',
      'http://monoform-api.onrender.com',
      'https://monoform-api.onrender.com/',
      'https://monoform-api.onrender.com/api',
      'https://monoform-api.onrender.com?foo=bar',
      'https://user:pass@monoform-api.onrender.com',
      'not-a-url',
    ]

    for (const bad of invalidValues) {
      expect(resolveBackendOrigin(bad).ok).toBe(false)

      const fetchMock = vi.fn()
      vi.stubGlobal('fetch', fetchMock)
      try {
        const response = await onRequest({
          request: browserRequest(),
          env: { BACKEND_ORIGIN: bad },
        })
        expect(response.status).toBe(503)
        expect(response.headers.get('content-type')).toBe('application/problem+json')
        expect(response.headers.get('cache-control')).toBe('no-store')
        const body = await response.json()
        expect(body.errorCode).toBe('INVALID_BACKEND_ORIGIN')
        expect(fetchMock).not.toHaveBeenCalled()
      } finally {
        vi.unstubAllGlobals()
      }
    }
  })

  it('never lets the answer be stored', async () => {
    const { response } = await run({ status: 200 })

    expect(response.headers.get('cache-control')).toBe('no-store')
  })

  it('turns a gateway status of the backend into a problem detail', async () => {
    const { response } = await run({ status: 503 })

    expect(response.status).toBe(503)
    expect(response.headers.get('content-type')).toBe('application/problem+json')
    expect(response.headers.get('retry-after')).toBe('10')

    const body = await response.json()
    expect(body.errorCode).toBe('BACKEND_UNAVAILABLE')
  })

  it('answers with a problem detail when the backend cannot be reached', async () => {
    const { response } = await run(new TypeError('Failed to fetch'))

    expect(response.status).toBe(503)

    const body = await response.json()
    expect(body.errorCode).toBe('BACKEND_UNREACHABLE')
  })

  it('keeps a business answer unchanged', async () => {
    const { response } = await run({ status: 401 })

    expect(response.status).toBe(401)
  })

  it('keeps every Set-Cookie header of the answer on its own', async () => {
    const upstream = new Headers()
    upstream.append('Set-Cookie', 'MERQO_SESSION=abc; Path=/; HttpOnly; SameSite=Lax')
    upstream.append('Set-Cookie', 'XSRF-TOKEN=def; Path=/')

    const fetchMock = vi.fn(async () => new Response('{}', { status: 200, headers: upstream }))
    vi.stubGlobal('fetch', fetchMock)

    try {
      const response = await onRequest({ request: browserRequest(), env: DEFAULT_ENV })

      const cookies = response.headers.getSetCookie()
      expect(cookies).toHaveLength(2)
      expect(cookies[0]).toContain('MERQO_SESSION=abc')
      expect(cookies[1]).toContain('XSRF-TOKEN=def')
    } finally {
      vi.unstubAllGlobals()
    }
  })

  it('keeps the cookies of the answer when the backend sends only one', async () => {
    const upstream = new Headers()
    upstream.append('Set-Cookie', 'MERQO_SESSION=abc; Path=/; HttpOnly; SameSite=Lax')

    const fetchMock = vi.fn(async () => new Response('{}', { status: 200, headers: upstream }))
    vi.stubGlobal('fetch', fetchMock)

    try {
      const response = await onRequest({ request: browserRequest(), env: DEFAULT_ENV })

      const cookies = response.headers.getSetCookie()
      expect(cookies).toHaveLength(1)
      expect(cookies[0]).toContain('MERQO_SESSION=abc')
    } finally {
      vi.unstubAllGlobals()
    }
  })

  it('keeps index.html title and favicon fixed to Merqo', () => {
    const indexHtml = readFileSync(new URL('../../index.html', import.meta.url), 'utf8')
    expect(indexHtml).toContain('<title>Merqo</title>')
    expect(indexHtml).toContain('href="/logo.png"')
    expect(indexHtml).not.toMatch(/http:\/\//)
    expect(indexHtml).not.toMatch(/<script[^>]*>[^<]+<\/script>/)
  })

  it('sets security headers on proxied API responses, 503 errors, and static _headers file', async () => {
    const { response } = await run({ status: 200 })
    expect(response.headers.get('x-content-type-options')).toBe('nosniff')
    expect(response.headers.get('referrer-policy')).toBe('strict-origin-when-cross-origin')
    expect(response.headers.get('x-frame-options')).toBe('DENY')
    expect(response.headers.get('content-security-policy')).toContain("frame-ancestors 'none'")
    expect(response.headers.get('content-security-policy')).toContain("script-src 'self'")

    const errRun = await run(new TypeError('Failed to fetch'))
    expect(errRun.response.status).toBe(503)
    expect(errRun.response.headers.get('x-content-type-options')).toBe('nosniff')
    expect(errRun.response.headers.get('x-frame-options')).toBe('DENY')
    expect(errRun.response.headers.get('referrer-policy')).toBe('strict-origin-when-cross-origin')
    expect(errRun.response.headers.get('content-security-policy')).toContain("object-src 'none'")

    const headersFile = readFileSync(new URL('../../public/_headers', import.meta.url), 'utf8')
    expect(headersFile).toContain('X-Content-Type-Options: nosniff')
    expect(headersFile).toContain('X-Frame-Options: DENY')
    expect(headersFile).toContain('Referrer-Policy: strict-origin-when-cross-origin')
    expect(headersFile).toContain("Content-Security-Policy: default-src 'self'")
  })
})
