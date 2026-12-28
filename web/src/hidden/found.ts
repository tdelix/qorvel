import { text } from '../language.ts'
import type { ReadSources } from '../list/effective-list.ts'
import { Findable, type HiddenLine, type Overlay, type Query } from '../shared/shared.mjs'
import { itemOf, kindOf, nameOf, titleOf } from './hidden-lines.ts'
import type { ItemToShow } from './items-to-show.tsx'

/** What may be found: there may be thousands of them, of which few are drawn. */
export type ItemToFind = { name: Findable; item: () => ItemToShow }

/** All that can be found of what does not show to a profile: those of the `hidden` ones that have a name, then the channels that a group, a country or a theme it hid takes away. */
export function itemsToFind(overlay: Overlay, profile: string, read: Pick<ReadSources, 'delivered'>, hidden: HiddenLine[]): ItemToFind[] {
  const byId = new Map(hidden.map((line) => [line.id, line]))
  const covered = overlay.covered(profile, read.delivered).flatMap(({ id, name, by }) => {
    const lines = by.flatMap((its) => byId.get(its) ?? [])
    // Shown again without one of them, it would still be nowhere.
    if (lines.length !== by.length) return []
    return [{ name: new Findable(name), item: () => coveredItem(id, name, lines) }]
  })
  const named = hidden.flatMap((line) => {
    const name = nameOf(line)
    return name === null ? [] : [{ name: new Findable(name), item: () => hiddenItem(line) }]
  })
  return [...named, ...covered]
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

/** Those that `query` finds, as in the app: the ones whose name begins with its first word come first. */
export function found(items: ItemToFind[], query: Query): ItemToFind[] {
  const placed = items.map((item) => ({ item, isFirst: query.isFirst(item.name) ?? null })).filter(({ isFirst }) => isFirst !== null)
  return [...placed.filter(({ isFirst }) => isFirst), ...placed.filter(({ isFirst }) => !isFirst)].map(({ item }) => item)
}
