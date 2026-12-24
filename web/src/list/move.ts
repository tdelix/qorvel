import type { ShownChannel, ShownGroup } from '../shared/shared.mjs'
import { isOfUser } from './item-menu.ts'

/** Channels being moved in `group`, or groups among those they can be put between when it is null: the list as it was when that began, with `items` where they are now. */
export type Moving = { groups: ShownGroup[]; group: string | null; items: ReadonlySet<string> }

/** Those that what is moved goes between, itself being one of them. The favourites stay first, and the groups of the user before those that the list makes. */
function among({ groups, group, items }: Moving): { id: string }[] {
  if (group !== null) return groups.find(({ id }) => id === group)?.channels ?? []
  const its = groups.find(({ id }) => items.has(id))
  return its ? groups.filter((one) => one.id !== 'favorites' && isOfUser(one) === isOfUser(its)) : []
}

/** What is moved, in its order. */
export const idsOf = (moving: Moving): string[] => among(moving).flatMap(({ id }) => (moving.items.has(id) ? [id] : []))

/** How many of the others come before. */
const othersBefore = (moving: Moving): number => Math.max(0, among(moving).findIndex(({ id }) => moving.items.has(id)))

/** Its place, from 1, and how many there are: several count as one. */
export const placeOf = (moving: Moving): { place: number; of: number } => ({ place: othersBefore(moving) + 1, of: among(moving).length - moving.items.size + 1 })

/** One place up or down; at the end of the list, the same. */
export function movedBy(moving: Moving, by: -1 | 1): Moving {
  const { place, of } = placeOf(moving)
  return place + by < 1 || place + by > of ? moving : movedTo(moving, place - 1 + by)
}

/** Several that were apart come after the first one; the same when they were not. */
export function together(moving: Moving): Moving {
  const next = movedTo(moving, othersBefore(moving))
  return isAsItWas(moving, next) ? moving : next
}

/** Puts what is moved after so many of the others, from 0. */
export function movedTo(moving: Moving, place: number): Moving {
  const { groups, group, items } = moving
  if (group === null) {
    const its = among(moving) as ShownGroup[]
    const order = put(its, items, place)
    const next = new Map(its.map((one, at) => [one, order[at]!]))
    return { ...moving, groups: groups.map((one) => next.get(one) ?? one) }
  }
  return { ...moving, groups: groups.map((one) => (one.id === group ? withChannels(one, put(one.channels, items, place)) : one)) }
}

function put<Item extends { id: string }>(all: Item[], items: ReadonlySet<string>, place: number): Item[] {
  const others = all.filter(({ id }) => !items.has(id))
  others.splice(place, 0, ...all.filter(({ id }) => items.has(id)))
  return others
}

const withChannels = ({ grouping, id, name }: ShownGroup, channels: ShownChannel[]): ShownGroup => ({ grouping, id, name, channels }) as ShownGroup

/** What it is put between: null where there is nothing. */
export function neighboursOf(moving: Moving): { after: string | null; before: string | null } {
  const all = among(moving)
  const first = othersBefore(moving)
  return { after: all[first - 1]?.id ?? null, before: all[first + moving.items.size]?.id ?? null }
}

/** Whether the order is the same. */
export function isAsItWas(from: Moving, to: Moving): boolean {
  const [before, after] = [among(from), among(to)]
  return before.every(({ id }, at) => id === after[at]?.id)
}
