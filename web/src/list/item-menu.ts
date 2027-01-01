import type { Overlay, ShownChannel, ShownGroup, ShownPlaylist } from '../shared/shared.mjs'
import type { Ranking } from './effective-list.ts'
import type { Ticks } from './selection.ts'

/** What a menu is of: a channel as it is seen in a group, or that group itself. */
export type MenuOf = { group: ShownGroup; channel?: ShownChannel }

/** A line of a menu. `hide` is of a country, of a theme or of both, by its identifier in the overlay; `newGroup` is made with the channel, if the menu is of one, `newPlaylist` is empty. */
export type Entry = Plain | { does: 'newGroup' } | { does: 'newPlaylist' } | { does: 'rename' } | { does: 'move' } | { does: 'select' } | { does: 'toPlaylist' }
type Plain =
  | { does: 'addFavourite' | 'removeFavourite' | 'removeFromGroup' | 'hideChannel' | 'deleteGroup' }
  | { does: 'addToGroup'; group: ShownGroup }
  | { does: 'hide'; item: string }

/** What something is put between, null where there is nothing. */
type Between = { after: string | null; before: string | null }

/** A gesture with all that it needs, on what a menu is of or on all that is ticked. */
export type Asked = { profile: string } & (AskedOfOne | AskedOfMany)
/** The name is the one that was typed, null for that of the provider. */
type AskedOfOne = { of: MenuOf } & (Plain | { does: 'addToPlaylist'; playlist: ShownPlaylist } | { does: 'newPlaylist'; name: string } | { does: 'newGroup' | 'rename'; name: string | null } | ({ does: 'move' } & Between))
/** `group` is the one that the channels go into, leave or are moved in; null where it is groups that are moved. */
type AskedOfMany = { many: Ticks } & (
  | { does: 'hide' | 'addFavourites' | 'removeFavourites' }
  | { does: 'addToGroup' | 'removeFromGroup'; group: ShownGroup }
  | { does: 'newGroup'; name: string }
  | ({ does: 'move'; group: ShownGroup | null } & Between)
  | ({ does: 'toTop'; group: ShownGroup } & Between)
)

/** The list that the menu is opened on: its groups, the items that the profile hid already, and whether that profile is one of a child. */
export type MenuOn = { groups: ShownGroup[]; ranking: Ranking; hidden: ReadonlySet<string>; isChild: boolean }

/** The entries of the TV, in their order, but for those that need what the site does not have. */
export const entriesOf = ({ group, channel }: MenuOf, list: MenuOn): Entry[] => (channel ? ofChannel(channel, group, list) : ofGroup(group, list))

const favourites = 'favorites'
export const isOfUser = ({ id }: ShownGroup): boolean => id.startsWith('personal_group/')
/** One that the list makes: it is hidden, where one of the user is deleted. */
export const isMade = (group: ShownGroup): boolean => group.id !== favourites && !isOfUser(group)
const has = ({ channels }: ShownGroup, { id }: ShownChannel): boolean => channels.some((channel) => channel.id === id)

function ofGroup(group: ShownGroup, { isChild }: MenuOn): Entry[] {
  const entries: Entry[] = []
  if (isOfUser(group)) entries.push({ does: 'rename' }, { does: 'move' }, { does: 'deleteGroup' })
  if (isMade(group)) entries.push({ does: 'move' }, { does: 'hide', item: group.id })
  entries.push({ does: 'newGroup' })
  if (!isChild) entries.push({ does: 'newPlaylist' })
  // Nothing is done to the favourites at once with others.
  if (group.id !== favourites) entries.push({ does: 'select' })
  return entries
}

function ofChannel(channel: ShownChannel, group: ShownGroup, { groups, ranking, hidden, isChild }: MenuOn): Entry[] {
  const isFavourite = groups.some((one) => one.id === favourites && has(one, channel))
  const entries: Entry[] = [{ does: isFavourite ? 'removeFavourite' : 'addFavourite' }]
  // Those of a child wait for the PIN, which the TV asks for.
  if (!isChild) entries.push({ does: 'toPlaylist' })
  for (const one of groups) if (isOfUser(one) && !has(one, channel)) entries.push({ does: 'addToGroup', group: one })
  if (isOfUser(group)) entries.push({ does: 'removeFromGroup' })
  entries.push({ does: 'newGroup' })
  // The name of a channel is that of the whole household.
  if (!isChild) entries.push({ does: 'rename' })
  entries.push({ does: 'move' }, { does: 'hideChannel' })
  if (isMade(group)) entries.push({ does: 'hide', item: group.id })
  // In the ranking by it, the group is the country, or the theme. One hidden already still has its channels in the groups of the user.
  const [country, theme] = [`country/${channel.country ?? ''}`, `theme/${channel.theme ?? ''}`]
  if (ranking !== 'country' && !hidden.has(country)) entries.push({ does: 'hide', item: country })
  if (ranking !== 'theme' && !hidden.has(theme)) entries.push({ does: 'hide', item: theme })
  entries.push({ does: 'select' })
  return entries
}

/** Whether `profile` is one of a child: it hides freely, and changes nothing of what the others see. */
export const isOfChild = ({ writes }: Overlay, profile: string): boolean =>
  writes.some(({ record, field, value }) => record === `profile/${profile}` && field === 'is_child' && value === 1)

/** Whether the one who made it may take it back. A child may hide, not show again what may have been hidden from it. */
export const canTakeBack = ({ does }: Asked, isChild: boolean): boolean => !(isChild && (does === 'hide' || does === 'hideChannel'))
