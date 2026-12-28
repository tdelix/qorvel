import { render } from 'preact'
import { App } from '../../src/app.tsx'
import type { Change } from '../../src/changes.ts'
import { nameInClocks } from '../../src/clock.ts'
import { openAttachment } from '../../src/crypto/attachment.ts'
import { hex, randomBytes, readBase64url, type Bytes } from '../../src/crypto/bytes.ts'
import { ed25519PublicKey, signerOf } from '../../src/crypto/ed25519.ts'
import { identifierOf, parseIdentifier } from '../../src/crypto/identifier.ts'
import type { Keyring } from '../../src/crypto/keyring.ts'
import { entryBody, openEntry, sealEntry } from '../../src/crypto/journal-entry.ts'
import { unwrapFileKey } from '../../src/crypto/wrapped-key.ts'
import { x25519PublicKey } from '../../src/crypto/x25519.ts'
import { done, inTransaction, storeNames } from '../../src/database.ts'
import { enrolDeviceKeys, keepKeyring, openOwnDevice } from '../../src/device-store.ts'
import { change, leaveVault, receivePage, sharedState, unsentChanges, writeChanges } from '../../src/journal-store.ts'
import { openLanguage } from '../../src/language.ts'
import { readAccess } from '../../src/shared/shared.mjs'
import { readRecords } from '../../src/sync/records.ts'
import { openKeptStorage } from '../../src/sync/kept-storage.ts'
import { openStorage, sending } from '../../src/sync/sending.ts'
import { StorageUnreachable } from '../../src/sync/storage.ts'
import { VaultStorage } from '../../src/sync/vault-storage.ts'
import '../../src/styles.css'
import '../../src/theme.ts'
import { asDeviceKey, bytes, secret } from '../crypto/assert.ts'
import { firstKeyring, member, start, vault, words, type Member } from '../crypto/household.ts'
import { sealIndex } from '../crypto/index-of-source.ts'

// The whole site in a browser that is of an invented vault, without the pairing that leads into one.

const dayMillis = 86_400_000
const named = (digit: string, name: string): Member => {
  const one = member(digit)
  return { ...one, device: { ...one.device, name } }
}
const members = { here: named('1', 'Navigateur'), tv: named('2', 'TV du salon'), box: named('3', 'Ancienne box') }

type Household = {
  /** How long ago each device last wrote; one that is not there never did. */
  wrote?: Partial<Record<'tv' | 'box', number>>
  /** Those of the sources, `isPublished` once a TV read them; `channels` are those that it published, for a storage that has them. */
  sources?: { name: string; isPublished: boolean; channels?: string[] }[]
  /** What each device says in its record, by field. */
  said?: Partial<Record<'tv' | 'box', Record<string, string | number>>>
  /** How long ago the journal was last read, null for never. */
  readDaysAgo?: number | null
}

const clockAt = (time: number, { id }: Member, counter = 0) => `${String(time).padStart(15, '0')}:${String(counter).padStart(10, '0')}:${nameInClocks(id)}`

async function publish(channels: string[], keyring: Keyring): Promise<object> {
  const content = {
    version: 1,
    groups: [{ key: 'g', name: 'Groupe', order: 0 }],
    channels: channels.map((name, order) => ({ key: `${order}`, order, name, group: 'g', country: 'BE', theme: 'news', rank: 6 })),
  }
  const identifier = identifierOf(randomBytes(16))
  const { sealed, record } = await sealIndex(new TextEncoder().encode(JSON.stringify(content)), identifier, keyring)
  published.set(identifier, sealed)
  return record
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

const actions = {
  async join({ wrote = {}, sources = [], said: ofDevices = {}, readDaysAgo = 0 }: Household): Promise<void> {
    await enrol()
    const code = words('1')
    const keyring = await start(await firstKeyring(Object.values(members), code), code)
    await keepKeyring(members.here.id, [keyring], secret('0e'.repeat(32)))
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
        for (const [place, { name, isPublished, channels }] of sources.entries()) {
          records.push(...said(`source/s${place}`, { name, refresh_interval_ms: 86_400_000, created_at: place + 1 }, at))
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
  /** Deletes a source, as any device may. */
  async remove(name: string): Promise<void> {
    const { id } = (await sharedState()).sources.find((source) => source.name === name)!
    await writeChanges([{ record: 'deleted_sources', element: id, isIn: true }])
  },
  /** The groups that the user made, a deleted one having no name. */
  groups: async () => (await sharedState()).writes.filter(({ record, field }) => record.startsWith('personal_group/') && field === 'name').map(({ record, value }) => ({ record, name: value ?? null })),
  /** The record of the playlist of that name. */
  playlistNamed: async (name: string) => (await sharedState()).writes.find(({ record, field, value }) => record.startsWith('playlist/') && field === 'name' && value === name)!.record,
  /** What the profile hides, by identifier. */
  hiddenItems: async () => (await sharedState()).elementsOf('hidden/viewer'),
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
  /** What the record of a device holds, by field. */
  async deviceRecord(device: 'tv' | 'box'): Promise<Record<string, unknown>> {
    return Object.fromEntries((await sharedState()).writes.filter(({ record }) => record === `device/${members[device].id}`).map(({ field, value }) => [field, value ?? null]))
  },
  /** The storage was found to be this far ahead of the clock of this device. */
  skew: (skewMillis: number) => inTransaction('readwrite', ['device'], (store) => change(store, { skewMillis })),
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
