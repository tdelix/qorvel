import { hex, type Bytes } from '../../src/crypto/bytes.ts'
import { ed25519PublicKey } from '../../src/crypto/ed25519.ts'
import { entryEpoch, entryIdentifier, openEntry } from '../../src/crypto/journal-entry.ts'
import { Keyring } from '../../src/crypto/keyring.ts'
import { sha256 } from '../../src/crypto/hash.ts'
import { x25519PublicKey } from '../../src/crypto/x25519.ts'
import { done, inTransaction } from '../../src/database.ts'
import { enrolDeviceKeys, keepKeyring, openKeptKeyring, readDeviceKeys, type KeptKeyrings } from '../../src/device-store.ts'
import { journalEntries, journalPosition, keepPage, leaveVault, nextToSend, unsentChanges, writeEntry } from '../../src/journal-store.ts'
import { exchange, type ExchangeStorage } from '../../src/sync/exchange.ts'
import { StorageRefusal } from '../../src/sync/storage.ts'
import { VaultStorage, type HeldKeyring, type JournalPage } from '../../src/sync/vault-storage.ts'
import { asDeviceKey, bytes, secret } from '../crypto/assert.ts'
import { firstKeyring, keyringAfter, member, start, vault, words, type Change } from '../crypto/household.ts'

const [here, phone] = [member('1'), member('2')]
const code = words('1')

/** Where the next cut falls, if any. Everything fails from there on, as it does for a page that is gone, until `revive`. */
const cut = { at: Infinity, steps: 0, isDead: false }
class Cut extends Error {}
function step(): void {
  if (cut.isDead || ++cut.steps === cut.at) {
    cut.isDead = true
    throw new Cut('cut')
  }
}
function revive(at = Infinity): void {
  Object.assign(cut, { at, steps: 0, isDead: false })
}

// Every write of the site is a step, before it is made and once it is: the transaction is given up then.
for (const name of ['put', 'add', 'delete', 'clear'] as const) {
  const write = IDBObjectStore.prototype[name] as (...given: unknown[]) => IDBRequest
  IDBObjectStore.prototype[name] = function (this: IDBObjectStore, ...given: unknown[]) {
    step()
    return write.apply(this, given)
  } as never
}
// So is the start of a transaction, when the one before is on the disk and nothing followed.
const transactionOf = IDBDatabase.prototype.transaction
IDBDatabase.prototype.transaction = function (this: IDBDatabase, ...given: Parameters<typeof transactionOf>) {
  step()
  return transactionOf.apply(this, given)
}

/** Holds what the server holds, and refuses what it does. */
class Storage implements ExchangeStorage {
  keyrings: Bytes[] = []
  entries: Bytes[] = []
  appended = 0
  /** Entries sent though they were there. */
  repeated = 0
  /** Runs before each batch is looked at. */
  arriving = async () => {}

  async #answering<Answer>(act: () => Answer): Promise<Answer> {
    step()
    const answer = act()
    step()
    return answer
  }

  keyring = () => this.#answering(() => this.keyrings.at(-1)!.slice())
  keyringVersion = (version: number) => this.#answering(() => this.keyrings[version - 1]?.slice() ?? null)

  readSince = (held: HeldKeyring, cursor: string | null, { limit = 3, isKeyringLast = false } = {}) =>
    this.#answering((): JournalPage | null => {
      const from = Number(cursor ?? 0)
      const entries = this.entries.slice(from, from + limit)
      if (!isKeyringLast && entries.some((entry) => entryEpoch(entry) > held.epoch)) return null
      return { entries, cursor: String(from + entries.length), hasMore: from + entries.length < this.entries.length, snapshot: null }
    })

  append = async (held: HeldKeyring, entries: Bytes[], { isAgain = false } = {}) => {
    if (!isAgain && hex(await this.keyring()) !== hex(held.bytes)) return false
    await this.arriving()
    return this.#answering(() => {
      const known = new Set(this.entries.map(entryIdentifier))
      const isChanged = entries.some((entry) => this.entries.some((there) => entryIdentifier(there) === entryIdentifier(entry) && hex(there) !== hex(entry)))
      if (isChanged) throw new StorageRefusal(409, 'entry_exists')
      const fresh = entries.filter((entry) => !known.has(entryIdentifier(entry)))
      if (fresh.some((entry) => entryEpoch(entry) < this.epoch)) return false
      this.entries.push(...fresh)
      this.appended += fresh.length
      this.repeated += entries.length - fresh.length
      return true
    })
  }

  get epoch(): number {
    return new DataView(this.keyrings.at(-1)!.buffer).getUint32(21)
  }
}

let storage: Storage
let first: Bytes
let common: Keyring

const record = (counter: number) => ({ record: `r${counter}` })

/** An empty browser, as the device `here` of a new vault that `phone` is of too. */
async function begin(): Promise<void> {
  revive()
  await new Promise((resolve, reject) => Object.assign(indexedDB.deleteDatabase('qorvel'), { onsuccess: resolve, onerror: reject }))
  const pairs = {
    X25519: await asDeviceKey('X25519', bytes('a1'.repeat(32)), x25519PublicKey(secret('a1'.repeat(32))).slice()),
    Ed25519: await asDeviceKey('Ed25519', bytes(here.signingSeed), ed25519PublicKey(secret(here.signingSeed)).slice()),
  }
  const generate = crypto.subtle.generateKey
  crypto.subtle.generateKey = (async ({ name }: { name: keyof typeof pairs }) => pairs[name]) as never
  await enrolDeviceKeys()
  crypto.subtle.generateKey = generate
  first = await firstKeyring([here, phone], code)
  common = await start(first, code)
  storage = new Storage()
  storage.keyrings = [first]
  await keepKeyring(here.id, common)
}

const after = (change: Change) => keyringAfter(common, change)

/** Has the exchange send, and hear nothing of it. */
async function loseAnswer(): Promise<void> {
  const append = storage.append
  storage.append = async (...given) => {
    await append(...given)
    throw new Cut('the answer is lost')
  }
  await exchange(storage).catch(() => {})
  storage.append = append
}

/** The storage had an entry when the key changed, and this device does not know it. */
async function answerLost(): Promise<void> {
  await writeEntry([record(1)])
  await loseAnswer()
  await writeEntry([record(2)])
  storage.keyrings.push(await after({ by: phone, newKey: true }))
}

/** What waited when the key changed: the request that carried the first one was lost. */
async function keyChanged(): Promise<void> {
  await writeEntry([record(1)])
  await exchange(storage)
  await writeEntry([record(2)])
  storage.arriving = () => Promise.reject(new Cut('the request is lost'))
  await exchange(storage).catch(() => {})
  storage.arriving = async () => {}
  revive()
  await writeEntry([record(3)])
  storage.keyrings.push(await after({ by: phone, newKey: true }))
}

/** This device followed a branch that lost: one entry is of before it, one was sent there, the answer to another was lost, and one waits. */
async function branchLost(): Promise<void> {
  await writeEntry([record(1)])
  await exchange(storage)
  storage.keyrings.push(await after({ by: phone, newKey: true }))
  await writeEntry([record(2)])
  await exchange(storage)
  await writeEntry([record(3)])
  await loseAnswer()
  await writeEntry([record(4)])
  storage.keyrings = [first, await after({ by: code, newKey: true })]
}

/** As `branchLost`, and the branch that won loses in its turn. */
async function branchLostAgain(): Promise<void> {
  await branchLost()
  await exchange(storage)
  const last = hex(sha256(storage.keyrings.at(-1)!))
  let next: Bytes
  // Between two of the words, the smaller hash wins.
  do next = await after({ by: code, newKey: true })
  while (hex(sha256(next)) > last)
  storage.keyrings = [first, next]
}

/** An entry was sent on a branch that went further than the one that won; that one goes as far, then loses its last keyring. */
async function furtherBranchLost(): Promise<void> {
  const next = async (previous: Keyring, by: Change['by']) => (await previous.openNext(await keyringAfter(previous, { by, newKey: true }), phone.reader))!
  const ours = await next(common, phone)
  const won = await next(common, code)
  storage.keyrings = [first, ours.bytes, (await next(ours, phone)).bytes]
  await exchange(storage)
  await writeEntry([record(1)])
  await exchange(storage)
  storage.keyrings = [first, won.bytes]
  await exchange(storage)
  storage.keyrings = [first, won.bytes, (await next(won, phone)).bytes]
  await exchange(storage)
  await writeEntry([record(2)])
  await exchange(storage)
  storage.keyrings = [first, won.bytes, (await next(won, code)).bytes]
}

const scenes = { answerLost, keyChanged, branchLost, branchLostAgain, furtherBranchLost }

/** What the other devices read of the storage, and what this one keeps. */
async function outcome() {
  let inForce = common
  for (const sealed of storage.keyrings.slice(1)) inForce = (await inForce.openNext(sealed, phone.reader))!
  const read = storage.entries.flatMap((entry) => {
    const key = inForce.vaultKeyOf(entryEpoch(entry))
    try {
      const { counter, records } = openEntry(entry, vault, key!, (name) => inForce.signingKeyOf(name))
      return [[counter, (records[0] as { record: string }).record]]
    } catch {
      return []
    }
  })
  const names = (entries: Bytes[]) => entries.map(entryIdentifier).sort()
  const kept = await openKeptKeyring()
  const journal = names(await journalEntries())
  return {
    read: read.sort(([one], [other]) => Number(one) - Number(other)),
    isKeyringKept: hex(kept!.bytes) === hex(storage.keyrings.at(-1)!),
    waiting: (await nextToSend(100)).length,
    repeated: storage.repeated,
    isJournalWhole: String(journal) === String(names(storage.entries)),
  }
}

const actions = {
  /** Plays `scene`, then an exchange cut at the step `at` and another one that is not. Whether the cut fell in it, and how things are in the end. */
  cutAt: async (scene: keyof typeof scenes, at: number) => {
    await begin()
    await scenes[scene]()
    revive(at)
    const isCut = await exchange(storage).then(() => false, (error) => error instanceof Cut || cut.isDead || Promise.reject(error))
    revive()
    const issue = await exchange(storage)
    const appended = storage.appended
    // There is nothing left to do.
    await exchange(storage)
    return { isCut, issue, isDone: storage.appended === appended, ...(await outcome()) }
  },
  /** Several tabs write and exchange at once, while the branch changes. */
  allAtOnce: async () => {
    await begin()
    await branchLost()
    const failed: string[] = []
    const settle = (each: Promise<unknown>) => each.catch((error: Error) => failed.push(error.name))
    await Promise.all([...[5, 6, 7, 8].map(() => settle(writeEntry([{ record: 'more' }]))), settle(exchange(storage)), settle(exchange(storage)), settle(exchange(storage))])
    await exchange(storage)
    return { failed, ...(await outcome()) }
  },
  /** Another tab writes while this one seals again what the branch that lost had. */
  writtenMeanwhile: async () => {
    await begin()
    await branchLost()
    const sign = crypto.subtle.sign
    crypto.subtle.sign = async function (this: SubtleCrypto, ...given: Parameters<typeof sign>) {
      crypto.subtle.sign = sign
      await writeEntry([record(5)])
      return sign.apply(crypto.subtle, given)
    } as never
    await exchange(storage)
    return outcome()
  },
  /** A page that comes late: read from a position, then under a keyring, that are not those kept any more. */
  latePages: async () => {
    await begin()
    await writeEntry([record(1)])
    await exchange(storage)
    const [position, held] = [await journalPosition(), (await openKeptKeyring())!]
    const page = { entries: [], cursor: 'late', snapshot: null }
    const isKept = await keepPage(held, 'another', page)
    storage.keyrings.push(await after({ by: phone, newKey: true }))
    await exchange(storage)
    const refusal = await keepPage(held, await journalPosition(), page).then(() => 'kept', (error: Error) => error.name)
    return { isKept, refusal, isPositionKept: position !== 'late' && (await journalPosition()) !== 'late' }
  },
  /** A vault with a journal, a snapshot and two entries that wait: all there is to erase. */
  fill: async () => {
    await begin()
    await writeEntry([record(1)])
    await exchange(storage)
    const held = (await openKeptKeyring())!
    const snapshot = { attachment: here.id, header: new Uint8Array(9), covers: '1' }
    await keepPage(held, await journalPosition(), { entries: [], cursor: '1', snapshot })
    held.close()
    await writeEntry([record(2)])
    await writeEntry([record(3)])
  },
  begin_: () => begin(),
  /** As many gestures at once as moving a list about makes. How many of them were not kept. */
  writeMany: async (from: number, count: number) => {
    const ends = await Promise.allSettled(Array.from({ length: count }, (_, index) => writeEntry([record(from + index)])))
    return ends.filter(({ status }) => status === 'rejected').length
  },
  /** Another tab takes the next keyring while an exchange starts here. */
  keyringMoved: async () => {
    await begin()
    await writeEntry([record(1)])
    storage.keyrings.push(await after({ by: phone, newKey: true }))
    const reopen = Keyring.reopen
    Keyring.reopen = async (...given) => {
      const held = await reopen.apply(Keyring, given)
      Keyring.reopen = reopen
      await exchange(storage)
      return held
    }
    await exchange(storage)
    return outcome()
  },
  /** The storage, or whoever writes to it, puts other bytes under the name of an entry whose answer was lost. */
  altered: async () => {
    await begin()
    await writeEntry([record(1)])
    await loseAnswer()
    storage.entries[0] = storage.entries[0]!.map((byte, index) => (index === 60 ? byte ^ 1 : byte))
    await exchange(storage)
    storage.keyrings = [first, await after({ by: code, newKey: true })]
    await exchange(storage)
    return outcome()
  },
  unsent: () => unsentChanges(),
  /** Breaks the keyring kept, as nothing of the site does. */
  spoil: () =>
    inTransaction('readwrite', ['device'], async (store) => {
      const kept = await done<KeptKeyrings>(store('device').get('keyrings'))
      kept.versions.at(-1)!.bytes[100]! ^= 1
      await done(store('device').put(kept, 'keyrings'))
    }),
  leave: (counters: number[]) => leaveVault({ counters }),
  /** Leaves, cut at the step `at`. */
  leaveCutAt: async (at: number) => {
    const agreed = await unsentChanges()
    revive(at)
    const isCut = await leaveVault(agreed).then(() => false, () => true)
    revive()
    return isCut
  },
  /** How much each store holds. */
  sizes: async () => {
    const database = await new Promise<IDBDatabase>((resolve) => {
      const request = indexedDB.open('qorvel')
      request.onsuccess = () => resolve(request.result)
    })
    const sizes: Record<string, number> = {}
    for (const name of database.objectStoreNames) {
      const request = database.transaction(name).objectStore(name).count()
      sizes[name] = await new Promise((resolve) => (request.onsuccess = () => resolve(request.result)))
    }
    database.close()
    return sizes
  },
  /** An exchange that is stopped right after `during` asks of the storage, until `goOn`. How it ended, by the name of its error. */
  exchangeStopped: async (during: 'keyring' | 'readSince' | 'append') => {
    storage = new Storage()
    storage.keyrings = [(await openKeptKeyring())!.bytes]
    let reached = () => {}
    const isReached = new Promise<void>((resolve) => (reached = resolve))
    const go = new Promise<void>((resolve) => (goOn = resolve))
    const asked = storage[during] as (...given: unknown[]) => Promise<unknown>
    storage[during] = (async (...given: unknown[]) => {
      const answer = await asked(...given)
      reached()
      await go
      return answer
    }) as never
    ended = exchange(storage).then(() => 'done', (error: Error) => error.message)
    await isReached
  },
  goOn: async () => {
    goOn()
    return ended
  },
  /** The position is forgotten by a tab that held a keyring before the vault was left. */
  exchangePositionUnknown: async () => {
    storage = new Storage()
    const held = (await openKeptKeyring())!
    storage.keyrings = [held.bytes]
    storage.readSince = async () => {
      await leaveVault(await unsentChanges())
      throw new StorageRefusal(400, 'cursor_invalid')
    }
    return exchange(storage).then(() => 'done', (error: Error) => error.message)
  },
  /** A pairing that ends in this tab once another one left the vault. */
  keepAfterLeaving: async () => {
    const held = (await openKeptKeyring())!
    await leaveVault(await unsentChanges())
    return keepKeyring(here.id, held).then(() => 'kept', (error: Error) => error.message)
  },
  hasKeys: async () => (await readDeviceKeys()) !== null,
  /** Gives the first keyring, for a real server to have it too: the actions that follow are for that one. */
  begin: async () => {
    await begin()
    return hex(first)
  },
  hold: (token: string) => void (real = new VaultStorage(vault, secret(token))),
  write: (counter: number) => writeEntry([record(counter)]),
  nextKeyring: async (by: 'phone' | 'words') => hex(await after({ by: by === 'phone' ? phone : code, newKey: true })),
  exchange: () => exchange(real),
  /** What the storage has, as whoever has `keyring` reads it. */
  readReal: async (keyring: string) => {
    storage.keyrings = [first, bytes(keyring)]
    storage.entries = (await real.readSince({ bytes: bytes(keyring), epoch: 2 }, null))!.entries
    return outcome()
  },
}
let real: VaultStorage
let goOn = () => {}
let ended: Promise<string>

export type Actions = typeof actions
Object.assign(window, { actions })
