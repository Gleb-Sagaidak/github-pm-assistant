/** A refusal or failure answered by the backend (RFC 9457 problem details). */
export class ApiError extends Error {
  readonly status: number
  /** The extra fields of the problem, for example `reason` and `runId`. */
  readonly properties: Record<string, unknown>

  constructor(status: number, message: string, properties: Record<string, unknown> = {}) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.properties = properties
  }

  get reason(): string | undefined {
    return typeof this.properties.reason === 'string' ? this.properties.reason : undefined
  }
}

export function readCookie(name: string, cookies: string = document.cookie): string | undefined {
  for (const part of cookies.split(';')) {
    const [key, ...value] = part.trim().split('=')
    if (key === name) return decodeURIComponent(value.join('='))
  }
  return undefined
}

type Method = 'GET' | 'POST' | 'PUT' | 'DELETE'

async function request<T>(method: Method, path: string, body?: unknown): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json' }
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  if (method !== 'GET') {
    // The backend hands the CSRF token out in a cookie and wants it back in this header on every change.
    const token = readCookie('XSRF-TOKEN')
    if (token) headers['X-XSRF-TOKEN'] = token
  }

  const response = await fetch(path, {
    method,
    headers,
    credentials: 'same-origin',
    body: body === undefined ? undefined : JSON.stringify(body),
  })

  if (!response.ok) throw await toError(response)
  if (response.status === 204) return undefined as T
  const text = await response.text()
  return (text ? JSON.parse(text) : undefined) as T
}

async function toError(response: Response): Promise<ApiError> {
  let properties: Record<string, unknown> = {}
  let message = `${response.status} ${response.statusText}`.trim()
  try {
    const problem = await response.json()
    if (problem && typeof problem === 'object') {
      properties = problem as Record<string, unknown>
      if (typeof problem.detail === 'string' && problem.detail) message = problem.detail
    }
  } catch {
    // not JSON: keep the status line
  }
  return new ApiError(response.status, message, properties)
}

export const api = {
  get: <T>(path: string) => request<T>('GET', path),
  post: <T>(path: string, body?: unknown) => request<T>('POST', path, body),
  put: <T>(path: string, body?: unknown) => request<T>('PUT', path, body),
}

/** A path with a query string; empty and missing values are left out. */
export function withQuery(path: string, params: Record<string, string | number | undefined | null>): string {
  const query = new URLSearchParams()
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== null && value !== '') query.set(key, String(value))
  }
  const text = query.toString()
  return text ? `${path}?${text}` : path
}
