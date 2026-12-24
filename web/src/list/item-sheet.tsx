import { text } from '../language.ts'
import { addresses, openHidden } from '../navigation.ts'
import { Sheet } from '../sheet.tsx'
import { countryTitle, themeTitle, titleOf } from './channel-list.tsx'
import type { Entry, MenuOf } from './item-menu.ts'

/** What can be done with a channel, or with a group. */
export function ItemSheet({ of, entries, choose, close }: { of: MenuOf; entries: Entry[]; choose(entry: Entry): void; close(): void }) {
  return (
    <Sheet title={of.channel?.name ?? titleOf(of.group)} close={close}>
      <div class="menu">
        {entries.map((entry) => (
          <button key={JSON.stringify([entry.does, 'group' in entry && entry.group.id, 'item' in entry && entry.item])} type="button" onClick={() => choose(entry)}>
            {labelOf(entry, of)}
          </button>
        ))}
        <a
          href={addresses.hidden}
          onClick={(event) => {
            event.preventDefault()
            openHidden()
          }}
        >
          {text('menu_hidden_items')}
        </a>
      </div>
    </Sheet>
  )
}

const plain = {
  addFavourite: 'menu_add_favourite',
  removeFavourite: 'menu_remove_favourite',
  removeFromGroup: 'menu_remove_from_group',
  rename: 'menu_rename',
  move: 'menu_move',
  select: 'menu_select_many',
  toPlaylist: 'menu_add_to_playlist',
} as const

function labelOf(entry: Entry, { group, channel }: MenuOf): string {
  switch (entry.does) {
    case 'addToGroup':
      return text('menu_add_to_group', titleOf(entry.group))
    case 'newGroup':
      return text(channel ? 'menu_new_group_with_channel' : 'menu_new_group')
    case 'hideChannel':
      return text('menu_hide_channel', channel?.name ?? '')
    case 'deleteGroup':
      return text('menu_delete_group', titleOf(group))
    case 'hide': {
      const [kind, code] = entry.item.split('/')
      if (kind === 'country') return text('menu_hide_country', countryTitle(code || null))
      return kind === 'theme' ? text('menu_hide_theme', themeTitle(code || null)) : text('menu_hide_group', titleOf(group))
    }
    default:
      return text(plain[entry.does])
  }
}
