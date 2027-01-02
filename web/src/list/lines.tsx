import { useLayoutEffect, useMemo, useRef, useState } from 'preact/hooks'
import { IconDrawing, StarMark } from '../icons.tsx'
import { language, moment, plural, text } from '../language.ts'
import { kindOf, titleOf as titleOfItem } from '../hidden/hidden-lines.ts'
import type { HiddenLine, ShownChannel, Source } from '../shared/shared.mjs'
import { EyeButton } from './group-rows.tsx'
import { countryTitle, initials, themeTitle } from './names.ts'
import { qualitiesTold } from './qualities.ts'
import type { Off } from './whole.ts'

// The height the styles give, in `rem` as all that follows, for it to grow with the text: the place of a line is known without drawing those before it.
const rowHeight = 3.75
/** What is drawn above and below the screen, for a fast scroll not to show an empty page. */
const margin = 37.5
/** The lines are looked at again every so many, no more. */
const step = 18.75

/** A channel as it shows; `isElsewhere` when what is around it does not tell where it is. */
export type Line = {
  channel: ShownChannel
  isElsewhere: boolean
  /** When it does not show, why: `names` of what takes it away with others. */
  off?: Off & { names: string[] }
  /** When it was hidden, where that is told. */
  at?: number | null
}
/** Something else that was hidden, `count` channels with it. */
export type ItemLine = { item: HiddenLine; at: number | null; count: number }
export type AnyLine = Line | ItemLine
export const idOf = (line: AnyLine): string => ('item' in line ? line.item.id : line.channel.id)

/** What a line is drawn with, each being always the same for no line to be drawn again. */
export type LinesDo = { open(line: Line): void; /** With Shift, all that is between comes with it. */ tick(line: Line, isWithShift: boolean): void; eye(line: AnyLine): void }

const remHere = () => parseFloat(getComputedStyle(document.documentElement).fontSize)
const listHere = () => document.querySelector<HTMLElement>('.lines')
const lineAt = (at: number) => listHere()?.querySelector<HTMLElement>(`li[aria-posinset="${at + 1}"]`)

/** Out from under what stays at the top and at the foot, which a browser does not reckon with when it gives the focus. */
export const showWhole = (its: Element): void => its.closest('li')?.scrollIntoView({ block: 'nearest' })

/** For a keyboard alone: what is touched stays under the finger. */
export function showFocus({ target }: FocusEvent): void {
  if (target instanceof HTMLElement && target.matches(':focus-visible')) showWhole(target)
}

/**
 * Has the focus go on from `part` of the line at this place, or of the last one when there are fewer. What is out of sight is only brought back when `isToShow`, and the line is
 * marked for a moment when it `isFound`. False when there is no line.
 */
export function goToLine(at: number, part: string, isToShow = false, isFound = false): boolean {
  const list = listHere()
  const count = Number(list?.dataset['count'] ?? 0)
  if (!list || count === 0) return false
  const its = Math.min(at, count - 1)
  const focus = (line: HTMLElement) => {
    const next = line.querySelector<HTMLElement>(part) ?? line.querySelector<HTMLElement>('input, button')
    next?.focus({ preventScroll: true })
    if (isToShow) showWhole(line)
    if (isFound) line.classList.add('at')
  }
  const drawn = lineAt(its)
  if (drawn) {
    focus(drawn)
    return true
  }
  const main = list.closest('main')!
  main.scrollTop += list.getBoundingClientRect().top - main.getBoundingClientRect().top + its * rowHeight * remHere() - main.clientHeight / 2
  // It is drawn once the list knows where it is scrolled to.
  let left = 10
  const wait = () => {
    const line = lineAt(its)
    if (line) focus(line)
    else if (--left > 0) requestAnimationFrame(wait)
  }
  requestAnimationFrame(wait)
  return true
}

type Shown = LinesDo & {
  label: string
  lines: AnyLine[]
  ticked: ReadonlySet<string>
  favourites: ReadonlySet<string>
  showsNumbers: boolean
  /** What the marks of the qualities are read in. */
  delivered: Source[]
  /** With the room for it, what a channel is about is told of each. */
  isWide: boolean
  /** Whether what does not show may be shown again. */
  isFree: boolean
  /** Those that are looking for their place: a line is then a place, and nothing else. */
  moved?: ReadonlySet<string>
}

/** Channels one under the other, those near the screen alone being in the page. */
export function Lines({ label, lines, ticked, favourites, showsNumbers, delivered, isWide, isFree, moved, ...does }: Shown) {
  const area = useRef<HTMLUListElement>(null)
  const [view, setView] = useState({ from: 0, to: 0 })
  useLayoutEffect(() => {
    const main = area.current?.closest('main')
    if (!main) return
    const look = () => {
      const rem = remHere()
      const above = (main.getBoundingClientRect().top - area.current!.getBoundingClientRect().top) / rem
      const from = Math.floor((above - margin) / step) * step
      const to = Math.ceil((above + main.clientHeight / rem + margin) / step) * step
      setView((before) => (before.from === from && before.to === to ? before : { from, to }))
    }
    look()
    main.addEventListener('scroll', look, { passive: true })
    const resized = new ResizeObserver(look)
    resized.observe(main)
    // Its height follows the size of the texts.
    resized.observe(area.current!)
    return () => {
      main.removeEventListener('scroll', look)
      resized.disconnect()
    }
  }, [])
  const placeOf = (edge: number) => Math.min(lines.length, Math.max(0, Math.floor(edge / rowHeight)))
  const [first, last] = [placeOf(view.from), placeOf(view.to + rowHeight)]
  return (
    <ul
      ref={area}
      class="lines"
      role="list"
      aria-label={label}
      data-count={lines.length}
      style={{ height: `${lines.length * rowHeight}rem`, paddingTop: `${first * rowHeight}rem` }}
      onFocusIn={showFocus}
      onMouseDown={(event) => {
        // It would have the names between selected as a text.
        if (event.shiftKey) event.preventDefault()
      }}
    >
      {lines.slice(first, last).map((line, index) => 'item' in line ? <HiddenItem key={line.item.id} line={line} place={first + index + 1} of={lines.length} isFree={isFree} eye={does.eye} /> : (
        <ChannelLine
          key={line.channel.id}
          line={line}
          place={first + index + 1}
          of={lines.length}
          isTicked={ticked.has(line.channel.id)}
          isPicking={ticked.size > 0}
          isFavourite={favourites.has(line.channel.id)}
          showsNumbers={showsNumbers}
          delivered={delivered}
          isWide={isWide}
          isFree={isFree}
          isPlace={moved && !moved.has(line.channel.id)}
          {...does}
        />
      ))}
    </ul>
  )
}

type LineShown = LinesDo & { line: Line; place: number; of: number; isTicked: boolean; isPicking: boolean; isFavourite: boolean; showsNumbers: boolean; delivered: Source[]; isWide: boolean; isFree: boolean; isPlace: boolean | undefined }

/** A line that is as it was is not drawn anew: a list that goes by has all of those near the screen looked at again, for the few that come. */
function ChannelLine({ line, place, of, isTicked, isPicking, isFavourite, showsNumbers, delivered, isWide, isFree, isPlace, open, tick, eye }: LineShown) {
  const { channel, isElsewhere, off, at } = line
  const isWithShift = useRef(false)
  return useMemo(() => {
    const { name, number } = channel
    const [box, title] = [`line-${place}`, `line-${place}-name`]
    const about = aboutOf(line, isWide, delivered)
    const its = (
      <>
        <i aria-hidden="true">{initials(name)}</i>
        <span>
          <b id={title}>
            {showsNumbers ? `${number} · ${name}` : name}
            {isFavourite && <StarMark label={text('list_favourites')} />}
          </b>
          {about && <small>{about}</small>}
        </span>
      </>
    )
    if (isPlace !== undefined) {
      return (
        <li class="row" aria-setsize={of} aria-posinset={place} data-ticked={!isPlace || undefined}>
          <button type="button" class="open" aria-disabled={!isPlace || undefined} onClick={() => isPlace && open(line)}>
            {its}
          </button>
        </li>
      )
    }
    const canTick = !off || isFree
    return (
      <li class="row" aria-setsize={of} aria-posinset={place} data-ticked={isTicked || undefined} data-off={off !== undefined || undefined}>
        {canTick ? (
          <input id={box} type="checkbox" checked={isTicked} aria-label={text('site_list_tick', name)} onClick={({ shiftKey }) => void (isWithShift.current = shiftKey)} onChange={() => tick(line, isWithShift.current)} />
        ) : (
          <span class="no-box" />
        )}
        {/* Once some are ticked, all of the line ticks it. */}
        {isPicking && canTick ? (
          <label class="open" for={box}>
            {its}
          </label>
        ) : (
          <button type="button" class="open" aria-haspopup="dialog" onClick={() => open(line)}>
            {its}
          </button>
        )}
        {(!off || isFree) && <EyeButton isOff={off !== undefined} label={text(off ? 'site_show_again' : 'menu_hide_channel', name)} act={() => eye(line)} />}
      </li>
    )
  }, [channel, isElsewhere, place, of, isTicked, isPicking, isFavourite, showsNumbers, delivered, isWide, isFree, isPlace, open, tick, eye, off, at, language.value])
}

function HiddenItem({ line, place, of, isFree, eye }: { line: ItemLine; place: number; of: number; isFree: boolean; eye(line: AnyLine): void }) {
  const { item, at, count } = line
  const title = titleOfItem(item)
  return (
    <li class="row" aria-setsize={of} aria-posinset={place} data-off>
      <span class="no-box" />
      <div class="open">
        <i aria-hidden="true">
          <IconDrawing name="hidden" />
        </i>
        <span>
          <b>{title}</b>
          <small>{[item.gone ? text('playlist_missing') : kindOf(item), count > 0 && plural('list_group_channels', count), whenOf(at)].filter(Boolean).join(' · ')}</small>
        </span>
      </div>
      {isFree && <EyeButton isOff label={text('site_show_again', title)} act={() => eye(line)} />}
    </li>
  )
}

const whenOf = (at: number | null | undefined) => (at == null ? null : moment(new Date(at), new Date()))

function aboutOf({ channel, isElsewhere, off, at }: Line, isWide: boolean, delivered: Source[]): string {
  const { country = null, theme = null } = channel
  return [
    off && (off.names.length > 0 ? text(at === undefined ? 'site_hidden_with' : 'site_hidden_among', off.names.join(', ')) : at === undefined && text('site_hidden_line')),
    // What takes it away tells some of it already.
    ...[isElsewhere && countryTitle(country), (isElsewhere || isWide) && themeTitle(theme)].filter((its) => its && !off?.names.some((name) => name.includes(its))),
    qualitiesTold(channel, delivered),
    whenOf(at),
  ]
    .filter(Boolean)
    .join(' · ')
}
