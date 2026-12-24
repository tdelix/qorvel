import type { RefObject } from 'preact'
import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import type { ShownGroup } from '../shared/shared.mjs'
import type { MenuOf } from './item-menu.ts'
import { movedTo, neighboursOf, placeOf, type Moving } from './move.ts'

/** What a finger does to a line, or to a heading. Each has its equal in the menu of what is touched. */
export type Drags = {
  /** Puts a channel between those two, and is done once the list that is drawn has it. */
  drop(of: MenuOf, between: { after: string | null; before: string | null }, to: ShownGroup[]): Promise<void>
  hide(of: MenuOf): void
  canHide(of: MenuOf): boolean
}

/** Where the lines of a group are, in pixels: how far the first one is from the top of the list, and how high each of them is. */
type Lines = { start: number; height: number }

/** A finger that moves less did not mean to. */
const slack = 8
/** How far a line goes to the left to be hidden. */
const away = 90
/** The list goes by on its own near its edges, in lines, the faster the nearer: at most so many pixels a second. */
const zone = 1.5
const fastest = 1_800

/** The list with what is being dragged where it is now, as it was when that began. It stays so until what was dropped is kept. */
export function useDrags(area: RefObject<HTMLDivElement | null>, groups: ShownGroup[], drags: Drags | null, linesOf: (groups: ShownGroup[], group: number) => Lines) {
  const [held, hold] = useState<Moving | null>(null)
  const isBusy = useRef(false)
  const lift = useRef(() => {})
  const leave = useRef(() => {})
  /** Once the list is drawn as it is again. */
  const settle = useRef(() => {})
  useLayoutEffect(() => {
    // The line was put elsewhere: it is still under the finger.
    if (held) return lift.current()
    settle.current()
    settle.current = () => {}
  }, [held])
  useEffect(
    () => () => {
      leave.current()
      settle.current()
    },
    [],
  )

  const drag = (event: PointerEvent, of: MenuOf & { group: ShownGroup }, line: HTMLElement) => {
    const list = area.current!
    const main = list.closest('main')!
    const from: Moving = { groups, group: of.group.id, channel: of.channel!.id }
    const first = placeOf(from).place - 1
    const last = of.group.channels.length - 1
    const { start, height } = linesOf(groups, groups.indexOf(of.group))
    const grip = event.clientY - line.getBoundingClientRect().top
    const scrolled = main.scrollTop
    let [x, y, to, now] = [event.clientX, event.clientY, from, performance.now()]
    let hasMoved = false
    let frame = 0
    /** Where its top is to be drawn: null when the finger is out of the list, for it to go back to its place. */
    let top: number | null = null
    isBusy.current = true
    // The browser would scroll back each time a line takes the place of the one it holds the page by.
    main.style.setProperty('overflow-anchor', 'none')
    let isGivenUp = false
    settle.current = () => {
      if (isGivenUp) main.scrollTop = scrolled
      main.style.removeProperty('overflow-anchor')
    }

    lift.current = () => {
      const its = list.querySelector<HTMLElement>('li[aria-current]')
      if (its) its.style.transform = top === null ? '' : `translateY(${top - (Number(its.ariaPosInSet) - 1) * height}px)`
    }
    const follow = (time: number) => {
      const passed = Math.min(50, Math.max(0, time - now)) / 1000
      now = time
      const { left, right, top: above, bottom: end } = main.getBoundingClientRect()
      const isInside = x >= left && x <= right && y >= above && y <= end
      const head = above + (parseFloat(main.style.scrollPaddingTop) || 0)
      let lines = list.getBoundingClientRect().top + start
      if (isInside && hasMoved) {
        const near = (distance: number) => Math.min(1, Math.max(0, 1 - distance / (zone * height)))
        const [up, down] = [lines < head ? near(y - head) : 0, lines + (last + 1) * height > end ? near(end - y) : 0]
        if (up + down > 0) {
          main.scrollTop += (down ** 2 - up ** 2) * fastest * passed
          lines = list.getBoundingClientRect().top + start
        }
      }
      top = isInside ? Math.min(last * height, Math.max(0, y - grip - lines)) : null
      const place = top === null ? first : Math.round(top / height)
      if (place !== placeOf(to).place - 1) {
        to = place === first ? from : movedTo(from, place)
        hold(to)
      }
      lift.current()
    }
    const again = (time: number) => {
      follow(time)
      frame = requestAnimationFrame(again)
    }
    const end = () => {
      leave.current = () => {}
      cancelAnimationFrame(frame)
      listening.abort()
      top = null
      lift.current()
      lift.current = () => {}
    }
    const giveUp = () => {
      end()
      isBusy.current = false
      isGivenUp = true
      hold(null)
    }
    const listening = new AbortController()
    const { signal } = listening
    const isIts = ({ pointerId }: PointerEvent) => pointerId === event.pointerId
    // The line may leave the page while it is held, the list does not.
    list.setPointerCapture(event.pointerId)
    list.addEventListener(
      'pointermove',
      (moved) => {
        if (!isIts(moved)) return
        ;[x, y] = [moved.clientX, moved.clientY]
        hasMoved ||= Math.abs(y - event.clientY) > slack
      },
      { signal },
    )
    list.addEventListener(
      'pointerup',
      (up) => {
        if (!isIts(up)) return
        ;[x, y] = [up.clientX, up.clientY]
        follow(now)
        if (to === from) return giveUp()
        end()
        void drags!.drop(of, neighboursOf(to), to.groups).finally(() => {
          isBusy.current = false
          hold(null)
        })
      },
      { signal },
    )
    // The browser took it, for a gesture of its own: nobody let go of the line.
    list.addEventListener('pointercancel', (gone) => isIts(gone) && giveUp(), { signal })
    window.addEventListener(
      'keydown',
      (pressed) => {
        if (pressed.key !== 'Escape') return
        pressed.preventDefault()
        giveUp()
      },
      { signal, capture: true },
    )
    leave.current = end
    hold(from)
    frame = requestAnimationFrame(again)
  }

  const swipe = (event: PointerEvent, of: MenuOf, line: HTMLElement) => {
    const listening = new AbortController()
    const { signal } = listening
    let far = 0
    isBusy.current = true
    const end = () => {
      leave.current = () => {}
      listening.abort()
      isBusy.current = false
      line.style.transform = ''
      delete line.dataset.leaves
    }
    window.addEventListener(
      'pointermove',
      ({ pointerId, clientX }) => {
        if (pointerId !== event.pointerId) return
        far = Math.min(0, clientX - event.clientX)
        line.style.transform = far < -slack ? `translateX(${far}px)` : ''
        if (far < -away) line.dataset.leaves = ''
        else delete line.dataset.leaves
      },
      { signal },
    )
    window.addEventListener(
      'pointerup',
      ({ pointerId }) => {
        if (pointerId !== event.pointerId) return
        end()
        if (far < -away) drags!.hide(of)
      },
      { signal },
    )
    window.addEventListener('pointercancel', ({ pointerId }) => pointerId === event.pointerId && end(), { signal })
    leave.current = end
  }

  const start = (event: PointerEvent) => {
    const touched = event.target as Element
    const line = touched.closest<HTMLElement>('li, .heading')
    if (!drags || !line || isBusy.current || !event.isPrimary || event.button !== 0) return
    const group = groups[[...area.current!.children].indexOf(line.closest('section')!)]
    if (!group) return
    const channel = line.matches('li') ? group.channels[Number(line.ariaPosInSet) - 1] : undefined
    const of: MenuOf = { group, ...(channel && { channel }) }
    if (touched.closest('.handle')) return drag(event, of, line)
    // The edges of the screen, where a phone has a gesture of its own, are out of the lines or on their menu.
    if (event.pointerType !== 'mouse' && !touched.closest('button') && drags.canHide(of)) swipe(event, of, line)
  }
  return { held, start }
}
