import { recordsOfEntries, recordsOfEntry } from './changes.ts'
import { checkSkew, WrongClock } from './clock.ts'
import { openBackup } from './crypto/backup.ts'
import { sealBackup } from './crypto/backup-writer.ts'
import type { Bytes } from './crypto/bytes.ts'
import type { Reading } from './crypto/recovery-code.ts'
import { readRecoveryWords } from './crypto/recovery-code.ts'
import { RecoveryKeys } from './crypto/recovery-keys.ts'
import { RefusedBytes } from './crypto/refused.ts'
import { alone, done, inTransaction } from './database.ts'
import { checkHeld, openOwnDevice, type OwnDevice } from './device-store.ts'
import { ofOneKeyring } from './home/vault-summary.ts'
import { change, clockFrom, isAwaySince, nextToSend, readAll, readHeld, readState, sealRow } from './journal-store.ts'
import { latestClock } from './redating.ts'
import { heldBut, refusedAfter, takenIn } from './refused-records.ts'
import { readClock, type Overlay } from './shared/shared.mjs'
import { keepState, sealState } from './shared-state.ts'
import { withOwn } from './snapshot-store.ts'
import { joined } from './sync/counters.ts'
import { readRecords, type ReceivedRecords } from './sync/records.ts'

/** `isMissing`: this browser has not all that the vault holds, and neither has the file. */
export type MadeBackup = { name: string; content: Bytes; isMissing: boolean }
export type NoBackup = 'noVault' | 'clock' | 'tooLarge'

/**
 * A backup of all that this browser knows of its vault, which the 24 words in force alone open: any device reads it. Every change in it has the date that it is kept with here from then on, for
 * what is changed later to win over this file.
 */
export const makeBackup = (): Promise<MadeBackup | NoBackup> =>
  ofOneKeyring(async () => {
    const own = await openOwnDevice()
    if (!own) return 'noVault'
    try {
      const { skewMillis } = await inTransaction('readonly', ['device'], readState)
      await nextToSend(own, own.keyring, skewMillis, 0)
      return await sealWhole(own)
    } catch (error) {
      if (error instanceof WrongClock) return 'clock'
      if (error instanceof RefusedBytes) return 'tooLarge'
      throw error
    } finally {
      own.keyring.close()
    }
  })

async function sealWhole({ identifier, signer, keyring }: OwnDevice): Promise<MadeBackup> {
  const { state, shared, held } = await alone(async () => ({ ...(await readAll(keyring)), held: await inTransaction('readonly', ['device', 'seen'], readHeld) }))
  // No device takes a backup that holds one of these.
  const left = new Set(shared.refused([...new Set(shared.writes.map(({ record }) => record))]))
  // It stands for the entries whose content is all there, and for none when it cannot be told which lack some of it.
  const isWhole = left.size === 0 && state.refused.snapshots.length === 0
  const covered = isWhole ? heldBut(state.lastCounter > 0 ? withOwn(held, identifier, state.lastCounter) : held, state.refused) : new Map()
  const records = recordsOfEntry({ fields: shared.writes.filter(({ record }) => !left.has(record)), entries: shared.additions })
  const content = await sealBackup(keyring, identifier, signer, covered, records)
  return { name: `qorvel-${identifier.slice(0, 8)}-export-${today()}.qorvel`, content, isMissing: !isWhole || state.laterKey !== null || state.isPartial === true }
}

/** Where this device is, as the names of the files that the app writes. */
function today(): string {
  const now = new Date()
  return [now.getFullYear(), now.getMonth() + 1, now.getDate()].map((part) => `${part}`.padStart(2, '0')).join('-')
}

/** What became of a file to import. But for `done`, nothing changed. */
export type ImportOutcome =
  | Exclude<Reading, { kind: 'valid' }>
  | {
      kind: 'done'
      /** Nothing in the file is of the last 180 days, and it added to sets: what was removed from them since may be back, for no device remembers it. */
      isOld: boolean
      /** What no device can keep was left out of it. */
      isPartial: boolean
    }
  | {
      kind:
        | 'noVault'
        | 'clock'
        /** The browser cannot read it any more. */
        | 'unread'
        /** Either these words are not those of the file, or it was changed since: nothing tells one from the other. */
        | 'notOpened'
        | 'otherVault'
        /** Written by no active device of this vault. */
        | 'otherAuthor'
        /** Not a backup, or of a later version. */
        | 'unknown'
        /** Cut, or not what a backup holds. */
        | 'damaged'
    }

/**
 * Merges the backup `file` with what this browser has, but for what no device can keep: of each thing the latest change stays. `typed` are the 24 words that it was made for, which are kept nowhere. What it
 * changes here waits for the other devices to be told, which have no other way to it.
 */
export async function importBackup(file: Blob, typed: string): Promise<ImportOutcome> {
  const read = readRecoveryWords(typed)
  if (read.kind !== 'valid') return read
  const words = new RecoveryKeys(read.entropy)
  read.entropy.close()
  try {
    return await ofOneKeyring(() => mergeFile(file, words))
  } catch (error) {
    if (error instanceof WrongClock) return { kind: 'clock' }
    if (error instanceof RefusedBytes) return { kind: outcomes[error.check as keyof typeof outcomes] ?? 'damaged' }
    if (error instanceof DOMException && ['NotFoundError', 'NotReadableError'].includes(error.name)) return { kind: 'unread' }
    throw error
  } finally {
    words.close()
  }
}

const outcomes = { decryption: 'notOpened', vault: 'otherVault', author: 'otherAuthor', version: 'unknown' } as const

async function mergeFile(file: Blob, words: RecoveryKeys): Promise<ImportOutcome> {
  const own = await openOwnDevice()
  if (!own) return { kind: 'noVault' }
  try {
    const { state: records, covered, keyring } = await openBackup(file, words, own.keyring)
    // As old as the file: the one in force is that of the storage.
    keyring.close()
    return { kind: 'done', ...(await merge(own, readRecords(records), covered)) }
  } finally {
    own.keyring.close()
  }
}

const merge = (own: OwnDevice, said: ReceivedRecords, covered: Awaited<ReturnType<typeof openBackup>>['covered']): Promise<{ isOld: boolean; isPartial: boolean }> =>
  alone(async () => {
    const { state, kept, shared } = await readAll(own.keyring)
    checkSkew(state.skewMillis)
    const taken = takenIn(shared, said)
    const isPartial = taken.left.length > 0
    const added = newIn(taken.state, shared)
    const latest = latestClock(null, [said])
    const isOld = latest !== null && isAwaySince(readClock(latest)!.time) && added.entries.some(({ removedAt }) => (removedAt ?? null) === null)
    const entries = recordsOfEntries(added)
    const rows = await Promise.all(entries.map((records, index) => sealRow(state.lastCounter + 1 + index, records, own, own.keyring)))
    const next = await sealState(taken.state, kept.key)
    const seen = new Map(state.covered)
    // What was left out is still to be read where the devices told it.
    if (!isPartial) for (const [author, counters] of covered) seen.set(author, joined(seen.get(author) ?? { max: 0, gaps: [] }, counters))
    await inTransaction('readwrite', ['device', 'waiting'], async (store) => {
      await checkHeld(store, own.keyring)
      for (const row of rows) await done(store('waiting').add(row))
      await keepState(store, next)
      await change(store, {
        covered: seen,
        lastCounter: state.lastCounter + rows.length,
        lastClock: clockFrom(state, said),
        // The dates of the file are those of its changes: they are not to be moved, whatever they say.
        settled: latestClock(state.settled, [said]),
        refused: isPartial ? state.refused : { ...refusedAfter(state.refused, covered), snapshots: state.refused.snapshots },
      })
    })
    return { isOld, isPartial }
  })

/** What `now` says and `before` did not, each with its own date. */
function newIn(now: Overlay, before: Overlay): ReceivedRecords {
  const names = (...parts: string[]) => JSON.stringify(parts)
  const writes = new Map(before.writes.map(({ record, field, value, clock }) => [names(record, field), JSON.stringify([value ?? null, clock])]))
  const additions = new Map(before.additions.map(({ record, element, tag, removedAt }) => [names(record, element, tag), removedAt ?? null]))
  return {
    fields: now.writes.filter(({ record, field, value, clock }) => writes.get(names(record, field)) !== JSON.stringify([value ?? null, clock])),
    entries: now.additions.filter(({ record, element, tag, removedAt }) => additions.get(names(record, element, tag)) !== (removedAt ?? null)),
  }
}
