import { render } from 'preact'
import { App } from '../../src/app.tsx'
import type { Change } from '../../src/changes.ts'
import { nameInClocks } from '../../src/clock.ts'
import { openAttachment } from '../../src/crypto/attachment.ts'
import { hex, randomBytes, readBase64url, type Bytes } from '../../src/crypto/bytes.ts'
import { ed25519PublicKey, signerOf } from '../../src/crypto/ed25519.ts'
import { identifierOf, parseIdentifier } from '../../src/crypto/identifier.ts'
import { openBackup } from '../../src/crypto/backup.ts'
import { sealBackup } from '../../src/crypto/backup-writer.ts'
import { Keyring } from '../../src/crypto/keyring.ts'
import { readRecoveryWords } from '../../src/crypto/recovery-code.ts'
import { RecoveryKeys } from '../../src/crypto/recovery-keys.ts'
import { entryBody, openEntry, sealEntry } from '../../src/crypto/journal-entry.ts'
import { unwrapFileKey } from '../../src/crypto/wrapped-key.ts'
import { x25519PublicKey } from '../../src/crypto/x25519.ts'
import { done, inTransaction, storeNames } from '../../src/database.ts'
import { enrolDeviceKeys, keepKeyring, keptKeyrings, openOwnDevice } from '../../src/device-store.ts'
import { change, journalPosition, leaveVault, receivePage, sharedState, unsentChanges, writeChanges } from '../../src/journal-store.ts'
import { openLanguage } from '../../src/language.ts'
import { readAccess } from '../../src/shared/shared.mjs'
import { noteRemovals, pendingRemovals } from '../../src/removal-store.ts'
import type { ExchangeStorage } from '../../src/sync/exchange.ts'
import { readRecords } from '../../src/sync/records.ts'
import { SourceIndexes } from '../../src/list/effective-list.ts'
import { indexesOnDisk } from '../../src/list/kept-indexes.ts'
import { openKeptStorage } from '../../src/sync/kept-storage.ts'
import { attachments, openStorage, revoke, sendChanges, sending, tellOut } from '../../src/sync/sending.ts'
import { StorageRefusal, StorageUnreachable } from '../../src/sync/storage.ts'
import { VaultStorage } from '../../src/sync/vault-storage.ts'
import '../../src/styles.css'
import '../../src/theme.ts'
import { asDeviceKey, bytes, secret } from '../crypto/assert.ts'
import { firstKeyring, keyringAfter, member, start, vault, words, type Member } from '../crypto/household.ts'
import { sealIndex } from '../crypto/index-of-source.ts'

// The whole site in a browser that is of an invented vault, without the pairing that leads into one.

const dayMillis = 86_400_000
const named = (digit: string, name: string): Member => {
  const one = member(digit)
  return { ...one, device: { ...one.device, name } }
}
const members = { here: named('1', 'Navigateur'), tv: named('2', 'TV du salon'), box: named('3', 'Ancienne box') }
/** One that the television let in, and one that this one let in. */
const guests = { guest: named('4', 'Tablette de passage'), theirs: named('5', 'Navigateur inconnu') }
/** One that the television let in as well, that this browser hears of later. */
const late = named('6', 'Tablette tardive')
const everyone = { ...members, ...guests, late }

type Household = {
  /** How long ago each device last wrote; one that is not there never did. */
  wrote?: Partial<Record<'tv' | 'box', number>>
  /** Those of the sources, `isPublished` once a TV read them; `channels` are those that it published, for a storage that has them. */
  sources?: { name: string; isPublished: boolean; channels?: Told[]; access?: string; file?: boolean; offset?: number }[]
  /** What each device says in its record, by field. */
  said?: Partial<Record<'tv' | 'box', Record<string, string | number>>>
  /** How long ago the journal was last read, null for never. */
  readDaysAgo?: number | null
  /** Whether the television let others in. */
  hasGuests?: boolean
  /** Whether this browser is the only device. */
  isAlone?: boolean
}

const clockAt = (time: number, { id }: Member, counter = 0) => `${String(time).padStart(15, '0')}:${String(counter).padStart(10, '0')}:${nameInClocks(id)}`

/** What a list says of a channel; `under` its key, when it is not its place. */
type Told = string | { name: string; shown?: string; tvgId?: string; under?: string; line?: string; quality?: string; rank?: number; adult?: boolean; country?: string; theme?: string | undefined; order?: number }
async function publish(channels: Told[], keyring: Keyring, daysAgo = 2, firstKey = 0): Promise<object> {
  const content = {
    version: 1,
    groups: [{ key: 'g', name: 'Groupe', order: 0 }],
    channels: channels.map((its, order) => {
      const { under, ...told } = typeof its === 'string' ? { name: its, under: its.startsWith('Commune') ? its : undefined } : its
      return { key: under ?? `${firstKey + order}`, order, group: 'g', country: 'BE', theme: 'news', rank: 6, ...told }
    }),
  }
  const identifier = identifierOf(randomBytes(16))
  const { sealed, record } = await sealIndex(new TextEncoder().encode(JSON.stringify(content)), identifier, keyring)
  published.set(identifier, sealed)
  return { ...record, made_at: Date.now() - daysAgo * dayMillis }
}

async function enrol(): Promise<void> {
  const [sealingKey, seed] = ['a1'.repeat(32), members.here.signingSeed]
  const pairs = {
    X25519: await asDeviceKey('X25519', bytes(sealingKey), x25519PublicKey(secret(sealingKey)).slice()),
    Ed25519: await asDeviceKey('Ed25519', bytes(seed), ed25519PublicKey(secret(seed)).slice()),
  }
  const generate = crypto.subtle.generateKey
  crypto.subtle.generateKey = (async ({ name }: { name: keyof typeof pairs }) => pairs[name]) as never
  await enrolDeviceKeys()
  crypto.subtle.generateKey = generate
}

const [decrypt, encrypt] = [crypto.subtle.decrypt.bind(crypto.subtle), crypto.subtle.encrypt.bind(crypto.subtle)]

/** What the storage has of the lists that a TV published. */
const published = new Map<string, Bytes>()
let asked = 0
/** How many entries came from the television after the first one. */
let received = 0

/** A storage that has the keyrings of this browser, and nothing to read after what was read. `isAway` until told otherwise. */
let isAway = false
let isFull = false
let entryAnswer: [status: number, type: string] | null = null
/** Those of the storage that is open. */
let keyringsThere: Bytes[] = []
/** The tests say when to ask. */
const nothingHeard = () => new Promise<never>(() => {})
/** As its announcements do: something changed there. */
let hear = () => {}
/** The attachments that it was asked to delete, and what it answers instead of doing so. */
const forgotten: string[] = []
let dropAnswer = 0
/** The devices that it was asked to refuse. */
const dropped = new Set<string>()
async function wholeStorage(): Promise<ExchangeStorage> {
  const keyrings = (keyringsThere = (await keptKeyrings()).map(({ bytes }) => bytes))
  const all: Partial<ExchangeStorage> & Pick<VaultStorage, 'vault' | 'dropAttachment' | 'listen'> = {
    vault,
    listen: (heard) => {
      hear = heard
      return nothingHeard()
    },
    skewMillis: null,
    keyring: async () => keyrings.at(-1)!.slice(),
    keyringVersion: async (version) => keyrings[version - 1]?.slice() ?? null,
    dropDevice: async (device) => void dropped.add(device),
    swapKeyring: async (_, next) => {
      if (isFull) throw new StorageRefusal(507, 'storage_full')
      return keyrings.push(new Uint8Array(next)) > 0
    },
    readSince: async (_, cursor) => ({ entries: [], cursor: cursor ?? '0', hasMore: false, snapshot: null }),
    snapshots: async () => ({ all: [], isWhole: true }),
    append: async () => {
      if (entryAnswer) throw new StorageRefusal(...entryAnswer)
      return true
    },
    attachment: async () => null,
    putAttachment: async () => {},
    dropAttachment: async (identifier) => {
      forgotten.push(identifier)
      if (dropAnswer) throw new StorageRefusal(dropAnswer, 'blob_in_use')
    },

    publishSnapshot: async () => true,
  }
  return new Proxy(all as ExchangeStorage, {
    get: (its, name) => {
      const held = Reflect.get(its, name) as unknown
      return typeof held !== 'function' ? held : (...given: unknown[]) => (isAway ? Promise.reject(new StorageUnreachable()) : (held as (...given: unknown[]) => unknown)(...given))
    },
  })
}

const actions = {
  /** Goes on with a storage that has the vault, away or not, with room for a keyring or not. */
  openWhole: async (isItAway = false, isItFull = false) => {
    isAway = isItAway
    isFull = isItFull
    await openStorage((await wholeStorage()) as VaultStorage)
  },
  /** It takes no entry from now on, and answers this. */
  refuseEntries: (status: number, type: string) => void (entryAnswer = [status, type]),
  /** The television lets one more in, that the next exchange tells of. */
  letIn: async () => {
    const { keyring } = (await openOwnDevice())!
    keyringsThere.push(await keyringAfter(keyring, { by: members.tv, add: [late] }))
  },
  /** The television signs one more keyring, with the same devices. */
  signAgain: async () => {
    const { keyring } = (await openOwnDevice())!
    keyringsThere.push(await keyringAfter(keyring, { by: members.tv }))
  },
  /** Other words take the place of those in force there. */
  changeWords: async () => {
    const { keyring } = (await openOwnDevice())!
    keyringsThere.push(await keyringAfter(keyring, { by: words('1'), newWords: words('2') }))
  },
  /** This browser hears of what changed there. */
  hear: () => hear(),
  /** Something that no device reads is in force there. */
  spoilThere: () => void keyringsThere.push(randomBytes(200)),
  /** The same, then the old box takes the television out. */
  letInThenOut: async () => {
    const { keyring, reader } = (await openOwnDevice())!
    const first = await keyringAfter(keyring, { by: members.tv, add: [late] })
    keyringsThere.push(first, await keyringAfter((await keyring.openNext(first, reader))!, { by: members.box, revoke: [members.tv] }))
  },
  /** As the screen of that device does. */
  takeOut: async (device: 'tv' | 'box') => {
    await revoke(vault, [members[device].id])
    await sendChanges()
  },
  /** Another tab is told to take the tablet out, which is not done yet. */
  noteTabletOut: async () => void (await noteRemovals(vault, [guests.guest.id])),
  /** It answers from now on. */
  comeBack: () => {
    isAway = false
    return sendChanges()
  },
  /** Which devices are to leave, which the storage refuses, and which are out of the keyring, by name. */
  async leaving() {
    const { keyring } = (await openOwnDevice())!
    const nameOf = (device: string) => Object.values(everyone).find(({ id }) => id === device)!.device.name
    return { pending: [...(await pendingRemovals())].map(nameOf), dropped: [...dropped].map(nameOf), out: keyring.body.devices.filter(({ seen }) => seen).map(({ name }) => name) }
  },
  /** Those that are noted to lose their place, but that no exchange looks at yet. */
  noted: () => inTransaction('readonly', ['device'], async (store) => (await done<{ devices: Set<string> } | undefined>(store('device').get('cutOff')))?.devices.size ?? 0),
  /** The note of those that lose their place is not to be read, or tells of `device` with nothing else that can be. */
  spoilNote: (device: 'tv' | null) => inTransaction('readwrite', ['device'], async (store) => void (await done(store('device').put(device ? { devices: new Set([members[device].id]), confirmed: 7 } : { devices: 7 }, 'cutOff')))),
  /** Those that the user kept are noted as they were before the note told what each yes was about. */
  forgetWhy: () =>
    inTransaction('readwrite', ['device'], async (store) => {
      const cut = await done<{ confirmed: Set<string> }>(store('device').get('cutOff'))
      await done(store('device').put({ ...cut, confirmed: new Set([...cut.confirmed].map((yes) => yes.split(' ')[0]!)) }, 'cutOff'))
    }),
  /** The disk fails the next time that those who are noted change. */
  failNoted: () => {
    const { put, delete: remove } = IDBObjectStore.prototype
    const fail = (name: unknown) => {
      if (name !== 'cutOff') return
      Object.assign(IDBObjectStore.prototype, { put, delete: remove })
      throw new DOMException('full', 'QuotaExceededError')
    }
    IDBObjectStore.prototype.put = function (this: IDBObjectStore, ...given: Parameters<typeof put>) {
      fail(given[1])
      return put.apply(this, given)
    }
    IDBObjectStore.prototype.delete = function (this: IDBObjectStore, name) {
      fail(name)
      return remove.call(this, name)
    }
  },
  /** The disk takes no removal. */
  refuseRemovals: () => {
    const put = IDBObjectStore.prototype.put
    IDBObjectStore.prototype.put = function (this: IDBObjectStore, ...given: Parameters<typeof put>) {
      if (given[1] === 'removals') throw new DOMException('full', 'QuotaExceededError')
      return put.apply(this, given)
    }
  },
  tellOut: () => tellOut(),
  async join({ wrote = {}, sources = [], said: ofDevices = {}, readDaysAgo = 0, hasGuests = false, isAlone = false }: Household): Promise<void> {
    await enrol()
    const code = words('1')
    const taken = [await start(await firstKeyring(isAlone ? [members.here] : Object.values(members), code), code)]
    if (hasGuests) {
      for (const [by, added] of [[members.tv, guests.guest], [guests.guest, guests.theirs]] as const) {
        const last = taken.at(-1)!
        taken.push((await last.openNext(await keyringAfter(last, { by, add: [added] }), members.here.reader))!)
      }
    }
    const keyring = taken.at(-1)!
    await keepKeyring(members.here.id, taken, secret('0e'.repeat(32)))
    const now = Date.now()
    const of = (author: Member, records: unknown[]) =>
      sealEntry(entryBody(author.id, 1, records), { vault, identifier: identifierOf(randomBytes(16)), epoch: 1 }, keyring.vaultKey, signerOf(secret(author.signingSeed)))
    const index = { attachment_id: 'ab'.repeat(16), attachment_key: 'AA', attachment_sha256: 'AA', attachment_size: 1, attachment_raw_size: 1, digest: 'AA', made_at: 1, author: 'tv' }
    const said = (record: string, fields: object, at: string) => Object.entries(fields).map(([field, value]) => ({ record, field, value, clock: at }))
    const entries = []
    for (const [name, days] of Object.entries(wrote) as ['tv' | 'box', number][]) {
      const at = clockAt(now - days * dayMillis, members[name])
      const records = said('profile/viewer', { name: 'Viewer', is_child: 0, created_at: 1 }, at)
      records.push(...said(`device/${members[name].id}`, ofDevices[name] ?? {}, at))
      if (name === 'tv') {
        for (const [place, { name, isPublished, channels, access, file, offset }] of sources.entries()) {
          records.push(...said(`source/s${place}`, { name, refresh_interval_ms: 86_400_000, created_at: place + 1, ...(access && { access }), ...(offset && { offset_minutes: offset }) }, at))
          if (file) records.push(...said(`source_file/s${place}`, { attachment_id: hex(new Uint8Array(16).fill(0xf0 + place)), attachment_key: 'AA', attachment_sha256: 'AA', attachment_size: 1, attachment_raw_size: 1 }, at))
          if (isPublished) records.push(...said(`source_index/s${place}`, channels ? await publish(channels, keyring) : index, at))
        }
      }
      entries.push(await of(members[name], records))
    }
    const own = (await openOwnDevice())!
    await receivePage(own, own.keyring, null, { entries, cursor: '1' }, { isKeyringLast: true, warn: (warning) => { throw new Error(warning) } })
    await inTransaction('readwrite', ['device'], (store) => change(store, { readAt: readDaysAgo === null ? null : now - readDaysAgo * dayMillis }))
  },

  /** The keyring that a storage starts the vault with. */
  async keyring(): Promise<string> {
    const { keyring } = (await openOwnDevice())!
    return hex(keyring.bytes)
  },
  /** Goes on with the storage that serves this page, under `token`. */
  open: (token: string) => openStorage(new VaultStorage(vault, secret(token))),
  /** As the site does when it opens. */
  openKept: () => openKeptStorage(),
  isSending: () => sending.value.isOpen,
  /** Until no sending is under way, and what the page reads again when one ends is read: what is written from then on is not heard of by a screen before it is told to read. */
  async idle(): Promise<void> {
    const drawn = () => new Promise((done) => requestAnimationFrame(() => setTimeout(done)))
    for (let ended = -1; sending.value.isRunning || sending.value.ended !== ended; ) {
      ended = sending.value.ended
      await drawn()
      await drawn()
      await sharedState()
    }
  },
  /** Leaves the vault with no token, or with one that does not open. */
  loseToken: (isDamaged: boolean) =>
    inTransaction('readwrite', ['device'], async (store) => {
      const kept = await done<{ sealed: Uint8Array }>(store('device').get('token'))
      kept.sealed[20]! ^= 1
      if (isDamaged) await done(store('device').put(kept, 'token'))
      else await done(store('device').delete('token'))
    }),
  /** The vault goes once its token is read, and before it is used. */
  leaveWhileOpening: async () => {
    crypto.subtle.decrypt = (async (...given: Parameters<typeof decrypt>) => {
      const opened = await decrypt(...given)
      crypto.subtle.decrypt = decrypt
      await leaveVault(await unsentChanges())
      // For the page to hear of it.
      await new Promise((resolve) => setTimeout(resolve, 100))
      return opened
    }) as typeof decrypt
    await openKeptStorage()
  },
  /** Goes on with a storage that has the lists alone, gives `count` of them, then is found to be away after a while; for all the rest, after `millis`. */
  openLists: (count = Infinity, its: string = vault, millis = 0) => {
    const lists: Partial<VaultStorage> = {
      vault: parseIdentifier(its)!,
      listen: nothingHeard,
      attachment: async (identifier: string) => {
        asked++
        if (count-- > 0) return published.get(identifier) ?? null
        await new Promise((resolve) => setTimeout(resolve, 1_000))
        throw new StorageUnreachable()
      },
    }
    const away = async () => {
      await new Promise((resolve) => setTimeout(resolve, millis))
      throw new StorageUnreachable()
    }
    return openStorage((millis ? new Proxy(lists, { get: (its, name) => Reflect.get(its, name) ?? away }) : lists) as VaultStorage)
  },
  /** How many lists were asked for. */
  asked: () => asked,
  /** What another device reads in `entries`, as the storage gives them. */
  async read(entries: string[]): Promise<unknown[]> {
    const { keyring } = (await openOwnDevice())!
    return entries.flatMap((entry) => openEntry(bytes(entry), vault, keyring.vaultKey, (name) => keyring.signingKeyOf(name)).records)
  },
  /** The file of the source that `entries` add, as another device reads it, `sealed` being what the storage has under the name they give. */
  async file(entries: string[], sealed: string): Promise<string> {
    const { keyring } = (await openOwnDevice())!
    const fields = readRecords(await actions.read(entries)).fields.filter(({ record }) => record.startsWith('source_file/'))
    if (new Set(fields.map(({ clock }) => clock)).size !== 1) throw new Error('its fields are not of one time')
    const { attachment_id, attachment_key, attachment_sha256, attachment_size } = Object.fromEntries(fields.map(({ field, value }) => [field, value])) as Record<string, string>
    const place = { vault, identifier: parseIdentifier(attachment_id)! }
    const facts = { sha256: readBase64url(attachment_sha256!)!, size: Number(attachment_size), rawSize: null }
    return new TextDecoder().decode(await openAttachment(bytes(sealed), place, unwrapFileKey(readBase64url(attachment_key!)!, keyring.vaultKey, place, 1), facts))
  },

  /** What every device reads of the sources. */
  async kept() {
    const state = await sharedState()
    return state.sources.map(({ id, name }) => {
      const access = readAccess(state.writes.find(({ record, field }) => record === `source/${id}` && field === 'access')?.value as string ?? '')
      return { name, access: access && [access.type, access.scheme, access.host, access.basePath, ...access.secrets.map(({ value }) => value)] }
    })
  },
  /** The attachments that the storage was asked to delete: from then on, it answers `answer`, or does it for 0. */
  forgotten: async (answer?: number) => {
    if (answer !== undefined) dropAnswer = answer
    return forgotten.splice(0)
  },
  /** What a source says in its own record, its access apart. */
  sourceOf: async (id: string) => Object.fromEntries((await sharedState()).writes.filter(({ record, field }) => record === `source/${id}` && field !== 'access').map(({ field, value }) => [field, value ?? null])),
  /** What a television that heard of nothing since tells: changes dated `daysAgo`, which come here by the journal. */
  async receive(changes: Change[], daysAgo: number): Promise<void> {
    const own = (await openOwnDevice())!
    const at = clockAt(Date.now() - daysAgo * dayMillis, members.tv, 7)
    const records = changes.map((change) => ('field' in change ? { ...change, clock: at } : { record: change.record, element: change.element, tag: at, removedAt: null }))
    const entry = await sealEntry(entryBody(members.tv.id, 2 + received++, records), { vault, identifier: identifierOf(randomBytes(16)), epoch: 1 }, own.keyring.vaultKey, signerOf(secret(members.tv.signingSeed)))
    await receivePage(own, own.keyring, await journalPosition(), { entries: [entry], cursor: `r${received}` }, { isKeyringLast: true, warn: (warning) => { throw new Error(warning) } })
  },
  /** Deletes a source, as any device may. */
  async remove(name: string): Promise<void> {
    const { id } = (await sharedState()).sources.find((source) => source.name === name)!
    await writeChanges([{ record: 'deleted_sources', element: id, isIn: true }])
  },
  /** The groups that the user made, a deleted one having no name. */
  groups: async () => (await sharedState()).writes.filter(({ record, field }) => record.startsWith('personal_group/') && field === 'name').map(({ record, value }) => ({ record, name: value ?? null })),
  /** The record of the playlist of that name. */
  playlistNamed: async (name: string) => (await sharedState()).writes.find(({ record, field, value }) => record.startsWith('playlist/') && field === 'name' && value === name)!.record,
  /** Has this browser and its storage level, and what came of it. */
  exchange: async () => {
    await sendChanges()
    return sending.value.problem
  },
  /** A TV read the first source again, `daysAgo`: these are its channels, numbered from `firstKey`. */
  async deposit(channels: Told[], daysAgo = 0, firstKey = 0): Promise<void> {
    const { keyring } = (await openOwnDevice())!
    await writeChanges(Object.entries(await publish(channels, keyring, daysAgo, firstKey)).map(([field, value]) => ({ record: 'source_index/s0', field, value })))
  },
  /** What names this browser in its vault. */
  here: async () => ({ device: (await openOwnDevice())!.identifier }),
  /** What a set holds. */
  elements: async (record: string) => (await sharedState()).elementsOf(record).sort(),
  /** All that the list of the profile is made of, as the devices tell it. */
  async shown(profile: string) {
    const { keyring } = (await openOwnDevice())!
    const overlay = await sharedState()
    const read = await new SourceIndexes(indexesOnDisk).refresh(overlay, keyring, attachments()!)
    const { groups, playlists } = overlay.list(profile, read.delivered)
    const toldAs = (ranking: string) =>
      groups.filter(({ grouping }) => (grouping ?? ranking) === ranking).map(({ id, name, channels }) => ({ id, name: name ?? null, channels: channels.map((channel) => channel.id) }))
    return {
      groups: Object.fromEntries(['provider', 'country', 'theme', 'country_theme'].map((ranking) => [ranking, toldAs(ranking)])),
      channels: Object.fromEntries(
        groups.flatMap((group) => group.channels).map(({ id, name, number, country, theme, qualities, quality, mark }) => [id, { name, number, country: country ?? null, theme: theme ?? null, qualities, quality: quality ?? null, mark: mark ?? null }]),
      ),
      playlists: playlists.map(({ id, name, firstNumber, channels }) => ({ id, name, firstNumber, channels: channels.map(({ channel, number, name, missing }) => ({ channel, number, name: name ?? null, missing })) })),
    }
  },
  /** What the profile hides, by identifier. */
  hiddenItems: async (profile = 'viewer') => (await sharedState()).elementsOf(`hidden/${profile}`),
  /** What the fields of `record` hold, a cleared one being null. */
  fieldsOf: async (record: string) => Object.fromEntries((await sharedState()).writes.filter((write) => write.record === record).map(({ field, value }) => [field, value ?? null])),
  /** Writes what another tab, or a device whose changes were just received, did: no screen is drawn again. */
  write: (changes: Change[]) => writeChanges(changes),
  /** What a device says once it treated what was written in this field of its record: `has` when it has something else. */
  async answer(device: 'tv' | 'box', field: string, result: 'applied' | 'refused', has?: string | number | null): Promise<void> {
    const record = `device/${members[device].id}`
    const { clock } = (await sharedState()).writes.find((write) => write.record === record && write.field === field)!
    await writeChanges([{ record, field: `ack/${field}`, value: `${clock}/${result}` }, ...(has === undefined ? [] : [{ record, field, value: has }])])
  },
  recordOf: async (device: 'tv' | 'box') => `device/${members[device].id}`,
  /** What the record of a device holds, by field. */
  async deviceRecord(device: 'tv' | 'box'): Promise<Record<string, unknown>> {
    return Object.fromEntries((await sharedState()).writes.filter(({ record }) => record === `device/${members[device].id}`).map(({ field, value }) => [field, value ?? null]))
  },
  /** The storage was found to be this far ahead of the clock of this device. */
  skew: (skewMillis: number) => inTransaction('readwrite', ['device'], (store) => change(store, { skewMillis })),
  /** The file of a backup that a device made with the words in force, in hexadecimal. `by` may be one that is not of this vault. */
  async backupBy(by: keyof typeof everyone, records: object[]): Promise<string> {
    const { keyring } = (await openOwnDevice())!
    return hex(await sealBackup(keyring, everyone[by].id, signerOf(secret(everyone[by].signingSeed)), new Map([[members.box.id, { max: 40, gaps: [] }]]), records))
  },
  /** What a device that has nothing reads in the backup `file` with the words `digit`. */
  async readBackup(file: string, digit: string) {
    const { author, covered, state, keyring } = await openBackup(new Blob([bytes(file)]), new RecoveryKeys(secret(words(digit))), null)
    return { author: Object.values(everyone).find(({ id }) => id === author)!.device.name, covered: Object.fromEntries(covered), records: readRecords(state).fields.map(({ record, field, value }) => `${record} ${field} ${value}`), version: keyring.version }
  },
  /** What waits for the other devices to be told. */
  told: async () => readRecords((await unsentChanges()).records!),
  /** A clock value of `tv`, so many days ago. */
  clockOfTv: (daysAgo: number) => clockAt(Date.now() - daysAgo * dayMillis, members.tv),
  /** The keyring in force here, and whether the words typed are its words. */
  async inForce(typed: string) {
    const { keyring } = (await openOwnDevice())!
    const read = readRecoveryWords(typed)
    if (read.kind !== 'valid') throw new Error(read.kind)
    const isTheirs = await Keyring.openWithWords(keyring.bytes, vault, new RecoveryKeys(read.entropy)).then(() => true, () => false)
    return { vault: keyring.vault, version: keyring.version, epoch: keyring.epoch, devices: keyring.body.devices.filter(({ seen }) => !seen).length, isTheirs }
  },
  /** How many files are kept for the entries that wait. */
  files: () => inTransaction('readonly', ['files'], (store) => done(store('files').count())),
  waiting: async () => (await unsentChanges()).counters.length,
  /** As the screen that will offer it. */
  leave: async () => leaveVault(await unsentChanges()),

  /** Every text and byte string this origin keeps. */
  async onDisk(): Promise<string[]> {
    const found: string[] = [...Object.entries(localStorage), ...Object.entries(sessionStorage)].flat()
    const walk = (value: unknown): void => {
      if (value instanceof Uint8Array) found.push(new TextDecoder('latin1').decode(value), hex(value))
      else if (value instanceof Map) [...value].forEach(walk)
      else if (typeof value === 'object' && value !== null && !(value instanceof CryptoKey)) Object.values(value).forEach(walk)
      else found.push(String(value))
    }
    for (const name of storeNames) walk(await inTransaction('readonly', [name], (store) => done(store(name).getAll())))
    return found
  },
  /** Has every reading of the vault fail, or go well again. */
  async failReading(isFailing: boolean): Promise<void> {
    crypto.subtle.decrypt = isFailing ? () => Promise.reject(new Error('for a while')) : decrypt
  },
  /** Has the sealing last as on a slow phone. */
  async slowSealing(millis: number): Promise<void> {
    crypto.subtle.encrypt = (async (...given: Parameters<typeof encrypt>) => {
      await new Promise((resolve) => setTimeout(resolve, millis))
      return encrypt(...given)
    }) as typeof encrypt
  },
  /** The start of the journal was gone when this browser came. */
  partial: () => inTransaction('readwrite', ['device'], (store) => change(store, { isPartial: true })),
  /** Fails to open from the next reading on. */
  spoil: () => inTransaction('readwrite', ['device'], async (store) => void (await done(store('device').delete('keys')))),
}
export type Actions = typeof actions

await openLanguage()
render(<App />, document.body)
Object.assign(window, { actions })
