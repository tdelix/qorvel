import { useLayoutEffect, useMemo, useRef, useState } from 'preact/hooks'
import { Grip, More } from '../icons.tsx'
import { language, text } from '../language.ts'
import type { ShownChannel, ShownGroup } from '../shared/shared.mjs'
import { useDrags, type Drags } from './drag.ts'
import type { MenuOf } from './item-menu.ts'
import type { Moving } from './move.ts'
import { soughtHere, tellShown } from '../navigation.ts'
import { initials, titleOf } from './names.ts'

// The heights the styles give, in `rem` as all that follows, for them to grow with the text: the place of a line is known without drawing those before it.
const rowHeight = 3.75
const headingHeight = 3
/** What is drawn above and below the screen, for a fast scroll not to show an empty page. */
const margin = 37.5
/** The lines are looked at again every so many, no more. */
const step = 18.75

type Section = { group: ShownGroup; title: string; top: number }

/** What `goTo` finds the heading of a group by. */
const headingOf = (index: number) => `group-${index}`

/** Brings the group of this place in the list under what stays at the top, and has whoever reads the page aloud go on from there. */
function goTo(index: number): void {
  const heading = document.getElementById(headingOf(index))
  heading?.scrollIntoView()
  heading?.focus({ preventScroll: true })
}

/**
 * Has the focus go on from the menu of a line of a group, or from the heading of that group when it has none; from the last group, past the end. What is out of sight is only
 * brought back when `isToShow`, and the line is marked for a moment when it `isFound`.
 */
export function goOnFrom(group: number, line: number | null, isToShow = false, isFound = false): void {
  const headings = document.querySelectorAll<HTMLElement>('.channels h2')
  const heading = headings[Math.min(group, headings.length - 1)]
  if (!heading) return
  const section = heading.closest('section')!
  const focus = (its: Element | null | undefined) => {
    const next = its?.querySelector<HTMLElement>('.more') ?? heading
    next.focus({ preventScroll: true })
    if (isToShow) showWhole(next)
    if (isFound && its) its.classList.add('at')
  }
  const lineAt = (at: number) => section.querySelector(`li[aria-posinset="${at + 1}"]`)
  // It was the last one: the one before it.
  const its = line === null ? null : (lineAt(line) ?? lineAt(line - 1))
  focus(its ?? section.querySelector('.heading'))
  if (its || line === null || !isToShow) return
  const main = heading.closest('main')!
  const rem = parseFloat(getComputedStyle(document.documentElement).fontSize)
  main.scrollTop += heading.getBoundingClientRect().top - main.getBoundingClientRect().top + (headingHeight + line * rowHeight) * rem - main.clientHeight / 2
  // It is drawn once the list knows where it is scrolled to.
  let left = 10
  const wait = () => {
    const drawn = lineAt(line)
    if (drawn && document.activeElement?.closest('section') === section) focus(drawn)
    else if (!drawn && --left > 0) requestAnimationFrame(wait)
  }
  requestAnimationFrame(wait)
}

/** Brings what the search opens the list at in sight, once it is there. */
export function showSought(groups: ShownGroup[]): void {
  const sought = soughtHere()
  if (!sought || !('group' in sought)) return
  const at = groups.findIndex(({ id }) => id === sought.group)
  const line = groups[at]?.channels.findIndex(({ id }) => id === sought.channel) ?? -1
  if (at < 0 || (sought.channel !== null && line < 0)) return
  tellShown()
  if (sought.channel === null) goTo(at)
  else goOnFrom(at, line, true, true)
}

/** Out from under what stays at the top and at the foot, which a browser does not reckon with when it gives the focus. */
const showWhole = (its: Element): void => its.closest('li, .heading')?.scrollIntoView({ block: 'nearest' })

/** Opens the menu of a channel or of a group: always the same function, for no line to be drawn again. */
type Open = ((of: MenuOf) => void) | null

/** `label` is what the whole of it is called, `empty` what a group says that has no channel. */
type ListShown = { label?: string; empty?: string; groups: ShownGroup[]; showsNumbers: boolean; open: Open; drags?: Drags | null; moved?: Moving | null }

/**
 * The list as the TV has it. Every heading is in the page, for whoever goes from one to the next; the lines are those near the screen alone. Without `open`, nothing in it has a
 * menu; without `drags`, nothing in it follows a finger. The channels of the groups are away while it is groups that are `moved`.
 */
export function ChannelList({ label = text('nav_list'), empty = text('list_group_empty'), groups: given, showsNumbers, open, drags = null, moved = null }: ListShown) {
  const area = useRef<HTMLDivElement>(null)
  const [view, setView] = useState({ from: 0, to: 0 })
  const isFolded = moved?.group === null
  const { held, start } = useDrags(area, given, drags, linesOf)
  const groups = held?.groups ?? given
  const drawn = useRef<{ sections: Section[]; language: string }>({ sections: [], language: '' })
  const { sections, height } = useMemo(() => {
    const placedNow = placed(groups, isFolded, drawn.current.language === language.value ? drawn.current.sections : [])
    drawn.current = { sections: placedNow.sections, language: language.value }
    return placedNow
  }, [groups, isFolded, language.value])

  useLayoutEffect(() => {
    const main = area.current?.closest('main')
    if (!main) return
    const look = () => {
      const rem = parseFloat(getComputedStyle(document.documentElement).fontSize)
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

  useLayoutEffect(() => {
    const main = area.current?.closest('main')
    const section = sections.find(({ group: { id } }) => (moved?.group == null ? moved?.items.has(id) : id === moved.group))
    if (!main || !moved || !section) return
    // The first one, when there are several.
    const line = moved.group === null ? -1 : section.group.channels.findIndex(({ id }) => moved.items.has(id))
    const rem = parseFloat(getComputedStyle(document.documentElement).fontSize)
    // Counted, not looked for: whoever scrolled away left it out of the page. What is next to it is seen too.
    const top = area.current!.getBoundingClientRect().top + (section.top + (line < 0 ? 0 : headingHeight + line * rowHeight)) * rem
    const size = (line < 0 ? headingHeight : rowHeight) * rem
    const { top: start, bottom: end } = main.getBoundingClientRect()
    const first = start + (parseFloat(main.style.scrollPaddingTop) || 0) + size
    if (top < first) main.scrollTop -= first - top
    else if (top + 2 * size > end) main.scrollTop += Math.min(top + 2 * size - end, top - first)
  }, [sections, moved?.group, moved?.items])

  const now = held ?? moved
  return (
    // When no line can have the focus, a keyboard could not scroll them without it.
    <div ref={area} class="channels" role="region" aria-label={label} tabIndex={open ? undefined : 0} style={{ height: `${height}rem` }} onPointerDown={start}>
      {sections.map((section, index) => {
        const { id } = section.group
        const inside = isFolded ? 0 : section.group.channels.length
        const at = (edge: number) => Math.min(inside, Math.max(0, Math.floor((edge - section.top - headingHeight) / rowHeight)))
        return (
          <Group
            key={id}
            section={section}
            name={headingOf(index)}
            first={at(view.from)}
            last={at(view.to + rowHeight)}
            empty={empty}
            showsNumbers={showsNumbers}
            open={open}
            hasHandles={drags !== null && inside > 1}
            isFolded={isFolded}
            moved={now && (now.group ?? id) === id ? now.items : null}
          />
        )
      })}
    </div>
  )
}

/** A group that is as it was, where it was, keeps its section: it is not drawn again. */
function placed(groups: ShownGroup[], isFolded: boolean, before: Section[]): { sections: Section[]; height: number } {
  let top = 0
  const sections = groups.map((group, index) => {
    const same = before[index]
    const section = same?.group === group && same.top === top ? same : { group, title: titleOf(group), top }
    top += headingHeight + (isFolded ? 0 : Math.max(1, group.channels.length) * rowHeight)
    return section
  })
  return { sections, height: top }
}

/** Where the lines of the group at this place are in the list, in pixels. */
function linesOf(groups: ShownGroup[], group: number): { start: number; height: number } {
  const rem = parseFloat(getComputedStyle(document.documentElement).fontSize)
  return { start: (placed(groups.slice(0, group), false, []).height + headingHeight) * rem, height: rowHeight * rem }
}

type GroupShown = { section: Section; name: string; first: number; last: number; empty: string; showsNumbers: boolean; open: Open; hasHandles: boolean; isFolded: boolean; moved: ReadonlySet<string> | null }

/** A group far from the screen is given the same lines, none, again and again: nothing of it is drawn anew. */
function Group({ section, name, first, last, empty, showsNumbers, open, hasHandles, isFolded, moved }: GroupShown) {
  const now = useRef(section.group)
  now.current = section.group
  return useMemo(() => {
    const { group, title, top } = section
    return (
      <section style={{ top: `${top}rem` }}>
        <div class="heading" aria-current={moved?.has(group.id) || undefined}>
          <h2 id={name} tabIndex={-1}>
            {title}
          </h2>
          {open && <MenuButton name={title} open={() => open({ group })} />}
        </div>
        {isFolded ? null : group.channels.length === 0 ? (
          <p class="hint">{empty}</p>
        ) : (
          last > first && (
            <ul role="list" style={{ paddingTop: `${first * rowHeight}rem` }}>
              {group.channels.slice(first, last).map((channel, index) => (
                <Line
                  key={channel.id}
                  channel={channel}
                  place={first + index + 1}
                  of={group.channels.length}
                  showsNumbers={showsNumbers}
                  group={now}
                  open={open}
                  hasHandle={hasHandles}
                  isMoved={moved?.has(channel.id) ?? false}
                />
              ))}
            </ul>
          )
        )}
      </section>
    )
  }, [section, name, first, last, empty, showsNumbers, open, hasHandles, isFolded, moved])
}

/** `group` is the one it is in, as it is when something is done of it. */
type LineShown = { channel: ShownChannel; group: { current: ShownGroup }; place: number; of: number; showsNumbers: boolean; open: Open; hasHandle: boolean; isMoved: boolean }

/** A line that is as it was is not drawn anew: a list that goes by has all of those near the screen looked at again, for the few that come. */
function Line({ channel, group, place, of, showsNumbers, open, hasHandle, isMoved }: LineShown) {
  return useMemo(() => {
    const { name, number, qualities } = channel
    const quality = channel.quality ?? channel.mark
    const its = (
      <span>
        <b>{showsNumbers ? `${number} · ${name}` : name}</b>
        {quality && <small>{qualities.length > 1 ? text('channel_quality_and_count', quality, `${qualities.length}`) : quality}</small>}
      </span>
    )
    return (
      <li class="row" aria-setsize={of} aria-posinset={place} aria-current={isMoved || undefined}>
        <i aria-hidden="true">{initials(name)}</i>
        {its}
        {/* For a finger or a mouse alone: the menu has the same for whoever cannot drag. */}
        {hasHandle && (
          <div class="handle" aria-hidden="true">
            <Grip />
          </div>
        )}
        {open && <MenuButton name={name} open={() => open({ group: group.current, channel })} />}
      </li>
    )
  }, [channel, group, place, of, showsNumbers, open, hasHandle, isMoved, language.value])
}

const MenuButton = ({ name, open }: { name: string; open(): void }) => (
  <button type="button" class="more" aria-label={text('menu_open_of', name)} aria-haspopup="dialog" onClick={open}>
    <More />
  </button>
)
