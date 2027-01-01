// The lists of spec/sync/list-v1.json, which the app made of its database: the site is to make the same of the published indexes and of the
// records. The app's own tests read the same file.
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { beforeAll, expect, test } from 'vitest'
import { parseIdentifier, type Identifier } from '../crypto/identifier.ts'
import type { Keyring } from '../crypto/keyring.ts'
import { signedValue } from '../crypto/signed-json.ts'
import { merged } from '../refused-records.ts'
import { emptyOverlay, FieldWrite, SetAddition, type Overlay } from '../shared/shared.mjs'
import { readRecords } from '../sync/records.ts'
import { StorageRefusal, StorageUnreachable } from '../sync/storage.ts'
import { firstKeyring, keyringAfter, member, start, words } from '../../tests/crypto/household.ts'
import { sealIndex, type IndexRecord } from '../../tests/crypto/index-of-source.ts'
import { effectiveList, SourceIndexes, type EffectiveList } from './effective-list.ts'
import type { KeptIndex, KeptIndexes } from './kept-indexes.ts'

type Group = { id: string; name: string | null; channels: string[] }
type Told = {
  groups: Record<string, Group[]>
  channels: Record<string, { name: string; number: number; country: string | null; theme: string | null; qualities: string[]; quality: string | null; mark: string | null }>
  playlists: { id: string; name: string; firstNumber: number; channels: { channel: string; number: number; name: string | null; missing: boolean }[] }[]
}
type Case = { version: number; records: unknown[]; indexes: Record<string, object>; lists: Record<string, Told> }

const told = JSON.parse(readFileSync(join(import.meta.dirname, '../../../spec/sync/list-v1.json'), 'utf8')) as Case
const inBytes = (content: unknown) => new TextEncoder().encode(JSON.stringify(content))
/** Read as signed bytes are, for their numbers. */
const records = () => merged(emptyOverlay(), readRecords(signedValue(inBytes(told.records)) as unknown[]))

let keyring: Keyring
beforeAll(async () => void (keyring = await start(await firstKeyring([member('1')], words('1'), true), words('1'))))

/** The storage of the household: what each index was asked for is counted. */
class Attachments {
  readonly held = new Map<Identifier, Uint8Array<ArrayBuffer>>()
  readonly asked: Identifier[] = []
  async attachment(identifier: Identifier) {
    this.asked.push(identifier)
    return this.held.get(identifier) ?? null
  }

  /** Publishes `content` as the index of `source`, and gives the overlay that cites it. */
  async publish(overlay: Overlay, source: string, content: object, at: number): Promise<Overlay> {
    const identifier = parseIdentifier(at.toString(16).padStart(32, '0'))!
    const { sealed, record } = await sealIndex(inBytes(content), identifier, keyring)
    this.held.set(identifier, sealed)
    return cited(overlay, source, record, at)
  }
}
const cited = (overlay: Overlay, source: string, record: Partial<IndexRecord>, at: number) =>
  overlay.mergedWith(Object.entries(record).map(([field, value]) => new FieldWrite(`source_index/${source}`, field, value, `${`${at}`.padStart(15, '0')}:0000000000:tv`)), [])

async function published(): Promise<{ overlay: Overlay; storage: Attachments }> {
  const storage = new Attachments()
  let overlay = records()
  for (const [at, [source, index]] of Object.entries(told.indexes).entries()) overlay = await storage.publish(overlay, source, index, at + 1)
  return { overlay, storage }
}

test('the site shows the lists of the app', async () => {
  expect(told.version).toBe(1)
  const { overlay, storage } = await published()
  const read = await new SourceIndexes().refresh(overlay, keyring, storage)
  expect(read.sources.map(({ state }) => state)).toEqual(['ready', 'ready'])
  expect(overlay.profiles.map(({ id }) => id).sort()).toEqual(Object.keys(told.lists).sort())
  for (const [profile, expected] of Object.entries(told.lists)) {
    for (const [ranking, groups] of Object.entries(expected.groups)) {
      // That of the provider is no ranking of the list: it is looked at below.
      if (ranking === 'provider') continue
      const ranked = overlay.mergedWith([new FieldWrite(`layout/${profile}`, 'ranking', ranking, '000000000000009:0000000000:tv')], [])
      const list = effectiveList(ranked, profile, read)
      expect(list.groups.map(({ id, name, channels }) => ({ id, name: name ?? null, channels: channels.map((channel) => channel.id) })), ranking).toEqual(groups)
    }
    const all = overlay.list(profile, read.delivered)
    const provider = all.groups.filter(({ grouping }) => (grouping ?? 'provider') === 'provider')
    expect(provider.map(({ id, name, channels }) => ({ id, name: name ?? null, channels: channels.map((channel) => channel.id) }))).toEqual(expected.groups['provider'])
    const channels = all.groups.flatMap((group) => group.channels).map(({ id, name, number, country, theme, qualities, quality, mark }) => [
      id,
      { name, number, country: country ?? null, theme: theme ?? null, qualities, quality: quality ?? null, mark: mark ?? null },
    ])
    expect(Object.fromEntries(channels)).toEqual(expected.channels)
    const playlists = all.playlists.map(({ id, name, firstNumber, channels }) => ({
      id,
      name,
      firstNumber,
      channels: channels.map(({ channel, number, name, missing }) => ({ channel, number, name: name ?? null, missing })),
    }))
    expect(playlists).toEqual(expected.playlists)
  }
})

test('by country until the profile chose, and with its numbers if it wants them', async () => {
  const { overlay, storage } = await published()
  const read = await new SourceIndexes().refresh(overlay, keyring, storage)
  const { id } = overlay.profiles[0]!
  const rankings = ({ groups }: EffectiveList) => [...new Set(groups.map(({ grouping }) => grouping ?? null))]
  const list = effectiveList(overlay, id, read)
  expect([rankings(list), list.showsNumbers]).toEqual([[null, 'country'], false])
  const at = '000000000000009:0000000000:tv'
  const chosen = effectiveList(overlay.mergedWith([new FieldWrite(`layout/${id}`, 'ranking', 'theme', at), new FieldWrite(`layout/${id}`, 'show_numbers', 1, at)], []), id, read)
  expect([rankings(chosen), chosen.showsNumbers]).toEqual([[null, 'theme'], true])
})

test('a source without an index waits for a TV, and the others show', async () => {
  const storage = new Attachments()
  const [[ready, index]] = Object.entries(told.indexes) as [[string, object]]
  const overlay = await storage.publish(records(), ready, index, 1)
  const indexes = new SourceIndexes()
  const read = await indexes.refresh(overlay, keyring, storage)
  expect(new Map(read.sources.map(({ id, state }) => [id, state]))).toEqual(new Map(Object.keys(told.indexes).map((id) => [id, id === ready ? 'ready' : 'waiting'])))
  expect(read.sources.every(({ name }) => name.length > 0)).toBe(true)
  expect(read.delivered.map(({ id }) => id)).toEqual([ready])
  expect(effectiveList(overlay, overlay.profiles[0]!.id, read).groups.length).toBeGreaterThan(0)

  // Half of a record is not one yet, and a storage that does not have the file has nothing to read.
  const other = Object.keys(told.indexes)[1]!
  const { record } = await sealIndex(inBytes(index), parseIdentifier('9'.repeat(32))!, keyring)
  const { digest, ...rest } = record
  for (const [given, asked] of [[rest, 0], [record, 1]] as const) {
    const before = storage.asked.length
    const { sources } = await indexes.refresh(cited(overlay, other, given, 2), keyring, storage)
    expect(sources.find(({ id }) => id === other)?.state).toBe('waiting')
    expect(storage.asked.length - before, digest).toBe(asked)
  }
})

test('an index is opened once, and again when another one is published', async () => {
  const { overlay, storage } = await published()
  const indexes = new SourceIndexes()
  const first = await indexes.refresh(overlay, keyring, storage)
  expect(storage.asked).toHaveLength(2)
  // The very same one, for whoever made something of it not to make it again.
  expect(await indexes.refresh(overlay, keyring, storage)).toBe(first)
  expect(storage.asked).toHaveLength(2)
  const source = overlay.sources[0]!.id
  const later = await storage.publish(overlay, source, { version: 1, groups: [], channels: [] }, 9)
  const read = await indexes.refresh(later, keyring, storage)
  expect(storage.asked).toHaveLength(3)
  expect(read.delivered.map(({ channels }) => channels.length)).toEqual([0, first.delivered[1]!.channels.length])
})

test('an index that is refused shows nothing, not even the one before it', async () => {
  const { overlay, storage } = await published()
  const indexes = new SourceIndexes()
  await indexes.refresh(overlay, keyring, storage)
  const source = overlay.sources[0]!.id
  const { sources, delivered } = await indexes.refresh(await storage.publish(overlay, source, { version: 2 }, 9), keyring, storage)
  expect(sources.map(({ state }) => state)).toEqual(['unreadable', 'ready'])
  expect(delivered.map(({ id }) => id)).not.toContain(source)
})

test('one index that does not come leaves the others there, and what was shown before', async () => {
  const { overlay, storage } = await published()
  const [one, two] = overlay.sources.map(({ id }) => id) as [string, string]
  const failing = (error: Error, ...sources: string[]) => {
    const names = sources.map((id) => overlay.sources.find((source) => source.id === id)!.index!.attachment)
    const asked: string[] = []
    const attachment = (identifier: Identifier) => (asked.push(identifier), names.includes(identifier) ? Promise.reject(error) : storage.attachment(identifier))
    return { asked, attachment }
  }
  const refusal = new StorageRefusal(500)
  const indexes = new SourceIndexes()
  const first = await indexes.refresh(overlay, keyring, failing(refusal, one))
  expect(first).toMatchObject({ sources: [{ id: one, state: 'unanswered' }, { id: two, state: 'ready' }], failure: refusal })
  expect(first.delivered.map(({ id }) => id)).toEqual([two])
  storage.asked.length = 0
  const second = await indexes.refresh(overlay, keyring, storage)
  expect(second).toMatchObject({ sources: [{ state: 'ready' }, { state: 'ready' }], failure: null })
  expect(storage.asked, 'the one that came is not asked for again').toHaveLength(1)
  // The list of before stays until the next one is there.
  const later = await storage.publish(overlay, one, { version: 1, groups: [], channels: [] }, 9)
  const kept = await indexes.refresh(later, keyring, { attachment: () => Promise.reject(refusal) })
  expect(kept).toMatchObject({ sources: [{ state: 'ready' }, { state: 'ready' }], failure: refusal })
  expect(kept.delivered).toEqual(second.delivered)
  expect((await indexes.refresh(later, keyring, storage)).delivered[0]!.channels).toEqual([])

  // Nothing more is asked of a storage that is away, or that does not let this device in.
  for (const failure of [new StorageUnreachable(), new StorageRefusal(401, 'token_invalid'), new StorageRefusal(429)]) {
    const away = failing(failure, one, two)
    expect(await new SourceIndexes().refresh(overlay, keyring, away)).toMatchObject({ sources: [{ state: 'unanswered' }, { state: 'unanswered' }], delivered: [], failure })
    expect(away.asked).toHaveLength(1)
  }
  await expect(new SourceIndexes().refresh(overlay, keyring, failing(new Error('a fault of the site'), one))).rejects.toThrow('a fault of the site')
})

test('an index that is refused is not asked for again, until the keyring says otherwise', async () => {
  const { overlay, storage } = await published()
  const indexes = new SourceIndexes()
  const later = await storage.publish(overlay, overlay.sources[0]!.id, { version: 2 }, 9)
  const unreadable = [{ state: 'unreadable' }, { state: 'ready' }]
  await indexes.refresh(later, keyring, storage)
  storage.asked.length = 0
  expect(await indexes.refresh(later, keyring, storage)).toMatchObject({ sources: unreadable })
  expect(storage.asked).toHaveLength(0)
  // Its key may be of a later one.
  const next = (await keyring.openNext(await keyringAfter(keyring, { by: member('1') }), member('1').reader))!
  expect(await indexes.refresh(later, next, storage)).toMatchObject({ sources: unreadable })
  expect(storage.asked).toHaveLength(1)
})

/** What a browser keeps from a page to the next. */
class Disk implements KeptIndexes {
  readonly held = new Map<string, KeptIndex>()
  read = async (source: string) => this.held.get(source) ?? null
  keep = async (_: string, source: string, index: KeptIndex) => void this.held.set(source, index)
  async keepOnly(_: string, sources: Set<string>) {
    for (const source of this.held.keys()) if (!sources.has(source)) this.held.delete(source)
  }
}
const away = { attachment: () => Promise.reject(new StorageUnreachable()) }

test('what one page opened is there for the next one, which asks for nothing', async () => {
  const { overlay, storage } = await published()
  const disk = new Disk()
  const first = await new SourceIndexes(disk).refresh(overlay, keyring, storage)
  const next = await new SourceIndexes(disk).refresh(overlay, keyring, away)
  expect(next).toEqual({ ...first, failure: null })
  expect(next.delivered.map(({ channels }) => channels.length > 0)).toEqual([true, true])
  // The vault key changed since: that of before still opens it.
  const later = (await keyring.openNext(await keyringAfter(keyring, { by: member('1'), newKey: true }), member('1').reader))!
  expect((await new SourceIndexes(disk).refresh(overlay, later, away)).sources.map(({ state }) => state)).toEqual(['ready', 'ready'])
})

test('without the storage, the next page shows the list of before until the one published since comes', async () => {
  const { overlay, storage } = await published()
  const disk = new Disk()
  const first = await new SourceIndexes(disk).refresh(overlay, keyring, storage)
  const later = await storage.publish(overlay, overlay.sources[0]!.id, { version: 1, groups: [], channels: [] }, 9)
  const next = new SourceIndexes(disk)
  expect(await next.refresh(later, keyring, away)).toEqual({ ...first, failure: expect.any(StorageUnreachable) })
  expect((await next.refresh(later, keyring, storage)).delivered[0]!.channels).toEqual([])
  expect((await new SourceIndexes(disk).refresh(later, keyring, away)).delivered[0]!.channels).toEqual([])
})

test('what is not to be shown any more is not kept either', async () => {
  const { overlay, storage } = await published()
  const [one, two] = overlay.sources.map(({ id }) => id) as [string, string]
  const filled = async () => {
    const disk = new Disk()
    await new SourceIndexes(disk).refresh(overlay, keyring, storage)
    expect([...disk.held.keys()]).toEqual([one, two])
    return disk
  }
  const refused = await filled()
  await new SourceIndexes(refused).refresh(await storage.publish(overlay, one, { version: 2 }, 9), keyring, storage)
  expect([...refused.held.keys()], 'one that is refused takes the one before it away').toEqual([two])

  const removed = await filled()
  await new SourceIndexes(removed).refresh(overlay.mergedWith([], [new SetAddition('deleted_sources', one, '000000000000009:0000000000:tv', null)]), keyring, storage)
  expect([...removed.held.keys()], 'a source that was removed').toEqual([two])

  // Whatever became of what is kept, it is checked as what the storage gives.
  const spoiled = await filled()
  const kept = spoiled.held.get(one)!
  spoiled.held.set(one, { ...kept, sealed: kept.sealed.map((byte, at) => (at === 40 ? byte ^ 1 : byte)) })
  expect((await new SourceIndexes(spoiled).refresh(overlay, keyring, away)).sources.map(({ state }) => state)).toEqual(['unanswered', 'ready'])
  expect([...spoiled.held.keys()]).toEqual([two])
  storage.asked.length = 0
  expect((await new SourceIndexes(spoiled).refresh(overlay, keyring, storage)).sources.map(({ state }) => state)).toEqual(['ready', 'ready'])
  expect(storage.asked).toHaveLength(1)
})
