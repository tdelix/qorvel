import { text } from '../language.ts'
import type { ShownGroup } from '../shared/shared.mjs'
import { Sheet } from '../sheet.tsx'
import { isOfUser } from './item-menu.ts'
import { titleOf } from './names.ts'
import { isWhole, ownGroups, type InGroup } from './selection.ts'

type Shown = {
  /** What is moved, as it is called. */
  title: string
  channels: string[]
  places: InGroup[]
  groups: ShownGroup[]
  /** The group that is open, when it is one of the user. */
  here: ShownGroup | null
  put(end: 'first' | 'last'): void
  /** Null when there is no channel to go beside. */
  pick: ((end: 'before' | 'after') => void) | null
  add(group: ShownGroup): void
  make(): void
  remove(): void
  close(): void
}

/** Where channels go: to an end of their group, or into one of the user. */
export function MoveSheet({ title, channels, places, groups, here, put, pick, add, make, remove, close }: Shown) {
  const alone = places.length === 1 ? places[0]! : null
  const isStuck = places.every(isWhole)
  const where = isStuck ? text('site_move_all') : alone ? titleOf(alone.group) : text('site_move_each')
  const own = ownGroups(groups, channels)
  const isLeaving = here !== null && isOfUser(here) && alone?.group === here
  return (
    <Sheet title={title} close={close}>
      <div class="menu">
        {(['first', 'last'] as const).map((end) => (
          <button key={end} type="button" aria-disabled={isStuck || undefined} onClick={() => !isStuck && put(end)}>
            {text(end === 'first' ? 'site_select_top' : 'site_move_last')}
            <small>{where}</small>
          </button>
        ))}
        {(['before', 'after'] as const).map((end) => (
          <button key={end} type="button" aria-disabled={!pick || undefined} onClick={() => pick?.(end)}>
            {text(end === 'before' ? 'site_move_before' : 'site_move_after')}
            {!alone && <small>{text('site_move_one_group')}</small>}
          </button>
        ))}
        {isLeaving && (
          <button type="button" onClick={remove}>
            {text('selection_remove_from_group')}
          </button>
        )}
      </div>
      <h3>{text('site_move_own')}</h3>
      <div class="menu">
        {own.map((group) => (
          <button key={group.id} type="button" onClick={() => add(group)}>
            {titleOf(group)}
          </button>
        ))}
        <button type="button" onClick={make}>
          {text('selection_new_group')}
        </button>
      </div>
      <p class="hint">{text('site_move_stays')}</p>
    </Sheet>
  )
}
