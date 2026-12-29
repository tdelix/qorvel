import type { Bytes } from './crypto/bytes.ts'
import type { DeviceKeys } from './crypto/device-keys.ts'
import { deviceSigner } from './crypto/ed25519.ts'
import type { Identifier } from './crypto/identifier.ts'
import { areEqual, type Keyring } from './crypto/keyring.ts'
import type { Secret } from './crypto/secret.ts'
import { recordsOfEntries } from './changes.ts'
import { alone, done, inTransaction, storeNames, type Stores } from './database.ts'
import { checkHeld, KeyringMoved, replaceDevice, vaultHere, type OwnDevice } from './device-store.ts'
import type { Confirmed } from './devices/confirmed.ts'
import { keepToken, sealToken } from './device-token.ts'
import { change, isAwaySince, readAll, recordsOf, sealRow, type OwnRow } from './journal-store.ts'
import { namingFiles } from './naming-files.ts'
import { carryRemovals, noteLeftOut } from './removal-store.ts'
import { createStateKey, keepStateKey } from './shared-state.ts'
import { forgetTries } from './sync/join-tries.ts'
import { readRecords } from './sync/records.ts'

const takenOverName = 'takenOver'

export type Place = {
  device: Identifier
  keys: DeviceKeys
  /** What it starts from, the last one in force. */
  taken: Keyring[]
  /** Those that the user wanted out, and that are by the last of `taken`. */
  without: ReadonlySet<Identifier>
  /** Those that the user said to keep. */
  confirmed: Confirmed
  /** The caller closes it. */
  token: Secret
}

/**
 * Gives this browser `place`, all in one transaction. It is of no vault yet, or it is `former`, which its vault left out: that place is given up then, and all that this
 * browser knows is told again under the new one. What it knows stays, and what it had not sent with it. Fails, with nothing changed, when it is of a vault that is not `former`.
 */
export const takePlace = ({ device, keys, taken, without, confirmed, token }: Place, former: OwnDevice | null): Promise<void> =>
  alone(async () => {
    const keyring = taken.at(-1)!
    const [sealed, stateKey] = [await sealToken(token, { device, vault: keyring.vault }), await createStateKey()]
    const again = former && (await toldAgain(former, { identifier: device, signer: deviceSigner(keys.signing.privateKey) }, keyring))
    await inTransaction('readwrite', [...storeNames], async (store) => {
      if (former) {
        await checkHeld(store, former.keyring)
        await giveUp(store, former.identifier, again!)
        await carryRemovals(store, new Set(namesOf(keyring, false).filter((name) => name !== device)))
      } else if (await vaultHere(store)) throw new KeyringMoved()
      await keepStateKey(store, stateKey)
      await keepToken(store, sealed)
      await replaceDevice(store, device, keys, taken)
      await noteLeftOut(store, without, confirmed, new Set(namesOf(taken[0]!, true)))
      await forgetTries(store)
    })
  })

const namesOf = ({ body }: Keyring, areOut: boolean) => body.devices.filter(({ seen }) => (seen !== null) === areOut).map(({ identifier }) => identifier)

/**
 * All that this browser knows, in entries of the device `self`. One that was away for long tells what it had not sent alone: the rest may have been removed since, and forgotten.
 * The files that wait leave with the entries that name them now.
 */
async function toldAgain(former: OwnDevice, self: Pick<OwnDevice, 'identifier' | 'signer'>, keyring: Keyring): Promise<OwnRow[]> {
  const { state, shared, waiting } = await readAll(former.keyring)
  const said = isAwaySince(state.readAt) ? readRecords(waiting.flatMap(({ sealed }) => recordsOf(sealed, former.keyring))) : { fields: shared.writes, entries: shared.additions }
  const entries = recordsOfEntries(said)
  const rows = await Promise.all(entries.map((records, index) => sealRow(index + 1, records, self, keyring)))
  return namingFiles(rows, entries, waiting.flatMap(({ files }) => files ?? []))
}

/**
 * What `former` wrote counts as read, sent or not: a snapshot that does not have it says nothing of whether it was removed. The journal is read from its start: what was
 * written on another branch of the keyring may stand before the position. A file that nothing of `again` names is kept no more.
 */
async function giveUp(store: Stores, former: Identifier, again: OwnRow[]): Promise<void> {
  for (const name of ['sent', 'waiting'] as const) {
    for (const { counter, hash } of await done<OwnRow[]>(store(name).getAll())) await done(store('seen').put(hash, [former, counter]))
    await done(store(name).clear())
  }
  for (const row of again) await done(store('waiting').add(row))
  const named = new Set(again.flatMap(({ files }) => files ?? []))
  for (const file of await done(store('files').getAllKeys())) if (!named.has(file as Identifier)) await done(store('files').delete(file))
  await change(store, { position: null, laterKey: null, lastCounter: again.length, isPartial: null })
}

/**
 * Has the snapshot whose header has this hash be read though whoever made it has no place any more: this browser takes that place away as it joins, before it read anything. To be done before
 * the storage hears of it: the next try, if this one is cut, finds that place gone.
 */
export const takeOver = (hash: Bytes): Promise<void> => inTransaction('readwrite', ['device'], async (store) => void (await done(store('device').put(hash, takenOverName))))

/** Whether the snapshot whose header has this hash is one that this browser took over as it joined. */
export const isTakenOver = async (store: Stores, hash: Bytes): Promise<boolean> => {
  const kept = await done<Bytes | undefined>(store('device').get(takenOverName))
  return kept !== undefined && areEqual(kept, hash)
}
