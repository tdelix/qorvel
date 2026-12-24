import { text } from '../language.ts'
import type { ReadSources } from '../list/effective-list.ts'
import type { Overlay, Query } from '../shared/shared.mjs'
import { hiddenLines, itemOf, kindOf, nameOf, titleOf } from './hidden-lines.ts'
import type { ItemToShow } from './items-to-show.tsx'

/** All that can be found of what does not show to a profile: what it hid and has a name, then the channels that a group, a country or a theme it hid takes away. */
export function itemsToFind(overlay: Overlay, profile: string, read: Pick<ReadSources, 'delivered'>): ItemToShow[] {
  const hidden = hiddenLines(overlay, profile, read)
  const byId = new Map(hidden.map((line) => [line.id, line]))
  const covered = overlay.covered(profile, read.delivered).flatMap(({ id, name, by }) => {
    const lines = by.flatMap((its) => byId.get(its) ?? [])
    // Shown again without one of them, it would still be nowhere.
    if (lines.length !== by.length) return []
    const about = text('site_search_covered', lines.map((line) => `${titleOf(line)} (${kindOf(line)})`).join(', '))
    return [{ id, title: name, about, shows: by, asked: lines.map(titleOf).join(', ') }]
  })
  const named = hidden.filter((line) => nameOf(line) !== null).map(itemOf)
  return [...named.map((item) => ({ ...item, about: text('site_search_hidden', item.about) })), ...covered]
}

/** Those that `query` finds, as in the app: the ones whose name begins with its first word come first. */
export function found(items: ItemToShow[], query: Query): ItemToShow[] {
  const placed = items.map((item) => ({ item, isFirst: query.isFirst(item.title) ?? null })).filter(({ isFirst }) => isFirst !== null)
  return [...placed.filter(({ isFirst }) => isFirst), ...placed.filter(({ isFirst }) => !isFirst)].map(({ item }) => item)
}
