import { base64url, type Bytes } from '../crypto/bytes.ts'
import type { Secret } from '../crypto/secret.ts'

/** The storage that serves this site: the policy of the page lets it reach no other. */
const root = '/api/v1'
const timeoutMillis = 30_000
const longestRetryAfterSeconds = 3600

/** An answer other than the one asked for. Its text holds neither an address, nor an identifier, nor a token. */
export class StorageRefusal extends Error {
  override readonly name = 'StorageRefusal'
  readonly status: number
  /** Why, in the words of the storage: `token_invalid`, `slot_taken`... Null when it says nothing that can be read. */
  readonly code: string | null
  readonly retryAfterSeconds: number

  constructor(status: number, code: string | null = null, retryAfterSeconds = 0) {
    super(`the storage answered ${status}${code ? ` ${code}` : ''}`)
    this.status = status
    this.code = code
    this.retryAfterSeconds = retryAfterSeconds
  }

  is(status: number, code: string): boolean {
    return this.status === status && this.code === code
  }
}

/** No answer, or none in time. What was asked may still have been done. */
export class StorageUnreachable extends Error {
  override readonly name = 'StorageUnreachable'

  // The browser's own error is left out: it may quote the address.
  constructor() {
    super('the storage did not answer')
  }
}

export type Asked = {
  method: 'GET' | 'PUT' | 'POST'
  /** Below the root of the API. */
  path: string
  /** The statuses that are an answer; any other is a `StorageRefusal`. */
  expected: number[]
  token?: Secret
  /** Version of the keyring that a new one follows. */
  ifMatch?: number
  body?: Uint8Array
  signal?: AbortSignal
}

/** Asks the storage once. Nothing of it stays in the browser: no cache, no cookie, no page that sends its address. */
export async function ask({ method, path, expected, token, ifMatch, body, signal }: Asked): Promise<{ status: number; bytes: Bytes }> {
  signal?.throwIfAborted()
  const headers: Record<string, string> = {}
  if (token) headers['Authorization'] = `Bearer ${token.read(base64url)}`
  if (ifMatch !== undefined) headers['If-Match'] = `"${ifMatch}"`
  if (body) headers['Content-Type'] = 'application/octet-stream'

  // The oldest Safari we take has no AbortSignal.any.
  const controller = new AbortController()
  const stop = () => controller.abort()
  const timer = setTimeout(stop, timeoutMillis)
  signal?.addEventListener('abort', stop)
  try {
    const response = await fetch(root + path, {
      method,
      headers,
      ...(body && { body: new Uint8Array(body) }),
      cache: 'no-store',
      credentials: 'omit',
      mode: 'same-origin',
      redirect: 'error',
      referrerPolicy: 'no-referrer',
      signal: controller.signal,
    })
    const bytes = new Uint8Array(await response.arrayBuffer())
    if (!expected.includes(response.status)) throw new StorageRefusal(response.status, codeIn(bytes), retryAfter(response))
    return { status: response.status, bytes }
  } catch (error) {
    signal?.throwIfAborted()
    throw error instanceof StorageRefusal ? error : new StorageUnreachable()
  } finally {
    clearTimeout(timer)
    signal?.removeEventListener('abort', stop)
  }
}

/** The JSON object in `bytes`, empty for anything else. */
export function jsonIn(bytes: Uint8Array): Record<string, unknown> {
  try {
    const value: unknown = JSON.parse(new TextDecoder().decode(bytes))
    return typeof value === 'object' && value !== null ? (value as Record<string, unknown>) : {}
  } catch {
    return {}
  }
}

function codeIn(bytes: Uint8Array): string | null {
  const { code } = jsonIn(bytes)
  return typeof code === 'string' && /^[a-z_]{1,40}$/.test(code) ? code : null
}

function retryAfter(response: Response): number {
  const seconds = response.headers.get('Retry-After') ?? ''
  return /^\d+$/.test(seconds) ? Math.min(Number(seconds), longestRetryAfterSeconds) : 0
}
