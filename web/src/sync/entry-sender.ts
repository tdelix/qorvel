import type { Bytes } from '../crypto/bytes.ts'
import type { Signer } from '../crypto/ed25519.ts'
import { entryEpoch, sealEntryAgain } from '../crypto/journal-entry.ts'
import type { KeptKeyring, Keyring, KeyringReader } from '../crypto/keyring.ts'
import { followKeyring } from './keyring-follower.ts'
import type { VaultStorage } from './vault-storage.ts'

/** How many times the keyring may change under a sending before it is given up. */
const mostTries = 3

/** What this device keeps, that a sending changes. */
export type Outgoing = {
  reader: KeyringReader
  signer: Signer
  /** Every keyring this device accepted, the one held last. */
  kept(): Promise<KeptKeyring[]>
  /** Keeps `taken` after the one held, which it closes. The last one takes its place. */
  hold(taken: Keyring[]): Promise<void>
  /** Reads the journal to its end under `keyring`, and gives those of `entries` that are not in it. */
  catchUp(keyring: Keyring, entries: Bytes[]): Promise<Bytes[]>
  /** Keeps `next`, the same entries sealed again, in the place of `former`. They are to be sent as they are kept: sealed once more, they would be there twice. */
  replace(former: Bytes[], next: Bytes[]): Promise<void>
}

/** The entries wait still, and are to be kept: nobody has them. */
export class EntriesNotSent extends Error {
  override readonly name = 'EntriesNotSent'
  readonly reason: 'keyring' | 'branch' | 'tries'

  constructor(reason: EntriesNotSent['reason']) {
    super(
      {
        keyring: 'the keyring in force does not follow from the one held',
        branch: 'another branch of the keyring won: what was sealed on this one is to be sealed again first',
        tries: `the keyring changed ${mostTries} times while the entries were sent`,
      }[reason],
    )
    this.reason = reason
  }
}

/**
 * Sends `entries` of this device, 100 at most, under the keyring in force, whatever it becomes meanwhile. When the vault key changed, the keyring is followed and the
 * journal read first, then what is still to be sent is sealed under the new key: what was refused is never sent again as it was.
 *
 * `isAgain` tells that they may have been sent before, which is so of any sending that did not end: they are then sent as they were first, and sealed again only once the
 * storage says that it has none of them. Fails as the storage does, or with `EntriesNotSent`.
 */
export async function sendEntries(
  storage: Pick<VaultStorage, 'append' | 'keyring' | 'keyringVersion'>,
  held: Keyring,
  entries: Bytes[],
  outgoing: Outgoing,
  { isAgain = false } = {},
): Promise<void> {
  let [keyring, waiting] = [held, entries]
  for (let tries = 0; tries < mostTries && waiting.length > 0; tries++) {
    const isOfNow = waiting.every((entry) => entryEpoch(entry) === keyring.epoch)
    const asItWas = isAgain && tries === 0
    if ((isOfNow || asItWas) && (await storage.append(keyring, waiting, { isAgain: asItWas }))) return
    const followed = await followKeyring(storage, { held: keyring, kept: await outgoing.kept(), reader: outgoing.reader })
    if (followed.common < keyring.version) {
      // The entries may bear an epoch that both branches have, each with its own key: under the new one they would be sent for nobody to open.
      followed.keyring.close()
      throw new EntriesNotSent('branch')
    }
    if (followed.taken.length > 0) await outgoing.hold(followed.taken)
    keyring = followed.keyring
    if (followed.issue) throw new EntriesNotSent('keyring')
    waiting = await sealedUnder(keyring, await outgoing.catchUp(keyring, waiting), outgoing)
  }
  if (waiting.length > 0) throw new EntriesNotSent('tries')
}

async function sealedUnder(keyring: Keyring, entries: Bytes[], { signer, replace }: Outgoing): Promise<Bytes[]> {
  const former = entries.filter((entry) => entryEpoch(entry) !== keyring.epoch)
  if (former.length === 0) return entries
  const next = await Promise.all(former.map((entry) => sealEntryAgain(entry, keyring, signer)))
  await replace(former, next)
  return entries.map((entry) => next[former.indexOf(entry)] ?? entry)
}
