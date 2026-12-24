import { useLayoutEffect, useRef } from 'preact/hooks'
import { Down, Up } from '../icons.tsx'
import { text } from '../language.ts'
import { titleOf } from './channel-list.tsx'
import { movedBy, placeOf, type Moving } from './move.ts'

/** What stays at the top while something is moved. Nothing is written before the last button but one. */
export function MoveBar({ moving, isSaving, move, save, cancel }: { moving: Moving; isSaving: boolean; move(to: Moving): void; save(): void; cancel(): void }) {
  const [up, down] = [useRef<HTMLButtonElement>(null), useRef<HTMLButtonElement>(null)]
  const { place, of } = placeOf(moving)
  useLayoutEffect(() => {
    ;(place === of ? up : down).current!.focus({ preventScroll: true })
  }, [])
  const group = moving.groups.find(({ id }) => id === moving.group)!
  const name = moving.channel === null ? titleOf(group) : (group.channels.find(({ id }) => id === moving.channel)?.name ?? '')
  // Not `disabled`, which would take the focus from it: at the end of the list, it does nothing.
  const arrow = (by: -1 | 1, isAtEnd: boolean) => (
    <button
      ref={by < 0 ? up : down}
      type="button"
      class="secondary"
      aria-label={text(by < 0 ? 'site_move_up' : 'site_move_down')}
      aria-describedby="moving-at"
      aria-disabled={isAtEnd || isSaving || undefined}
      onClick={() => !isSaving && move(movedBy(moving, by))}
    >
      {by < 0 ? <Up /> : <Down />}
    </button>
  )
  return (
    <div class="move" role="group" aria-label={text('menu_move')} onKeyDown={({ key }) => key === 'Escape' && !isSaving && cancel()}>
      <p id="moving-at" role="status">
        {text('list_moving_at', name, place, of)}
      </p>
      <div>
        {arrow(-1, place === 1)}
        {arrow(1, place === of)}
        <button type="button" class="primary" aria-disabled={isSaving || undefined} onClick={() => !isSaving && save()}>
          {text('site_move_save')}
        </button>
        <button type="button" class="secondary" aria-disabled={isSaving || undefined} onClick={() => !isSaving && cancel()}>
          {text('ask_cancel')}
        </button>
      </div>
    </div>
  )
}
