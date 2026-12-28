import { base64url, readBase64url, type Bytes } from '../crypto/bytes.ts'
import { Secret } from '../crypto/secret.ts'
import { pace, type Heard } from './storage-pace.ts'

/** The storage that serves this site: the policy of the page lets it reach no other. */
const root = '/api/v1'
const usualTimeoutMillis = 30_000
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
  override readonly name: string = 'StorageUnreachable'
  /** For how long it is to be left alone, 0 when nothing says it. */
  readonly retryAfterSeconds: number = 0

  // The browser's own error is left out: it may quote the address.
  constructor() {
    super('the storage did not answer')
  }
}

/** Something else than the storage answers at its address, or did a moment ago: a proxy that lets nobody in from this network, a page that asks to sign in. It says nothing of the vault. */
export class ForeignAnswer extends StorageUnreachable {
  override readonly name = 'ForeignAnswer'
  override readonly retryAfterSeconds = Math.ceil(pace.left / 1000)
}

export type Asked = {
  method: 'GET' | 'PUT' | 'POST' | 'DELETE'
  /** Below the root of the API. */
  path: string
  /** The statuses that are an answer; any other is a `StorageRefusal`. */
  expected: number[]
  token?: Secret
  /** Version of the keyring that a new one follows. */
  ifMatch?: number
  /** The hash of the keyring seen in force, without which the token of the words replaces none. */
  keyringHash?: Uint8Array
  /** The hash of what closes the mailbox that a first message is left in. */
  closeTokenHash?: Uint8Array
  /** Has it go to its end though the page goes. */
  isKeptAlive?: boolean
  /** Bytes as they are, or an object to write in JSON. */
  body?: Uint8Array | object
  /** How long it may take, answer included; 30 s unless it is a large one. */
  timeoutMillis?: number
  signal?: AbortSignal
  /** Told the time at which the storage answered, if it says it. */
  onDate?: (date: number) => void
}

/**
 * Makes a request ready, and gives what sends it: a token that was given back fails here, not as a storage that is away would. Nothing of it stays in the
 * browser: no cache, no cookie, no page that sends its address.
 */
export function requestOf({ method, path, token, ifMatch, keyringHash, closeTokenHash, isKeptAlive, body }: Omit<Asked, 'expected' | 'timeoutMillis' | 'onDate'>): (signal: AbortSignal) => Promise<Response> {
  const headers: Record<string, string> = {}
  if (token) headers['Authorization'] = `Bearer ${token.read(base64url)}`
  if (ifMatch !== undefined) headers['If-Match'] = `"${ifMatch}"`
  if (keyringHash) headers['X-QorveL-Keyring-Hash'] = base64url(keyringHash)
  if (closeTokenHash) headers['X-Close-Token-Hash'] = base64url(closeTokenHash)
  if (body) headers['Content-Type'] = body instanceof Uint8Array ? 'application/octet-stream' : 'application/json'
  const init: RequestInit = {
    method,
    headers,
    ...(body && { body: body instanceof Uint8Array ? new Uint8Array(body) : JSON.stringify(body) }),
    ...(isKeptAlive && { keepalive: true }),
    cache: 'no-store',
    credentials: 'omit',
    mode: 'same-origin',
    redirect: 'error',
    referrerPolicy: 'no-referrer',
  }
  return (signal) => fetch(root + path, { ...init, signal })
}

/** Asks the storage once. */
export async function ask({ expected, timeoutMillis = usualTimeoutMillis, signal, onDate, ...asked }: Asked): Promise<{ status: number; bytes: Bytes; headers: Headers }> {
  signal?.throwIfAborted()
  const request = requestOf(asked)
  // The oldest Safari we take has no AbortSignal.any.
  const controller = new AbortController()
  const stop = () => controller.abort()
  const timer = setTimeout(stop, timeoutMillis)
  signal?.addEventListener('abort', stop)
  try {
    const response = await answerOf(request, expected, controller.signal, asked.isKeptAlive)
    const date = Date.parse(response.headers.get('Date') ?? '')
    if (!Number.isNaN(date)) onDate?.(date)
    if (!expected.includes(response.status)) throw await refusalOf(response)
    return { status: response.status, bytes: new Uint8Array(await response.arrayBuffer()), headers: response.headers }
  } catch (error) {
    signal?.throwIfAborted()
    throw error instanceof StorageRefusal || error instanceof ForeignAnswer ? error : new StorageUnreachable()
  } finally {
    clearTimeout(timer)
    signal?.removeEventListener('abort', stop)
  }
}

/**
 * What the storage answers to `request`, as soon as it begins to when that is one of `expected`. Fails with a `ForeignAnswer` when something else answers, or
 * did a moment ago: nothing is asked then.
 */
export async function answerOf(request: (signal: AbortSignal) => Promise<Response>, expected: number[], signal: AbortSignal, isUrgent = false): Promise<Response> {
  const begun = pace.begin(signal, isUrgent)
  const tell = begun instanceof Promise ? await begun : begun
  if (typeof tell === 'number') throw new ForeignAnswer()
  try {
    const response = await request(signal)
    const heard = !expected.includes(response.status) ? await whoRefuses(response) : isPage(response) ? 'another' : 'storage'
    tell(heard)
    if (heard === 'another') throw new ForeignAnswer()
    return response
  } finally {
    tell('nobody')
  }
}

const isPage = (response: Response): boolean => /^text\/html\b/i.test(response.headers.get('Content-Type') ?? '')

/** What a proxy says of the storage behind it, or for it: it is away, overloaded, or the proxy takes no more. */
const isSaidForStorage = (status: number): boolean => status >= 500 || [408, 413, 429].includes(status)

/** Who refuses. The storage gives its reasons, but for what it knows nothing of: it says nothing at all then. */
async function whoRefuses(response: Response): Promise<Heard> {
  const bytes = new Uint8Array(await response.clone().arrayBuffer())
  if (codeIn(bytes) !== null) return 'storage'
  if (isSaidForStorage(response.status)) return 'nobody'
  return response.status === 401 || response.status === 403 || bytes.length > 0 ? 'another' : 'storage'
}

export const refusalOf = async (response: Response): Promise<StorageRefusal> =>
  new StorageRefusal(response.status, codeIn(new Uint8Array(await response.arrayBuffer())), retryAfter(response))

/** The JSON object in `bytes`, empty for anything else. */
export function jsonIn(bytes: Uint8Array): Record<string, unknown> {
  try {
    const value: unknown = JSON.parse(new TextDecoder().decode(bytes))
    return typeof value === 'object' && value !== null ? (value as Record<string, unknown>) : {}
  } catch {
    return {}
  }
}

const tokenBytes = 32

/** The token of a device that the storage just let in, in an answer of `status`. The caller closes it. */
export function deviceTokenIn(bytes: Uint8Array, status: number): Secret {
  const { deviceToken } = jsonIn(bytes)
  const token = typeof deviceToken === 'string' ? readBase64url(deviceToken) : null
  if (token?.length !== tokenBytes) throw new StorageRefusal(status)
  return new Secret(token)
}

function codeIn(bytes: Uint8Array): string | null {
  const { code } = jsonIn(bytes)
  return typeof code === 'string' && /^[a-z_]{1,40}$/.test(code) ? code : null
}

function retryAfter(response: Response): number {
  const seconds = response.headers.get('Retry-After') ?? ''
  return /^\d+$/.test(seconds) ? Math.min(Number(seconds), longestRetryAfterSeconds) : 0
}
