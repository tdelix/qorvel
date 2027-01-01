import { hex, type Bytes } from '../crypto/bytes.ts'
import type { Identifier } from '../crypto/identifier.ts'
import type { Keyring } from '../crypto/keyring.ts'
import { KeyringMoved, keptKeyrings, openOwnDevice, takeKeyrings, type OwnDevice } from '../device-store.ts'
import { filesOf, forgetPosition, journalPosition, keepSent, keptFile, keepSkew, nextToSend, noteEnd, receivePage, replaceWaiting, stillWaiting, takeBranch, takeUpLater, takeUpRefused, WaitingMoved } from '../journal-store.ts'
import type { JournalWarning } from './entry-reader.ts'
import { askToRefuse } from '../refused-store.ts'
import { pendingRemovals, settleChoice } from '../removal-store.ts'
import { dropUnneeded } from '../unneeded-files.ts'
import { receiveNone, receiveSnapshot, wasAway } from '../snapshot-store.ts'
import { EntriesNotSent, sendEntries } from './entry-sender.ts'
import { followKeyring, type KeyringIssue } from './keyring-follower.ts'
import { publishSnapshot } from './publish-snapshot.ts'
import { removeDevices } from './removal.ts'
import { StorageRefusal } from './storage.ts'
import { entriesAtOnce, type JournalPage, type VaultStorage } from './vault-storage.ts'

/** How many times an exchange starts again because the keyring changed under it, or another tab wrote. */
const mostTries = 5

export type ExchangeStorage = Pick<VaultStorage, 'vault' | 'keyring' | 'keyringVersion' | 'readSince' | 'append' | 'snapshots' | 'attachment' | 'putAttachment' | 'dropAttachment' | 'skewMillis' | 'dropDevice' | 'swapKeyring' | 'publishSnapshot'>

/** `issue` is why nothing may be read or written, null when all is done. `warnings` are of what was read now. */
export type Exchanged = {
  issue: KeyringIssue | null
  warnings: Set<JournalWarning>
  /** In how many milliseconds the snapshot is to be tried again that the storage could not take now, if any: all else is done. */
  retryIn?: number
}

/** Something moved under the exchange: what is done stays, and the rest is to be done from what is kept now. */
class StartAgain extends Error {
  override readonly name = 'StartAgain'
}

/**
 * Brings this device and `storage` level: follows the keyring, reads the journal to its end, takes out the devices that the user wants out, then sends what waits,
 * and publishes a snapshot when the vault key is new. Each step is kept before the next one:
 * wherever it is cut, another exchange goes on from there. `allowed` is as for `followKeyring`. Fails as the storage does, and with `WrongClock`.
 */
export async function exchange(storage: ExchangeStorage, allowed?: Uint8Array): Promise<Exchanged> {
  const warnings = new Set<JournalWarning>()
  const dropped = new Set<Identifier>()
  for (let tries = 1; ; tries++) {
    const own = await openOwnDevice()
    if (!own) throw new Error('no keyring is kept')
    // Another tab may have left the vault of this storage, then joined another one, without this page having heard of it.
    if (own.keyring.vault !== storage.vault) {
      own.keyring.close()
      throw new Error('this storage is of another vault')
    }
    const held = { current: own.keyring }
    try {
      const removed = await pendingRemovals()
      // At once: one that still writes there could put anything in the place of the keyring that is to come.
      for (const device of removed) {
        if (device === own.identifier || dropped.has(device)) continue
        await askToRefuse(storage.vault, [device], () => storage.dropDevice(device))
        dropped.add(device)
      }
      const issue = await follow(storage, own, held, allowed)
      if (issue) return { issue, warnings }
      const active = new Set(held.current.body.devices.filter(({ seen }) => !seen).map(({ identifier }) => identifier))
      if (await settleChoice(storage.vault, active)) throw new StartAgain()
      await readJournal(storage, own, held.current, warnings)
      if (await removeDevices(storage, own, held.current, removed)) throw new StartAgain()
      await sendWaiting(storage, own, held, removed, warnings)
      await dropUnneeded(storage)
      const published = await publishSnapshot(storage, own, held.current)
      if (published === 'moved') throw new StartAgain()
      // The one that was left out is there no more.
      if (published === 'published') warnings.delete('refusedSnapshot')
      return { issue, warnings, ...(typeof published === 'object' && published) }
    } catch (error) {
      const isMoved = error instanceof StartAgain || error instanceof KeyringMoved || error instanceof WaitingMoved || (error instanceof EntriesNotSent && error.reason !== 'tries')
      if (!isMoved || tries === mostTries) throw error
    } finally {
      held.current.close()
      if (storage.skewMillis !== null) await keepSkew(storage.skewMillis)
    }
  }
}

/** The keyring that is held, whichever step changes it. */
type Held = { current: Keyring }

async function follow(storage: ExchangeStorage, { reader, signer }: OwnDevice, held: Held, allowed: Uint8Array | undefined): Promise<KeyringIssue | null> {
  const former = held.current
  const followed = await followKeyring(storage, { held: former, kept: await keptKeyrings(), reader, ...(allowed && { allowed }) })
  if (followed.taken.length > 0) {
    try {
      if (followed.common < former.version) await takeBranch(former, followed, signer)
      else await takeKeyrings(former, followed.taken)
    } catch (error) {
      followed.keyring.close()
      throw error
    }
    held.current = followed.keyring
    former.close()
  }
  return followed.issue
}

/**
 * Reads the journal to its end. The latest snapshot goes first when nothing is read yet, or nothing was for long: the journal then goes on from it. It otherwise
 * comes last, for what it stands for may be gone from the journal.
 */
async function readJournal(storage: ExchangeStorage, own: OwnDevice, keyring: Keyring, warnings: Set<JournalWarning>): Promise<void> {
  const warn = (warning: JournalWarning) => void warnings.add(warning)
  await takeUpLater(keyring)
  await takeUpRefused(keyring)
  const isAway = await wasAway()
  const checkInForce = async () => {
    if (hex(await storage.keyring()) !== hex(keyring.bytes)) throw new StartAgain()
  }
  const takeSnapshot = async (snapshot: NonNullable<JournalPage['snapshot']>) => {
    const taken = await receiveSnapshot(storage, own.identifier, keyring, snapshot, { isKeyringLast: false, isAway, warn })
    if (taken !== 'keyringBehind') return taken
    await checkInForce()
    return receiveSnapshot(storage, own.identifier, keyring, snapshot, { isKeyringLast: true, isAway, warn })
  }
  for (let isForgotten = false; ; ) {
    const position = await journalPosition()
    let page
    try {
      page = await storage.readSince(keyring, position)
    } catch (error) {
      // Once: a storage that knows none of its own positions is not to be asked for ever.
      if (!(error instanceof StorageRefusal) || !error.is(400, 'cursor_invalid') || position === null || isForgotten) throw error
      isForgotten = true
      await forgetPosition(keyring)
      continue
    }
    const isKeyringLast = page === null
    if (!page) {
      await checkInForce()
      // Nobody has a later one: what is of a later key waits.
      page = (await storage.readSince(keyring, position, { isKeyringLast }))!
    }
    if (page.snapshot && (position === null || isAway) && (await takeSnapshot(page.snapshot)) !== 'done') continue
    if (!page.snapshot && position === null) await receiveNone(storage, keyring)
    let received = await receivePage(own, keyring, position, page, { isKeyringLast, warn })
    if (received === 'keyringBehind') {
      await checkInForce()
      // An author that it does not know is not of the household.
      received = await receivePage(own, keyring, position, page, { isKeyringLast: true, warn })
    }
    if (received === 'keyringBehind') throw new StartAgain()
    // Another tab reads too: from where it is now.
    if (received === 'moved') continue
    if (!page.hasMore) {
      if (!page.snapshot || (await takeSnapshot(page.snapshot)) === 'done') break
      continue
    }
    // It would be asked the same thing again and again.
    if (page.cursor === position) throw new StorageRefusal(200)
  }
  for (const missing of await noteEnd(keyring)) warn(missing)
}

/** `removed` are the devices that have no place any more: when the user takes another one out meanwhile, what is still to be sent waits for the key that it does not have. */
async function sendWaiting(storage: ExchangeStorage, own: OwnDevice, held: Held, removed: ReadonlySet<Identifier>, warnings: Set<JournalWarning>): Promise<void> {
  const { reader, signer } = own
  while (true) {
    const entries = await nextToSend(own, held.current, storage.skewMillis, entriesAtOnce)
    if (entries.length === 0) return
    if ([...(await pendingRemovals())].some((device) => !removed.has(device))) throw new StartAgain()
    /** `entries`, as they are now sealed. */
    let sent: Bytes[] = entries
    await sendEntries(
      withFiles(storage),
      held.current,
      entries,
      {
        reader,
        signer,
        kept: keptKeyrings,
        async hold(taken) {
          await takeKeyrings(held.current, taken)
          held.current.close()
          held.current = taken.at(-1)!
        },
        async catchUp(keyring, waiting) {
          await readJournal(storage, own, keyring, warnings)
          return (sent = await stillWaiting(waiting))
        },
        async replace(former, next) {
          await replaceWaiting(former, next)
          sent = sent.map((entry) => next[former.indexOf(entry)] ?? entry)
        },
      },
    )
    await keepSent(sent)
  }
}

/**
 * `storage`, told of the attachments that the entries name. One that it has no more, for the entry came too long after it, is sent again from here, then the entries
 * as they were: nobody is asked for the file.
 */
const withFiles = (storage: ExchangeStorage): Pick<VaultStorage, 'append' | 'keyring' | 'keyringVersion'> => ({
  keyring: () => storage.keyring(),
  keyringVersion: (version) => storage.keyringVersion(version),
  async append(held, entries, options) {
    const files = await filesOf(entries)
    const append = () => storage.append(held, entries, { ...options, files })
    try {
      return await append()
    } catch (error) {
      if (files.length === 0 || !(error instanceof StorageRefusal) || !error.is(409, 'blob_missing')) throw error
    }
    for (const file of files) {
      const sealed = await keptFile(file)
      // Another tab had these entries sent meanwhile.
      if (!sealed) throw new StartAgain()
      await storage.putAttachment(file, sealed)
    }
    return append()
  },
})
