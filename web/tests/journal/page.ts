import { hex, type Bytes } from '../../src/crypto/bytes.ts'
import { ed25519PublicKey, signerOf } from '../../src/crypto/ed25519.ts'
import { entryBody, entryEpoch, entryIdentifier, openEntry, sealEntry } from '../../src/crypto/journal-entry.ts'
import { Keyring, type KeyringReader } from '../../src/crypto/keyring.ts'
import { sealAttachment } from '../../src/crypto/attachment.ts'
import { base64url } from '../../src/crypto/bytes.ts'
import { sealSigned } from '../../src/crypto/signed.ts'
import { openSnapshotHeader, openSnapshotState, type SealedSnapshot } from '../../src/crypto/snapshot.ts'
import { Secret } from '../../src/crypto/secret.ts'
import { RecoveryKeys } from '../../src/crypto/recovery-keys.ts'
import { wrapFileKey } from '../../src/crypto/wrapped-key.ts'
import type { SeenCounters } from '../../src/crypto/keyring-body.ts'
import { sha256 } from '../../src/crypto/hash.ts'
import { identifierOf, recoveryIdentifier, type Identifier } from '../../src/crypto/identifier.ts'
import { randomBytes } from '../../src/crypto/bytes.ts'
import { x25519PublicKey } from '../../src/crypto/x25519.ts'
import { done, inTransaction, storeNames } from '../../src/database.ts'
import { enrolDeviceKeys, keepKeyring, openKeptKeyring, openOwnDevice, readDeviceKeys, type KeptKeyrings } from '../../src/device-store.ts'
import { checkWriting, journalPosition, leaveVault, notePartial, readState, receivePage, sharedState, unsentChanges, writeChanges } from '../../src/journal-store.ts'
import type { Change as Gesture } from '../../src/changes.ts'
import { makeGesture } from '../../src/list/gesture.ts'
import { findByWords, WordsVault, type LeavingEntries } from '../../src/sync/join-by-words.ts'
import { noteChosenIn, type PlacesChosen } from '../../src/sync/join-tries.ts'
import { askToRefuse, refusedBy } from '../../src/refused-store.ts'
import { noteRemovals, pendingRemovals, removals, settleRemovals } from '../../src/removal-store.ts'
import type { RecoveryStorage } from '../../src/sync/recovery-storage.ts'
import { recoveryWords } from '../../src/crypto/recovery-code.ts'
import { indexesOnDisk } from '../../src/list/kept-indexes.ts'
import { emptyOverlay, IndexPlace, type Overlay } from '../../src/shared/shared.mjs'
import { readRecords } from '../../src/sync/records.ts'
import { exchange, type ExchangeStorage } from '../../src/sync/exchange.ts'
import { openStorage, revoke, sendChanges } from '../../src/sync/sending.ts'
import { ForeignAnswer, StorageRefusal, StorageUnreachable } from '../../src/sync/storage.ts'
import { VaultStorage, type HeldKeyring, type JournalPage, type StoredSnapshot } from '../../src/sync/vault-storage.ts'
import { asDeviceKey, identifier, bytes, group, secret } from '../crypto/assert.ts'
import { readerOf, sealedKeyrings, vaultOfCases, type LaterKeyCase } from '../crypto/later-key.ts'
import { firstKeyring, keyringAfter, member, noiseAfter, start, vault, words, type Change, type Member } from '../crypto/household.ts'

const [here, phone] = [member('1'), member('2')]
const code = words('1')

/** Where the next cut falls, if any. Everything fails from there on, as it does for a page that is gone, until `revive`. */
const cut = { at: Infinity, steps: 0, isDead: false }
class Cut extends Error {
  /** Told by its name from a disk that really fails. */
  override readonly name = 'Cut'
}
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
  vault = vault
  keyrings: Bytes[] = []
  entries: Bytes[] = []
  skewMillis: number | null = null
  snapshot: JournalPage['snapshot'] = null
  /** Those before the latest one, the newest first. */
  former: StoredSnapshot[] = []
  /** How many times they were asked for. */
  askedForFormer = 0
  attachments = new Map<Identifier, Bytes>()
  /** How many times an attachment was asked for. */
  downloads = 0
  /** Whether the storage says that no entry was ever deleted, null when it does not. */
  isWhole: boolean | null = true
  /** How many entries were deleted, the oldest first: the positions stay. */
  purged = 0
  appended = 0
  /** The attachments that entries named. */
  named: Identifier[] = []
  /** Entries sent though they were there. */
  repeated = 0
  /** The last version that the words signed, as the storage says it. */
  wordsVersion: number | null = null
  /** Runs before each batch is looked at. */
  arriving = async () => {}
  /** Runs before each keyring that would replace the one in force is looked at. */
  replacing = async () => {}
  /** The devices that it was asked to refuse, once each. */
  dropped = new Set<Identifier>()
  /** What it was asked to change, in order. */
  changes: string[] = []

  async #answering<Answer>(act: () => Answer): Promise<Answer> {
    step()
    const answer = act()
    step()
    return answer
  }

  keyring = () => this.#answering(() => this.keyrings.at(-1)!.slice())
  keyringVersion = (version: number) => this.#answering(() => this.keyrings[version - 1]?.slice() ?? null)

  dropDevice = (device: Identifier) => this.#answering(() => (this.changes.push('drop'), void this.dropped.add(device)))
  /** As the server, for a device: only what follows the one in force, that the caller says it saw. */
  swapKeyring = async (version: number, next: Uint8Array, inForce: Uint8Array | null = null) => {
    await this.replacing()
    return this.#answering(() => {
      this.changes.push('swap')
      if (version !== this.keyrings.length || (inForce && hex(inForce) !== hex(sha256(this.keyrings.at(-1)!)))) return false
      this.keyrings.push(new Uint8Array(next))
      return true
    })
  }

  readSince = (held: HeldKeyring, cursor: string | null, { limit = 3, isKeyringLast = false } = {}) =>
    this.#answering((): JournalPage | null => {
      const from = Math.max(Number(cursor ?? 0), this.purged)
      const entries = this.entries.slice(from, from + limit)
      if (!isKeyringLast && [...entries, ...(this.snapshot ? [this.snapshot.header] : [])].some((entry) => entryEpoch(entry) > held.epoch)) return null
      return { entries, cursor: String(from + entries.length), hasMore: from + entries.length < this.entries.length, snapshot: this.snapshot }
    })

  snapshots = () =>
    this.#answering(() => {
      this.askedForFormer++
      return { all: this.snapshot ? [this.snapshot, ...this.former] : [], isWhole: this.isWhole }
    })

  attachment = (identifier: Identifier) =>
    this.#answering(() => {
      this.downloads++
      return this.attachments.get(identifier) ?? null
    })

  dropAttachment = (identifier: Identifier) => this.#answering(() => void this.attachments.delete(identifier))
  putAttachment = (identifier: Identifier, sealed: Uint8Array) => this.#answering(() => void this.attachments.set(identifier, new Uint8Array(sealed)))

  /** Runs before each snapshot is looked at. */
  publishing = async () => {}
  publishSnapshot = async ({ identifier, sealed, header }: SealedSnapshot, covers: string) => {
    await this.publishing()
    await this.#answering(() => void this.attachments.set(identifier, sealed))
    return this.#answering(() => {
      this.changes.push('snapshot')
      if (entryEpoch(header) !== this.epoch) throw new StorageRefusal(409, entryEpoch(header) < this.epoch ? 'epoch_older' : 'epoch_newer')
      if (this.snapshot && Number(covers) < Number(this.snapshot.covers)) return false
      if (this.snapshot) this.former.unshift(this.snapshot)
      this.snapshot = { attachment: identifier, header, covers }
      return true
    })
  }

  append = async (held: HeldKeyring, entries: Bytes[], { isAgain = false, files = [] }: { isAgain?: boolean; files?: Identifier[] } = {}) => {
    if (!isAgain && hex(await this.keyring()) !== hex(held.bytes)) return false
    await this.arriving()
    return this.#answering(() => {
      const known = new Set(this.entries.map(entryIdentifier))
      const isChanged = entries.some((entry) => this.entries.some((there) => entryIdentifier(there) === entryIdentifier(entry) && hex(there) !== hex(entry)))
      if (isChanged) throw new StorageRefusal(409, 'entry_exists')
      const fresh = entries.filter((entry) => !known.has(entryIdentifier(entry)))
      if (fresh.some((entry) => entryEpoch(entry) < this.epoch)) return false
      if (fresh.length > 0 && files.some((file) => !this.attachments.has(file))) throw new StorageRefusal(409, 'blob_missing')
      this.named.push(...files)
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

/** The storage for whoever has the words `itsWords`: what it is asked, in order, and the devices that it has. */
function forWords(itsWords = code) {
  const asked: string[] = []
  const known = new Set<Identifier>([here.id, phone.id])
  const recovery: RecoveryStorage = {
    findVault: async (token) => {
      asked.push('find')
      const keys = new RecoveryKeys(secret(itsWords))
      return keys.storeToken(origin).read(hex) === token.read(hex) ? vault : null
    },
    addDevice: async (_, device) => {
      asked.push('add')
      known.add(device)
      return new Secret(randomBytes(32))
    },
    // As the server: all of them at once, unless a keyring that may hold came since.
    keepOnly: async (_, kept, last, noise) => {
      const cut = [...known].filter((one) => !kept.includes(one))
      asked.push(`cut ${cut.length}`)
      const hashOf = (version: number) => storage.keyrings[version - 1] && hex(sha256(storage.keyrings[version - 1]!))
      if (hashOf(last.version) !== hex(sha256(last.bytes))) return 'changed'
      if (noise ? hashOf(last.version + 1) !== hex(sha256(noise)) : storage.keyrings.length !== last.version) return 'changed'
      for (const one of cut) known.delete(one)
      return sha256(storage.keyrings.at(-1)!)
    },
    // As the server: the words may follow any version, once they saw the one in force, and what came after it is gone.
    swapKeyring: async (_, version, inForce, next, token) => {
      asked.push(`swap ${version}`)
      if (token.read(hex) !== new RecoveryKeys(secret(itsWords)).storeToken(origin).read(hex)) throw new StorageRefusal(401, 'token_invalid')
      if (hex(inForce) !== hex(sha256(storage.keyrings.at(-1)!))) return false
      step()
      storage.keyrings = [...storage.keyrings.slice(0, version), new Uint8Array(next)]
      step()
      return true
    },
    open: () => ({
      keyringInForce: async () => (asked.push('keyring'), { bytes: await storage.keyring(), version: storage.keyrings.length, wordsVersion: storage.wordsVersion }),
      keyringVersion: async (version) => (asked.push(`keyring ${version}`), storage.keyringVersion(version)),
      readSince: async (...given) => (asked.push('read'), storage.readSince(...given)),
      snapshots: async () => (asked.push('snapshots'), storage.snapshots()),
      dropDevice: async (device) => (asked.push(`drop ${known.has(device) ? 'known' : 'unknown'}`), void known.delete(device)),
    }),
  }
  return { asked, known, recovery }
}
const origin = 'https://vault.example.org'
const typed = (itsWords = code) => recoveryWords(secret(itsWords)).join(' ')
/** A browser that is of no vault yet, before the storage of a household that lived: a device wrote, and the key changed twice. */
async function beforeJoining(): Promise<void> {
  await enrol('a1'.repeat(32), here.signingSeed)
  first = await firstKeyring([here, phone], code, true)
  common = await start(first, code)
  storage = new Storage()
  const second = await after({ by: phone, newKey: true })
  const next = (await common.openNext(second, phone.reader))!
  storage.keyrings = [first, second, await keyringAfter(next, { by: here, newKey: true })]
  storage.entries = [await ofPhone(1, []), await ofPhone(1, [], common, here), await ofPhone(2, [], next), await ofPhone(4, [], next), await ofPhone(9, [], (await next.openNext(storage.keyrings[2]!, phone.reader))!)]
}

/** Has the site hear nothing of the storage that it opens by itself once it joined: each test exchanges with its own. */
const silence = () => void (window.fetch = () => new Promise(() => {}))
/** The keyring in force, as one of the household reads it from the first one. */
async function latestAs(reader: KeyringReader): Promise<Keyring> {
  let held = common
  for (const sealed of storage.keyrings.slice(1)) held = (await held.openNext(sealed, reader))!
  return held
}
const latestAsPhone = () => latestAs(phone.reader)
const latestAsHere = (reader = here.reader) => latestAs(reader)
const devicesAsHere = async () => {
  const { version, epoch, body } = await latestAsHere()
  const spares = ['Device c', 'Device d', 'Device e']
  return { version, epoch, devices: body.devices.filter(({ name }) => !spares.includes(name)).map(({ name, platform, seen, addedBy }) => ({ name, platform, seen, byWords: addedBy === recoveryIdentifier })) }
}

let storage: Storage
let first: Bytes
/** The keyrings that `laterFor` keeps from this device. */
let later: Bytes[]
let common: Keyring

const noteChosen = (chosen: PlacesChosen) => inTransaction('readwrite', ['device'], (store) => noteChosenIn(store, chosen))
const file = identifier('f1'.repeat(16))
const ofFile = { record: 'source_file/s', field: 'attachment_id', value: file }
const record = (counter: number) => ({ record: `r${counter}`, field: 'name', value: 'here' })
/** What a page that is read under the last keyring is given with. */
const last = { isKeyringLast: true, warn: () => {} }

/** An empty browser that enrolled with these private keys. */
async function enrol(sealingKey: string, signingSeed: string): Promise<void> {
  revive()
  await new Promise((resolve, reject) => Object.assign(indexedDB.deleteDatabase('qorvel'), { onsuccess: resolve, onerror: reject }))
  const pairs = {
    X25519: await asDeviceKey('X25519', bytes(sealingKey), x25519PublicKey(secret(sealingKey)).slice()),
    Ed25519: await asDeviceKey('Ed25519', bytes(signingSeed), ed25519PublicKey(secret(signingSeed)).slice()),
  }
  const generate = crypto.subtle.generateKey
  crypto.subtle.generateKey = (async ({ name }: { name: keyof typeof pairs }) => pairs[name]) as never
  await enrolDeviceKeys()
  crypto.subtle.generateKey = generate
}

/** An empty browser, as the device `here` of a new vault that `phone` is of too. */
async function begin(): Promise<void> {
  await enrol('a1'.repeat(32), here.signingSeed)
  first = await firstKeyring([here, phone], code, true)
  common = await start(first, code)
  storage = new Storage()
  storage.keyrings = [first]
  await keepKeyring(here.id, [common], secret('0e'.repeat(32)))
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
  await writeChanges([record(1)])
  await loseAnswer()
  await writeChanges([record(2)])
  storage.keyrings.push(await after({ by: phone, newKey: true }))
}

/** What waited when the key changed: the request that carried the first one was lost. */
async function keyChanged(): Promise<void> {
  await writeChanges([record(1)])
  await exchange(storage)
  await writeChanges([record(2)])
  storage.arriving = () => Promise.reject(new Cut('the request is lost'))
  await exchange(storage).catch(() => {})
  storage.arriving = async () => {}
  revive()
  await writeChanges([record(3)])
  storage.keyrings.push(await after({ by: phone, newKey: true }))
}

/** This device followed a branch that lost: one entry is of before it, one was sent there, the answer to another was lost, and one waits. */
async function branchLost(): Promise<void> {
  await writeChanges([record(1)])
  await exchange(storage)
  storage.keyrings.push(await after({ by: phone, newKey: true }))
  await writeChanges([record(2)])
  await exchange(storage)
  await writeChanges([record(3)])
  await loseAnswer()
  await writeChanges([record(4)])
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
  await writeChanges([record(1)])
  await exchange(storage)
  storage.keyrings = [first, won.bytes]
  await exchange(storage)
  storage.keyrings = [first, won.bytes, (await next(won, phone)).bytes]
  await exchange(storage)
  await writeChanges([record(2)])
  await exchange(storage)
  storage.keyrings = [first, won.bytes, (await next(won, code)).bytes]
}

/** An entry of the other device, unless it is `by` another. */
const ofPhone = (counter: number, records: unknown[], under = common, by = phone) =>
  sealEntry(entryBody(by.id, counter, records), { vault, identifier: identifierOf(randomBytes(16)), epoch: under.epoch }, under.vaultKey, signerOf(secret(by.signingSeed)))

type Published = { by?: Member; under?: Keyring; covered: Record<string, SeenCounters>; state: unknown[]; covers: number }

/** Puts a snapshot in the storage, as another device does. */
async function publish({ by = phone, under = common, covered, state, covers }: Published): Promise<void> {
  const place = { vault, identifier: identifierOf(randomBytes(16)), epoch: under.epoch }
  const fileKey = new Secret(randomBytes(32))
  const { sealed, facts } = await sealAttachment(new TextEncoder().encode(JSON.stringify(state)), 'snapshot', place, fileKey)
  const attachment = { id: place.identifier, key: base64url(wrapFileKey(fileKey, under.vaultKey, place, under.epoch)), sha256: base64url(facts.sha256), size: facts.size, rawSize: facts.rawSize }
  const body = new TextEncoder().encode(JSON.stringify({ author: by.id, covered, attachment }))
  const header = await sealSigned(body, 'qorvel/v1/snapshot', place, under.vaultKey, signerOf(secret(by.signingSeed)))
  storage.attachments.set(place.identifier, sealed)
  storage.snapshot = { attachment: place.identifier, header, covers: String(covers) }
}

/** Puts a snapshot there as whoever has the token of a device alone may: it is framed as one, says that it stands for the whole journal, and nobody reads it. */
function publishFalse(epoch = storage.epoch): void {
  const attachment = identifierOf(randomBytes(16))
  const header = new Uint8Array([1, ...new Uint8Array(4), ...bytes(attachment), ...randomBytes(24 + 256 + 16)])
  new DataView(header.buffer).setUint32(1, epoch)
  if (storage.snapshot) storage.former.unshift(storage.snapshot)
  storage.snapshot = { attachment, header, covers: String(storage.entries.length) }
}

const upTo = (max: number): SeenCounters => ({ max, gaps: [] })
const favourite = (key: string, removedAt: number | null = null, device = 'phone') => ({ record: 'favorites/P', element: `channel/S/${key}`, tag: `000000000000001:0000000000:${device}`, removedAt })
async function snapshotOfTwo(): Promise<void> {
  await begin()
  storage.entries = [await ofPhone(1, []), await ofPhone(2, []), await ofPhone(3, [nameAt(9, 'after', 'two')])]
  storage.purged = 2
  await publish({ covered: { [phone.id]: upTo(2) }, state: [nameAt(1, 'from the snapshot'), favourite('one')], covers: 2 })
}

/** An exchange, what it warned of, and what is known after it. */
async function exchangeAndTell() {
  const downloads = storage.downloads
  const { issue, warnings } = await exchange(storage)
  const { fields, entries } = await inState()
  const standing = entries.filter(({ removedAt }) => removedAt === null).map(({ element }) => element.split('/').at(-1))
  return { issue, warnings: [...warnings], names: fields.map(({ value }) => value).sort(), standing: standing.sort(), downloads: storage.downloads - downloads, position: await journalPosition() }
}

const nameAt = (time: number, value: string, name = 'one') => ({ record: `channel_meta/S/${name}`, field: 'name', value, clock: `${String(time).padStart(15, '0')}:0000000000:phone` })

/** The state as the cases of the merge write it. */
async function inState() {
  const { writes, additions } = await sharedState()
  return {
    fields: writes.map(({ record, field, value, clock }) => ({ record, field, value: value ?? null, clock })),
    entries: additions.map(({ record, element, tag, removedAt }) => ({ record, element, tag, removedAt: removedAt ?? null })),
  }
}

/** What `records`, each those of an entry, make together. */
function merged(records: unknown[][]): Overlay {
  const { fields, entries } = readRecords(records.flat())
  return emptyOverlay().mergedWith(fields, entries)
}
const areSame = ({ writes, additions }: Overlay, { fields, entries }: Awaited<ReturnType<typeof inState>>): boolean => {
  const said = [writes.map(({ value, clock }) => `${value} ${clock}`), additions.map(({ tag, element, removedAt }) => `${element} ${tag} ${removedAt ?? null}`)]
  const kept = [fields.map(({ value, clock }) => `${value} ${clock}`), entries.map(({ tag, element, removedAt }) => `${element} ${tag} ${removedAt}`)]
  return JSON.stringify(said.map((each) => each.sort())) === JSON.stringify(kept.map((each) => each.sort()))
}

/** A new device, that has something to tell, finds a snapshot in the place of the first entry. */
async function snapshotThere(): Promise<void> {
  const said = (name: string) => ({ ...nameAt(1, 'theirs'), record: name })
  storage.entries = [await ofPhone(1, [said('r1')]), await ofPhone(2, [said('r2')])]
  storage.purged = 1
  await publish({ covered: { [phone.id]: upTo(1) }, state: [said('r1')], covers: 1 })
  await writeChanges([record(3)])
}

const scenes = { snapshotThere, answerLost, keyChanged, branchLost, branchLostAgain, furtherBranchLost }

/** A device that is there from the first keyring, and that nothing takes out to change the key before two others. */
const tablet = member('e')

/** The phone wrote, not without a gap, and this device has something that is not sent yet when the user takes the phone out. */
async function revoking(): Promise<void> {
  Date.now = now
  await begin()
  await writeChanges([record(1)])
  await exchange(storage)
  storage.entries.push(await ofPhone(1, [nameAt(1, 'theirs')]), await ofPhone(3, [nameAt(3, 'theirs', 'two')]))
  await writeChanges([record(2)])
  await noteRemovals(vault, [phone.id])
}

/** The storage, as a page that is loaded again opens it. */
const asReloaded = () => new Proxy(storage, {})

/** The last snapshot as the tablet reads it, who made it, and whether the phone can. */
async function snapshotThatStands() {
  const sealed = storage.snapshot && storage.attachments.get(storage.snapshot.attachment)
  if (!storage.snapshot || !sealed) return null
  const { header, covers } = storage.snapshot
  const held = await latestAs(tablet.reader)
  const vaultKey = held.vaultKeyOf(entryEpoch(header))
  const { epoch, author, covered, ...read } = openSnapshotHeader(header, vault, vaultKey!, (name) => held.body.devices.find(({ identifier }) => identifier === name)!.signingKey)
  const state = await openSnapshotState(sealed, { epoch, author, covered, ...read }, vault, vaultKey!)
  const names = new Map([[here.id, 'here'], [phone.id, 'phone'], [tablet.id, 'tablet']])
  const isStateWhole = areSame(merged([state]), await inState())
  return { by: names.get(author), epoch, covers, covered: Object.fromEntries([...covered].map(([name, seen]) => [names.get(name), seen])), isStateWhole, isForPhone: common.epoch >= epoch }
}

/** Null for one that nobody reads. */
const snapshotOrNull = () => snapshotThatStands().catch(() => null)

/** Brings what is missing when a snapshot waits for it. */
let onceMissingCame: (() => Promise<void>) | null = null
const beforePublishing = {
  nothing: async () => void (onceMissingCame = null),
  /** An entry of a device that keeps its place never came. */
  gap: async () => {
    storage.entries.push(await ofPhone(2, [nameAt(5, 'theirs', 'five')], common, tablet))
    onceMissingCame = async () => void storage.entries.push(await ofPhone(1, [nameAt(4, 'theirs', 'four')], common, tablet))
  },
  /** The beginning of the journal is gone, and nothing says what it held. */
  partial: async () => {
    onceMissingCame = null
    const own = (await openOwnDevice())!
    await notePartial(own.keyring, true)
    own.keyring.close()
  },
  /** Something is of a key that nobody gave yet. */
  laterKey: async () => {
    onceMissingCame = null
    const sealed = await ofPhone(1, [], common, tablet)
    new DataView(sealed.buffer).setUint32(1, 9)
    storage.entries.push(sealed)
  },
  /** The phone, that is taken out, had published one, which was read here. */
  ofPhone: async () => {
    onceMissingCame = null
    await publish({ covered: { [phone.id]: upTo(1) }, state: [nameAt(1, 'theirs')], covers: 2 })
  },
  /** It says that it stands for what nobody can read any more. */
  unreadable: async () => {
    onceMissingCame = null
    await publish({ covered: { [phone.id]: upTo(8) }, state: [], covers: 2 })
    storage.attachments.clear()
  },
  /** Another device publishes one while this one makes its own. */
  another: async () => {
    onceMissingCame = null
    let asked = 0
    const readSince = storage.readSince
    storage.readSince = async (held, position, options) => {
      if (options?.limit === 1 && ++asked === 2) await publish({ by: tablet, under: await latestAs(tablet.reader), covered: { [phone.id]: { max: 3, gaps: [[2, 2]] }, [here.id]: upTo(2) }, state: [], covers: storage.entries.length })
      return readSince(held, position, options)
    }
  },
  /** The vault key changes again right before it leaves. */
  key: async () => {
    onceMissingCame = null
    storage.publishing = async () => {
      storage.publishing = async () => {}
      storage.keyrings.push(await keyringAfter(await latestAs(tablet.reader), { by: tablet, newKey: true }))
    }
  },
  /** The storage takes none. */
  refused: async () => {
    onceMissingCame = null
    storage.publishing = async () => {
      storage.changes.push('snapshot')
      throw new StorageRefusal(413, 'quota_exceeded')
    }
  },
  /** The storage is overloaded, then says that it may be asked again. */
  busy: async () => {
    onceMissingCame = async () => {
      storage.publishing = async () => {}
      hasPassed(60_000)
    }
    storage.publishing = async () => {
      storage.changes.push('snapshot')
      throw new StorageRefusal(503)
    }
  },
  /** The device that is taken out had put bytes there that say to be of a key to come, which was waited for as long as one is. */
  ofLaterKey: async () => {
    onceMissingCame = null
    publishFalse(9)
    await settleRemovals(new Set([phone.id]))
    await exchange(storage)
    hasPassed(31 * 24 * 3_600_000)
    await noteRemovals(vault, [phone.id])
  },
  /** The network goes, then is back. */
  away: async () => {
    onceMissingCame = async () => void (storage.publishing = async () => {})
    storage.publishing = () => Promise.reject(new StorageUnreachable())
  },
}

/** Has the clock of this page say that it is `millis` later. */
const now = Date.now
function hasPassed(millis: number): void {
  const from = Date.now
  Date.now = () => from() + millis
}

/** Two entries of `by`: a guide that every device can keep, then one that none can, with what goes along. */
const badGuide = { record: 'epg_source/g', field: 'guide_url', value: 'not an address', clock: '000000000000009:0000000000:phone' }
const goodGuide = { ...badGuide, value: 'http://guide.example.invalid/', clock: '000000000000008:0000000000:phone' }

/** Whom the keyring in force names, and what of it the phone and the tablet can read. */
async function afterRevoking() {
  let held = common
  for (const sealed of storage.keyrings.slice(1)) held = (await held.openNext(sealed, tablet.reader))!
  const opens = (keyring: Keyring) =>
    storage.entries.flatMap((entry) => {
      const key = keyring.vaultKeyOf(entryEpoch(entry))
      if (!key) return []
      const { author, counter } = openEntry(entry, vault, key, (name) => keyring.body.devices.find(({ identifier }) => identifier === name)?.signingKey ?? null)
      return [`${author === here.id ? 'here' : 'phone'} ${counter}`]
    })
  let [lastOfPhone, refusal]: [Keyring, string | null] = [common, null]
  for (const sealed of storage.keyrings.slice(1)) {
    const next = await lastOfPhone.openNext(sealed, phone.reader).catch((error: { check?: string }) => ((refusal = error.check ?? 'other'), null))
    if (!next) break
    lastOfPhone = next
  }
  const kept = (await openKeptKeyring())!
  return {
    version: held.version,
    epoch: held.epoch,
    byHere: held.body.signer === here.id,
    phone: held.body.devices.find(({ identifier }) => identifier === phone.id)!.seen,
    dropped: [...storage.dropped].map((name) => (name === phone.id ? 'phone' : 'another')),
    /** With the last keyring that it takes, and why it takes no other. */
    readByPhone: opens(lastOfPhone),
    refusal,
    readByTablet: opens(held),
    pending: (await pendingRemovals()).size,
    waiting: (await unsentChanges()).counters.length,
    isKeyringKept: hex(kept.bytes) === hex(held.bytes),
  }
}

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
  const kept = await openKeptKeyring()
  const inState = (await sharedState()).writes.map(({ record }) => record)
  return {
    read: read.sort(([one], [other]) => Number(one) - Number(other)),
    isKeyringKept: hex(kept!.bytes) === hex(storage.keyrings.at(-1)!),
    waiting: (await unsentChanges()).counters.length,
    repeated: storage.repeated,
    /** The state has what the others read, and nothing else. */
    isStateWhole: String(inState.sort()) === String([...new Set(read.map(([, name]) => name))].sort()),
  }
}

const another = identifierOf(new Uint8Array(16).fill(7))
const keepIndex = (source: string, content: string, its = vault, digest = 'a digest') =>
  indexesOnDisk.keep(its, source, indexOf(content, digest))
const indexOf = (content: string, digest: string) => ({ place: new IndexPlace('ab'.repeat(16), 'a key', 'a hash', 8, 9, digest, 1), sealed: new TextEncoder().encode(content) })

const actions = {
  /** Plays `scene`, then an exchange cut at the step `at` and another one that is not. Whether the cut fell in it, and how things are in the end. */
  cutAt: async (scene: keyof typeof scenes, at: number) => {
    await begin()
    await scenes[scene]()
    revive(at)
    const isCut = await exchange(storage).then(() => cut.isDead, (error) => error instanceof Cut || cut.isDead || Promise.reject(error))
    revive()
    const { issue } = await exchange(storage)
    const appended = storage.appended
    // There is nothing left to do.
    await exchange(storage)
    return { isCut, issue, isDone: storage.appended === appended, ...(await outcome()) }
  },
  /** The phone is taken out by an exchange cut at the step `at`, then by another one that is not. */
  revokeCutAt: async (at: number) => {
    await revoking()
    revive(at)
    const isCut = await exchange(storage).then(() => cut.isDead, (error) => error instanceof Cut || cut.isDead || Promise.reject(error))
    revive()
    // Whatever is done of it, nothing was sent that the phone may read.
    const isTooSoon = storage.entries.filter((entry) => entryEpoch(entry) === 1).length > 3
    const { issue } = await exchange(asReloaded())
    // There is nothing left to do.
    await exchange(asReloaded())
    return { isCut, isTooSoon, issue, ...(await afterRevoking()), snapshot: await snapshotThatStands(), published: storage.former.length + 1 }
  },
  /** The user takes the phone out while a first lot of all that waits is on its way. How many entries left under each key. */
  revokeWhileSending: async () => {
    await begin()
    for (let at = 0; at < 24; at++) await writeChanges([record(at)])
    storage.arriving = async () => {
      storage.arriving = async () => {}
      await noteRemovals(vault, [phone.id])
    }
    const { issue } = await exchange(storage)
    const epochs = storage.entries.map(entryEpoch)
    return { issue, former: epochs.filter((epoch) => epoch === 1).length, next: epochs.filter((epoch) => epoch === 2).length, pending: (await pendingRemovals()).size }
  },
  /** What becomes of the snapshot of the new key when things are as `scene` says, then after one more exchange. */
  publishWhile: async (scene: keyof typeof beforePublishing) => {
    await revoking()
    await beforePublishing[scene]()
    const once = async () => {
      const { issue } = await exchange(storage)
      return { issue, sent: storage.changes.filter((change) => change === 'snapshot').length, snapshot: await snapshotThatStands() }
    }
    const first = await once()
    await onceMissingCame?.()
    return { first, then: await once(), pending: (await pendingRemovals()).size, waiting: (await unsentChanges()).counters.length }
  },
  /** What is known, and published, once an entry of `by` or a snapshot that it made holds what no device can keep, when the phone is taken out. */
  refusedRecord: async (by: 'phone' | 'tablet', where: 'entry' | 'snapshot') => {
    await revoking()
    const author = by === 'phone' ? phone : tablet
    const last = by === 'phone' ? 3 : 0
    storage.entries.push(await ofPhone(last + 1, [goodGuide], common, author))
    if (where === 'entry') storage.entries.push(await ofPhone(last + 2, [badGuide, { ...nameAt(9, 'with it', 'three') }, favourite('one')], common, author))
    else await publish({ by: author, covered: { [author.id]: upTo(last + 2) }, state: [badGuide, nameAt(9, 'with it', 'three'), favourite('one')], covers: storage.entries.length })
    // Before the phone is taken out: its snapshots count for nobody then.
    if (where === 'snapshot') await settleRemovals(new Set([phone.id]))
    const told = await exchangeAndTell()
    if (where === 'snapshot') await noteRemovals(vault, [phone.id])
    const { warnings } = await exchange(asReloaded())
    const { fields } = await inState()
    return {
      guide: fields.find(({ record }) => record === 'epg_source/g')?.value,
      isRestThere: told.names.includes('with it') && told.standing.includes('one'),
      warnings: [...new Set([...told.warnings, ...warnings])].sort(),
      snapshot: storage.changes.includes('snapshot') ? await snapshotThatStands() : null,
      seen: (await latestAsHere()).body.devices.find(({ identifier }) => identifier === phone.id)!.seen,
    }
  },
  /** A page that is loaded again finds a snapshot that nobody reads in the place of its own, under the same key, `days` after it was put there. */
  falseSnapshot: async (epoch: 'same' | 'later', days: number) => {
    await revoking()
    await exchange(storage)
    publishFalse(epoch === 'later' ? 9 : 2)
    await exchange(asReloaded())
    const isThereAtOnce = (await snapshotOrNull())?.by === 'here'
    hasPassed(days * 24 * 3_600_000)
    await exchange(asReloaded())
    const at = await snapshotOrNull()
    const sent = storage.changes.length
    await exchange(asReloaded())
    return { isThereAtOnce, by: at?.by ?? null, isAgain: storage.changes.length > sent }
  },
  /** What the storage has in the place of the keyring held, or does, when the phone is to be taken out. `changes` is what it was asked to change. */
  revokeWhile: async (scene: 'added' | 'sameVersion' | 'refusesDrop' | 'refusesKeyring' | 'unreadable' | 'laterFormat' | 'earlier' | 'missing' | 'self' | 'severalTabs' | 'outAlready') => {
    await revoking()
    const added = async () => void storage.keyrings.push(await after({ by: tablet, add: [member('3')] }))
    const once = (act: () => Promise<void>) => {
      storage.replacing = async () => {
        storage.replacing = async () => {}
        await act()
      }
    }
    if (scene === 'added') once(added)
    // The 24 words set the one that this device follows aside: the number is the same, the keyring is not.
    if (scene === 'sameVersion') {
      await added()
      once(async () => void (storage.keyrings = [first, await after({ by: code, add: [member('4')] })]))
    }
    if (scene === 'unreadable') storage.keyrings.push(noiseAfter(first, [phone.id]))
    if (scene === 'laterFormat') storage.keyrings.push(new Uint8Array(await after({ by: tablet, add: [member('3')] }))), (storage.keyrings[1]![0] = 2)
    if (scene === 'missing') {
      await added()
      storage.keyrings.push(await keyringAfter((await common.openNext(storage.keyrings[1]!, tablet.reader))!, { by: tablet, add: [member('4')] }))
      storage.keyringVersion = async () => null
    }
    if (scene === 'earlier') {
      await settleRemovals(await pendingRemovals())
      await added()
      await exchange(storage)
      await noteRemovals(vault, [phone.id])
      storage.keyrings = [first]
    }
    if (scene === 'refusesDrop') storage.dropDevice = () => Promise.reject(new StorageRefusal(503))
    if (scene === 'refusesKeyring') storage.swapKeyring = () => Promise.reject(new StorageRefusal(413, 'quota_exceeded'))
    if (scene === 'self') await noteRemovals(vault, [here.id])
    if (scene === 'outAlready') storage.keyrings.push(await after({ by: tablet, revoke: [phone], seen: upTo(1) }))
    const before = storage.keyrings.map(hex)
    const sent = storage.appended
    const all = await Promise.all((scene === 'severalTabs' ? [1, 2, 3] : [1]).map(() => exchange(storage).then(({ issue }) => issue?.kind ?? null, (error: Error) => error.message)))
    const isAsBefore = String(storage.keyrings.map(hex)) === String(before)
    return { ended: all, isAsBefore, sent: storage.appended - sent, pending: (await pendingRemovals()).size, versions: storage.keyrings.length, changes: storage.changes, ...(isAsBefore ? {} : { after: await afterRevoking() }) }
  },
  /** Who is said to be refused by the storage, or maybe, after a try to join that took the phone out: then for whoever looks at the devices again, and once this browser joined and kept the phone. */
  refusedByTry: async (trouble: 'late' | 'away' | 'refused' | 'changed' | 'oldStorage') => {
    await beforeJoining()
    silence()
    const { recovery } = forWords()
    const keepOnly: Record<typeof trouble, RecoveryStorage['keepOnly']> = {
      ...{ late: recovery.keepOnly, away: () => Promise.reject(new StorageRefusal(502)), refused: () => Promise.reject(new StorageRefusal(400)) },
      ...{ changed: async () => 'changed', oldStorage: async () => 'oldStorage' },
    }
    const troubled: RecoveryStorage = { ...recovery, keepOnly: keepOnly[trouble], swapKeyring: () => Promise.reject(new StorageRefusal(502)) }
    const told = ({ sure, maybe }: { sure: ReadonlySet<Identifier>; maybe: ReadonlySet<Identifier> }) => [sure, maybe].map((names) => [...names].map((name) => (name === phone.id ? 'phone' : name)))
    await ((await findByWords(typed(), origin, { storage: troubled })) as WordsVault).join('A browser', new Set([phone.id]))
    const kept = told(await refusedBy(vault))
    const elsewhere = told(await refusedBy(identifier('0c'.repeat(16))))
    const again = (await findByWords(typed(), origin, { storage: recovery })) as WordsVault
    const shown = told(again.refused)
    const issue = await again.join('A browser', new Set())
    await pendingRemovals()
    return { kept, elsewhere, shown, issue, after: told(removals.value.refused) }
  },
  /** The same after a removal from here, that the storage hears of by `answer`. */
  refusedByRemoval: async (answer: 'done' | 'away' | 'refused') => {
    await revoking()
    if (answer !== 'done') storage.dropDevice = () => Promise.reject(new StorageRefusal(answer === 'away' ? 503 : 403))
    await exchange(storage).catch(() => {})
    const { sure, maybe } = await refusedBy(vault)
    return [sure.has(phone.id), maybe.has(phone.id)]
  },
  /**
   * The user took the phone out, this browser lost its place, then kept the phone by a try to join whose answer was lost. Its place comes back, which only the exchange tells: whether the phone
   * is to leave before it, whether it has its place after it, and what is kept of all that; then after it was taken out again, `isBefore` the exchange or after it.
   */
  keptSince: async (isBefore: boolean) => {
    await revoking()
    silence()
    const mine = storage.keyrings
    storage.keyrings = [...mine, await after({ by: tablet, revoke: [here] })]
    const { recovery } = forWords()
    const found = (await findByWords(typed(), origin, { isOut: true, storage: { ...recovery, swapKeyring: () => Promise.reject(new StorageRefusal(502)) } })) as WordsVault
    const isToLeave = found.leaving.has(phone.id)
    await found.join('A browser', new Set())
    storage.keyrings = mine
    const left = (await pendingRemovals()).size
    if (isBefore) await noteRemovals(vault, [phone.id])
    await exchange(storage)
    const hasPlace = async () => !(await latestAs(tablet.reader)).body.devices.find(({ identifier }) => identifier === phone.id)!.seen
    const isKept = await hasPlace()
    const names = await inTransaction('readonly', ['device'], (store) => done(store('device').getAllKeys()))
    const traces = names.map(String).filter((name) => ['joinLeaving', 'removals'].includes(name))
    if (!isBefore) await noteRemovals(vault, [phone.id])
    await exchange(storage)
    return { isToLeave, left, isKept, traces, isKeptAfter: await hasPlace() }
  },
  /** This browser takes a place again and keeps the phone, which another tab is told to take out `when`: whether it is still to leave then, and whether the next exchange has it out. */
  removedMeanwhile: async (when: 'looking' | 'joining') => {
    await begin()
    silence()
    const mine = storage.keyrings
    storage.keyrings = [...mine, await after({ by: phone, revoke: [here] })]
    const { recovery } = forWords()
    const remove = () => noteRemovals(vault, [phone.id])
    const during: RecoveryStorage = { ...recovery, keepOnly: async (...given) => (when === 'joining' && (await remove()), recovery.keepOnly(...given)) }
    const found = (await findByWords(typed(), origin, { isOut: true, storage: during })) as WordsVault
    if (when === 'looking') await remove()
    const issue = await found.join('A browser', new Set())
    const left = (await pendingRemovals()).has(phone.id)
    const { issue: ended } = await exchange(storage)
    const own = (await openOwnDevice())!
    own.keyring.close()
    return { issue, left, ended, isOut: own.keyring.body.devices.find(({ identifier }) => identifier === phone.id)!.seen !== null, after: (await pendingRemovals()).size }
  },
  /** A try to join that came to nothing took the phone out, or it was only `proposed`; then the place that this browser had turns out to be good. */
  leavingSince: async (isProposed: boolean) => {
    await begin()
    silence()
    const mine = storage.keyrings
    storage.keyrings = [...mine, await after({ by: phone, revoke: [here] })]
    const { recovery } = forWords()
    const found = (await findByWords(typed(), origin, { isOut: true, storage: { ...recovery, swapKeyring: () => Promise.reject(new StorageRefusal(502)) } })) as WordsVault
    await found.join('A browser', new Set([phone.id]), new Set(), new Set(isProposed ? [phone.id] : []))
    storage.keyrings = mine
    // The storage takes no keyring yet: it is said to be on its way out.
    const swap = storage.swapKeyring
    storage.swapKeyring = () => Promise.reject(new StorageRefusal(503))
    await exchange(storage).catch(() => {})
    await pendingRemovals()
    const isSaid = removals.value.leaving.has(phone.id) && removals.value.takenOut.has(phone.id)
    storage.swapKeyring = swap
    await exchange(storage)
    const own = (await openOwnDevice())!
    own.keyring.close()
    return { isSaid, isOut: own.keyring.body.devices.find(({ identifier }) => identifier === phone.id)!.seen !== null, left: (await pendingRemovals()).size }
  },
  /**
   * The phone let one device in, which let another one in. A try to join takes the phone out, and keeps both by a yes; then the user takes the first one out: `again` before the words are typed again, `back` before the place that
   * this browser had turns out to be good, with the phone to leave already, `meanwhile` as the words sign. Whether the last one is to be asked about, and as whose guest it is kept.
   */
  guestOfAnother: async (way: 'again' | 'back' | 'meanwhile') => {
    await begin()
    silence()
    const [two, three] = [member('7'), member('8')]
    const push = async (change: Change) => void storage.keyrings.push(await keyringAfter(await latestAsPhone(), change))
    await push({ by: phone, add: [two] })
    await push({ by: two, add: [three] })
    await exchange(storage)
    if (way === 'back') await noteRemovals(vault, [phone.id])
    const mine = storage.keyrings
    storage.keyrings = [...mine]
    await push({ by: code, revoke: [here] })
    const { recovery } = forWords()
    const remove = () => noteRemovals(vault, [two.id])
    const troubled: RecoveryStorage = {
      ...recovery,
      keepOnly: async (...given) => (way === 'meanwhile' && (await remove()), recovery.keepOnly(...given)),
      swapKeyring: (...given) => (way === 'meanwhile' ? recovery.swapKeyring(...given) : Promise.reject(new StorageRefusal(502))),
    }
    const find = async (storage: RecoveryStorage) => (await findByWords(typed(), origin, { isOut: true, storage })) as WordsVault
    const issue = await (await find(troubled)).join('A browser', new Set([phone.id]), new Set([`${two.id} guest`, `${three.id} guest`] as const))
    if (way !== 'meanwhile') await remove()
    let isProposed: boolean | null = null
    if (way === 'again') {
      const again = await find(recovery)
      isProposed = again.leaving.has(three.id)
      again.close()
    }
    if (way === 'back') {
      storage.keyrings = mine
      await exchange(storage)
    }
    await pendingRemovals()
    const { takenOut } = removals.value
    return { issue, isProposed, asGuestOf: { phone: !!takenOut.get(phone.id)?.has(three.id), two: !!takenOut.get(two.id)?.has(three.id) } }
  },
  /** Whether the phone is said to be refused, maybe, once the user took it out and `answer` came to all that the storage was asked. */
  refusedAtOnce: async (answer: 'foreign' | 'none') => {
    await begin()
    const fail = () => Promise.reject(answer === 'foreign' ? new ForeignAnswer() : new StorageUnreachable())
    Object.assign(storage, { vault, dropDevice: fail, listen: () => new Promise(() => {}) })
    await openStorage(storage as never)
    await revoke(vault, [phone.id])
    await sendChanges()
    await new Promise((resolve) => setTimeout(resolve, 200))
    const { sure, maybe } = await refusedBy(vault)
    await openStorage(null)
    return [sure.has(phone.id), maybe.has(phone.id)]
  },
  /** Two pages ask at once: the first one hears that nothing was done, the other one hears nothing. */
  refusedByTwo: async () => {
    await begin()
    let answer = () => {}
    const first = askToRefuse(vault, [phone.id], () => new Promise<void>((_, reject) => (answer = () => reject(new StorageRefusal(403))))).catch(() => {})
    await askToRefuse(vault, [phone.id], () => Promise.reject(new StorageUnreachable())).catch(() => {})
    answer()
    await first
    return (await refusedBy(vault)).maybe.has(phone.id)
  },
  /** Removals of a vault that this browser is not of, then those that it noted and gave up with its place. */
  removalsKept: async () => {
    await revoking()
    const other = await noteRemovals(identifier('0c'.repeat(16)), [phone.id]).then(() => 'kept', (error: Error) => error.message)
    const noted = (await pendingRemovals()).size
    silence()
    storage.keyrings.push(await after({ by: phone, revoke: [here] }))
    const found = (await findByWords(typed(), origin, { isOut: true, storage: forWords().recovery })) as WordsVault
    const issue = await found.join('A browser', new Set())
    return { other, noted, issue, left: (await pendingRemovals()).size }
  },
  /** What a removal leaves on the disk and in the storages of the page of the vault keys, and of the keyring in clear. */
  keysLeft: async () => {
    await revoking()
    await exchange(storage)
    let held = common
    for (const sealed of storage.keyrings.slice(1)) held = (await held.openNext(sealed, tablet.reader))!
    const keys = [1, 2].map((epoch) => held.vaultKeyOf(epoch)!.read((key) => [new TextDecoder('latin1').decode(key), hex(key), base64url(key)])).flat()
    const texts = [...(await actions.onDisk()), JSON.stringify(localStorage), JSON.stringify(sessionStorage), location.href]
    return { keys: keys.length, left: keys.filter((key) => texts.some((text) => text.includes(key))).length }
  },
  /** Several tabs write and exchange at once, while the branch changes. */
  allAtOnce: async () => {
    await begin()
    await branchLost()
    const failed: string[] = []
    const settle = (each: Promise<unknown>) => each.catch((error: Error) => failed.push(error.name))
    await Promise.all([...[5, 6, 7, 8].map(() => settle(writeChanges([{ ...record(0), record: 'more' }]))), settle(exchange(storage)), settle(exchange(storage)), settle(exchange(storage))])
    await exchange(storage)
    return { failed, ...(await outcome()) }
  },
  /** Another tab writes while this one seals again what the branch that lost had. */
  writtenMeanwhile: async () => {
    await begin()
    await branchLost()
    const sign = crypto.subtle.sign
    let written: Promise<void> | undefined
    crypto.subtle.sign = async function (this: SubtleCrypto, ...given: Parameters<typeof sign>) {
      crypto.subtle.sign = sign
      written = writeChanges([record(5)])
      return sign.apply(crypto.subtle, given)
    } as never
    await exchange(storage)
    await written
    await exchange(storage)
    return outcome()
  },
  /** A page that comes late: read from a position, then under a keyring, that are not those kept any more. */
  latePages: async () => {
    await begin()
    await writeChanges([record(1)])
    await exchange(storage)
    const [position, own] = [await journalPosition(), (await openOwnDevice())!]
    const page = { entries: [], cursor: 'late' }
    const kept = await receivePage(own, own.keyring, 'another', page, last)
    storage.keyrings.push(await after({ by: phone, newKey: true }))
    await exchange(storage)
    const refusal = await receivePage(own, own.keyring, await journalPosition(), page, last).then(() => 'kept', (error: Error) => error.name)
    return { kept, refusal, isPositionKept: position !== 'late' && (await journalPosition()) !== 'late' }
  },
  /** A vault with a journal and two entries that wait: all there is to erase. */
  fill: async () => {
    await begin()
    await writeChanges([record(1)])
    await exchange(storage)
    const own = (await openOwnDevice())!
    await receivePage(own, own.keyring, await journalPosition(), { entries: [], cursor: '1' }, last)
    own.keyring.close()
    await writeChanges([record(2)])
    await writeChanges([record(3), ofFile], vault, { identifier: file, sealed: bytes('0f') })
    await keepIndex('main', 'an index')
  },
  keepIndex: (source: string, content: string, digest?: string) => keepIndex(source, content, vault, digest),
  readFormerIndex: async (source: string, profile = 'one') => {
    const kept = await indexesOnDisk.readKnown(source, profile)
    return kept && new TextDecoder().decode(kept.sealed)
  },
  /** As two tabs that read the same list, at once. */
  keepIndexTwice: async (source: string, content: string, digest: string) => void (await Promise.all([keepIndex(source, content, vault, digest), keepIndex(source, content, vault, digest)])),
  isNewIndex: (source: string, digest: string, profile = 'one') => indexesOnDisk.isNew(source, profile, digest),
  knowIndex: (source: string, content: string, digest: string, profile = 'one', profiles = ['one']) => indexesOnDisk.know(vault, source, profile, indexOf(content, digest), profiles),
  /** The browser has room for one index of each source, no more. */
  refuseFormerIndexes: () => {
    const put = IDBObjectStore.prototype.put
    IDBObjectStore.prototype.put = function (...given) {
      if (this.name === 'indexes' && Array.isArray(given[1]) && given[1][1] !== 'heard') throw new DOMException('no room', 'QuotaExceededError')
      return put.apply(this, given)
    }
  },
  /** The vault is left, by another tab, while an index is being sealed. */
  keepIndexWhileLeaving: async (source: string) => {
    const encrypt = crypto.subtle.encrypt
    crypto.subtle.encrypt = async (...given) => {
      crypto.subtle.encrypt = encrypt
      const sealed = await crypto.subtle.encrypt(...given)
      await leaveVault(await unsentChanges())
      return sealed
    }
    await keepIndex(source, 'an index')
  },
  /** What is kept of `source`: its bytes as text, then what the record said of them. */
  readIndex: async (source: string) => {
    const kept = await indexesOnDisk.read(source)
    return kept && [new TextDecoder().decode(kept.sealed), kept.place.attachment, kept.place.digest, kept.place.rawSize]
  },
  keepOnlyIndexes: (sources: string[], known: string[] = []) => indexesOnDisk.keepOnly(vault, new Set(sources), new Set(known)),
  /** As a page that opened another vault, which this browser left since for this one. */
  indexesOfAnother: async (source: string) => {
    await keepIndex(source, 'of another', another)
    await indexesOnDisk.keepOnly(another, new Set())
  },
  /** Puts what is kept of one source under the name of another, as nothing of the site does. */
  moveIndex: (from: string, to: string) => inTransaction('readwrite', ['indexes'], async (store) => void (await done(store('indexes').put(await done(store('indexes').get(from)), to)))),
  /** The browser has no room left, or does not answer. */
  refuseIndexes: () => {
    const put = IDBObjectStore.prototype.put
    IDBObjectStore.prototype.put = function (...given) {
      if (this.name === 'indexes') throw new DOMException('no room', 'QuotaExceededError')
      return put.apply(this, given)
    }
  },
  /** The base as a former version of the site left it. */
  asBefore: async () => {
    const all = await inTransaction('readonly', ['device', 'sent', 'waiting', 'seen'], async (store) => {
      const stores = []
      for (const name of ['device', 'sent', 'waiting', 'seen'] as const) stores.push({ name, keys: await done(store(name).getAllKeys()), values: await done(store(name).getAll()) })
      return stores
    })
    await done(indexedDB.deleteDatabase('qorvel'))
    const request = indexedDB.open('qorvel', 1)
    request.onupgradeneeded = () => {
      for (const { name, keys, values } of all) {
        const isNamed = name === 'sent' || name === 'waiting'
        const store = request.result.createObjectStore(name, isNamed ? { keyPath: 'counter' } : {})
        values.forEach((value, at) => void (isNamed ? store.put(value) : store.put(value, keys[at])))
      }
    }
    ;(await done(request)).close()
  },
  /** The base as version 2 of the site left it. */
  withoutFiles: async () => {
    const names = ['device', 'sent', 'waiting', 'seen', 'indexes'] as const
    const all = await inTransaction('readonly', [...names], async (store) => {
      const stores = []
      for (const name of names) stores.push({ name, keys: await done(store(name).getAllKeys()), values: await done(store(name).getAll()) })
      return stores
    })
    await done(indexedDB.deleteDatabase('qorvel'))
    const request = indexedDB.open('qorvel', 2)
    request.onupgradeneeded = () => {
      for (const { name, keys, values } of all) {
        const isNamed = name === 'sent' || name === 'waiting'
        const store = request.result.createObjectStore(name, isNamed ? { keyPath: 'counter' } : {})
        values.forEach((value, at) => void (isNamed ? store.put(value) : store.put(value, keys[at])))
      }
    }
    ;(await done(request)).close()
  },
  /**
   * An entry names a file, others wait around it, and the storage forgot the file. What the storage has once an exchange that is cut at the step `at` is followed by a whole
   * one, and whether the first one went to its end. `meanwhile`: the vault key changes, or the time of this device was wrong when it wrote.
   */
  fileForgotten: async (meanwhile: 'nothing' | 'key' | 'clock', at = Infinity) => {
    await begin()
    const now = Date.now
    if (meanwhile === 'clock') Date.now = () => now() + 3_600_000
    await writeChanges([record(1)])
    await writeChanges([record(2), ofFile], vault, { identifier: file, sealed: bytes('0f'.repeat(9)) })
    await writeChanges([record(3)])
    Date.now = now
    if (meanwhile === 'clock') storage.skewMillis = 0
    if (meanwhile === 'key') storage.keyrings.push(await after({ by: phone, newKey: true }))
    revive(at)
    const end = await exchange(storage).then(() => 'done', (error: Error) => (cut.isDead ? 'cut' : error.name))
    revive()
    const kept = await inTransaction('readonly', ['files', 'waiting'], async (store) => ({ files: await done(store('files').count()), waiting: await done(store('waiting').count()) }))
    await exchange(storage)
    const left = await inTransaction('readonly', ['files', 'waiting', 'sent'], async (store) => ({
      files: await done(store('files').count()),
      waiting: await done(store('waiting').count()),
      sentWithFile: (await done(store('sent').getAll())).filter((row) => 'files' in row).length,
    }))
    const sealed = storage.attachments.get(file)
    return { end, kept, left, entries: storage.entries.length, isNamed: storage.named.includes(file), sealed: sealed ? hex(sealed) : null }
  },
  /** The file is there and named, then a device deletes it; the branch that the entries went on loses, and they are sent again. */
  fileDeletedSince: async () => {
    await begin()
    storage.keyrings.push(await after({ by: phone, newKey: true }))
    await exchange(storage)
    await writeChanges([record(1), ofFile], vault, { identifier: file, sealed: bytes('0f') })
    await exchange(storage)
    storage.attachments.clear()
    storage.keyrings = [first, await after({ by: code, newKey: true })]
    storage.entries = []
    await exchange(storage)
    return { entries: storage.entries.length, waiting: (await unsentChanges()).counters.length }
  },
  /**
   * A source and its file are there, then another device deletes the file. The source gets another name here, with a new file for another source waiting beside. What each
   * request that was accepted named.
   */
  renamedOnceSent: async () => {
    await begin()
    const requests: Identifier[][] = []
    const append = storage.append
    storage.append = async (held, entries, options) => {
      const isTaken = await append(held, entries, options)
      requests.push(options?.files ?? [])
      return isTaken
    }
    const called = (name: string) => [{ record: 'source/s', field: 'name', value: name }]
    await writeChanges([...called('Chalet'), { record: 'source_file/s', field: 'attachment_id', value: file }], vault, { identifier: file, sealed: bytes('0f') })
    await exchange(storage)
    storage.attachments.clear()
    await writeChanges(called('Home'))
    await exchange(storage)
    await writeChanges(called('Seaside'))
    const second = identifier('f2'.repeat(16))
    storage.attachments.set(second, bytes('0e'))
    await writeChanges([{ record: 'source_file/t', field: 'attachment_id', value: second }], vault, { identifier: second, sealed: bytes('0e') })
    await exchange(storage)
    return { requests, file, second, entries: storage.entries.length, waiting: (await unsentChanges()).counters.length }
  },
  /** The browser has no room for the file: how it ends, and what is kept. */
  fileWithoutRoom: async () => {
    await begin()
    const put = IDBObjectStore.prototype.put
    IDBObjectStore.prototype.put = function (...given) {
      if (this.name === 'files') throw new DOMException('no room', 'QuotaExceededError')
      return put.apply(this, given)
    }
    const end = await writeChanges([record(1), ofFile], vault, { identifier: file, sealed: bytes('0f') }).then(() => 'kept', (error: Error) => error.name)
    IDBObjectStore.prototype.put = put
    return { end, waiting: (await unsentChanges()).counters.length, fields: (await inState()).fields.length }
  },
  start: () => begin(),
  /** As many gestures at once as moving a list about makes. How many of them were not kept. */
  writeMany: async (from: number, count: number) => {
    const ends = await Promise.allSettled(Array.from({ length: count }, (_, index) => writeChanges([record(from + index)])))
    return ends.filter(({ status }) => status === 'rejected').length
  },
  /** Another tab takes the next keyring while an exchange starts here. */
  keyringMoved: async () => {
    await begin()
    await writeChanges([record(1)])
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
    await writeChanges([record(1)])
    await loseAnswer()
    storage.entries[0] = storage.entries[0]!.map((byte, index) => (index === 60 ? byte ^ 1 : byte))
    await exchange(storage)
    storage.keyrings = [first, await after({ by: code, newKey: true })]
    await exchange(storage)
    return outcome()
  },
  unsent: () => unsentChanges(),
  /** What the state becomes of `batches`, each an entry of the other device, then once all of them are there a second time under other names. */
  merge: async (batches: { fields: unknown[]; entries: unknown[] }[]) => {
    await begin()
    const sealed = () => Promise.all(batches.map(({ fields, entries }, index) => ofPhone(index + 1, [...fields, ...entries])))
    storage.entries = await sealed()
    const warnings = [...(await exchange(storage)).warnings]
    const once = await inState()
    storage.entries.push(...(await sealed()))
    warnings.push(...(await exchange(storage)).warnings)
    return { warnings, once, twice: await inState() }
  },
  /** Reads entries of the other device, by their numbers and what they say. */
  read: async (entries: [counter: number, records: unknown[]][]) => {
    await begin()
    for (const [counter, records] of entries) storage.entries.push(await ofPhone(counter, records))
    return { warnings: [...(await exchange(storage)).warnings], ...(await inState()) }
  },
  inState,
  exchangeAndTell,
  /** Two entries of the other device, that its snapshot stands for and that are gone, and a third one that follows. */
  snapshotFirst: async () => {
    await snapshotOfTwo()
    return exchangeAndTell()
  },
  /** The start of the journal is gone with the snapshot that stood for it, if the storage does not say `isWhole`. A device that knows it publishes another one in the end. */
  snapshotGone: async (isWhole: boolean | null) => {
    await begin()
    storage.entries = [await ofPhone(1, [nameAt(1, 'gone')]), await ofPhone(2, [])]
    storage.purged = 2
    storage.isWhole = isWhole
    const first = await exchangeAndTell()
    const again = await exchangeAndTell()
    const { isPartial } = await inTransaction('readonly', ['device'], readState)
    await publish({ covered: { [phone.id]: upTo(2) }, state: [nameAt(1, 'from the snapshot')], covers: 2 })
    return { first, again, isPartial, asked: storage.askedForFormer, last: await exchangeAndTell(), end: (await inTransaction('readonly', ['device'], readState)).isPartial }
  },
  /** As `snapshotFirst`, once `count` that nobody reads were put there after it. `asked` is how many times those before the latest one were asked for. */
  snapshotPastFalseOnes: async (count: number, epoch?: number) => {
    await snapshotOfTwo()
    for (let made = 0; made < count; made++) publishFalse(epoch)
    return { first: await exchangeAndTell(), again: await exchangeAndTell(), asked: storage.askedForFormer }
  },
  /** The same for a device that was away for long, and that knows of something gone since. */
  snapshotAwayPastFalseOne: async (epoch: number) => {
    await begin()
    storage.entries = [await ofPhone(1, [favourite('gone'), favourite('kept')])]
    await exchange(storage)
    storage.entries.push(await ofPhone(2, []), await ofPhone(3, [nameAt(1, 'after')]))
    storage.purged = 2
    await publish({ covered: { [phone.id]: upTo(2) }, state: [favourite('kept')], covers: 2 })
    publishFalse(epoch)
    const now = Date.now
    Date.now = () => now() + 181 * 86_400_000
    try {
      return { first: await exchangeAndTell(), again: await exchangeAndTell(), asked: storage.askedForFormer }
    } finally {
      Date.now = now
    }
  },
  /** A snapshot that says less than the journal read here: one element is gone, two of this device may be on their way there. */
  snapshotAfter: async (isWhole: boolean) => {
    await begin()
    storage.entries = [await ofPhone(1, [favourite('gone'), favourite('kept')]), await ofPhone(2, [nameAt(1, 'read')])]
    await writeChanges([{ record: 'favorites/P', element: 'channel/S/sent', isIn: true }])
    await exchange(storage)
    await writeChanges([{ record: 'favorites/P', element: 'channel/S/waits', isIn: true }])
    await publish({ covered: { [phone.id]: upTo(isWhole ? 3 : 1) }, state: [favourite('kept'), nameAt(2, 'later')], covers: 2 })
    return exchangeAndTell()
  },
  /** As `snapshotAfter`, once the author of the snapshot read all that this device wrote. */
  snapshotOfOwn: async () => {
    await begin()
    await writeChanges([{ record: 'favorites/P', element: 'channel/S/own', isIn: true }])
    await exchange(storage)
    await publish({ covered: { [phone.id]: upTo(1), [here.id]: upTo(1) }, state: [nameAt(1, 'theirs')], covers: 1 })
    return exchangeAndTell()
  },
  /** A snapshot that nobody should take, then the next one, that all take. */
  snapshotRefused: async (fault: 'changed' | 'revoked' | 'missing' | 'stranger' | 'attachment') => {
    await begin()
    storage.entries = [await ofPhone(1, [nameAt(1, 'read')])]
    const given = { covered: { [phone.id]: upTo(5) }, state: [nameAt(2, 'theirs')], covers: 0 }
    await publish({ ...given, ...(fault === 'stranger' && { by: member('3') }) })
    const { attachment, header } = storage.snapshot!
    if (fault === 'changed') header[70]! ^= 1
    if (fault === 'missing') storage.attachments.clear()
    if (fault === 'attachment') storage.attachments.get(attachment)![100]! ^= 1
    if (fault === 'revoked') storage.keyrings.push(await after({ by: here, revoke: [phone], seen: upTo(5) }))
    const refused = await exchangeAndTell()
    const isInPlace = storage.snapshot?.header === header
    const again = await exchangeAndTell()
    const next = storage.keyrings.length === 1 ? common : (await common.openNext(storage.keyrings.at(-1)!, here.reader))!
    await publish({ ...given, by: fault === 'revoked' ? here : phone, under: next })
    return { refused, isInPlace, again, next: await exchangeAndTell() }
  },
  /** Nothing was read for `days`, and meanwhile an element went, whose removal nobody remembers. */
  snapshotAway: async (days: number) => {
    await begin()
    storage.entries = [await ofPhone(1, [favourite('gone'), favourite('kept')])]
    await exchange(storage)
    storage.entries.push(await ofPhone(2, []), await ofPhone(3, []), await ofPhone(4, [nameAt(1, 'after')]))
    storage.purged = 3
    await publish({ covered: { [phone.id]: upTo(3) }, state: [favourite('kept')], covers: 3 })
    const now = Date.now
    Date.now = () => now() + days * 86_400_000
    return exchangeAndTell().finally(() => (Date.now = now))
  },
  /**
   * As `snapshotAway`, once 181 days went by, with an entry of a later vault key right after what the snapshot stands for, then one of this key. `isSnapshotLater`: the snapshot is of that key too.
   * Before the keyring has it, then after.
   */
  snapshotAwayLater: async (isSnapshotLater: boolean) => {
    await begin()
    storage.entries = [await ofPhone(1, [favourite('gone'), favourite('kept')])]
    await exchange(storage)
    const next = (await common.openNext(await after({ by: phone, newKey: true }), phone.reader))!
    storage.entries.push(await ofPhone(2, []), await ofPhone(3, []), await ofPhone(4, [nameAt(1, 'later')], next), await ofPhone(5, [nameAt(1, 'after', 'two'), favourite('new')]))
    storage.purged = 3
    await publish({ under: isSnapshotLater ? next : common, covered: { [phone.id]: upTo(3) }, state: [favourite('kept')], covers: 3 })
    const now = Date.now
    Date.now = () => now() + 181 * 86_400_000
    try {
      const before = [await exchangeAndTell(), await exchangeAndTell()]
      storage.keyrings.push(next.bytes)
      return [...before, await exchangeAndTell(), await exchangeAndTell()]
    } finally {
      Date.now = now
    }
  },
  /** How many days after the first reading the last one is said to be, when something of a later vault key waits and it is read again after so many. */
  daysRead: async (days: number) => {
    await begin()
    const next = (await common.openNext(await after({ by: phone, newKey: true }), phone.reader))!
    storage.entries = [await ofPhone(1, [], next)]
    const readAt = async () => (await inTransaction('readonly', ['device'], readState)).readAt!
    await exchange(storage)
    const [first, now] = [await readAt(), Date.now]
    Date.now = () => now() + days * 86_400_000
    await exchange(storage).finally(() => (Date.now = now))
    return Math.round((await readAt() - first) / 86_400_000)
  },
  /** What was removed `days` ago, in a snapshot. */
  snapshotOfRemoval: async (days: number) => {
    await begin()
    await publish({ covered: { [phone.id]: upTo(1) }, state: [favourite('one', Date.now() - days * 86_400_000)], covers: 0 })
    await exchange(storage)
    return (await inState()).entries.length
  },
  /** Another tab reads the journal while this one waits for the attachment. */
  snapshotOvertaken: async () => {
    await begin()
    storage.entries = [await ofPhone(1, [favourite('one')])]
    await exchange(storage)
    storage.entries.push(await ofPhone(2, [favourite('two')]))
    await publish({ covered: { [phone.id]: upTo(1), [here.id]: upTo(1) }, state: [], covers: 1 })
    const attachment = storage.attachment
    storage.attachment = async (...given) => {
      const own = (await openOwnDevice())!
      const position = (await journalPosition())!
      const page = (await storage.readSince(own.keyring, position))!
      await receivePage(own, own.keyring, position, page, last)
      own.keyring.close()
      return attachment(...given)
    }
    return exchangeAndTell()
  },
  /** Plays a case of the vectors, an exchange for each of its steps: what each asked first, read and left, as the case tells it. */
  laterCase: async (case_: LaterKeyCase) => {
    await enrol(case_.x25519Private, group('keyring').find(({ signer }) => signer === case_.reader)!.signerSeed)
    const [reader, sealed] = [readerOf(case_), sealedKeyrings()]
    storage = new Storage()
    storage.vault = vaultOfCases()
    const asked: (string | null)[] = []
    storage.readSince = async (_, cursor) => {
      asked.push(cursor)
      const page = Number(cursor)
      return { entries: (case_.pages[page] ?? []).map(bytes), cursor: String(Math.min(page + 1, case_.pages.length)), hasMore: page + 1 < case_.pages.length, snapshot: null }
    }
    const steps = []
    let before: string[] = []
    for (const { held } of case_.steps) {
      storage.keyrings = sealed.slice(0, held)
      if (steps.length === 0) await keepKeyring(reader.identifier, [await Keyring.reopen(sealed[held - 1]!, sha256(sealed[held - 1]!), vaultOfCases(), reader)], secret('0e'.repeat(32)))
      asked.length = 0
      const { warnings } = await exchange(storage)
      const seen = await inTransaction('readonly', ['seen'], async (store) => ((await done(store('seen').getAllKeys())) as [string, number][]).map(([author, counter]) => `${author} ${counter}`))
      const { laterKey } = await inTransaction('readonly', ['device'], readState)
      steps.push({
        from: Number(asked[0]),
        read: seen.filter((name) => !before.includes(name)).sort(),
        refused: warnings.has('refusedEntry'),
        waits: laterKey && { page: Number(laterKey.position), epoch: laterKey.epoch },
        isSaid: warnings.has('laterKey'),
      })
      before = seen
    }
    return steps
  },
  /** An entry is there before the keyring that has its key, or before this device hears of it: `comes` tells when that is. */
  laterEntry: async (comes: 'afterwards' | 'duringTheReading') => {
    await begin()
    const next = (await common.openNext(await after({ by: phone, newKey: true }), phone.reader))!
    storage.entries = [await ofPhone(1, [nameAt(1, 'before', 'zero')]), await ofPhone(2, [nameAt(1, 'under the later key')], next), await ofPhone(3, [nameAt(1, 'after', 'two')])]
    await writeChanges([record(1)])
    if (comes === 'duringTheReading') {
      const readSince = storage.readSince
      storage.readSince = async (...given) => {
        if (storage.keyrings.length === 1) storage.keyrings.push(next.bytes)
        return readSince(...given)
      }
      return [await exchangeAndTell()]
    }
    const waiting = [await exchangeAndTell(), await exchangeAndTell()]
    storage.keyrings.push(next.bytes)
    return [...waiting, await exchangeAndTell()]
  },
  /** The latest snapshot is under a key whose keyring the storage does not give yet. What it stands for is gone from the journal. */
  laterSnapshot: async () => {
    await begin()
    const next = (await common.openNext(await after({ by: phone, newKey: true }), phone.reader))!
    storage.entries = [await ofPhone(1, []), await ofPhone(2, [nameAt(1, 'after', 'two')])]
    storage.purged = 1
    await publish({ under: next, covered: { [phone.id]: upTo(1) }, state: [nameAt(1, 'from the snapshot')], covers: 1 })
    await writeChanges([record(1)])
    const waiting = await exchangeAndTell()
    storage.keyrings.push(next.bytes)
    return [waiting, await exchangeAndTell()]
  },
  /** Exchanges so many days after something of a later vault key came, another entry of an epoch between the two being there from the second one on. */
  laterFor: async (kind: 'entry' | 'snapshot', days: number[], isWhole = true) => {
    await begin()
    storage.isWhole = isWhole
    const second = (await common.openNext(await after({ by: phone, newKey: true }), phone.reader))!
    const third = (await second.openNext(await keyringAfter(second, { by: phone, newKey: true }), phone.reader))!
    later = [second.bytes, third.bytes]
    const said = [nameAt(1, 'later')]
    if (kind === 'entry') storage.entries = [await ofPhone(1, said, third)]
    else await publish({ under: third, covered: { [phone.id]: upTo(1) }, state: said, covers: 0 })
    const theirs = storage.snapshot
    const now = Date.now
    const told = []
    for (const [index, day] of days.entries()) {
      if (index === 1 && kind === 'entry') storage.entries.push(await ofPhone(2, [], second))
      Date.now = () => now() + day * 86_400_000
      told.push({ ...(await exchangeAndTell().finally(() => (Date.now = now))), isOwn: storage.snapshot !== theirs })
    }
    return told
  },
  laterComes: () => {
    storage.keyrings.push(...later)
    return exchangeAndTell()
  },
  /** The storage knows no position any more, or another branch won, while something waits: whether it is waited for still, before the journal is read again. */
  laterForgotten: async (by: 'cursor' | 'branch') => {
    await begin()
    const next = (await common.openNext(await after({ by: phone, newKey: true }), phone.reader))!
    storage.keyrings.push(next.bytes)
    const latest = (await next.openNext(await keyringAfter(next, { by: phone, newKey: true }), phone.reader))!
    storage.entries = [await ofPhone(1, []), await ofPhone(2, [], latest)]
    await exchange(storage)
    const waiting = () => inTransaction('readonly', ['device'], async (store) => (await readState(store)).laterKey)
    const before = await waiting()
    if (by === 'branch') storage.keyrings = [first, await after({ by: code, newKey: true })]
    let isRefused = false
    storage.readSince = async (_, cursor) => {
      if (by === 'branch' || isRefused) throw new Cut(`${cursor}`)
      isRefused = true
      throw new StorageRefusal(400, 'cursor_invalid')
    }
    const asked = await exchange(storage).catch((error: Error) => error.message)
    return { before, asked, now: await waiting() }
  },
  /** What the words find, and what it takes to know: nothing is asked for words that are wrong. */
  wordsIssues: async () => {
    await beforeJoining()
    const issue = async (written: string, { at = origin, known = code, isOut = false } = {}) => {
      const { asked, recovery } = forWords(known)
      const found = await findByWords(written, at, { storage: recovery, isOut })
      return [found.kind, ...asked]
    }
    const issues = [await issue('only two'), await issue(`zzzz ${typed().replace(/^\S+ /, '')}`), await issue(typed(), { at: 'http://192.168.1.20:8080' }), await issue(typed(words('2')))]
    // The storage says that the vault is that of other words.
    issues.push(await issue(typed(words('2')), { known: words('2') }))
    await keepKeyring(here.id, [common], secret('0e'.repeat(32)))
    issues.push(await issue(typed()))
    // Left out, with words that are those of another vault.
    const { recovery } = forWords()
    issues.push([(await findByWords(typed(), origin, { isOut: true, storage: { ...recovery, findVault: async () => identifier('0c'.repeat(16)) } })).kind])
    return issues
  },
  /** Finds the vault, then takes `phone` out of it, or nobody. */
  wordsFound: async (isPhoneOut: boolean, snapshotBy: 'stays' | 'leaves' | null = null) => {
    await beforeJoining()
    if (snapshotBy) {
      const last = (await (await common.openNext(storage.keyrings[1]!, phone.reader))!.openNext(storage.keyrings[2]!, phone.reader))!
      await publish({ by: snapshotBy === 'stays' ? here : phone, under: last, covered: { [phone.id]: upTo(12), [here.id]: upTo(4) }, state: [], covers: 0 })
    }
    const { asked, recovery } = forWords()
    const found = (await findByWords(typed(), origin, { storage: recovery })) as WordsVault
    const { version } = found.found.keyring
    const devices = found.devices.map(({ name }) => name)
    const { seen, snapshot } = (await found.takeOut(new Set(isPhoneOut ? [phone.id] : []))) as LeavingEntries
    const stranger = await found.takeOut(new Set([member('5').id])).then(() => 'taken out', (error: Error) => error.name)
    found.close()
    return { asked, version, devices, seen: Object.fromEntries([...seen].map(([author, counters]) => [author === phone.id ? 'phone' : author, counters])), isSnapshotTaken: snapshot !== null && hex(snapshot) === hex(sha256(storage.snapshot!.header)), stranger }
  },
  /**
   * A former try was let in, then cut before this browser heard of it: the place it has is given up by itself. Not that of `another` browser, which has the same identifier and keys of
   * its own.
   */
  wordsAgain: async (another: boolean) => {
    await beforeJoining()
    const lost = forWords()
    let named: Identifier
    await findByWords(typed(), origin, { storage: { ...lost.recovery, addDevice: (_, device) => ((named = device), Promise.reject(new StorageRefusal(502))) } })
    const last = (await (await common.openNext(storage.keyrings[1]!, phone.reader))!.openNext(storage.keyrings[2]!, phone.reader))!
    const tries = await inTransaction('readonly', ['device'], (store) => done<Map<Identifier, Bytes>>(store('device').get('joinTries')))
    const ghost = { ...member('6').device, identifier: named!, ...(!another && { signingKey: tries.get(named!)! }) }
    storage.keyrings.push(await keyringAfter(last, { by: code, add: [{ device: ghost }], newKey: true }))
    const { asked, recovery } = forWords()
    const found = (await findByWords(typed(), origin, { storage: recovery })) as WordsVault
    const isNew = found.found.identifier !== named!
    const devices = found.devices.map(({ name }) => name)
    asked.length = 0
    await found.takeOut(new Set())
    found.close()
    return { isNew, devices, asked: asked.slice(0, 2) }
  },
  /** Joins with the words, and takes `phone` out or nobody. `trouble` is what happens on the way. */
  wordsJoin: async (isPhoneOut: boolean, trouble: 'changed' | 'changedLate' | 'answerLost' | 'gone' | 'notKept' | 'cutLost' | 'cutAway' | null = null) => {
    await beforeJoining()
    silence()
    const { asked, recovery } = forWords()
    let isGone = false
    const takePhoneOut = async () => void storage.keyrings.push(await keyringAfter(await latestAsPhone(), { by: here, revoke: [phone] }))
    const opened = recovery.open(vault, new Secret(new Uint8Array(32)))
    const troubled: RecoveryStorage = {
      ...recovery,
      keepOnly: async (...given) => {
        if (trouble === 'cutAway') throw new StorageRefusal(502)
        const inForce = await recovery.keepOnly(...given)
        if (trouble === 'cutLost') throw new StorageRefusal(502)
        return inForce
      },
      swapKeyring: async (...given) => {
        if (trouble === 'changedLate') await takePhoneOut()
        if (!(await recovery.swapKeyring(...given))) return false
        isGone = trouble === 'gone'
        if (isGone || trouble === 'answerLost') throw new StorageRefusal(502)
        return true
      },
      open: () => ({ ...opened, keyringInForce: () => (isGone ? Promise.reject(new StorageRefusal(502)) : opened.keyringInForce()) }),
    }
    const found = (await findByWords(typed(), origin, { storage: troubled })) as WordsVault
    const isBusy = (await findByWords(typed(), origin, { storage: recovery }) as { kind: string }).kind
    if (trouble === 'changed') await takePhoneOut()
    if (trouble === 'notKept') revive(1e9)
    const put = IDBObjectStore.prototype.put
    if (trouble === 'notKept') IDBObjectStore.prototype.put = function (this: IDBObjectStore, ...given: Parameters<typeof put>) {
      if (given[1] === 'keyrings') throw new DOMException('no space', 'QuotaExceededError')
      return put.apply(this, given)
    }
    asked.length = 0
    const before = storage.keyrings.length
    const issue = await found.join('A browser', new Set(isPhoneOut ? [phone.id] : []))
    IDBObjectStore.prototype.put = put
    const names = await inTransaction('readonly', ['device'], (store) => done(store('device').getAllKeys()))
    const result = { issue, isBusy, asked, added: storage.keyrings.length - before, kept: names.map(String).filter((name) => ['keyrings', 'token', 'joinTries', 'nextKeys'].includes(name)) }
    if (issue && issue !== 'changed' && issue !== 'oldStorage') {
      const next = (await findByWords(typed(), origin, { storage: recovery })) as WordsVault
      const shown = next.devices.map(({ name }) => name)
      const again = await next.join('A browser')
      return { ...result, shown, again, devices: await devicesAsHere() }
    }
    return { ...result, devices: await devicesAsHere() }
  },
  /** Who is proposed to lose its place by each try that comes to nothing: the first one, the next one, and the one after the user kept them all. Then what is kept of it once this browser joined. */
  wordsChosen: async () => {
    await beforeJoining()
    silence()
    const { recovery } = forWords()
    const cut: RecoveryStorage = { ...recovery, swapKeyring: () => Promise.reject(new StorageRefusal(502)) }
    const find = async () => (await findByWords(typed(), origin, { storage: cut })) as WordsVault
    const namesOf = (vault: WordsVault, chosen: ReadonlySet<Identifier>) => vault.devices.filter(({ identifier }) => chosen.has(identifier)).map(({ name }) => name)
    const one = await find()
    const first = namesOf(one, one.leaving)
    await one.join('A browser', new Set([phone.id]))
    const two = await find()
    const [next, asChosen] = [namesOf(two, two.leaving), namesOf(two, two.chosen)]
    await two.join('A browser', new Set())
    const three = await find()
    const otherwise = namesOf(three, three.leaving)
    await three.join('A browser', new Set([phone.id]))
    // Another vault may have the same devices.
    await noteChosen({ vault: identifier('0c'.repeat(16)), shown: new Set([here.id, phone.id]), leaving: new Set([phone.id]) })
    const four = await find()
    const elsewhere = namesOf(four, four.leaving)
    await four.join('A browser', new Set([phone.id]))
    await noteChosen({ vault, shown: null, leaving: 3 } as never)
    const five = await find()
    const unreadable = namesOf(five, five.leaving)
    await five.join('A browser', new Set([phone.id]))
    await noteChosen({ vault, shown: new Set([here.id, phone.id]), leaving: new Set([phone.id]), confirmed: 7, along: 7 } as never)
    const six = await find()
    const halfRead = namesOf(six, six.leaving)
    await six.join('A browser', new Set([phone.id]))
    await ((await findByWords(typed(), origin, { storage: recovery })) as WordsVault).join('A browser')
    const names = await inTransaction('readonly', ['device'], (store) => done(store('device').getAllKeys()))
    return { first, next, asChosen, otherwise, elsewhere, unreadable, halfRead, kept: names.map(String).filter((name) => name.startsWith('join')) }
  },
  /**
   * What the words find where the storage has `scene` in the place of the vault of before, then what comes of joining without the phone. `noise` is what a device that has a token may put
   * there and nobody reads: the others are those that the storage makes up, or lost.
   */
  wordsPast: async (scene: 'noise' | 'noises' | 'otherEnvelope' | 'laterFormat' | 'hole' | 'falseHint' | 'hint' | 'moreNoise' | 'changedOnTop' | 'oldStorage') => {
    await beforeJoining()
    silence()
    const put = (named: Identifier[], envelopeFormat?: number) => void storage.keyrings.push(noiseAfter(storage.keyrings.at(-1)!, named, envelopeFormat))
    // As many as it takes: each has a token, and names the next one.
    const accomplices = Array.from({ length: 40 }, (_, at) => identifier((0xa0 + at).toString(16).repeat(16)))
    let used = 0
    const putMore = () => put([accomplices[used++]!, accomplices[used]!])
    const last = await latestAsPhone()
    if (scene === 'laterFormat') put([phone.id]), (storage.keyrings.at(-1)![0] = 2)
    else if (scene === 'hole') put([phone.id]), put([phone.id]), delete storage.keyrings[3]
    else if (scene === 'otherEnvelope') put([phone.id], 2)
    else if (scene === 'hint' || scene === 'falseHint') storage.wordsVersion = scene === 'hint' ? 1 : 2
    else if (scene === 'moreNoise') put([phone.id, accomplices[0]!])
    else if (scene !== 'oldStorage') put([phone.id])
    if (scene === 'noises') put([phone.id]), put([phone.id])
    const { asked, known, recovery } = forWords()
    if (scene === 'moreNoise') for (const one of accomplices) known.add(one)
    const opened = recovery.open(vault, new Secret(new Uint8Array(32)))
    const watched: RecoveryStorage = {
      ...recovery,
      keepOnly: (...given) => {
        if (scene === 'oldStorage') return Promise.resolve('oldStorage')
        if (scene === 'moreNoise') putMore()
        return recovery.keepOnly(...given)
      },
      open: () => ({
        ...opened,
        // Whoever is about to lose its token puts another one there first.
        dropDevice: async (device) => {
          if (accomplices.includes(device)) putMore()
          await opened.dropDevice(device)
        },
      }),
    }
    const found = await findByWords(typed(), origin, { storage: watched })
    if (!(found instanceof WordsVault)) return { kind: found.kind, asked, added: storage.keyrings.length }
    const said = { devices: found.devices.length, leaving: found.leaving.size, isEndUnreadable: found.isEndUnreadable, isUnlikeHeld: found.isUnlikeHeld }
    const read = asked.filter((one) => one.startsWith('keyring'))
    if (scene === 'changedOnTop') storage.keyrings.splice(3, Infinity, await keyringAfter(last, { by: here, revoke: [phone] }))
    const before = storage.keyrings.length
    const issue = await found.join('A browser', new Set([phone.id]))
    return { ...said, read, issue, left: known.size, isKept: storage.keyrings.length === before, inForce: issue ? null : await devicesAsHere() }
  },
  /**
   * What the words find for a browser that held this vault, once the storage shows another one: `less`, of before the phone was taken out; `twoFaces`, a branch where it still is, then the right
   * keyring to whoever asks twice; `belowTheWords`, the same under a keyring of the words, which vouches for what comes before it; `sameBytes`, what it held, and a keyring since; `formerWords`, those
   * of before a change that it knows of; `newWords`, those of after a change that it does not. Then what comes of joining as it is proposed, or `isKept`, the phone keeping its place.
   */
  wordsHeld: async (scene: 'less' | 'twoFaces' | 'belowTheWords' | 'sameBytes' | 'formerWords' | 'newWords', isKept = false) => {
    await begin()
    silence()
    storage.entries = [await ofPhone(1, [nameAt(1, 'theirs')])]
    const revoking = await after({ by: here, revoke: [phone], seen: upTo(1) })
    if (scene === 'formerWords') storage.keyrings.push(await after({ by: code, newWords: words('2') }))
    else if (scene !== 'newWords') storage.keyrings.push(revoking)
    await exchange(storage)
    // It wrote once it was out.
    storage.entries.push(await ofPhone(2, [nameAt(2, 'late')]))
    const other = (await common.openNext(await after({ by: phone, newKey: true }), phone.reader))!
    const version = storage.keyringVersion
    if (scene === 'less' || scene === 'formerWords') storage.keyrings = [first]
    if (scene === 'newWords') storage.keyrings = [first, await after({ by: code, newWords: words('2') })]
    if (scene === 'sameBytes') storage.keyrings.push(await keyringAfter((await common.openNext(revoking, here.reader))!, { by: code, newKey: true }))
    if (scene === 'twoFaces' || scene === 'belowTheWords') {
      storage.keyrings = [first, other.bytes, await keyringAfter(other, { by: scene === 'twoFaces' ? phone : code, newKey: true })]
      storage.wordsVersion = scene === 'twoFaces' ? 1 : 3
      let isAskedAgain = scene === 'belowTheWords'
      storage.keyringVersion = async (asked) => {
        if (asked !== 2) return version(asked)
        const given = isAskedAgain ? revoking.slice() : await version(asked)
        isAskedAgain = true
        return given
      }
    }
    const { recovery } = forWords(scene === 'newWords' ? words('2') : code)
    const found = await findByWords(typed(scene === 'newWords' ? words('2') : code), origin, { isOut: true, storage: recovery })
    if (!(found instanceof WordsVault)) return { kind: found.kind, added: storage.keyrings.length }
    const names = (ids: ReadonlySet<Identifier>) => found.devices.filter(({ identifier }) => ids.has(identifier)).map(({ name }) => name)
    const said = { returning: names(found.returning), leaving: names(found.leaving), isEndUnreadable: found.isEndUnreadable, isUnlikeHeld: found.isUnlikeHeld }
    storage.keyringVersion = version
    const issue = await found.join('A browser', isKept ? new Set() : found.leaving)
    const own = (await openOwnDevice())!
    return { ...said, issue, phone: own.keyring.body.devices.find(({ identifier }) => identifier === phone.id)!.seen }
  },
  /**
   * Joined by the words, this browser reads what there was and is read by the others, even from the snapshot of a device that it took out. `isOutBefore`: it lost that place before it read anything, and took another one. That
   * device, or whoever has its token, then put `falseOnes` that nobody reads, of the vault key `epoch`.
   */
  wordsThenExchange: async (isOutBefore: boolean, falseOnes = 0, epoch?: number) => {
    await beforeJoining()
    silence()
    const last = await latestAsPhone()
    storage.entries = [await ofPhone(3, [nameAt(3, 'later')], last)]
    await publish({ under: last, covered: { [phone.id]: upTo(2) }, state: [nameAt(1, 'stood for', 'two')], covers: 0 })
    for (let made = 0; made < falseOnes; made++) publishFalse(epoch)
    const { recovery } = forWords()
    const issue = await ((await findByWords(typed(), origin, { storage: recovery })) as WordsVault).join('A browser', new Set([phone.id]))
    if (isOutBefore) {
      const lost = (await openOwnDevice())!.identifier
      storage.keyrings.push(await keyringAfter(await latestAs(here.reader), { by: here, revoke: [{ id: lost }] }))
      const again = await ((await findByWords(typed(), origin, { isOut: true, storage: recovery })) as WordsVault).join('A browser', new Set())
      if (again || (await openOwnDevice())!.identifier === lost) throw new Error('no other place')
    }
    await writeChanges([record(1)])
    const read = await exchangeAndTell()
    const now = await latestAsHere()
    const written = openEntry(storage.entries.at(-1)!, vault, now.vaultKeyOf(now.epoch)!, (name) => now.signingKeyOf(name))
    /** What the latest snapshot tells whoever joins next, null when nobody reads it. */
    const stands = async () => {
      const { header, attachment } = storage.snapshot!
      const key = now.vaultKeyOf(entryEpoch(header))
      const opened = key && openSnapshotHeader(header, vault, key, (name) => now.signingKeyOf(name))
      return opened && merged([await openSnapshotState(storage.attachments.get(attachment)!, opened, vault, key)]).writes.map(({ value }) => value).sort()
    }
    return { issue, names: read.names, warnings: read.warnings, written: (written.records[0] as { record: string }).record, stands: await stands() }
  },
  /** Left out by a thief, with a change that was not sent: the words give this browser a place again, and take the thief out. `at` cuts it there. */
  wordsBackAt: async (at: number) => {
    await begin()
    silence()
    storage.entries = [await ofPhone(1, [nameAt(1, 'theirs')])]
    await writeChanges([record(1)])
    await exchange(storage)
    await writeChanges([record(2), { record: 'favorites/P', element: 'channel/S/new', isIn: true }])
    storage.keyrings.push(await after({ by: phone, revoke: [here] }))
    const out = (await exchange(storage)).issue?.kind
    // Of before: it knows nothing of what waits here.
    const thief = (await common.openNext(storage.keyrings[1]!, phone.reader))!
    await publish({ under: thief, covered: { [phone.id]: upTo(1), [here.id]: upTo(1) }, state: [nameAt(1, 'theirs')], covers: 2 })
    const { recovery } = forWords()
    const back = async () => {
      const found = await findByWords(typed(), origin, { isOut: true, storage: recovery })
      if (!(found instanceof WordsVault)) throw new Error(found.kind)
      return { shown: found.devices.map(({ name }) => name).slice(0, 1), issue: await found.join('A browser', new Set(found.devices.filter(({ identifier }) => identifier === phone.id).map(({ identifier }) => identifier))) }
    }
    revive(at)
    const first = await back().catch(() => null)
    const isCut = cut.isDead || cut.steps >= at
    revive()
    const isBack = (await openOwnDevice())!.identifier !== here.id
    const second = isBack ? null : await back()
    const { issue, warnings } = await exchange(storage)
    const now = await latestAsHere(here.reader).catch(() => null)
    const own = (await openOwnDevice())!
    const active = own.keyring.body.devices.filter(({ seen, name }) => !seen && !name.startsWith('Device')).length
    const told = storage.entries.flatMap((entry) => {
      try {
        const { author, records } = openEntry(entry, vault, own.keyring.vaultKeyOf(entryEpoch(entry))!, (name) => own.keyring.signingKeyOf(name))
        return author === own.identifier ? records : []
      } catch {
        return []
      }
    }) as { record: string }[]
    const { fields, entries } = await inState()
    return {
      isCut,
      out,
      shown: (first ?? second)!.shown,
      issue: (second ?? first)!.issue,
      exchanged: issue,
      warnings: [...warnings],
      isReadByFormer: now !== null,
      active,
      isPhoneOut: own.keyring.body.devices.find(({ identifier }) => identifier === phone.id)!.seen !== null,
      waiting: (await unsentChanges()).counters.length,
      told: [...new Set(told.map(({ record }) => record))].sort(),
      inState: [...fields.map(({ record }) => record), ...entries.filter(({ removedAt }) => removedAt === null).map(({ element }) => element)].sort(),
    }
  },
  /**
   * Left out while files wait, that the storage forgot since, then given a place again by the words. One file was there and another device deleted it, one was replaced before it left, and one is
   * still to be read by the others. `isAway`: the journal was not read for long. What is kept once the place is taken, then what the storage has; `at` cuts the return there.
   */
  filesThenBack: async (isAway: boolean, at = Infinity) => {
    await begin()
    silence()
    const names = (record: string, value: Identifier) => ({ record: `source_file/${record}`, field: 'attachment_id', value })
    const [deleted, replaced, waiting] = ['f3', 'f2', 'f1'].map((byte) => identifier(byte.repeat(16))) as [Identifier, Identifier, Identifier]
    await writeChanges([names('t', deleted)], vault, { identifier: deleted, sealed: bytes('0d') })
    storage.attachments.set(deleted, bytes('0d'))
    await exchange(storage)
    storage.attachments.clear()
    const now = Date.now
    if (isAway) Date.now = () => now() + 181 * 86_400_000
    try {
      await writeChanges([names('s', replaced)], vault, { identifier: replaced, sealed: bytes('0e') })
      await writeChanges([record(2), names('s', waiting)], vault, { identifier: waiting, sealed: bytes('0f'.repeat(9)) })
      storage.keyrings.push(await after({ by: phone, revoke: [here] }))
      const out = (await exchange(storage)).issue?.kind
      storage.named = []
      const { recovery } = forWords()
      const back = async () => {
        const found = await findByWords(typed(), origin, { isOut: true, storage: recovery })
        if (!(found instanceof WordsVault)) throw new Error(found.kind)
        return found.join('A browser')
      }
      revive(at)
      const issue = await back().catch(() => 'cut')
      const isCut = cut.isDead
      revive()
      if ((await openOwnDevice())!.identifier === here.id) await back()
      const known = { [deleted]: 'deleted', [replaced]: 'replaced', [waiting]: 'waiting' }
      const kept = await inTransaction('readonly', ['files'], (store) => done(store('files').getAllKeys()))
      const end = (await exchange(storage)).issue
      const own = (await openOwnDevice())!
      const others = storage.entries.flatMap((entry) => {
        try {
          return openEntry(entry, vault, own.keyring.vaultKeyOf(entryEpoch(entry))!, (name) => own.keyring.signingKeyOf(name)).records
        } catch {
          return []
        }
      }) as { value?: string }[]
      const left = await inTransaction('readonly', ['files', 'waiting'], async (store) => ({ files: await done(store('files').count()), waiting: await done(store('waiting').count()) }))
      return {
        ...{ isCut, out, issue, end, left },
        kept: kept.map((name) => known[name as Identifier]),
        named: storage.named.map((name) => known[name]),
        sealed: hex(storage.attachments.get(waiting) ?? new Uint8Array()),
        isRead: others.some(({ value }) => value === waiting),
      }
    } finally {
      Date.now = now
    }
  },
  /** What the other device wrote on a branch that lost, and does not write again. */
  readOnLostBranch: async () => {
    await begin()
    const lost = (await common.openNext(await after({ by: phone, newKey: true }), phone.reader))!
    storage.keyrings.push(lost.bytes)
    storage.entries = [await ofPhone(1, [nameAt(1, 'theirs')], lost)]
    await exchange(storage)
    await writeChanges([record(1)])
    storage.keyrings = [first, await after({ by: code, newKey: true })]
    const refused = storage.snapshot
    const { warnings } = await exchange(storage)
    return { warnings: [...warnings], names: (await inState()).fields.map(({ value }) => value).sort(), hadSnapshot: refused !== null, snapshot: await snapshotThatStands() }
  },
  /** A third device writes, that the keyring held does not know; `isAdmitted` tells whether a later one does. */
  readUnknown: async (isAdmitted: boolean) => {
    await begin()
    const tablet = member('3')
    const sealed = await sealEntry(entryBody(tablet.id, 1, [nameAt(1, 'tablet')]), { vault, identifier: identifierOf(randomBytes(16)), epoch: 1 }, common.vaultKey, signerOf(secret(tablet.signingSeed)))
    storage.entries = [await ofPhone(1, [nameAt(1, 'phone', 'two')]), sealed]
    // It comes between the reading of the keyring and that of the journal.
    const readSince = storage.readSince
    const next = await after({ by: phone, add: [tablet] })
    storage.readSince = async (...given) => {
      if (isAdmitted && storage.keyrings.length === 1) storage.keyrings.push(next)
      return readSince(...given)
    }
    const { warnings } = await exchange(storage)
    return { warnings: [...warnings], names: (await inState()).fields.map(({ value }) => value).sort() }
  },
  /** Writes for a vault that this browser left since for this one. How it ended, and how many entries wait. */
  writtenForAnother: async () => {
    await begin()
    const another = identifierOf(randomBytes(16))
    const ends = []
    for (const its of [another, vault]) {
      ends.push(await checkWriting(its).then(() => 'ready', (error: Error) => error.name))
      ends.push(await writeChanges([record(1)], its).then(() => 'kept', (error: Error) => error.name))
      ends.push((await unsentChanges()).counters.length)
    }
    return ends
  },
  /** Writes when the clocks are so far apart, by the last contact. How it ended, and how many entries wait. */
  writeSkewed: async (skewMillis: number) => {
    await begin()
    storage.skewMillis = skewMillis
    await exchange(storage)
    storage.skewMillis = null
    const end = await writeChanges([record(1)]).then(() => 'kept', (error: Error) => error.name)
    return { end, waiting: (await unsentChanges()).counters.length, fields: (await inState()).fields.length }
  },
  /**
   * Writes twice while the clock of this device is `ahead`, then exchanges with it, then once more when it is right again, and writes again. What was sent, with how far from now
   * each of its times is, by the order of the numbers. `read` is a time that the other device wrote, that far from now, and that is read first.
   */
  writtenAhead: async (ahead: number, read: number | null = null) => {
    await begin()
    const now = Date.now
    const from = now()
    if (read !== null) storage.entries = [await ofPhone(1, [nameAt(from + read, 'theirs')])]
    await exchange(storage)
    const theirs = storage.entries.length
    Date.now = () => now() + ahead
    await writeChanges([{ record: 'channel_meta/S/one', field: 'name', value: 'first' }, { record: 'favorites/P', element: 'channel/S/one', isIn: true }])
    await writeChanges([{ record: 'channel_meta/S/one', field: 'name', value: 'second' }, { record: 'favorites/P', element: 'channel/S/one', isIn: false }])
    storage.skewMillis = -ahead
    const wrong = await exchange(storage).then(() => 'done', (error: Error) => error.name)
    const sentWhileWrong = storage.entries.length - theirs
    Date.now = now
    storage.skewMillis = 0
    await exchange(storage)
    await writeChanges([{ record: 'channel_meta/S/one', field: 'name', value: 'third' }])
    const next = Number((await inState()).fields[0]!.clock.slice(0, 15)) - from
    await exchange(storage)
    const sent = storage.entries.slice(theirs).flatMap((sealed) => readRecords(openEntry(sealed, vault, common.vaultKey, () => here.device.signingKey).records))
    const clocks = [...sent.flatMap(({ fields }) => fields.map(({ clock }) => clock)), ...sent.flatMap(({ entries }) => entries.map(({ tag }) => tag))]
    const removals = sent.flatMap(({ entries }) => entries.map(({ removedAt }) => removedAt ?? null)).filter((time) => time !== null)
    const others = merged(storage.entries.slice(theirs).map((sealed) => openEntry(sealed, vault, common.vaultKey, () => here.device.signingKey).records))
    const state = await inState()
    return {
      wrong,
      sentWhileWrong,
      latest: Math.max(...clocks.map((clock) => Number(clock.slice(0, 15))), ...removals) - from,
      next,
      areApart: new Set(sent.flatMap(({ fields }) => fields.map(({ clock }) => clock))).size === 3,
      earliest: Math.min(...clocks.map((clock) => Number(clock.slice(0, 15)))) - from,
      names: state.fields.map(({ value }) => value),
      standing: state.entries.filter(({ removedAt }) => removedAt === null).length,
      isAsSent: areSame(others, state),
    }
  },
  /**
   * Sends in two requests what follows a time that is far ahead, and that the other device wrote. The first one is lost, then sent again: the names of the entries, each time. What
   * the others read then, and whether it is as here.
   */
  sentAgain: async () => {
    await begin()
    const ahead = Date.now() + 172_800_000
    storage.entries = [await ofPhone(1, [nameAt(ahead, 'theirs'), favourite('one'), favourite('two', ahead)])]
    await exchange(storage)
    await writeChanges([{ record: 'channel_meta/S/one', field: 'name', value: 'first' }])
    await writeChanges([{ record: 'favorites/P', element: 'channel/S/one', isIn: false }])
    for (let each = 0; each < 28; each++) await writeChanges([{ record: 'channel_meta/S/one', field: 'name', value: `${each}` }])
    const append = storage.append
    const asked: Identifier[][] = []
    storage.append = async (held, entries, options) => {
      asked.push(entries.map(entryIdentifier))
      if (asked.length === 1) throw new Cut('the request is lost')
      return append(held, entries, options)
    }
    await exchange(storage).catch(() => {})
    await exchange(storage)
    const { fields, entries } = await inState()
    const others = merged(storage.entries.map((sealed) => openEntry(sealed, vault, common.vaultKey, (name) => common.signingKeyOf(name)).records))
    return { asked, name: others.writes[0]!.value, isAsSent: areSame(others, { fields, entries }) }
  },
  /** The records that each entry that waits is about, by the last part of their names. */
  recordsWaiting: async () => {
    const waiting = await inTransaction('readonly', ['waiting'], (store) => done<{ sealed: Bytes }[]>(store('waiting').getAll()))
    return waiting.map(({ sealed }) => openEntry(sealed, vault, common.vaultKey, () => here.device.signingKey).records.map((one) => (one as { record: string }).record.split('/').at(-1)))
  },
  gesture: (changes: Gesture[]) => writeChanges(changes).then(() => 'kept', (error: Error) => error.name),
  /**
   * Gives another name to a group of the user, or deletes it, then takes that back. Another device deletes it at the step `goneBefore`, and a screen drew it before that. Whether
   * the gesture, then its undoing, could be made; the name of the group at the end, and how many entries were written here.
   */
  groupGesture: async (what: 'rename' | 'delete', goneBefore: 'gesture' | 'undo' | null) => {
    await begin()
    const group = 'personal_group/P/mine'
    const nameIn = ({ writes }: Overlay) => writes.find(({ record, field }) => record === group && field === 'name')?.value ?? null
    const named = (value: string | null): Gesture => ({ record: group, field: 'name', value })
    const goes = async () => {
      storage.entries.push(await ofPhone(1, [{ record: group, field: 'name', value: null, clock: `${String(Date.now() + 1000).padStart(15, '0')}:0000000000:phone` }]))
      await exchange(storage)
    }
    await writeChanges([named('Mine')])
    await exchange(storage)
    if (goneBefore === 'gesture') await goes()
    const undo = await makeGesture((state) => {
      const former = nameIn(state)
      return former === null ? null : { changes: [named(what === 'rename' ? 'Ours' : null)], undo: [named(former as string)] }
    })
    if (goneBefore === 'undo') await goes()
    const isUndone = (await undo?.()) ?? false
    return { isMade: undo !== null, isUndone, name: nameIn(await sharedState()), written: (await inTransaction('readonly', ['device'], readState)).lastCounter }
  },
  /** Everything the disk holds, as text. */
  onDisk: () =>
    inTransaction('readonly', [...storeNames], async (store) => {
      const texts: string[] = []
      const visit = (value: unknown): void => {
        if (value instanceof Uint8Array) texts.push(new TextDecoder('latin1').decode(value))
        else if (typeof value === 'object' && value !== null) Object.entries(value).forEach(([name, one]) => (texts.push(name), visit(one)))
        else texts.push(String(value))
      }
      for (const name of storeNames) {
        visit(await done(store(name).getAllKeys()))
        visit(await done(store(name).getAll()))
      }
      return texts
    }),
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
  /** A tab goes on with the storage of a vault that this browser left for the one that it is of now. */
  exchangeOfAnother: async () => {
    await begin()
    await writeChanges([record(1)])
    let asked = 0
    storage.vault = identifier('0c'.repeat(16))
    storage.keyring = async () => {
      asked++
      return first
    }
    const answer = await exchange(storage).then(() => 'done', (error: Error) => error.message)
    return { answer, asked, waiting: (await unsentChanges()).counters.length }
  },
  /** A pairing that ends in this tab once another one left the vault. */
  keepAfterLeaving: async () => {
    const held = (await openKeptKeyring())!
    await leaveVault(await unsentChanges())
    return keepKeyring(here.id, [held], secret('0e'.repeat(32))).then(() => 'kept', (error: Error) => error.message)
  },
  hasKeys: async () => (await readDeviceKeys()) !== null,
  /** Gives the first keyring, for a real server to have it too: the actions that follow are for that one. */
  begin: async () => {
    await begin()
    return hex(first)
  },
  hold: (token: string) => void (real = new VaultStorage(vault, secret(token))),
  write: (counter: number) => writeChanges([record(counter)]),
  nextKeyring: async (by: 'phone' | 'words') => hex(await after({ by: by === 'phone' ? phone : code, newKey: true })),
  exchange: async () => (await exchange(real)).issue,
  /** Takes the phone out on the real server. */
  revokeReal: async () => {
    await noteRemovals(vault, [phone.id])
    return (await exchange(real)).issue
  },
  /** What the real server has once the phone is out of it. */
  afterRevokingReal: async () => {
    storage.keyrings = [first, (await real.keyringVersion(2))!]
    const { entries, snapshot } = (await real.readSince({ bytes: await real.keyring(), epoch: 2 }, null))!
    Object.assign(storage, { entries, snapshot })
    if (snapshot) storage.attachments.set(snapshot.attachment, (await real.attachment(snapshot.attachment))!)
    const { by, epoch, covered, isStateWhole } = (await snapshotThatStands())!
    return { snapshot: { by, epoch, covered, isStateWhole }, isLast: (await real.keyringVersion(3)) === null, ...(await afterRevoking()) }
  },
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
