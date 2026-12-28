import type { Bytes } from '../crypto/bytes.ts'
import { sha256 } from '../crypto/hash.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { entryEpoch, openEntry, type JournalEntry } from '../crypto/journal-entry.ts'
import type { Keyring } from '../crypto/keyring.ts'
import { RefusedBytes } from '../crypto/refused.ts'
import type { Secret } from '../crypto/secret.ts'
import { holds, type HeldCounters } from './counters.ts'

/** What is wrong with a journal that is read all the same. */
export type JournalWarning =
  /** An entry was left out: no device of the household wrote it, or it was changed since. */
  | 'refusedEntry'
  /** An author gave one number to two entries: the first one read counts alone. */
  | 'twoEntriesOfOneNumber'
  /** The journal goes on after an entry that is not there, or has not all that a device was known to have written when it was revoked. */
  | 'missingEntry'
  /** The latest snapshot was left out, as an entry may be, or its state is missing. What it stood for may be gone from the journal. */
  | 'refusedSnapshot'
  /** An entry or the latest snapshot says that it is of a later vault key, and no keyring has one. It is read once one has; the rest is read meanwhile. */
  | 'laterKey'
  /** This device had read nothing for so long that it started again from a snapshot. */
  | 'awayTooLong'

export type Reading = {
  keyring: Keyring
  /** What a snapshot stood for. */
  covered: HeldCounters
  /** Whether the storage has no later keyring than this one. */
  isKeyringLast: boolean
  warn(warning: JournalWarning): void
}

/** An entry that counts, unless its number was read with another `hash`, that of the bytes its author signed. */
export type ReadEntry = JournalEntry & { sealed: Bytes; hash: Bytes }

/** What a page gives. `laterEpoch` is the lowest one of the entries that wait for a later vault key, null when none does. */
export type OpenedPage = { read: ReadEntry[]; laterEpoch: number | null }

/**
 * Those of `entries`, a page of the journal, that a device of the household wrote and had the right to. Null, and nothing is to be kept of the page, when
 * one is of an author or a vault key that a later keyring may bring. When there is none, an entry of an unknown author is left out. One of a later key waits:
 * nobody signed the epoch that it says, so that it is not to stop the reading, nor to be lost.
 */
export function openEntries(entries: Bytes[], { keyring, covered, isKeyringLast, warn }: Reading): OpenedPage | null {
  const keys = new Map<number, Secret | null>()
  const vaultKeyOf = (epoch: number) => {
    if (!keys.has(epoch)) keys.set(epoch, keyring.vaultKeyOf(epoch))
    return keys.get(epoch) ?? null
  }
  const read: ReadEntry[] = []
  let laterEpoch: number | null = null
  try {
    for (const sealed of entries) {
      try {
        const epoch = entryEpoch(sealed)
        if (epoch > keyring.epoch) {
          if (!isKeyringLast) return null
          laterEpoch = Math.min(epoch, laterEpoch ?? epoch)
          continue
        }
        const vaultKey = vaultKeyOf(epoch)
        if (!vaultKey) throw new RefusedBytes('epoch')
        // Revoked devices included: what they wrote before counts.
        const entry = openEntry(sealed, keyring.vault, vaultKey, (author) => deviceIn(keyring, author)?.signingKey ?? null)
        const seen = deviceIn(keyring, entry.author)?.seen
        // It counts as far as whoever revoked it had read, and no further.
        if (seen && !holds(seen, entry.counter)) {
          warn('refusedEntry')
          continue
        }
        const stoodFor = covered.get(entry.author)
        // It still has its keys, and could write another entry of a number that a snapshot stood for: nothing would tell them apart.
        if (seen && stoodFor && holds(stoodFor, entry.counter)) continue
        read.push({ ...entry, sealed, hash: sha256(entry.body) })
      } catch (error) {
        if (!(error instanceof RefusedBytes)) throw error
        if (error.check === 'author' && !isKeyringLast) return null
        warn('refusedEntry')
      }
    }
    return { read, laterEpoch }
  } finally {
    for (const key of keys.values()) key?.close()
  }
}

const deviceIn = (keyring: Keyring, author: Identifier) => keyring.body.devices.find(({ identifier }) => identifier === author)
