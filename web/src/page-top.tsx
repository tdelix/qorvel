import { useLayoutEffect, useRef } from 'preact/hooks'
import { BackArrow, Brand } from './icons.tsx'
import { text } from './language.ts'
import { ProfileHere } from './list/profile-here.tsx'
import { addressOf, deviceName, groupTitle, screen, wayOut } from './navigation.ts'
import { titles } from './screen-titles.ts'

/** The top of every page: the way out of it, what it is, and the profile it is of. */
export function PageTop() {
  const out = wayOut(screen.value)
  const title = useRef<HTMLHeadingElement>(null)
  const drawn = useRef(screen.value)
  const name = (screen.value === 'list' && groupTitle.value) || (screen.value === 'device' && deviceName.value) || text(titles[screen.value])
  useLayoutEffect(() => {
    document.title = `${name} · QorveL`
    // A screen reader starts at the top of the new screen, except in the search, where the field has the focus.
    if (drawn.current !== screen.value && screen.value !== 'search') title.current?.focus()
    drawn.current = screen.value
  }, [name, screen.value])
  return (
    <header class="top">
      {out ? (
        <a
          class="round"
          href={addressOf(out.to)}
          aria-label={text('nav_back')}
          onClick={(event) => {
            if (!out.isBack) return
            event.preventDefault()
            history.back()
          }}
        >
          <BackArrow />
        </a>
      ) : (
        <Brand />
      )}
      <h1 ref={title} tabIndex={-1}>
        {name}
      </h1>
      <ProfileHere />
    </header>
  )
}
