import type { Identifier } from '../crypto/identifier.ts'
import { vaultOf, type Vault } from '../devices/members.ts'
import { KeyringMoved, openOwnDevice } from '../device-store.ts'
import { isMissingIn, readAll } from '../journal-store.ts'
import type { KnownProfile, Overlay } from '../shared/shared.mjs'
import { newsOf, type LastNews } from '../sync/last-news.ts'
import { sizeOf } from '../sync/state-size.ts'

const dayMillis = 24 * 60 * 60 * 1000
const quietMillis = 60 * dayMillis
const mostTries = 5

/** A device that said nothing for `days`. */
export type QuietDevice = { identifier: Identifier; name: string; days: number }
/** `list` is what a device published last of its channels, and when they changed; null while none did. */
export type KnownSource = { id: string; name: string; isWaiting: boolean; list: { digest: string; madeAt: number } | null }

/** What this browser knows of its vault, without asking anyone. */
export type VaultSummary = {
  vault: Vault
  /** How many devices open the vault, this one included. */
  devices: number
  sources: KnownSource[]
  profiles: KnownProfile[]
  /** All that the household did, merged. */
  overlay: Overlay
  /** Whether something that the others wrote did not come here. */
  isMissing: boolean
  /** When the journal was last read, null when it never was. */
  readAt: number | null
  quiet: QuietDevice[]
  /** How many entries of this browser the storage may not have. */
  unsent: number
  /** Whether it is too large for the storage to make room, or nearly. */
  size: 'nearly' | 'tooLarge' | null
}

/** Null when this browser is of no vault. Fails when it cannot open the one it is of. */
export const readSummary = (): Promise<VaultSummary | null> => ofOneKeyring(readOnce)

/** `read` again when a sending took a new keyring between two of its readings. */
export async function ofOneKeyring<Read>(read: () => Promise<Read>): Promise<Read> {
  for (let tries = 1; ; tries++) {
    try {
      return await read()
    } catch (error) {
      if (!(error instanceof KeyringMoved) || tries === mostTries) throw error
    }
  }
}

async function readOnce(): Promise<VaultSummary | null> {
  const own = await openOwnDevice()
  if (!own) return null
  const { identifier: here, keyring } = own
  try {
    const { state, shared, waiting } = await readAll(keyring)
    const devices = keyring.body.devices.filter(({ seen }) => !seen)
    const sources = shared.sources.map(({ id, name, index }) => ({ id, name, isWaiting: !index, list: index ? { digest: index.digest, madeAt: index.madeAt } : null }))
    // Something is there that cannot be read yet: it may be of any of them.
    const news = newsOf(state.laterKey ? null : state.lastNews, shared)
    const quiet = quietDevices({ devices, here, news, readAt: state.readAt, now: Date.now() })
    return { vault: vaultOf(keyring, here), devices: devices.length, sources, profiles: shared.profiles, overlay: shared, isMissing: isMissingIn(state), readAt: state.readAt, quiet, unsent: waiting.length, size: sizeOf(shared) }
  } finally {
    keyring.close()
  }
}

type Known = { devices: { identifier: Identifier; name: string }[]; here: Identifier; news: LastNews; readAt: number | null; now: number }

/**
 * Those whose last entry is more than 60 days older than the last reading of the journal: what came after it is not known here. A device whose last
 * entry has no known date is left out, rather than suspected for nothing.
 */
export function quietDevices({ devices, here, news, readAt, now }: Known): QuietDevice[] {
  if (readAt === null) return []
  const until = Math.min(readAt, now)
  return devices.flatMap(({ identifier, name }) => {
    const last = news.get(identifier)
    if (identifier === here || last === undefined || until - last <= quietMillis) return []
    return [{ identifier, name, days: Math.floor((until - last) / dayMillis) }]
  })
}
