import { text } from '../language.ts'
import type { ReadSources } from '../list/effective-list.ts'
import { without } from '../overlay-parts.ts'
import { Findable, Source, type HiddenLine, type Overlay, type SourceChannel } from '../shared/shared.mjs'
import type { ToFind } from '../search-places.ts'
import { itemOf, kindOf, nameOf, titleOf } from './hidden-lines.ts'
import type { ItemToShow } from './items-to-show.tsx'

/**
 * All that can be found of what does not show to a profile: those of the `hidden` ones that have a name, then the channels that a group, a country or a theme it hid takes away, even
 * when one of its lists has them; of these, `told` alone when there is one. Null after what is long to compute.
 */
export function* itemsToFind(overlay: Overlay, profile: string, read: Pick<ReadSources, 'delivered'>, hidden: HiddenLine[], told: ReadonlySet<string> | null = null): Generator<ToFind<ItemToShow> | null> {
  const byId = new Map(hidden.map((line) => [line.id, line]))
  for (const line of hidden) {
    const name = nameOf(line)
    if (name !== null) yield { name: new Findable(name), item: () => hiddenItem(line) }
  }
  if (hidden.every(({ kind }) => kind === 'channel')) return
  // What a list of the user holds shows there alone: it is still to be told why the rest of the list is without it.
  const isOfPlaylist = (record: string) => record.startsWith(`playlist/${profile}/`)
  const list = overlay.writes.some(({ record }) => isOfPlaylist(record)) ? without(overlay, isOfPlaylist) : overlay
  for (const part of read.delivered.flatMap(inParts)) {
    for (const { id, name, by } of list.covered(profile, [part])) {
      const lines = by.flatMap((its) => byId.get(its) ?? [])
      // Shown again without one of them, it would still be nowhere.
      if (lines.length === by.length && (!told || told.has(id))) yield { name: new Findable(name), item: () => coveredItem(id, name, lines) }
    }
    yield null
  }
}

/** What a phone reads without its user waiting for it. */
const partChannels = 5_000

/** `source` as several ones, each of some of its groups, that read the same: the qualities of a channel are together, whatever their groups. */
function inParts(source: Source): Source[] {
  const { id, createdAt, groups, channels } = source
  if (channels.length <= partChannels) return [source]
  const byGroup = new Map<string, SourceChannel[]>()
  for (const channel of channels) {
    const its = byGroup.get(channel.group ?? '')
    if (its) its.push(channel)
    else byGroup.set(channel.group ?? '', [channel])
  }
  const orders = new Map(groups.map(({ key, order }) => [key, order]))
  const ofLine = new Map<string, SourceChannel[]>()
  const parts: SourceChannel[][] = [[]]
  for (const [, its] of [...byGroup].sort(([one], [other]) => (orders.get(one) ?? Infinity) - (orders.get(other) ?? Infinity) || 0)) {
    for (const channel of its) {
      const line = channel.line ?? null
      const known = line === null ? undefined : ofLine.get(line)
      if (!known && parts.at(-1)!.length >= partChannels) parts.push([])
      const part = known ?? parts.at(-1)!
      part.push(channel)
      if (line !== null && !known) ofLine.set(line, part)
    }
  }
  return parts.map((part) => new Source(id, createdAt, groups, part))
}

function hiddenItem(line: HiddenLine): ItemToShow {
  const item = itemOf(line)
  return { ...item, about: text('site_search_hidden', item.about) }
}

const actions: Record<string, 'site_search_show_group' | 'site_search_show_country' | 'site_search_show_theme'> = {
  group: 'site_search_show_group',
  country_theme: 'site_search_show_group',
  country: 'site_search_show_country',
  theme: 'site_search_show_theme',
}

/** All that `lines` are of comes back with it, which its button tells. */
function coveredItem(id: string, title: string, lines: HiddenLine[]): ItemToShow {
  return {
    id,
    title,
    about: text('site_search_covered', lines.map((line) => `${titleOf(line)} (${kindOf(line)})`).join(', ')),
    action: text(lines.length === 1 ? actions[lines[0]!.kind]! : 'site_search_show_all'),
    shows: lines.map((line) => line.id),
    asked: lines.map(titleOf).join(', '),
  }
}
