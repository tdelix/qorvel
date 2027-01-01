import { useLayoutEffect, useRef } from 'preact/hooks'
import { Chevron, Eye, IconDrawing } from '../icons.tsx'
import { number, text } from '../language.ts'
import { groupAddress, openGroup } from '../navigation.ts'
import type { ShownChannel, ShownGroup } from '../shared/shared.mjs'
import { showFocus, showWhole } from './lines.tsx'
import { hideOf } from './item-sheet.tsx'
import { isMade } from './item-menu.ts'
import { titleOf } from './names.ts'

export type Tri = 'none' | 'some' | 'all'
export function triOf(channels: { id: string }[], ticked: ReadonlySet<string>): Tri {
  if (ticked.size === 0 || channels.length === 0) return 'none'
  const count = channels.reduce((sum, { id }) => (ticked.has(id) ? sum + 1 : sum), 0)
  return count === 0 ? 'none' : count === channels.length ? 'all' : 'some'
}

/** A box that says as well that only some are ticked. */
export function TriBox({ tri, label, tick }: { tri: Tri; label?: string; tick(): void }) {
  const box = useRef<HTMLInputElement>(null)
  // No attribute tells it.
  useLayoutEffect(() => void (box.current!.indeterminate = tri === 'some'), [tri])
  return <input ref={box} type="checkbox" checked={tri === 'all'} aria-label={label} onChange={tick} />
}

const rowAt = (at: number) => {
  const rows = document.querySelectorAll<HTMLElement>('.groups > li')
  return rows[Math.min(at, rows.length - 1)]
}
/** Has the focus go on from the group at this place, or from the last one when there are fewer. False when there is none. */
export function goToGroup(at: number, part: string, isToShow = false): boolean {
  const row = rowAt(at)
  const next = row?.querySelector<HTMLElement>(part) ?? row?.querySelector<HTMLElement>('a')
  next?.focus({ preventScroll: true })
  if (row && isToShow) showWhole(row)
  return row !== undefined
}

/** Whether something shows, and the way to change it. */
export const EyeButton = ({ isOff, label, act }: { isOff: boolean; label: string; act(): void }) => (
  <button type="button" class="eye" data-off={isOff || undefined} aria-label={label} title={label} onClick={act}>
    {isOff ? <IconDrawing name="hidden" /> : <Eye />}
  </button>
)

type Shown = { groups: ShownGroup[]; here: string | null; ticked: ReadonlySet<string>; tickAll(channels: ShownChannel[], group: ShownGroup): void; leave(group: string): void; /** Whether nothing of it shows. */ isOff(group: ShownGroup): boolean; /** Null when any can. */ canTick: ((channel: ShownChannel, group: ShownGroup) => boolean) | null; eye(group: ShownGroup, isOff: boolean): void; /** Whether what does not show may be shown again. */ isFree: boolean }

/** Every group, each a way to its channels. `leave` is told before one is opened. */
export const GroupRows = ({ groups, here, ticked, tickAll, leave, isOff: isOffNow, canTick, eye, isFree }: Shown) => (
  <ul class="groups" role="list" onFocusIn={showFocus}>
    {groups.map((group) => {
      const title = titleOf(group)
      const tickable = canTick ? group.channels.filter((channel) => canTick(channel, group)) : group.channels
      const isOff = group.channels.length > 0 && isOffNow(group)
      return (
        <li key={group.id} class="row" aria-current={group.id === here || undefined}>
          {tickable.length > 0 ? <TriBox tri={triOf(tickable, ticked)} label={text('site_list_tick_group', title)} tick={() => tickAll(tickable, group)} /> : <span class="no-box" />}
          <a
            class="open"
            href={groupAddress(group.id)}
            aria-current={group.id === here ? 'true' : undefined}
            onClick={(event) => {
              event.preventDefault()
              leave(group.id)
              openGroup(group.id)
            }}
          >
            <b>{title}</b>
            <small>{number(group.channels.length)}</small>
            <Chevron />
          </a>
          {isMade(group) && (isFree || !isOff) ? <EyeButton isOff={isOff} label={isOff ? text('site_show_again', title) : hideOf(group.id, group)} act={() => eye(group, isOff)} /> : <span class="no-eye" />}
        </li>
      )
    })}
  </ul>
)
