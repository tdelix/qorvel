// The gestures of spec/sync/gestures-v1.json, which the app made on its database: the site is to write the same of the published indexes and of the records.
// The app's own tests read the same file.
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { expect, test } from 'vitest'
import { signedValue } from './crypto/signed-json.ts'
import { merged } from './refused-records.ts'
import { Clock, emptyOverlay, ownGroup, readClock, Source, type Gesture, type Gestures, type Overlay } from './shared/shared.mjs'
import { recordsOfEntry, written, type Change } from './changes.ts'
import { readRecords } from './sync/records.ts'

type Index = Pick<Source, 'groups' | 'channels'>
type Step = { name: string; call: Exclude<keyof Gestures, symbol>; arguments: unknown[]; records: object[]; undo: object[] | null; profile?: string }
type OfList = { source: string; records: object[]; gestures: Step[] }
type Case = { version: number; profile: string; records: object[]; indexes: Record<string, Index>; gestures: Step[]; ofSource: OfList; ofOnlySource: OfList }

const told = JSON.parse(readFileSync(join(import.meta.dirname, '../../spec/sync/gestures-v1.json'), 'utf8')) as Case
/** Read as signed bytes are, for their numbers. */
const read = (records: object[]) => readRecords(signedValue(new TextEncoder().encode(JSON.stringify(records))) as unknown[])

/** One text per thing written, whatever their order; an element that several additions say counts once. */
const ofChanges = (changes: Change[]) => changes.map((it) => JSON.stringify('field' in it ? [it.record, it.field, it.value ?? null] : [it.record, it.element, it.isIn])).sort()
const ofRecords = (records: object[]) => {
  const { fields, entries } = read(records)
  const elements = entries.map(({ record, element, removedAt }) => JSON.stringify([record, element, (removedAt ?? null) === null]))
  return [...fields.map(({ record, field, value }) => JSON.stringify([record, field, value ?? null])), ...new Set(elements)].sort()
}

const sourcesOf = (overlay: Overlay) => overlay.sources.map(({ id, createdAt }) => new Source(id, createdAt, told.indexes[id]!.groups, told.indexes[id]!.channels))
const make = (gestures: Gestures, { call, arguments: given }: Step) => (gestures[call] as (...given: unknown[]) => Gesture | null).apply(gestures, given)

const latestOf = (records: object[]) => {
  const { fields, entries } = read(records)
  return [...fields.map(({ clock }) => clock), ...entries.map(({ tag }) => tag)].sort().at(-1)!
}
const shown = (overlay: Overlay, sources: Source[], profile = told.profile, source?: string) => overlay.list(profile, sources, source).groups.map(({ id, name, channels }) => ({ id, name, channels: channels.map((it) => [it.id, it.name]) }))

/** The [steps] made one after the other from [overlay] on, in the list of [source] alone when there is one. */
const writesTheSame = (from: Overlay, steps: Step[], source?: string) => {
  let overlay = from
  const sources = sourcesOf(overlay)
  for (const step of steps) {
    const made = make(overlay.gestures(step.profile ?? told.profile, sources, source), step)
    expect(made, step.name).toBeTruthy()
    expect(ofChanges(made!.changes), step.name).toEqual(ofRecords(step.records))
    const before = overlay
    overlay = merged(overlay, read(step.records))
    // Whatever clock value each change is given: the lists are the same.
    let counter = 0
    const here = merged(before, written(made!.changes, () => new Clock(readClock(latestOf(step.records))!.time, counter++, 'site').text, before))
    expect(shown(here, sources, step.profile, source), step.name).toEqual(shown(overlay, sources, step.profile, source))
    if (!step.undo) continue
    expect(ofChanges(made!.undo), `${step.name}, undone`).toEqual(ofRecords(step.undo))
    overlay = merged(overlay, read(step.undo))
  }
}

test('the site writes the gestures of the app, and what takes them back', () => {
  expect(told.version).toBe(1)
  const overlay = merged(emptyOverlay(), read(told.records))
  expect(sourcesOf(overlay)).toHaveLength(2)
  writesTheSame(overlay, told.gestures)
  const asked = new Set(told.gestures.map(({ call }) => call))
  expect([...asked].sort()).toEqual([
    'addFavourites', 'addToGroup', 'addToPlaylist', 'createGroup', 'createPlaylist', 'deleteGroup', 'deletePlaylist', 'hide', 'moveChannels', 'moveGroups', 'moveInPlaylist', 'movePlaylist',
    'numberPlaylist', 'removeFavourites', 'removeFromGroup', 'removeFromPlaylist', 'renameChannel', 'renameGroup', 'renamePlaylist', 'show',
  ])
})

test('the site writes those made in the list of one source, by an adult or by a child', () => {
  const { source, records, gestures } = told.ofSource
  writesTheSame(merged(merged(emptyOverlay(), read(told.records)), read(records)), gestures, source)
  expect(new Set(gestures.map(({ profile }) => profile ?? told.profile)).size).toBe(2)
})

test('with one source left, it writes them for every list again', () => {
  const { source, records, gestures } = told.ofOnlySource
  const overlay = merged(merged(emptyOverlay(), read(told.records)), read(records))
  expect(sourcesOf(overlay).map(({ id }) => id)).toEqual([source])
  writesTheSame(overlay, gestures, source)
})

test('nothing is written about what is gone, and an identifier of another kind is a fault', () => {
  const overlay = merged(emptyOverlay(), read(told.records))
  const gestures = overlay.gestures(told.profile, sourcesOf(overlay))
  const source = overlay.sources[0]!.id
  expect(gestures.hide([`channel/${source}/gone`]) ?? null).toBeNull()
  expect(gestures.deleteGroup(ownGroup('gone')) ?? null).toBeNull()
  expect(gestures.moveChannels(`group/${source}/news`, [`channel/${source}/two`], `channel/${source}/gone`, null) ?? null).toBeNull()
  expect(() => gestures.hide([ownGroup('gone')])).toThrow()
  expect(() => gestures.addFavourites([`group/${source}/news`])).toThrow()
  expect(() => gestures.createGroup('new', ' ', [])).toThrow()
})

test('what a gesture says can be written as it is', () => {
  let overlay = merged(emptyOverlay(), read(told.records))
  const [first, second] = sourcesOf(overlay)
  const channels = [`channel/${first!.id}/rugby`, `channel/${second!.id}/b1`]
  let counter = 0
  const write = (changes: Change[]) => {
    const said = written(changes, () => new Clock(2_000_000_000_000, counter++, 'site').text, overlay)
    overlay = merged(overlay, said)
    return said
  }
  const favourites = () => overlay.list(told.profile, [first!, second!]).groups.find(({ id }) => id === 'favorites')?.channels.map(({ id }) => id) ?? []
  const made = overlay.gestures(told.profile, [first!, second!]).addFavourites(channels)!
  expect(new Set(write(made.changes).entries.map(({ tag }) => tag)).size).toBe(2)
  expect(favourites()).toEqual(channels)
  write(made.undo)
  expect(favourites()).toEqual([])
})

/** The app reads this file as what another device sends it. `vitest -u` writes it again. */
test('what the site writes for each gesture is what the file says', async () => {
  const writtenFor = (from: Overlay, steps: Step[], records: object[], source?: string) => {
    let overlay = from
    const sources = sourcesOf(overlay)
    let time = readClock(latestOf(records))!.time
    const write = (changes: Change[]) => {
      time += 1000
      let counter = 0
      const said = written(changes, () => new Clock(time, counter++, 'site').text, overlay)
      overlay = merged(overlay, said)
      return recordsOfEntry(said)
    }
    return steps.map((step) => {
      const { changes, undo } = make(overlay.gestures(step.profile ?? told.profile, sources, source), step)!
      return { name: step.name, records: write(changes), undo: step.undo && write(undo) }
    })
  }
  const overlay = merged(emptyOverlay(), read(told.records))
  const gestures = writtenFor(overlay, told.gestures, told.records)
  const inList = ({ source, records, gestures }: OfList) => writtenFor(merged(overlay, read(records)), gestures, records, source)
  await expect(JSON.stringify({ version: 1, gestures, ofSource: inList(told.ofSource), ofOnlySource: inList(told.ofOnlySource) }, null, 2) + '\n').toMatchFileSnapshot('../../spec/sync/site-gestures-v1.json')
})
