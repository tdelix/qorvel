import type { ShownChannel, ShownGroup } from '../shared/shared.mjs'
import { isOfUser } from './item-menu.ts'

/** A channel being moved in its group, or a group among those it can be put between: the list as it was when that began, and what is moved where it is now. */
export type Moving = { groups: ShownGroup[]; group: string; channel: string | null }

/** Those that what is moved goes between, itself being one of them. The favourites stay first, and the groups of the user before those that the list makes. */
function among({ groups, group, channel }: Moving): { id: string }[] {
  const its = groups.find(({ id }) => id === group)
  if (!its) return []
  return channel === null ? groups.filter((one) => one.id !== 'favorites' && isOfUser(one) === isOfUser(its)) : its.channels
}

const idOf = ({ group, channel }: Moving): string => channel ?? group

/** Its place, from 1, and how many there are. */
export function placeOf(moving: Moving): { place: number; of: number } {
  const all = among(moving)
  return { place: all.findIndex(({ id }) => id === idOf(moving)) + 1, of: all.length }
}

/** One place up or down; at the end of the list, the same. */
export function movedBy(moving: Moving, by: -1 | 1): Moving {
  const all = among(moving)
  const from = all.findIndex(({ id }) => id === idOf(moving))
  const other = all[from + by]
  if (from < 0 || !other) return moving
  const { groups, group, channel } = moving
  if (channel === null) return { ...moving, groups: swapped(groups, group, other.id) }
  return {
    ...moving,
    groups: groups.map((one) => (one.id === group ? withChannels(one, swapped(one.channels, channel, other.id)) : one)),
  }
}

/** Puts a channel at this place of its group, from 0. */
export function movedTo(moving: Moving, place: number): Moving {
  return {
    ...moving,
    groups: moving.groups.map((group) => {
      const its = group.id === moving.group && group.channels.find(({ id }) => id === moving.channel)
      if (!its) return group
      const channels = group.channels.filter((channel) => channel !== its)
      channels.splice(place, 0, its)
      return withChannels(group, channels)
    }),
  }
}

const withChannels = ({ grouping, id, name }: ShownGroup, channels: ShownChannel[]): ShownGroup => ({ grouping, id, name, channels }) as ShownGroup

/** What it is put between: null where there is nothing. */
export function neighboursOf(moving: Moving): { after: string | null; before: string | null } {
  const all = among(moving)
  const at = all.findIndex(({ id }) => id === idOf(moving))
  return { after: all[at - 1]?.id ?? null, before: all[at + 1]?.id ?? null }
}

function swapped<Item extends { id: string }>(items: Item[], one: string, other: string): Item[] {
  const [first, second] = [items.find(({ id }) => id === one)!, items.find(({ id }) => id === other)!]
  return items.map((item) => (item === first ? second : item === second ? first : item))
}
