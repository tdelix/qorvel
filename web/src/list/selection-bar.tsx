import { useState } from 'preact/hooks'
import { plural, text } from '../language.ts'
import type { TextValues } from '../texts/index.ts'
import type { ShownGroup } from '../shared/shared.mjs'
import { Sheet } from '../sheet.tsx'
import { titleOf } from './channel-list.tsx'
import { isOfUser } from './item-menu.ts'
import type { BatchAction, Ticks } from './selection.ts'

/** How much is ticked, as the TV says it. */
export function countOf({ channels, groups }: Ticks): string {
  if (channels.length > 0 && groups.length > 0) return text('selection_both_ticked', plural('selection_channels', channels.length), plural('selection_groups', groups.length))
  if (groups.length > 0) return plural('selection_groups_ticked', groups.length)
  return channels.length > 0 ? plural('selection_channels_ticked', channels.length) : text('selection_none')
}

const names = {
  hide: 'selection_hide',
  toTop: 'site_select_top',
  addToGroup: 'site_select_group',
  move: 'selection_move',
  removeFromGroup: 'selection_remove_from_group',
  addFavourites: 'menu_add_favourite',
  removeFavourites: 'menu_remove_favourite',
} as const satisfies Record<BatchAction, keyof TextValues>
const nearest: ReadonlySet<BatchAction> = new Set(['hide', 'toTop', 'addToGroup'])

type Shown = {
  ticks: Ticks
  actions: BatchAction[]
  /** The group whose channels can be ticked at once, when they are not all. */
  here: ShownGroup | null
  /** What was asked is being written: nothing else is taken meanwhile. */
  isSaving: boolean
  act(action: BatchAction): void
  tickAll(): void
  untickAll(): void
  end(): void
}

/** What stays at the foot of the list while several are ticked. */
export function SelectionBar({ ticks, actions, here, isSaving, act, tickAll, untickAll, end }: Shown) {
  const [isOpen, open] = useState(false)
  const count = countOf(ticks)
  const isAny = ticks.channels.length + ticks.groups.length > 0
  const button = (name: string, press: () => void, look = 'secondary') => (
    <button key={name} type="button" class={look} aria-disabled={isSaving || undefined} onClick={() => !isSaving && press()}>
      {name}
    </button>
  )
  const choose = (does: () => void) => () => {
    open(false)
    does()
  }
  const near = actions.filter((action) => nearest.has(action))
  return (
    <>
      <div class="selection" role="group" aria-label={text('menu_select_many')}>
        <p role="status">{isAny && actions.length === 0 ? `${count}. ${text('selection_no_common_action')}` : count}</p>
        <div>
          {button(text('site_select_more'), () => open(true))}
          {button(text('site_select_end'), end)}
        </div>
        {near.length > 0 && <div>{near.map((action) => button(text(names[action]), () => act(action), 'primary'))}</div>}
      </div>
      {isOpen && (
        <Sheet title={count} close={() => open(false)}>
          <div class="menu">
            {actions
              .filter((action) => !nearest.has(action))
              .map((action) => (
                <button key={action} type="button" onClick={choose(() => act(action))}>
                  {text(names[action])}
                </button>
              ))}
            {here && (
              <button type="button" onClick={choose(tickAll)}>
                {text('site_select_all_in', titleOf(here))}
              </button>
            )}
            {isAny && (
              <button type="button" onClick={choose(untickAll)}>
                {text('selection_untick_all')}
              </button>
            )}
          </div>
        </Sheet>
      )}
    </>
  )
}

/** Which group the channels that are ticked go into: those that miss some of them, or a new one. */
export function GroupSheet({ ticks, groups, choose, make, close }: { ticks: Ticks; groups: ShownGroup[]; choose(group: ShownGroup): void; make(): void; close(): void }) {
  return (
    <Sheet title={countOf(ticks)} close={close}>
      <div class="menu">
        {groups
          .filter((group) => isOfUser(group) && missingIn(group, ticks.channels).length > 0)
          .map((group) => (
            <button key={group.id} type="button" onClick={() => choose(group)}>
              {titleOf(group)}
            </button>
          ))}
        <button type="button" onClick={make}>
          {text('selection_new_group')}
        </button>
      </div>
    </Sheet>
  )
}

/** Those of `channels` that `group` does not have. */
export function missingIn(group: ShownGroup | undefined, channels: string[]): string[] {
  const its = new Set(group?.channels.map(({ id }) => id))
  return channels.filter((id) => !its.has(id))
}
