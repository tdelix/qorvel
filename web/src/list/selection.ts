import type { ShownGroup } from '../shared/shared.mjs'
import { isMade, isOfUser, type MenuOf } from './item-menu.ts'

/** What is ticked to be acted on at once: channels wherever they show, and groups themselves. `last` is what was ticked or unticked last: a move is made in its group. */
export type Selection = { channels: ReadonlySet<string>; groups: ReadonlySet<string>; last: { group: string; channel: string | null } }

/** What is ticked, in the order of the list: for the channels, that of the group where the last one was when it has them all, or else that of the groups that the list makes. */
export type Ticks = { channels: string[]; groups: string[] }

/** What can be done to all of it at once, the first three being the nearest to a thumb. */
export type BatchAction = 'hide' | 'toTop' | 'addToGroup' | 'move' | 'removeFromGroup' | 'addFavourites' | 'removeFavourites'

export const startedFrom = (of: MenuOf): Selection => toggled({ channels: new Set(), groups: new Set(), last: { group: of.group.id, channel: null } }, of)

/** The favourites are neither hidden nor moved: there is no ticking them. */
export const canTick = (group: ShownGroup): boolean => isMade(group) || isOfUser(group)

export function toggled(selection: Selection, { group, channel }: MenuOf): Selection {
  const last = { group: group.id, channel: channel?.id ?? null }
  return channel ? { ...selection, last, channels: other(selection.channels, channel.id) } : { ...selection, last, groups: other(selection.groups, group.id) }
}

function other(items: ReadonlySet<string>, id: string): ReadonlySet<string> {
  const next = new Set(items)
  if (!next.delete(id)) next.add(id)
  return next
}

/** The channels of a group are ticked, rather than the group itself. */
export const tickedAll = ({ channels, groups, last }: Selection, group: ShownGroup): Selection => ({
  channels: new Set([...channels, ...group.channels.map(({ id }) => id)]),
  groups: new Set([...groups].filter((id) => id !== group.id)),
  last: { ...last, group: group.id },
})

export const isWhole = ({ channels }: Selection, group: ShownGroup): boolean => group.channels.every(({ id }) => channels.has(id))

export const untickedAll = ({ last }: Selection): Selection => ({ channels: new Set(), groups: new Set(), last })

/** Without what left the list, which would come back ticked; the same when nothing did. */
export function kept(selection: Selection, groups: ShownGroup[]): Selection {
  const ticks = ticksIn(selection, groups)
  if (ticks.channels.length === selection.channels.size && ticks.groups.length === selection.groups.size) return selection
  return { ...selection, channels: new Set(ticks.channels), groups: new Set(ticks.groups) }
}

export function ticksIn({ channels, groups: ticked, last }: Selection, groups: ShownGroup[]): Ticks {
  const shown = new Set<string>()
  if (channels.size > 0) {
    const here = groups.find(({ id }) => id === last.group)
    const isAllHere = here !== undefined && here.channels.filter(({ id }) => channels.has(id)).length === channels.size
    for (const group of [...(isAllHere ? [here] : []), ...groups.filter(isMade), ...groups]) for (const { id } of group.channels) if (channels.has(id)) shown.add(id)
  }
  return { channels: [...shown], groups: groups.filter(({ id }) => ticked.has(id)).map(({ id }) => id) }
}

/** The actions of the TV, that hold for each item that is ticked: nothing is done to a part of it alone. */
export function actionsOf(selection: Selection, groups: ShownGroup[]): BatchAction[] {
  const { channels, groups: ids } = ticksIn(selection, groups)
  const ticked = groups.filter(({ id }) => ids.includes(id))
  const own = ticked.filter(isOfUser)
  if (own.length > 0) return own.length === ticked.length && channels.length === 0 && own.length < groups.filter(isOfUser).length ? ['move'] : []
  if (ticked.length > 0) return channels.length === 0 && canMoveTogether(ticked, groups) ? ['hide', 'move'] : ['hide']
  if (channels.length === 0) return []
  const here = groups.find(({ id }) => id === selection.last.group)
  const isMovable = here !== undefined && isMovableIn(here, channels)
  const favourites = new Set(groups.find(({ id }) => id === 'favorites')?.channels.map(({ id }) => id))
  return [
    'hide',
    ...(isMovable ? (['toTop'] as const) : []),
    'addToGroup',
    ...(isMovable ? (['move'] as const) : []),
    ...(here && isOfUser(here) && holds(here, channels) ? (['removeFromGroup'] as const) : []),
    channels.every((id) => favourites.has(id)) ? 'removeFavourites' : 'addFavourites',
  ]
}

/** What goes with a line that is dragged in `group`: the others that are ticked, when each of them can. */
export function blockOf(selection: Selection, groups: ShownGroup[], { group, channel }: Required<MenuOf>): ReadonlySet<string> {
  const { channels, groups: ids } = ticksIn(selection, groups)
  return channels.includes(channel.id) && ids.length === 0 && isMovableIn(group, channels) ? new Set(channels) : new Set([channel.id])
}

function holds(group: ShownGroup, channels: string[]): boolean {
  const its = new Set(group.channels.map(({ id }) => id))
  return channels.every((id) => its.has(id))
}

/** All of a group has nowhere to go in it. */
const isMovableIn = (group: ShownGroup, channels: string[]): boolean => channels.length < group.channels.length && holds(group, channels)

/** Among those of their kind: with the themes of a country, the others of that one. */
function canMoveTogether(ticked: ShownGroup[], groups: ShownGroup[]): boolean {
  const kind = kindOf(ticked[0]!)
  return ticked.every((group) => kindOf(group) === kind) && ticked.length < groups.filter((group) => isMade(group) && kindOf(group) === kind).length
}

const kindOf = ({ grouping, id }: ShownGroup): string => (grouping === 'country_theme' ? id.slice(0, id.lastIndexOf('/')) : (grouping ?? ''))
