import { randomBytes, type Bytes } from './crypto/bytes.ts'
import type { Signer } from './crypto/ed25519.ts'
import { identifierOf, type Identifier } from './crypto/identifier.ts'
import { entryBody, entryEpoch, entryIdentifier, openEntry, sealEntry, sealEntryAgain } from './crypto/journal-entry.ts'
import { SealedKeyring, type Keyring } from './crypto/keyring.ts'
import { RefusedBytes } from './crypto/refused.ts'
import { done, inTransaction, type Stores } from './database.ts'
import { checkHeld, KeyringMoved, openOwnDevice, replaceKeyrings } from './device-store.ts'
import type { Followed } from './sync/keyring-follower.ts'
import type { JournalPage } from './sync/vault-storage.ts'

const stateName = 'journal'

/** Where this device stands. `position` is where to go on reading from, null to read from the start. `lastCounter` is the number of its last entry. */
type JournalState = { position: string | null; lastCounter: number; snapshot: JournalPage['snapshot'] }

/** An entry that the storage has, as sealed as it came. `counter` is for those of this device alone. */
type JournalRow = { identifier: Identifier; sealed: Bytes; counter?: number }

/** An entry of this device that the storage may not have. */
type WaitingRow = { counter: number; sealed: Bytes }

/** Changed by another tab between two transactions. */
class Overtaken extends Error {
  override readonly name = 'Overtaken'
}

/** How many times something is made again because another tab wrote meanwhile. */
const mostTries = 10

/**
 * Makes an entry of `records` and keeps it until the storage has it. Its number is on the disk with it: no other entry ever takes it. Fails when this device
 * is of no vault.
 */
export function writeEntry(records: unknown[]): Promise<void> {
  return unlessOvertaken(async () => {
    const own = await openOwnDevice()
    if (!own) throw new Error('no keyring is kept')
    const { identifier, signer, keyring } = own
    try {
      const { lastCounter } = await inTransaction('readonly', ['device'], readState)
      const counter = lastCounter + 1
      const place = { vault: keyring.vault, identifier: identifierOf(randomBytes(16)), epoch: keyring.epoch }
      const sealed = await sealEntry(entryBody(identifier, counter, records), place, keyring.vaultKey, signer)
      await inTransaction('readwrite', ['device', 'waiting'], async (store) => {
        const state = await readState(store)
        if (state.lastCounter !== lastCounter) throw new Overtaken()
        // Under a key given up meanwhile it would be read by nobody.
        await checkHeld(store, keyring).catch((error) => Promise.reject(error instanceof KeyringMoved ? new Overtaken() : error))
        await done(store('waiting').add({ counter, sealed } satisfies WaitingRow))
        await done(store('device').put({ ...state, lastCounter: counter } satisfies JournalState, stateName))
      })
    } finally {
      keyring.close()
    }
  })
}

export const journalPosition = (): Promise<string | null> => inTransaction('readonly', ['device'], async (store) => (await readState(store)).position)

/** Has the journal read from its start: the storage does not know the position any more. */
export const forgetPosition = (held: Keyring): Promise<void> =>
  inTransaction('readwrite', ['device'], async (store) => {
    await checkHeld(store, held)
    await done(store('device').put({ ...(await readState(store)), position: null } satisfies JournalState, stateName))
  })

/**
 * Keeps `page`, read under `held` from the position `from`, and where it ends, together. An entry that is there already stays as it is, and one that waited
 * waits no more: the storage has it. False, with nothing kept, when another tab went on from `from` meanwhile.
 */
export const keepPage = (held: Keyring, from: string | null, { entries, cursor, snapshot }: Pick<JournalPage, 'entries' | 'cursor' | 'snapshot'>): Promise<boolean> =>
  inTransaction('readwrite', ['device', 'journal', 'waiting'], async (store) => {
    await checkHeld(store, held)
    const state = await readState(store)
    if (state.position !== from) return false
    const waiting = new Map((await readWaiting(store)).map(({ counter, sealed }) => [entryIdentifier(sealed), counter]))
    for (const sealed of entries) {
      // Whoever could write to the storage put anything there.
      const identifier = isEntry(sealed) ? entryIdentifier(sealed) : null
      if (identifier) await keepRow(store, sealed, waiting.get(identifier))
    }
    await done(store('device').put({ ...state, position: cursor, snapshot: snapshot ?? state.snapshot } satisfies JournalState, stateName))
    return true
  })

/** The entries of the journal kept here, in the order they came. */
export const journalEntries = (): Promise<Bytes[]> =>
  inTransaction('readonly', ['journal'], async (store) => (await done<JournalRow[]>(store('journal').getAll())).map(({ sealed }) => sealed))

/** Those to send next, `most` at most, the oldest first. The journal is read before: what the storage has already does not wait any more. */
export const nextToSend = (most: number): Promise<Bytes[]> => inTransaction('readonly', ['waiting'], async (store) => (await readWaiting(store)).slice(0, most).map(({ sealed }) => sealed))

/** Those of `entries` that wait still. */
export const stillWaiting = (entries: Bytes[]): Promise<Bytes[]> =>
  inTransaction('readonly', ['waiting'], async (store) => {
    const waiting = new Set((await readWaiting(store)).map(({ sealed }) => entryIdentifier(sealed)))
    return entries.filter((entry) => waiting.has(entryIdentifier(entry)))
  })

/** Keeps `next`, the same entries sealed again, in the place of `former`. Fails, with nothing written, when one of them does not wait any more. */
export const replaceWaiting = (former: Bytes[], next: Bytes[]): Promise<void> =>
  inTransaction('readwrite', ['waiting'], async (store) => {
    const waiting = new Map((await readWaiting(store)).map(({ counter, sealed }) => [entryIdentifier(sealed), counter]))
    for (const [index, entry] of former.entries()) {
      const counter = waiting.get(entryIdentifier(entry))
      if (counter === undefined) throw new WaitingMoved()
      await done(store('waiting').put({ counter, sealed: next[index]! } satisfies WaitingRow))
    }
  })

/** The storage has `entries`: they go to the journal. Those that another tab sealed again meanwhile are others, and wait still. */
export const keepSent = (entries: Bytes[]): Promise<void> =>
  inTransaction('readwrite', ['journal', 'waiting'], async (store) => {
    const waiting = new Map((await readWaiting(store)).map(({ counter, sealed }) => [entryIdentifier(sealed), counter]))
    for (const sealed of entries) {
      const counter = waiting.get(entryIdentifier(sealed))
      if (counter !== undefined) await keepRow(store, sealed, counter)
    }
  })

/**
 * Takes the branch that won, as `followKeyring` gave it, in the place of what came after the last keyring in common, up to `held`. All in one transaction:
 * what this device wrote under the keys given up waits again, sealed under the new one, whether the storage had it or not. The others do the same of what
 * they wrote. The journal is to be read from its start: what was written on the branch that won may stand before the position.
 */
export function takeBranch(held: Keyring, { keyring, taken, common }: Followed, signer: Signer): Promise<void> {
  return unlessOvertaken(async () => {
    const { epoch, own, waiting } = await inTransaction('readonly', ['device', 'journal', 'waiting'], async (store) => {
      const { versions } = await checkHeld(store, held)
      const shared = versions.find(({ version }) => version === common)
      if (!shared) throw new RangeError('the keyring in common is one of those kept')
      return { epoch: new SealedKeyring(shared.bytes).epoch, own: await readOwn(store), waiting: await readWaiting(store) }
    })
    // What was given up before is there more than once: the last one alone counts, and one that waits comes after all.
    const last = new Map([...own, ...waiting].map(({ counter, sealed }) => [counter, sealed]))
    const lost = [...last].filter(([, sealed]) => entryEpoch(sealed) > epoch)
    const again = await Promise.all(lost.map(async ([counter, sealed]) => ({ counter, sealed: await sealEntryAgain(sealed, keyring, signer, held) }) satisfies WaitingRow))

    await inTransaction('readwrite', ['device', 'journal', 'waiting'], async (store) => {
      const isSame = namesOf(await readOwn(store)) === namesOf(own) && namesOf(await readWaiting(store)) === namesOf(waiting)
      if (!isSame) throw new Overtaken()
      await replaceKeyrings(store, held, common, taken)
      for (const row of again) await done(store('waiting').put(row))
      await done(store('device').put({ ...(await readState(store)), position: null, snapshot: null } satisfies JournalState, stateName))
    })
  })
}

/** What this device wrote and that nobody else has, as far as it knows: an answer that was lost may have left some of it at the storage. */
export type Unsent = {
  /** The number of each entry, for `leaveVault` to know that this was seen. */
  counters: number[]
  /** What these entries say, for the user to be told; null when they cannot be read. */
  records: unknown[] | null
}

/**
 * What is lost if this device leaves its vault now. It is read with the keyring kept, even when that one is not in force any more. A browser whose vault does
 * not open any more can leave it too: it then knows how much is lost, not what.
 */
export async function unsentChanges(): Promise<Unsent> {
  const { counters, sealed } = await inTransaction('readonly', ['waiting'], async (store) => {
    const waiting = await readWaiting(store)
    return { counters: waiting.map(({ counter }) => counter), sealed: waiting.map((row) => row.sealed) }
  })
  let keyring: Keyring | undefined
  try {
    keyring = (await openOwnDevice())?.keyring
    return { counters, records: sealed.flatMap((entry) => recordsOf(entry, keyring!)) }
  } catch {
    return { counters, records: null }
  } finally {
    keyring?.close()
  }
}

function recordsOf(sealed: Bytes, keyring: Keyring): unknown[] {
  const vaultKey = keyring.vaultKeyOf(entryEpoch(sealed))
  if (!vaultKey) throw new RefusedBytes('epoch')
  try {
    return openEntry(sealed, keyring.vault, vaultKey, (name) => keyring.signingKeyOf(name)).records
  } finally {
    vaultKey.close()
  }
}

/** Something was written that `agreed` does not say. Nothing was erased. */
export class MoreUnsent extends Error {
  override readonly name = 'MoreUnsent'

  constructor() {
    super('more changes would be lost than was agreed to')
  }
}

/**
 * Erases all that this browser keeps of its vault, its own keys included, in one transaction: all of it or nothing, whatever becomes of the page. It opens
 * nothing of the vault any more, and comes back as a new device. `agreed` is what the user was told is lost: more than that, and nothing is erased; less is
 * no matter, it was sent meanwhile. A tab that works on the vault fails at its next writing.
 *
 * Never to be done because `followKeyring` says `leftOut` alone: whoever stole a device says so too, and the 24 words then give this one its place back.
 */
export const leaveVault = (agreed: Pick<Unsent, 'counters'>): Promise<void> =>
  inTransaction('readwrite', ['device', 'journal', 'waiting'], async (store) => {
    if ((await readWaiting(store)).some(({ counter }) => !agreed.counters.includes(counter))) throw new MoreUnsent()
    for (const name of ['device', 'journal', 'waiting'] as const) await done(store(name).clear())
  })

const readState = async (store: Stores): Promise<JournalState> => (await done<JournalState | undefined>(store('device').get(stateName))) ?? { position: null, lastCounter: 0, snapshot: null }
const readWaiting = (store: Stores): Promise<WaitingRow[]> => done(store('waiting').getAll())
/** The rows of this device: the others have no counter, and are not in the index. */
const readOwn = (store: Stores): Promise<(JournalRow & { counter: number })[]> => done(store('journal').index('counter').getAll())
const namesOf = (rows: { sealed: Bytes }[]): string => rows.map(({ sealed }) => entryIdentifier(sealed)).join()

/** Keeps `sealed`, that the storage has, once; `counter` is that under which it waited, if it did. */
async function keepRow(store: Stores, sealed: Bytes, counter: number | undefined): Promise<void> {
  const identifier = entryIdentifier(sealed)
  if (counter !== undefined) await done(store('waiting').delete(counter))
  if ((await done(store('journal').index('identifier').getKey(identifier))) !== undefined) return
  await done(store('journal').add({ identifier, sealed, ...(counter !== undefined && { counter }) } satisfies JournalRow))
}

/** Another tab sent, or sealed again, what this one was about to. Nothing was written. */
export class WaitingMoved extends Error {
  override readonly name = 'WaitingMoved'

  constructor() {
    super('an entry does not wait any more')
  }
}

function isEntry(sealed: Uint8Array): boolean {
  try {
    entryEpoch(sealed)
    return true
  } catch (error) {
    if (error instanceof RefusedBytes) return false
    throw error
  }
}

async function unlessOvertaken(act: () => Promise<void>): Promise<void> {
  for (let tries = 1; ; tries++) {
    try {
      return await act()
    } catch (error) {
      if (!(error instanceof Overtaken) || tries === mostTries) throw error
    }
  }
}
