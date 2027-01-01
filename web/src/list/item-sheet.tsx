import { useState } from 'preact/hooks'
import { text } from '../language.ts'
import { addresses, openHidden } from '../navigation.ts'
import { EnginesSheet, type Player } from '../devices/engine-choice.tsx'
import { Sheet } from '../sheet.tsx'
import { countryTitle, themeTitle, titleOf } from './names.ts'
import type { ShownGroup, Source } from '../shared/shared.mjs'
import type { Behind, Chosen, Entry, MenuOf } from './item-menu.ts'
import { qualitiesTold } from './qualities.ts'
import { QualitiesSheet } from './qualities-sheet.tsx'

type ItemShown = { of: MenuOf; entries: Entry[]; /** What was taken out of the line of the channel. */ separated: string[]; delivered: Source[]; /** What plays the channel on each device that lets it be chosen. */ players?: Player[]; choose(entry: Chosen): void; close(): void }

const hides = ({ does }: Entry) => does === 'hideChannel' || does === 'hide'

/** What can be done with a channel, or with a group. What may be hidden from a channel, itself first, is behind one line, as on the TV, and so are its qualities: leaving them comes back to that line. */
export function ItemSheet({ of, entries, separated, delivered, players = [], choose, close }: ItemShown) {
  const [behind, look] = useState<{ at: 'hiding' | 'qualities' | 'engines'; isOpen: boolean } | null>(null)
  const leave = () => look((before) => before && { ...before, isOpen: false })
  const wasAt = (at: 'hiding' | 'qualities' | 'engines') => behind?.at === at
  const title = of.channel?.name ?? titleOf(of.group)
  const told = of.channel ? qualitiesTold(of.channel, delivered) : null
  const line = (entry: Entry) => isAt(entry, 'qualities') ? (
    <button key="qualities" type="button" autofocus={wasAt('qualities')} onClick={() => look({ at: 'qualities', isOpen: true })}>
      {text('live_qualities')}
      {told && <small>{told}</small>}
    </button>
  ) : isAt(entry, 'engines') ? (
    <button key="engines" type="button" autofocus={wasAt('engines')} onClick={() => look({ at: 'engines', isOpen: true })}>
      {text('menu_choose_engine')}
    </button>
  ) : (
    <button key={JSON.stringify([entry.does, 'group' in entry && entry.group.id, 'item' in entry && entry.item])} type="button" onClick={() => choose(entry)}>
      {labelOf(entry, of)}
    </button>
  )
  if (behind?.isOpen && behind.at === 'qualities') return <QualitiesSheet line={of.channel!} separated={separated} delivered={delivered} choose={choose} close={leave} />
  if (behind?.isOpen && behind.at === 'engines') {
    return <EnginesSheet name={title} players={players} choose={({ device, drawn }, to) => choose({ does: 'engine', device, drawn, to })} close={leave} />
  }
  if (behind?.isOpen) {
    return (
      <Sheet key="hiding" title={title} close={leave}>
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
              <button key="hiding" type="button" autofocus={wasAt('hiding')} onClick={() => look({ at: 'hiding', isOpen: true })}>
                {text('menu_hide')}
              </button>
            )
          ),
        )}
        <a
          href={addresses.hidden}
          onClick={(event) => {
            event.preventDefault()
            close()
            openHidden()
          }}
        >
          {text('menu_hidden_items')}
        </a>
      </div>
    </Sheet>
  )
}

const isAt = (entry: Entry, does: Behind['does']): entry is Behind => entry.does === does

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

/** The same for the eye of that group. */
export function hideOf(item: string, group: ShownGroup): string {
  const [kind, code] = item.split('/')
  if (kind === 'country') return text('menu_hide_country', countryTitle(code || null))
  return kind === 'theme' ? text('menu_hide_theme', themeTitle(code || null)) : text('menu_hide_group', titleOf(group))
}

function labelOf(entry: Chosen, { group, channel }: MenuOf): string {
  switch (entry.does) {
    case 'addToGroup':
      return text('menu_add_to_group', titleOf(entry.group))
    case 'newGroup':
      return text(channel ? 'menu_new_group_with_channel' : 'menu_new_group')
    case 'hideChannel':
      return text('menu_hide_channel', channel?.name ?? '')
    case 'deleteGroup':
      return text('menu_delete_group', titleOf(group))
    case 'hide':
      return hideOf(entry.item, group)
    // The menu itself has the last of these alone.
    case 'engine':
    case 'separate':
    case 'regroup':
      return text('menu_regroup_variants')
    default:
      return text(plain[entry.does])
  }
}
