import type { ShownGroup } from '../shared/shared.mjs'
import { isMade, isOfUser } from './item-menu.ts'

/** The channels that are ticked, wherever they show: they stay so from one group to the next. */
export type Selection = ReadonlySet<string>
export const none: Selection = new Set()

/** Unticks them when all of them are ticked, and ticks them otherwise. */
export function toggled(selection: Selection, channels: string[]): Selection {
  const next = new Set(selection)
  const isWhole = channels.every((id) => next.has(id))
  for (const id of channels) isWhole ? next.delete(id) : next.add(id)
  return next
}

/** The groups that were ticked by their own box, by their identifiers: they are done something to as wholes, as long as nothing of them was unticked. */
export type Wholes = ReadonlySet<string>

/** What stays so when `left` is unticked: `groups` tell which channels each has. */
export function stillWhole(wholes: Wholes, left: string[], groups: ShownGroup[]): Wholes {
  if (wholes.size === 0 || left.length === 0) return wholes
  const its = new Set(left)
  const broken = new Set(groups.flatMap(({ id, channels }) => (wholes.has(id) && channels.some((channel) => its.has(channel.id)) ? [id] : [])))
  return broken.size === 0 ? wholes : new Set([...wholes].filter((id) => !broken.has(id)))
}

/** What is hidden of `channels`: those of `wholes` that show, and the channels that are in none of these. */
export function hiddenAs(channels: string[], wholes: Wholes, groups: ShownGroup[]): { groups: string[]; many: string[] } {
  const its = groups.filter(({ id }) => wholes.has(id))
  const covered = new Set(its.flatMap(({ channels }) => channels.map(({ id }) => id)))
  return { groups: its.map(({ id }) => id), many: channels.filter((id) => !covered.has(id)) }
}

/** Without what left the list, which would come back ticked, but for what is there `off`, not showing; the same when nothing did. */
export function kept(selection: Selection, groups: ShownGroup[], off?: { has(id: string): boolean }): Selection {
  if (selection.size === 0) return selection
  const there = new Set<string>()
  for (const { channels } of groups) for (const { id } of channels) if (selection.has(id)) there.add(id)
  if (off) for (const id of selection) if (off.has(id)) there.add(id)
  return there.size === selection.size ? selection : there
}

/** All of `ids` from one of two to the other, whichever comes first: none when one of them is not there. */
export function range(ids: string[], one: string, other: string): string[] {
  const places = [ids.indexOf(one), ids.indexOf(other)]
  return Math.min(...places) < 0 ? [] : ids.slice(Math.min(...places), Math.max(...places) + 1)
}

/** In the order of `here` when it has them all, or else in that of the groups that the list makes, then of the others. */
export function inOrder(selection: Selection, groups: ShownGroup[], here: ShownGroup | null): string[] {
  const its = new Set<string>()
  for (const group of [...(here && holds(here, selection) ? [here] : []), ...groups.filter(isMade), ...groups]) for (const { id } of group.channels) if (selection.has(id)) its.add(id)
  return [...its]
}

function holds(group: ShownGroup, channels: Selection): boolean {
  let count = 0
  for (const { id } of group.channels) if (channels.has(id)) count++
  return count === channels.size
}

/** Channels that are moved in the group they are seen in. */
export type InGroup = { group: ShownGroup; channels: string[] }

/** Where a move is made: in `here` when it has them all, or else each in the group that the list makes for it. */
export function placesOf(channels: string[], groups: ShownGroup[], here: ShownGroup | null): InGroup[] {
  const left = new Set(channels)
  if (here && holds(here, left)) return [{ group: here, channels }]
  const places: InGroup[] = []
  for (const group of [...groups.filter(isMade), ...groups]) {
    const its = group.channels.flatMap(({ id }) => (left.delete(id) ? [id] : []))
    if (its.length > 0) places.push({ group, channels: its })
  }
  return places
}

/** All of a group has nowhere to go in it. */
export const isWhole = ({ group, channels }: InGroup): boolean => channels.length === group.channels.length

/** What `channels` go between to be the first ones of `group`, or the last ones. */
export function endOf({ group, channels }: InGroup, end: 'first' | 'last'): { after: string | null; before: string | null } {
  const its = new Set(channels)
  const others = group.channels.filter(({ id }) => !its.has(id))
  return end === 'first' ? { after: null, before: others[0]?.id ?? null } : { after: others.at(-1)?.id ?? null, before: null }
}

/** What `channels` go between to be just before the channel `at` of `group`, or just after it. Null when it is not there, or is one of them. */
export function besideOf(group: ShownGroup, channels: string[], end: 'before' | 'after', at: string): { after: string | null; before: string | null } | null {
  const its = new Set(channels)
  const others = group.channels.filter(({ id }) => !its.has(id))
  const place = others.findIndex(({ id }) => id === at)
  if (place < 0) return null
  return end === 'before' ? { after: others[place - 1]?.id ?? null, before: at } : { after: at, before: others[place + 1]?.id ?? null }
}

/** The groups of the user that they can go into, and whether they can leave the one that is open. */
export const ownGroups = (groups: ShownGroup[], channels: string[]): ShownGroup[] => groups.filter((group) => isOfUser(group) && missingIn(group, channels).length > 0)

/** Those of `channels` that `group` does not have. */
export function missingIn(group: ShownGroup | undefined, channels: string[]): string[] {
  const its = new Set(group?.channels.map(({ id }) => id))
  return channels.filter((id) => !its.has(id))
}
