// The cases of spec/sync/merge-v1.json, answered by the module the site merges with. The app's own tests read the same file.
import { createHash } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, test } from 'vitest'
import {
  Access,
  accessAfter,
  Clock,
  emptyOverlay,
  FieldWrite,
  isKnownRecord,
  isPosition,
  isSecret,
  isShared,
  Item,
  nextClock,
  positionBetween,
  profileOf,
  readAccess,
  readClock,
  readItem,
  readWatchedEpisode,
  reminderIdentity,
  seenEpisode,
  seenField,
  SetAddition,
  settingsRegistry,
  Source,
  SourceChannel,
  SourceGroup,
  SourceSecret,
  WatchedEpisode,
} from './shared/shared.mjs'

interface Written {
  fields: { record: string; field: string; value: string | number | null; clock: string }[]
  entries: { record: string; element: string; tag: string; removedAt: number | null }[]
}
type Groups = [string, string[]][]
interface Cases {
  version: number
  clocks: {
    texts: { time: number; counter: number; device: string; text: string }[]
    ascending: string[]
    invalid: string[]
    steps: { now: number; seen: string[]; device: string; issued: string | null }[]
  }
  merges: (Written & { name: string; batches: Written[]; present: Record<string, string[]> })[]
  accesses: {
    texts: { type: string; scheme: string; host: string | null; basePath: string; secrets: Record<string, string>; text: string }[]
    invalid: string[]
  }
  identifiers: {
    items: { text: string; type: string; parts: (string | null)[] }[]
    records: { text: string; profile: string | null }[]
    invalidItems: string[]
    invalidRecords: string[]
  }
  episodes: {
    last: { watchedAt: number; episode: string; text: string }[]
    invalidLast: string[]
    seen: { episode: string; field: string }[]
    invalidSeen: string[]
  }
  reminders: { source: string; channel: string; start: number; title: string | null; identity: string; sha256: string }[]
  settings: { fields: { record: string; field: string; shared: boolean }[]; secret: string[]; notSecret: string[] }
  positions: { between: { before: string | null; after: string | null; key: string }[]; invalid: string[] }
  list: Written & {
    profile: string
    sources: {
      id: string
      createdAt: number
      groups: string[]
      channels: {
        key: string
        group: string | null
        country: string | null
        theme: string | null
        guide: string | null
        line: string | null
        rank: number
      }[]
    }[]
    user: Groups
    groupings: Record<string, Groups>
    qualities: Record<string, string[]>
  }
}

const cases = JSON.parse(readFileSync(join(import.meta.dirname, '../../spec/sync/merge-v1.json'), 'utf8')) as Cases

const writes = (from: Written) => from.fields.map((it) => new FieldWrite(it.record, it.field, it.value, it.clock))
const additions = (from: Written) => from.entries.map((it) => new SetAddition(it.record, it.element, it.tag, it.removedAt))
const merged = (batches: Written[]) => batches.reduce((overlay, batch) => overlay.mergedWith(writes(batch), additions(batch)), emptyOverlay())

/** What an overlay holds, as the file writes it, in one order whatever the merge. */
const sorted = (all: object[]) => all.map((it) => JSON.stringify(it)).sort()
const held = (overlay: ReturnType<typeof emptyOverlay>) => ({
  fields: sorted(overlay.writes.map(({ record, field, value, clock }) => ({ record, field, value, clock }))),
  entries: sorted(overlay.additions.map(({ record, element, tag, removedAt }) => ({ record, element, tag, removedAt }))),
})
const told = (from: Written) => ({
  fields: sorted(from.fields.map(({ record, field, value, clock }) => ({ record, field, value, clock }))),
  entries: sorted(from.entries.map(({ record, element, tag, removedAt }) => ({ record, element, tag, removedAt }))),
})

const orders = <T,>(all: T[]): T[][] =>
  all.length < 2 ? [all] : all.flatMap((first, at) => orders(all.toSpliced(at, 1)).map((rest) => [first, ...rest]))

test('the version is the one this module merges, and no part of the file is empty', () => {
  expect(cases.version).toBe(1)
  const { accesses, clocks, episodes, identifiers, positions, reminders, settings } = cases
  const parts = [...Object.values(clocks), cases.merges, ...Object.values(accesses), ...Object.values(identifiers), ...Object.values(episodes), reminders, settings.fields, settings.secret, settings.notSecret, ...Object.values(positions)]
  for (const part of parts) expect(part.length).toBeGreaterThan(0)
})

describe('clocks', () => {
  test.each(cases.clocks.texts)('$text is written and read', ({ time, counter, device, text }) => {
    expect(new Clock(time, counter, device).text).toBe(text)
    expect(readClock(text)).toMatchObject({ time, counter, device })
  })

  test('their texts sort as they do', () => {
    const { ascending } = cases.clocks
    expect(ascending.toReversed().map((text) => readClock(text)!.text).sort()).toEqual(ascending)
  })

  test.each(cases.clocks.invalid)('"%s" is none', (text) => expect(readClock(text) ?? null).toBeNull())

  test.each(cases.clocks.steps)('at $now after $seen comes $issued', ({ now, seen, device, issued }) => {
    const next = nextClock(now, 0, seen, device)
    expect([next.text ?? null, next.refusal ?? null]).toEqual([issued, issued === null ? 'exhausted' : null])
  })

  test('nothing is dated by a device whose time is before the site was built', () => {
    const next = nextClock(10, 11, [], 'me')
    expect([next.text ?? null, next.refusal]).toEqual([null, 'before_build'])
  })

  test('a time or a counter that is no integer makes no clock', () => {
    expect(() => new Clock(1.5, 0, 'a')).toThrow(/^Not an integer$/)
    expect(() => new Clock(1, 1.5, 'a')).toThrow(/^Not an integer$/)
    expect(() => new Clock(1, 2 ** 31, 'a')).toThrow(/^Too large an integer$/)
  })
})

describe('merges', () => {
  test.each(cases.merges)('$name', (merge) => {
    for (const order of orders(merge.batches)) {
      for (const received of [order, [...order, ...order], order.flatMap((batch) => [batch, batch])]) {
        const overlay = merged(received)
        expect(held(overlay)).toEqual(told(merge))
        for (const [record, elements] of Object.entries(merge.present)) expect(overlay.elementsOf(record).toSorted()).toEqual(elements.toSorted())
      }
    }
    const whole = { fields: merge.batches.flatMap((it) => it.fields), entries: merge.batches.flatMap((it) => it.entries) }
    expect(held(merged([whole]))).toEqual(told(merge))
  })

  test('an overlay stays as it was once merged', () => {
    const first = merged(cases.merges[0]!.batches.slice(0, 1))
    const before = held(first)
    first.mergedWith(writes(cases.merges[0]!.batches[1]!), [])
    expect(held(first)).toEqual(before)
  })

  test('what is malformed is refused, and the error does not repeat it', () => {
    const refused = (value: unknown, clock: string) => () => emptyOverlay().mergedWith([new FieldWrite('r', 'secret', value, clock)], [])
    const clock = cases.clocks.ascending[0]!
    expect(refused('x', clock)).not.toThrow()
    expect(refused('x', 'secret')).toThrow(/^Not a clock$/)
    for (const value of [1.5, 2 ** 53, Number.NaN]) expect(refused(value, clock)).toThrow(/^Not an integer$/)
    for (const value of [true, { secret: 1 }]) expect(refused(value, clock)).toThrow(/^The value of a field is a string, an integer or null$/)
  })
})

describe('identifiers', () => {
  test.each(cases.identifiers.items)('the item $text', ({ text, type, parts }) => {
    expect(readItem(text)).toMatchObject({ type, parts, id: text })
    expect(new Item(type, parts).id).toBe(text)
  })

  test.each(cases.identifiers.records)('the record $text', ({ text, profile }) => {
    expect(isKnownRecord(text)).toBe(true)
    expect(profileOf(text) ?? null).toBe(profile)
  })

  test.each(cases.identifiers.invalidItems)('"%s" is no item', (text) => expect(readItem(text) ?? null).toBeNull())
  test.each(cases.identifiers.invalidRecords)('"%s" is no record', (text) => expect(isKnownRecord(text)).toBe(false))
})

describe('episodes', () => {
  test.each(cases.episodes.last)('$text is written and read', ({ watchedAt, episode, text }) => {
    expect(new WatchedEpisode(watchedAt, episode).text).toBe(text)
    expect(readWatchedEpisode(text)).toMatchObject({ watchedAt, episode })
  })

  test.each(cases.episodes.invalidLast)('"%s" tells of none', (text) => expect(readWatchedEpisode(text) ?? null).toBeNull())

  test.each(cases.episodes.seen)('$field tells that $episode was seen', ({ episode, field }) => {
    expect(seenField(episode)).toBe(field)
    expect(seenEpisode(field)).toBe(episode)
  })

  test.each(cases.episodes.invalidSeen)('the field "%s" tells of none', (field) => expect(seenEpisode(field) ?? null).toBeNull())
})

test.each(cases.reminders)('the reminder $identity has one name on every device', ({ source, channel, start, title, identity, sha256 }) => {
  expect(reminderIdentity(source, channel, start, title)).toBe(identity)
  expect(createHash('sha256').update(identity).digest('hex')).toBe(sha256)
  expect(isKnownRecord(`reminder/P/${source}/${sha256}`)).toBe(true)
})

describe('positions', () => {
  test.each(cases.positions.between)('$key between $before and $after', ({ before, after, key }) => {
    expect(positionBetween(before, after)).toBe(key)
    expect(isPosition(key)).toBe(true)
  })

  test.each(cases.positions.invalid)('"%s" is none', (text) => expect(isPosition(text)).toBe(false))
})

describe('what opens a source', () => {
  const secretsOf = (secrets: Record<string, string>) => Object.entries(secrets).map(([name, value]) => new SourceSecret(name, value))
  const [list, , panel, portal] = cases.accesses.texts

  test.each(cases.accesses.texts)('$text is written and read', ({ type, scheme, host, basePath, secrets, text }) => {
    expect(new Access(type, scheme, host, basePath, secretsOf(secrets)).text).toBe(text)
    const read = readAccess(text)!
    expect([read.type, read.scheme, read.host ?? null, read.basePath, read.text]).toEqual([type, scheme, host, basePath, text])
    expect(Object.fromEntries(read.secrets.map(({ name, value }) => [name, value]))).toEqual(secrets)
  })

  test.each(cases.accesses.invalid)('"%s" is none', (text) => expect(readAccess(text) ?? null).toBeNull())

  test('none is made with a part missing, and the error tells nothing of the others', () => {
    const { scheme, host, basePath, secrets } = panel!
    const attempts = [
      () => new Access('XTREAM', scheme, host, basePath, secretsOf(secrets).slice(0, 1)),
      () => new Access('XTREAM', scheme, null, basePath, secretsOf(secrets)),
      () => new Access('M3U', scheme, host, basePath, secretsOf(secrets)),
      () => new Access('LATER', scheme, host, basePath, secretsOf(secrets)),
    ]
    for (const attempt of attempts) expect(attempt).toThrow(/^(A part is missing|Unknown type of source)$/)
  })

  test('a source of a type that a later version opens is kept as it was written, and is not opened', () => {
    const [clock, access] = [cases.clocks.ascending[0]!, 'LATER/https/later.invalid//a-user/a-pass']
    const overlay = emptyOverlay().mergedWith(Object.entries({ name: 'Later', refresh_interval_ms: 1, created_at: 1, access }).map(([field, value]) => new FieldWrite('source/S', field, value, clock)), [])
    expect(overlay.sources.map(({ id, name }) => [id, name])).toEqual([['S', 'Later']])
    expect(overlay.writes.find(({ field }) => field === 'access')!.value).toBe(access)
    expect(readAccess(access) ?? null).toBeNull()
  })

  test('a source takes a whole value or keeps its own, and never a mix of the two', () => {
    const held = readAccess(panel!.text)!
    const after = (from: Access | null, written: string | null) => accessAfter(from, written)?.text ?? null
    const other = 'XTREAM/http/second.invalid//second-user/second-pass'
    expect(after(held, other)).toBe(other)
    expect(after(null, other)).toBe(other)
    // Half a value, another type, a field that was cleared.
    for (const written of [...cases.accesses.invalid, list!.text, portal!.text, null]) expect(after(held, written), `${written}`).toBe(held.text)
    for (const written of [...cases.accesses.invalid, null]) expect(after(null, written), `${written}`).toBeNull()
  })
})

describe('the list', () => {
  const { list } = cases
  const sources = list.sources.map(
    (source) =>
      new Source(
        source.id,
        source.createdAt,
        source.groups.map((key, order) => new SourceGroup(key, key, order, false)),
        source.channels.map((it, order) => new SourceChannel(it.key, order, it.key, null, it.group, null, it.country, it.theme, false, it.guide, it.line, it.rank, null)),
      ),
  )
  const overlay = merged([list])
  const { groups } = overlay.list(list.profile, sources)
  const of = (grouping: string | null) =>
    groups.filter((group) => (group.grouping ?? null) === grouping).map((group) => [group.id, group.channels.map((channel) => channel.id)])

  test('the groups of the user come first, then those of each grouping', () => {
    expect(of(null)).toEqual(list.user)
    expect([...new Set(groups.map((group) => group.grouping ?? null))]).toEqual([null, ...Object.keys(list.groupings)])
    for (const [grouping, expected] of Object.entries(list.groupings)) expect(of(grouping)).toEqual(expected)
  })

  test('the order is that of the numbers of the device, not that of the arrays', () => {
    const shuffled = sources.map((it) => new Source(it.id, it.createdAt, it.groups.toReversed(), it.channels.toReversed()))
    const read = (from: Source[]) => overlay.list(list.profile, from).groups.map((group) => [group.id, group.channels.map((channel) => channel.id)])
    expect(read(shuffled)).toEqual(read(sources))
  })

  test('two sources of one millisecond come in one order, however they are given', () => {
    const twins = ['b', 'a'].map((id) => new Source(id, 1, [new SourceGroup('g', 'G', 0, false)], [new SourceChannel('x', 0, 'X', null, 'g', null, null, null, false, null, null, 0, null)]))
    const read = (from: Source[]) => emptyOverlay().list('P', from).groups.map((group) => [group.id, group.channels.map((channel) => channel.id)])
    expect(read(twins)).toEqual(read(twins.toReversed()))
    expect(read(twins)[0]).toEqual(['group/a/g', ['channel/a/x']])
  })

  test('a line stands for its qualities', () => {
    const lines = new Map(groups.flatMap((group) => group.channels).map((channel) => [channel.id, channel.qualities]))
    expect(Object.fromEntries([...lines].filter(([, qualities]) => qualities.length > 0))).toEqual(list.qualities)
  })

  test('the corrections and the names of the user are applied', () => {
    const write = (record: string, field: string, value: string | number) => new FieldWrite(record, field, value, '000000000000009:0000000000:a')
    const corrected = overlay.mergedWith(
      [
        write('channel_meta/A/one', 'name', 'First'),
        write('channel_meta/A/one', 'logo', 'https://logo.example/1.png'),
        write('channel_meta/A/one', 'country', 'BE'),
        write('group_meta/A/News', 'name', 'Headlines'),
        write('layout/P', 'ranking', 'theme'),
        write('layout/P', 'group_mode', 'global'),
        write('layout/P', 'simple_names', 0),
        write('layout/P', 'show_numbers', 1),
      ],
      [],
    )
    const shown = corrected.list(list.profile, sources).groups
    const channel = shown.flatMap((group) => group.channels).find((it) => it.id === 'channel/A/one')
    expect(channel).toMatchObject({ source: 'A', key: 'one', name: 'First', logo: 'https://logo.example/1.png', country: 'BE', theme: 'news' })
    const names = Object.fromEntries(shown.map((group) => [group.id, group.name ?? null]))
    expect(names).toMatchObject({ 'personal_group/G': 'Mine', 'group/A/News': 'Headlines' })
    expect(shown.filter(({ grouping }) => grouping && grouping !== 'provider').map(({ name }) => name ?? null)).toEqual(expect.not.arrayContaining([expect.any(String)]))
    expect(corrected.layoutOf('P')).toMatchObject({ ranking: 'theme', groupMode: 'global', groupsVariants: true, simplifiesNames: false, showsNumbers: true })
    const untouched = corrected.layoutOf('Q')
    expect([untouched.ranking ?? null, untouched.groupMode ?? null]).toEqual([null, null])
    expect([untouched.groupsVariants, untouched.simplifiesNames, untouched.showsNumbers]).toEqual([true, true, false])
  })
})

describe('what goes from one device to another', () => {
  test.each(cases.settings.fields)('$field of $record: $shared', ({ record, field, shared }) => expect(isShared(record, field)).toBe(shared))
  test.each(cases.settings.secret)('"%s" is a secret', (field) => expect(isSecret(field)).toBe(true))
  test.each(cases.settings.notSecret)('"%s" is none', (field) => expect(isSecret(field)).toBe(false))
})

test('the settings come with the scopes they may have', () => {
  const { version, settings } = JSON.parse(settingsRegistry()) as { version: number; settings: { key: string; default: string; allowed: string[] }[] }
  expect(version).toBe(1)
  expect(settings.find((it) => it.key === 'accent')).toEqual({ key: 'accent', type: 'text', default: 'profile', allowed: ['profile', 'device'], place: 'profile', heading: 'appearance', field: 'own' })
  expect(settings.find((it) => it.key === 'render_setting')?.allowed).toEqual(['device'])
})
