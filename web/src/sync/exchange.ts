import { hex, type Bytes } from '../crypto/bytes.ts'
import type { Keyring } from '../crypto/keyring.ts'
import { KeyringMoved, keptKeyrings, openOwnDevice, takeKeyrings, type OwnDevice } from '../device-store.ts'
import { forgetPosition, journalPosition, keepPage, keepSent, nextToSend, replaceWaiting, stillWaiting, takeBranch, WaitingMoved } from '../journal-store.ts'
import { EntriesNotSent, sendEntries } from './entry-sender.ts'
import { followKeyring, type KeyringIssue } from './keyring-follower.ts'
import { StorageRefusal } from './storage.ts'
import type { VaultStorage } from './vault-storage.ts'

/** How many times an exchange starts again because the keyring changed under it, or another tab wrote. */
const mostTries = 5
const entriesAtOnce = 20

export type ExchangeStorage = Pick<VaultStorage, 'keyring' | 'keyringVersion' | 'readSince' | 'append'>

/** Something moved under the exchange: what is done stays, and the rest is to be done from what is kept now. */
class StartAgain extends Error {
  override readonly name = 'StartAgain'
}

/**
 * Brings this device and `storage` level: follows the keyring, reads the journal to its end, then sends what waits. Each step is kept before the next one:
 * wherever it is cut, another exchange goes on from there. Gives why nothing may be read or written, null when all is done. `allowed` is as for
 * `followKeyring`. Fails as the storage does.
 */
export async function exchange(storage: ExchangeStorage, allowed?: Uint8Array): Promise<KeyringIssue | null> {
  for (let tries = 1; ; tries++) {
    const own = await openOwnDevice()
    if (!own) throw new Error('no keyring is kept')
    const held = { current: own.keyring }
    try {
      const issue = await follow(storage, own, held, allowed)
      if (issue) return issue
      await readJournal(storage, held.current)
      await sendWaiting(storage, own, held)
      return null
    } catch (error) {
      const isMoved = error instanceof StartAgain || error instanceof KeyringMoved || error instanceof WaitingMoved || (error instanceof EntriesNotSent && error.reason !== 'tries')
      if (!isMoved || tries === mostTries) throw error
    } finally {
      held.current.close()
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

async function readJournal(storage: ExchangeStorage, keyring: Keyring): Promise<void> {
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
    if (!page) {
      if (hex(await storage.keyring()) !== hex(keyring.bytes)) throw new StartAgain()
      // Nobody has a later one: whoever wrote that is not of the household.
      page = await storage.readSince(keyring, position, { isKeyringLast: true })
    }
    if (!page || !(await keepPage(keyring, position, page))) throw new StartAgain()
    if (!page.hasMore) return
    // It would be asked the same thing again and again.
    if (page.cursor === position) throw new StorageRefusal(200)
  }
}

async function sendWaiting(storage: ExchangeStorage, { reader, signer }: OwnDevice, held: Held): Promise<void> {
  while (true) {
    const entries = await nextToSend(entriesAtOnce)
    if (entries.length === 0) return
    /** `entries`, as they are now sealed. */
    let sent: Bytes[] = entries
    await sendEntries(
      storage,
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
          await readJournal(storage, keyring)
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
