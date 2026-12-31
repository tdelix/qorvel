import { useState } from 'preact/hooks'
import { text } from '../language.ts'
import { addresses, openHidden } from '../navigation.ts'
import { Sheet } from '../sheet.tsx'
import { countryTitle, themeTitle, titleOf } from './channel-list.tsx'
import type { Entry, MenuOf } from './item-menu.ts'

const hides = ({ does }: Entry) => does === 'hideChannel' || does === 'hide'

/** What can be done with a channel, or with a group. What may be hidden from a channel, itself first, is behind one line, as on the TV: leaving it comes back to that line. */
export function ItemSheet({ of, entries, choose, close }: { of: MenuOf; entries: Entry[]; choose(entry: Entry): void; close(): void }) {
  const [hiding, hide] = useState<'no' | 'open' | 'left'>('no')
  const title = of.channel?.name ?? titleOf(of.group)
  const line = (entry: Entry) => (
    <button key={JSON.stringify([entry.does, 'group' in entry && entry.group.id, 'item' in entry && entry.item])} type="button" onClick={() => choose(entry)}>
      {labelOf(entry, of)}
    </button>
  )
  if (hiding === 'open') {
    return (
      <Sheet key="hiding" title={title} close={() => hide('left')}>
        <div class="menu">{entries.filter(hides).map(line)}</div>
      </Sheet>
    )
  }
  const first = of.channel ? entries.findIndex(hides) : -1
  return (
    <Sheet key="menu" title={title} close={close}>
      <div class="menu">
        {entries.map((entry, at) =>
          first < 0 || !hides(entry) ? (
            line(entry)
          ) : (
            at === first && (
              <button key="hiding" type="button" autofocus={hiding === 'left'} onClick={() => hide('open')}>
                {text('menu_hide')}
              </button>
            )
          ),
        )}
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
  newPlaylist: 'menu_new_playlist',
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
