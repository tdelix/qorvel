import { Access, SourceSecret } from '../shared/shared.mjs'

// The rules of the app, for a source typed here to be the one a TV would have made of the same words. No message of an error tells a part of it.

/** What the user typed to add a source. */
export type SourceEntry =
  /** The address of a list, which stays one even when it could be read as an Xtream account. */
  | { type: 'M3U'; url: string }
  /** `server` may also be a `get.php` link, whose account then wins. */
  | { type: 'XTREAM'; server: string; username: string; password: string }
  /** `portal` is the address of its interface or of its API; `serialNumber` may be empty. */
  | { type: 'STALKER'; portal: string; mac: string; serialNumber: string }
export type SourceType = SourceEntry['type']

/** `portal`: the address does not say where the API of the portal is. The app tries what is usual; this page may ask no other server. */
export type EntryProblem = 'missing' | 'address' | 'portal' | 'mac' | 'credential'

export class InvalidEntry extends Error {
  override readonly name = 'InvalidEntry'

  constructor(readonly why: EntryProblem) {
    super(`entry refused: ${why}`)
  }
}

/** A source to keep. `access` holds what opens it. */
export type ResolvedSource = { name: string; access: Access }

const mostNameLength = 100

/** What was typed as a name, as the app takes it: empty for none. */
export const nameOf = (typed: string): string =>
  // A character that takes two places is not kept by half.
  typed.trim().slice(0, mostNameLength).replace(/[\uD800-\uDBFF]$/, '')

/** What `entry` opens, under `name` or, without one, that of its host. Nothing is asked of the provider. Fails with `InvalidEntry`. */
export function resolveEntry(entry: SourceEntry, name = ''): ResolvedSource {
  const access = accessOf(entry)
  const host = access.host!.replace(/:\d+$/, '')
  return { name: nameOf(name) || host, access }
}

function accessOf(entry: SourceEntry): Access {
  switch (entry.type) {
    case 'M3U': {
      const url = typedAddress(entry.url)
      // The host alone is told apart: the rest of the address may carry the account.
      const { scheme, host } = originOf(url) ?? refuse('address')
      return accessTo('M3U', plainAddress(`${scheme}://${host}`), { list_url: url })
    }
    case 'XTREAM': {
      const { server, username, password } = xtreamLink(entry.server) ?? entry
      const account = { username: required(username), password: required(password) }
      return accessTo('XTREAM', plainAddress(typedAddress(server).replace(/\/+$/, '')), account)
    }
    case 'STALKER': {
      const mac = required(entry.mac)
      const address = plainAddress(apiOf(typedAddress(entry.portal)))
      return accessTo('STALKER', address, { mac: writtenMac(mac), serial_number: entry.serialNumber.trim() })
    }
  }
}

/**
 * What opens a source once `entry` was typed over it: a field left empty stays as `held` has it, but for the serial number of a portal when `isSerialGone`. An address written as it is kept
 * stays as well. A device takes no other type for a source that it has. Fails as `resolveEntry` does.
 */
export function changedAccess(held: Access, entry: SourceEntry, isSerialGone = false): Access {
  if (entry.type !== held.type) refuse('address')
  const [secrets, host] = [new Map(held.secrets.map(({ name, value }) => [name, value])), held.host ?? '']
  const former = (name: string) => secrets.get(name) ?? ''
  const address: Address = { scheme: held.scheme, host, basePath: held.basePath }
  const isSame = (typed: string) => !typed.trim() || typed.trim() === `${held.scheme}://${host}${held.basePath}`
  switch (entry.type) {
    case 'M3U':
      return entry.url.trim() ? accessOf(entry) : held
    case 'XTREAM': {
      const { server, username, password } = xtreamLink(entry.server) ?? entry
      const account = { username: username.trim() || former('username'), password: password.trim() || former('password') }
      return isSame(server) ? accessTo('XTREAM', address, account) : accessOf({ type: 'XTREAM', server, ...account })
    }
    case 'STALKER': {
      const [mac, serialNumber] = [entry.mac.trim() || former('mac'), isSerialGone ? '' : entry.serialNumber.trim() || former('serial_number')]
      return isSame(entry.portal) ? accessTo('STALKER', address, { mac: writtenMac(mac), serial_number: serialNumber }) : accessOf({ type: 'STALKER', portal: entry.portal, mac, serialNumber })
    }
  }
}

/** The account that a `get.php?username=…&password=…` link carries; null for any other address, that of an ordinary list included. */
export function xtreamLink(typed: string): { server: string; username: string; password: string } | null {
  if (!typed.trim()) return null
  const url = typedAddress(typed)
  const origin = originOf(url)
  if (!origin) return null
  const [, path = '', query = ''] = /^([^?#]*)(?:\?([^#]*))?/.exec(origin.rest)!
  const script = /^(.*)\/get\.php\/?$/i.exec(path)
  if (!script) return null
  // As PHP reads them on the panel, `+` being a space.
  const parameters = new URLSearchParams(query)
  const [username, password] = [parameters.get('username'), parameters.get('password')]
  return username && password ? { server: `${origin.scheme}://${origin.host}${script[1]}`, username, password } : null
}

type Address = { scheme: string; host: string; basePath: string }

function accessTo(type: SourceType, { scheme, host, basePath }: Address, secrets: Record<string, string>): Access {
  // The path is shown where a secret is not.
  const values = Object.values(secrets)
  if (basePath.split('/').some((segment) => segment !== '' && values.includes(segment))) refuse('credential')
  return new Access(type, scheme, host, basePath, Object.entries(secrets).map(([name, value]) => new SourceSecret(name, value)))
}

/** Its scheme in lower case, as phones begin a field with a capital, and `http` when there is none. */
function typedAddress(typed: string): string {
  const text = required(typed)
  const scheme = /^[a-z][a-z0-9+.-]*:\/\//i.exec(text)?.[0]
  return scheme ? scheme.toLowerCase() + text.slice(scheme.length) : `http://${text}`
}

/** `host` is without the account that may come before it, and without a port that its scheme implies. */
function originOf(url: string): { scheme: string; host: string; rest: string } | null {
  const [, scheme, host, rest = ''] = /^(https?):\/\/(?:[^/?#\\]*@)?([^/?#\\]+)(.*)$/s.exec(url) ?? []
  if (!scheme || !host) return null
  return { scheme, host: host.replace(scheme === 'https' ? /:443$/ : /:80$/, ''), rest }
}

// `URL` would accept, and rewrite, addresses that the devices refuse.
const hostForm = /^(?:[a-z0-9-]+(?:\.[a-z0-9-]+)*|\[(?=[^\]]*:[^\]]*:)(?=[^\]]*[0-9a-f])[0-9a-f:.]+\])(?::(\d{1,5}))?$/i
const pathForm = /^(?:\/[A-Za-z0-9._~-]+)*$/

/** An address with nothing in it that may carry an account: no user, no query, no encoded part. */
function plainAddress(url: string): Address {
  const [, scheme, host, basePath = ''] = /^(https?):\/\/([^/]*)(\/.*)?$/s.exec(url) ?? []
  const port = hostForm.exec(host ?? '')
  const isPlain = port && (port[1] === undefined || (Number(port[1]) >= 1 && Number(port[1]) <= 65_535)) && pathForm.test(basePath) && !/\/\.\.?(\/|$)/.test(basePath)
  return isPlain ? { scheme: scheme!, host: host!, basePath } : refuse('address')
}

const [serverScript, portalScript] = ['/server/load.php', '/portal.php']

/** Where the API of a portal is, from the address of its interface. */
function apiOf(typed: string): string {
  const base = typed.replace(/\/+$/, '').replace(/\/index\.html$/, '')
  plainAddress(base)
  if (base.endsWith(serverScript) || base.endsWith(portalScript)) return base
  if (/\/stalker_portal(\/c)?$/.test(base)) return base.replace(/\/c$/, '') + serverScript
  return base.endsWith('/c') ? base.slice(0, -2) + portalScript : refuse('portal')
}

function writtenMac(typed: string): string {
  const digits = typed.toUpperCase().replace(/[:-]/g, '')
  return /^[0-9A-F]{12}$/.test(digits) ? digits.match(/../g)!.join(':') : refuse('mac')
}

const required = (typed: string): string => typed.trim() || refuse('missing')

function refuse(why: EntryProblem): never {
  throw new InvalidEntry(why)
}
