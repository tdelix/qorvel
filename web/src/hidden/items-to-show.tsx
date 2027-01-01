import type { RefObject } from 'preact'
import { useLayoutEffect, useRef } from 'preact/hooks'
import { text } from '../language.ts'
import { ToldLast, unchanged, useLast } from '../list/told.tsx'
import type { Listed, MakeOn } from '../list/vault-list.tsx'
import { HeldBack } from '../profiles/held-back.tsx'
import { isHeld } from '../profiles/lock.ts'
import type { KnownProfile } from '../shared/shared.mjs'

/** A line of what does not show: `action` is its button, `shows` are the identifiers of what is to be shown again for it, `asked` what these are called. */
export type ItemToShow = { id: string; title: string; about: string; action: string; shows: string[]; asked: string }

export type OfProfile = Listed & { makeOn: MakeOn; profile: KnownProfile; isAlone: boolean }

/** `items`, each to be shown again and hidden anew by taking that back. Once none is left, the keyboard goes to `rest`. */
export function ItemsToShow({ overlay, makeOn, profile, items, rest }: Pick<OfProfile, 'overlay' | 'makeOn' | 'profile'> & { items: ItemToShow[]; rest: RefObject<HTMLElement | null> }) {
  // As on the TV, which asks for the PIN first.
  const isChild = isHeld(overlay, profile.id)
  const { told, tell, takeBack, forget, isMaking } = useLast()
  const list = useRef<HTMLUListElement>(null)
  /** Where the last gesture was made, by its place: the line itself goes away. */
  const place = useRef(0)
  /** Something was made, that the lines may not tell yet. */
  const wasMaking = useRef(false)
  const drawn = useRef(items)
  const goOn = () => {
    const buttons = list.current?.querySelectorAll('button')
    const next = buttons?.[Math.min(place.current, buttons.length - 1)] ?? rest.current
    next?.focus()
  }
  useLayoutEffect(() => {
    // What had the focus went away with the gesture.
    if (wasMaking.current && document.activeElement === document.body) goOn()
    if (isMaking) wasMaking.current = true
    else if (drawn.current !== items) wasMaking.current = false
    drawn.current = items
  }, [items, isMaking])
  const show = ({ shows, asked }: ItemToShow, at: number) => {
    place.current = at
    void tell(async () => {
      const undo = await makeOn(profile.id, (gestures) => gestures.show(shows))
      return undo ? { words: () => text('organize_shown_again', asked), undo } : unchanged
    })
  }
  return (
    <>
      {items.length > 0 && (
        <>
          {isChild && <HeldBack why="site_hidden_child" />}
          <ul ref={list} class="hidden">
            {items.map((item, at) => (
              <li key={item.id} class="row">
                <span id={`hidden-${at}`}>
                  <b>{item.title}</b>
                  <small>{item.about}</small>
                </span>
                {!isChild && (
                  <button id={`show-${at}`} type="button" aria-labelledby={`show-${at} hidden-${at}`} onClick={() => show(item, at)}>
                    {item.action}
                  </button>
                )}
              </li>
            ))}
          </ul>
        </>
      )}
      <ToldLast
        told={told}
        forget={forget}
        takeBack={() => {
          // Its button goes away under the focus.
          goOn()
          takeBack()
        }}
      />
    </>
  )
}
