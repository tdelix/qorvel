import type { Change } from '../changes.ts'
import { text } from '../language.ts'
import { emptyOverlay, Item, readItem, Source, type Overlay, type ShownChannel, type SourceChannel } from '../shared/shared.mjs'
import type { Gesture } from './gesture.ts'

// Which channels are the qualities of one, and in which order they are played, is what the shared rule says: `ShownChannel.qualities`. Here is only what is told of them, and what
// takes one out of its line or puts it back, as the app writes it.

const aloneField = 'variant_alone'
/** A line of the narrowest phone has the room for so many letters of marks, or for so many beside how many more there are. */
const [longest, longestCounted] = [20, 14]

/** By key, of each source: a list is looked at line after line. */
const byKey = new WeakMap<Source, Map<string, SourceChannel>>()

/** What its source says of the channel `id`, null when it no longer delivers it. */
export function deliveredOf(delivered: Source[], id: string): SourceChannel | null {
  const [of, key] = readItem(id)?.parts ?? []
  const source = delivered.find((one) => one.id === of)
  if (!source || key == null) return null
  let channels = byKey.get(source)
  if (!channels) byKey.set(source, (channels = new Map(source.channels.map((channel) => [channel.key, channel]))))
  return channels.get(key) ?? null
}

/** The mark of one quality, as the TV tells one that has none. */
export const markOf = (delivered: Source[], id: string): string => deliveredOf(delivered, id)?.quality ?? text('live_quality_unmarked')

/** The marks of all that a line stands for, the first one played first, and how many more there are when the marks do not say so. Null when there is nothing to tell. */
export function qualitiesTold({ qualities, quality, mark }: ShownChannel, delivered: Source[]): string | null {
  if (qualities.length < 2) return quality ?? mark ?? null
  if (qualities.every((id) => !deliveredOf(delivered, id)?.quality)) return text('channel_qualities', `${qualities.length}`)
  const marks = [...new Set(qualities.map((id) => markOf(delivered, id)))]
  const told = marks.join(', ')
  if (marks.length === qualities.length && told.length <= longest) return told
  const some = marks.filter((_, at) => at === 0 || marks.slice(0, at + 1).join(', ').length <= longestCounted)
  return `${some.join(', ')} +${qualities.length - some.length}`
}

const recordOf = (id: string) => id.replace(/^channel\//, 'channel_meta/')
const channelOf = (record: string) => record.replace(/^channel_meta\//, 'channel/')
/** Whether someone of the household took the channel out of the line of its other qualities. */
export function isAlone({ writes }: Overlay, id: string): boolean {
  const its = recordOf(id)
  return writes.some(({ record, field, value }) => record === its && field === aloneField && value === 1)
}

/** Each source with those of its channels alone that may be in one line with one of `ids`: what a list makes of them is what it makes of them among all the others, and at once. */
export function familiesOf(delivered: Source[], ids: Iterable<string>): Source[] {
  const wanted = new Map<string, { lines: Set<string>; keys: Set<string> }>()
  for (const id of ids) {
    const its = deliveredOf(delivered, id)
    if (!its) continue
    const of = readItem(id)!.parts[0]!
    if (!wanted.has(of)) wanted.set(of, { lines: new Set(), keys: new Set() })
    const { lines, keys } = wanted.get(of)!
    if (its.line) lines.add(its.line)
    else keys.add(its.key)
  }
  return delivered.flatMap(({ id, createdAt, groups, channels }) => {
    const its = wanted.get(id)
    return its ? [new Source(id, createdAt, groups, channels.filter(({ key, line }) => (line ? its.lines.has(line) : its.keys.has(key))))] : []
  })
}

/** What can be put back in one line: `isAlone` when it is the channel itself, with some other quality that shows; `separated` are those that were taken out of its line. */
export type Regrouping = { isAlone: boolean; separated: string[] }

/** What the shared rule makes of the qualities of `line` had nobody taken any out. */
export function regroupingOf(overlay: Overlay, profile: string, delivered: Source[], line: ShownChannel): Regrouping {
  const none = { isAlone: false, separated: [] }
  const family = familiesOf(delivered, [line.id])
  const records = new Set(family.flatMap(({ id, channels }) => channels.map(({ key }) => recordOf(new Item('channel', [id, key]).id))))
  if (records.size < 2) return none
  const writes = overlay.writes.filter(({ record }) => !record.startsWith('channel_meta/') || records.has(record))
  const alone = new Set(writes.flatMap(({ record, field, value }) => (field === aloneField && value === 1 ? [channelOf(record)] : [])))
  if (alone.size === 0) return none
  const together = emptyOverlay().mergedWith(writes.filter(({ field }) => field !== aloneField), overlay.additions)
  const its = linesOf(together, profile, family).find(({ qualities }) => qualities.includes(line.id))?.qualities ?? []
  return alone.has(line.id) ? { isAlone: its.length > 1, separated: [] } : { isAlone: false, separated: its.filter((id) => alone.has(id)) }
}

export const linesOf = (overlay: Overlay, profile: string, delivered: Source[]): ShownChannel[] => overlay.list(profile, delivered).groups.flatMap(({ channels }) => channels)

/**
 * Whether each of `ids` still stands for the qualities that it did in `drawn`: another device may have changed since which one is played first, and what is done to one that is not
 * would be done to it alone.
 */
export function areLinesAsDrawn(ids: string[], profile: string, delivered: Source[], drawn: Overlay, now: Overlay): boolean {
  const families = familiesOf(delivered, ids)
  const leadersIn = (overlay: Overlay) => new Map(linesOf(overlay, profile, families).flatMap(({ id, qualities }) => [id, ...qualities].map((quality) => [quality, id] as const)))
  const [before, after] = [leadersIn(drawn), leadersIn(now)]
  const asked = new Set(ids)
  const isChanged = (quality: string, leader: string) => after.has(quality) && after.get(quality) !== leader
  return ![...before].some(([quality, leader]) => asked.has(leader) && isChanged(quality, leader)) && !ids.some((id) => !before.has(id) && isChanged(id, id))
}

/** Whether each of `ids` still leads the very qualities that it did in `drawn`: one that joined it since is not among those that were told. */
export function areLinesTheSame(ids: string[], profile: string, delivered: Source[], drawn: Overlay, now: Overlay): boolean {
  const families = familiesOf(delivered, ids)
  const qualitiesIn = (overlay: Overlay) => new Map(linesOf(overlay, profile, families).map(({ id, qualities }) => [id, [...new Set([id, ...qualities])].sort().join()]))
  const [before, after] = [qualitiesIn(drawn), qualitiesIn(now)]
  return ids.every((id) => before.has(id) && before.get(id) === after.get(id))
}

/** Gives a channel a line of its own, or puts it back with its other qualities, for the whole household. Null when it is gone, or is so already. */
export function settingAlone({ overlay, delivered }: { overlay: Overlay; delivered: Source[] }, id: string, alone: boolean): Gesture | null {
  const its = deliveredOf(delivered, id)
  if (!its || isAlone(overlay, id) === alone) return null
  const record = recordOf(id)
  const former = overlay.writes.find((write) => write.record === record && write.field === aloneField)?.value ?? null
  const set = (value: unknown): Change => ({ record, field: aloneField, value: value as number | null })
  return { changes: [{ record, field: 'delivered_name', value: its.name }, set(alone ? 1 : null)], undo: [set(former)] }
}
