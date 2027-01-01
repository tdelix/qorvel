import type { Change } from '../changes.ts'
import { settingsIn } from '../settings/registry.ts'

/**
 * Whether `change` is one that the child of `profile` makes without a PIN, as in the app: its favourites, its own groups, the order of its lists, what it hides, and the settings that it has on
 * every device: its colours, its languages, how its lists look. What was hidden may have been so by a parent: to show it again is not one. Its playlists, its name, its PIN, its age limit,
 * and whatever is of a device, of the household or of another profile are not either.
 */
export function isItsOwn(change: Change, profile: string): boolean {
  const [kind, whose, ...rest] = change.record.split('/')
  // What the provider calls something goes along with whatever is done with it: a gesture says it again, and changes nothing by it.
  if (kind === 'channel_meta' || kind === 'group_meta') return 'field' in change && change.field.startsWith('delivered_')
  if (whose !== profile) return false
  switch (kind) {
    case 'favorites':
      return rest.length === 0 && 'element' in change
    case 'hidden':
      return rest.length === 0 && 'element' in change && change.isIn
    case 'personal_group':
      return rest.length === 1 && ('element' in change || change.field === 'name' || change.field === 'position')
    case 'order':
      return rest.length > 0 && !rest[0]!.startsWith('playlist')
    case 'profile':
    case 'layout':
      return rest.length === 0 && 'field' in change && settingsIn(kind).has(change.field)
    default:
      return false
  }
}
