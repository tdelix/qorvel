import { useEffect, useRef, useState } from 'preact/hooks'
import { hiddenLines } from '../hidden/hidden-lines.ts'
import { without } from '../overlay-parts.ts'
import { Item, readClock, readItem, ShownChannel, ShownGroup, Source, SourceChannel, SourceGroup, type HiddenLine, type Overlay } from '../shared/shared.mjs'
import type { EffectiveList, Ranking, ReadSources } from './effective-list.ts'
import { isMade, isOfUser } from './item-menu.ts'

/** Why a line does not show: `channels` are those of its qualities that were hidden themselves, `by` what takes it away with others, as the overlay calls them. */
export type Off = { channels: string[]; by: string[] }
/** Something that was hidden, `at` that time, null when nobody can tell. `channel` is how it would show, for a channel that its source still delivers. */
export type HiddenAt = { line: HiddenLine; at: number | null; channel: ShownChannel | null }

/** The list of a profile with all that it hid, each line where it would be. */
export type WholeList = {
  /** Those that show, as they show, and those that do not. */
  groupsBy(ranking: Ranking): ShownGroup[]
  /** Those that do not show alone, in the groups that the list makes. */
  hiddenBy(ranking: Ranking): ShownGroup[]
  /** By the line that is hidden. The user may have put it somewhere: it shows there all the same. */
  off: ReadonlyMap<string, Off>
  /** Whether that line does not show in the group of this identifier, or anywhere for null. */
  isOffIn(group: string | null, line: string): boolean
  /** What was hidden, the last one first. */
  byDate: HiddenAt[]
  /** Of what was hidden, by how the overlay calls it. */
  lines: ReadonlyMap<string, HiddenLine>
  /** How many lines are hidden, and with them the categories of the films, and the channels that are gone. */
  count: number
}

/** Channels of no theme are in a theme of their own, under two names. */
export const asOne = (item: string) => (item === 'theme/' || /^country_theme\/[^/]*\/$/.test(item) ? `${item}other` : item)
const qualitiesOf = ({ id, qualities }: ShownChannel) => (qualities.length > 0 ? qualities : [id])

/** Each line of the list, were nothing hidden, and what became of it: `list` is what shows. */
function readParts(overlay: Overlay, profile: string, read: Pick<ReadSources, 'delivered'>, list: ShownGroup[], lines: ReadonlyMap<string, HiddenLine>) {
  const items = overlay.elementsOf(`hidden/${profile}`)
  const hiddenChannels = new Set(items.filter((item) => item.startsWith('channel/')))
  /** What hides several at once, whatever name it has. */
  const hiders = new Map(items.filter((item) => !item.startsWith('channel/')).map((item) => [asOne(item), item]))
  const every = without(overlay, (record) => record === `hidden/${profile}`).list(profile, read.delivered).groups
  const shown = byQuality(list.filter(({ grouping }) => grouping === 'country'))
  /** The group that each line would be in, of every kind. */
  const places = new Map<string, Map<string, string>>()
  for (const { grouping = null, id, channels } of every) {
    if (grouping === null) continue
    for (const line of channels) places.set(line.id, (places.get(line.id) ?? new Map()).set(grouping, id))
  }
  const off = new Map<string, Off>()
  /** By each line, what is there for it in the groups that the list makes: the part that shows, and the one that does not. */
  const parts = new Map<string, ShownChannel[]>()
  for (const { grouping, channels: its } of every) {
    if (grouping !== 'country') continue
    for (const line of its) {
      const qualities = qualitiesOf(line)
      const channels = qualities.filter((id) => hiddenChannels.has(id))
      const inList = qualities.flatMap((id) => shown.get(id) ?? [])[0]
      const part = !inList ? line : channels.length > 0 ? partOf(line, channels, lines, read) : null
      if (part) off.set(part.id, { channels, by: inList ? [] : [...places.get(line.id)!.values()].flatMap((item) => hiders.get(item) ?? []) })
      parts.set(line.id, [...(inList ? [inList] : []), ...(part ? [part] : [])])
    }
  }
  return { hiddenChannels, hiders, every, places, off, parts }
}

/** The line that each quality is in. */
function byQuality(groups: ShownGroup[]): Map<string, ShownChannel> {
  const lines = new Map<string, ShownChannel>()
  for (const { channels } of groups) for (const line of channels) for (const id of qualitiesOf(line)) lines.set(id, line)
  return lines
}

/** Null when nothing is hidden. A child is not told the channels that a group takes away from it. */
export function wholeList(overlay: Overlay, profile: string, read: Pick<ReadSources, 'delivered'>, list: EffectiveList, isChild: boolean): WholeList | null {
  const known = hiddenLines(overlay, profile, read)
  if (overlay.elementsOf(`hidden/${profile}`).length + known.length === 0) return null
  const lines = new Map(known.map((line) => [line.id, line]))
  const { every, off, parts } = readParts(overlay, profile, read, list.groupsBy('country'), lines)
  const untold = new Set<string>()
  if (isChild) {
    for (const [line, its] of parts) parts.set(line, its.filter(({ id }) => !off.get(id)?.by.length))
    for (const [id, { channels, by }] of off) {
      if (by.length === 0) continue
      for (const channel of channels) untold.add(channel)
      off.delete(id)
    }
  }

  /** What shows in each group of the user. */
  const own = new Map(list.groupsBy('country').flatMap((group) => (isMade(group) ? [] : [[group.id, byQuality([group])] as const])))
  /** What of a line is in a group: one that something hides with others shows where the user put it. */
  const partsIn = (group: ShownGroup, line: ShownChannel): ShownChannel[] => {
    const its = parts.get(line.id) ?? []
    const there = own.get(group.id)
    const inGroup = there && qualitiesOf(line).flatMap((id) => there.get(id) ?? [])[0]
    return inGroup ? [inGroup, ...its.filter(({ id }) => off.get(id)?.by.length === 0)] : its
  }
  const filled = (ranking: Ranking, isKept: (line: ShownChannel) => boolean) =>
    every.flatMap((group) => {
      if ((group.grouping ?? ranking) !== ranking) return []
      const channels = group.channels.flatMap((line) => partsIn(group, line)).filter(isKept)
      return channels.length > 0 || isOfUser(group) ? [new ShownGroup(group.grouping ?? null, group.id, group.name ?? null, channels)] : []
    })
  const channelOf = new Map<string, ShownChannel>()
  for (const its of parts.values()) for (const line of its) for (const id of off.get(line.id)?.channels ?? []) channelOf.set(id, line)
  const clocks = clocksOf(overlay, profile)
  const clockOf = ({ id }: HiddenLine) => clocks.get(id) ?? ''
  const byDate = known
    .filter(({ id }) => !untold.has(id))
    .sort((one, other) => (clockOf(one) < clockOf(other) ? 1 : clockOf(one) > clockOf(other) ? -1 : 0))
    .map((line) => ({ line, at: readClock(clockOf(line))?.time ?? null, channel: channelOf.get(line.id) ?? null }))
  return {
    groupsBy: once((ranking) => filled(ranking, () => true)),
    hiddenBy: once((ranking) => filled(ranking, ({ id }) => off.has(id)).filter(isMade)),
    off,
    isOffIn: (group, line) => off.has(line) && !(group === null ? [...own.values()] : [own.get(group)]).some((its) => its?.get(line)?.id === line),
    byDate,
    lines,
    count: off.size + byDate.filter(({ line: { kind }, channel }) => !channel && (kind === 'channel' || kind === 'movies' || kind === 'series')).length,
  }
}

/**
 * What to show again, then to hide, for these lines alone to show, and all that is in `groups` when these are hidden themselves: what hid them hides the others still, the
 * adult channels as well, of which nobody is told. Null when none of it is hidden.
 */
export function aloneOf(overlay: Overlay, profile: string, delivered: Source[], ids: string[], groups: string[] = []): { shows: string[]; hides: string[] } | null {
  const read = { delivered: delivered.map(asOrdinary) }
  const { groups: list, playlists } = overlay.list(profile, read.delivered)
  const { hiddenChannels, hiders, every, places, off, parts } = readParts(overlay, profile, read, list, new Map(hiddenLines(overlay, profile, { delivered }).map((line) => [line.id, line])))
  const asWhole = new Set(groups.filter((group) => hiders.has(group)))
  const wanted = new Set(ids)
  const removed = new Set([...[...asWhole].map((group) => hiders.get(group)!), ...ids.flatMap((id) => off.get(id)?.by ?? [])])
  const shows = [...removed, ...ids.flatMap((id) => off.get(id)?.channels ?? [])]
  if (shows.length === 0) return null
  const hides = new Set<string>()
  const placeOf = (line: string) => places.get(line)!.get('country_theme')!
  /** The countries with a theme where something shows, or is to: hiding all of one would hide it. */
  const inSight = new Set<string>()
  for (const [line, its] of parts) if (its.some(({ id }) => !off.has(id) || wanted.has(id))) inSight.add(placeOf(line))
  // One that the user put somewhere would leave it by being hidden itself: it shows with those that are asked for.
  const put = new Set([...every.filter((group) => !isMade(group)).flatMap(({ channels }) => channels.flatMap(qualitiesOf)), ...playlists.flatMap(({ channels }) => channels.map(({ channel }) => channel))])
  for (const [line, its] of parts) {
    if (asWhole.size > 0 && [...places.get(line)!.values()].some((group) => asWhole.has(group))) continue
    for (const channel of its) {
      const { channels, by } = off.get(channel.id) ?? { channels: [], by: [] }
      const qualities = qualitiesOf(channel)
      if (by.length === 0 || wanted.has(channel.id) || !by.every((item) => removed.has(item)) || channels.length === qualities.length) continue
      // Those that will come there are to be hidden as well.
      if (!inSight.has(placeOf(line))) hides.add(placeOf(line))
      else if (!qualities.some((id) => put.has(id))) for (const id of qualities) if (!hiddenChannels.has(id)) hides.add(id)
    }
  }
  return { shows, hides: [...hides] }
}

/** Whether one of `items`, that hide several channels at once, hides some that are for adults. */
export const hasAdults = (delivered: Source[], items: string[]): boolean => {
  const its = new Set(items.map(asOne))
  return delivered.some(({ id, groups, channels }) => {
    const ofAdults = new Set(groups.filter(({ adult }) => adult).map(({ key }) => key))
    return channels.some(({ adult, group = null, country, theme }) => {
      if (!adult && (group === null || !ofAdults.has(group))) return false
      const [of, on] = [country || null, theme || null]
      const places = [new Item('country', [of]), new Item('theme', [on]), new Item('country_theme', [of, on]), ...(group === null ? [] : [new Item('group', [id, group])])]
      return places.some((place) => its.has(asOne(place.id)))
    })
  })
}

/** For the adult channels to be in the list as the others are. */
function asOrdinary(source: Source): Source {
  if (!source.groups.some(({ adult }) => adult) && !source.channels.some(({ adult }) => adult)) return source
  const groups = source.groups.map(({ key, name, order }) => new SourceGroup(key, name, order, false))
  const channels = source.channels.map((its) =>
    its.adult ? new SourceChannel(its.key, its.order, its.name, its.shown, its.group, its.number, its.country, its.theme, false, its.tvgId, its.line, its.rank, its.quality) : its,
  )
  return new Source(source.id, source.createdAt, groups, channels)
}

/** The qualities of `line` that were hidden, the others showing, as one line. */
function partOf(line: ShownChannel, channels: string[], lines: ReadonlyMap<string, HiddenLine>, { delivered }: Pick<ReadSources, 'delivered'>): ShownChannel | null {
  const id = channels.find((its) => lines.has(its))
  const [source, key] = id === undefined ? [] : readItem(id)!.parts
  const its = delivered.find(({ id }) => id === source)?.channels.find((channel) => channel.key === key)
  if (id === undefined || !its) return null
  return new ShownChannel(id, line.source, its.key, lines.get(id)!.name ?? line.name, line.number, line.country, line.theme, channels.length > 1 ? channels : [], its.quality, null, line.logo)
}

/** When each was hidden last, as the devices write it: in the order of the time. */
function clocksOf({ additions }: Overlay, profile: string): Map<string, string> {
  const records = new Set([`hidden/${profile}`, `hidden_categories/${profile}`])
  const clocks = new Map<string, string>()
  for (const { record, element, tag, removedAt } of additions) {
    if (!records.has(record) || (removedAt ?? null) !== null) continue
    if (tag > (clocks.get(element) ?? '')) clocks.set(element, tag)
  }
  return clocks
}

function once<Given, Made>(make: (given: Given) => Made): (given: Given) => Made {
  const made = new Map<Given, Made>()
  return (given) => {
    if (!made.has(given)) made.set(given, make(given))
    return made.get(given)!
  }
}

/**
 * What `make` gives of `inputs`: at once when `isNow`, once the browser has nothing else to do otherwise, as it is long to make. What it was of the ones before stays meanwhile; undefined until there is one.
 */
export function useLater<Made>(make: () => Made, inputs: unknown[], isNow: boolean): Made | undefined {
  const last = useRef<{ inputs: unknown[]; made: Made } | null>(null)
  const [, drawAgain] = useState(0)
  const isFresh = last.current !== null && last.current.inputs.every((input, at) => input === inputs[at])
  if (!isFresh && isNow) last.current = { inputs, made: make() }
  useEffect(() => {
    if (isFresh || isNow) return
    return whenIdle(() => {
      last.current = { inputs, made: make() }
      drawAgain((count) => count + 1)
    })
  }, inputs)
  return last.current?.made
}

/** Does it once nothing else is waited for, and not much later than that; what is returned gives it up. */
function whenIdle(does: () => void): () => void {
  // Safari does not tell.
  if (!('requestIdleCallback' in globalThis)) {
    const start = setTimeout(does, 200)
    return () => clearTimeout(start)
  }
  const start = requestIdleCallback(does, { timeout: 2_000 })
  return () => cancelIdleCallback(start)
}
