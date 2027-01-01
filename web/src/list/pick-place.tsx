import { useLayoutEffect, useMemo, useRef, useState } from 'preact/hooks'
import { plural, text } from '../language.ts'
import type { ShownChannel, ShownGroup, Source } from '../shared/shared.mjs'
import { Foot, Top } from './edges.tsx'
import { Find } from './find.tsx'
import { goToLine, Lines, type Line } from './lines.tsx'
import { titleOf } from './names.ts'
import { useSought } from './sought.ts'

const nothing = () => {}
const noneOf: ReadonlySet<string> = new Set()

type Shown = { title: string; channels: string[]; group: ShownGroup; end: 'before' | 'after'; favourites: ReadonlySet<string>; showsNumbers: boolean; delivered: Source[]; isWide: boolean; put(at: ShownChannel): void; cancel(): void }

/** The channels of `group` as the TV has them, one of which is to be touched for `channels`, called `title`, to go beside it. */
export function PickPlace({ title, channels, group, end, favourites, showsNumbers, delivered, isWide, put, cancel }: Shown) {
  const field = useRef<HTMLInputElement>(null)
  const [typed, type] = useState('')
  const lookedIn = useMemo(() => [group], [group])
  const sought = useSought(typed, lookedIn)
  const shown = sought ?? group.channels
  const lines = useMemo((): Line[] => shown.map((channel) => ({ channel, isElsewhere: false })), [shown])
  const moved = useMemo(() => new Set(channels), [channels])
  useLayoutEffect(() => void goToLine(Math.max(0, group.channels.findIndex(({ id }) => moved.has(id))), '.open', true), [])
  useLayoutEffect(() => {
    const leave = ({ key }: KeyboardEvent) => key === 'Escape' && cancel()
    addEventListener('keydown', leave)
    return () => removeEventListener('keydown', leave)
  }, [cancel])
  const now = useRef(put)
  now.current = put
  const open = useMemo(() => ({ channel }: Line) => now.current(channel), [])
  return (
    <>
      <Top>
        <Find field={field} label={text('site_list_find_in', titleOf(group))} typed={typed} type={type} close={null} />
      </Top>
      <h2 class="heard">{titleOf(group)}</h2>
      {sought && (
        <p class="hint" role="status">
          {sought.length > 0 ? plural('site_search_found', sought.length) : text('search_none')}
        </p>
      )}
      <Lines key={sought ? 'sought' : 'all'} label={titleOf(group)} lines={lines} ticked={noneOf} favourites={favourites} showsNumbers={showsNumbers} delivered={delivered} isWide={isWide} isFree={false} moved={moved} open={open} tick={nothing} eye={nothing} />
      <Foot>
        <Asking ask={text(end === 'before' ? 'site_place_before' : 'site_place_after', title)} giveUp={cancel} />
      </Foot>
    </>
  )
}

/** What the list is asked for at its foot, and the way out of it. */
export const Asking = ({ ask, giveUp }: { ask: string; giveUp(): void }) => (
  <div class="pick" role="group">
    <p role="status">{ask}</p>
    <button type="button" onClick={giveUp}>
      {text('site_give_up')}
    </button>
  </div>
)
