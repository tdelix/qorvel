import { signal } from '@preact/signals'
import { useEffect, useMemo, useRef, useState } from 'preact/hooks'
import { found, itemsToFind } from './hidden/found.ts'
import { hiddenLines } from './hidden/hidden-lines.ts'
import { ItemsToShow, type OfProfile } from './hidden/items-to-show.tsx'
import { Cross } from './icons.tsx'
import { language, plural, text } from './language.ts'
import { WithList } from './list/vault-list.tsx'
import { WithProfile } from './list/with-profile.tsx'
import { closeSearch, openSearch, screen } from './navigation.ts'
import { queryOf, type Query } from './shared/shared.mjs'

const query = signal('')
let bar: HTMLFormElement | null = null
let field: HTMLInputElement | null = null

/** Opens the search from a tap. */
export function search(): void {
  if (screen.value !== 'search') query.value = ''
  openSearch()
  // Drawing waits for the tap to be over, and by then a phone no longer opens its keyboard for the field.
  if (bar) bar.hidden = false
  field?.focus()
}

/** The field, always in the page and hidden while the search is closed, so that a tap can reach it at once. */
export function SearchBar() {
  return (
    <form
      ref={(element) => {
        bar = element
      }}
      class="search"
      role="search"
      hidden={screen.value !== 'search'}
      onSubmit={(event) => {
        event.preventDefault()
        field?.blur()
      }}
    >
      <input
        ref={(element) => {
          field = element
        }}
        type="search"
        enterkeyhint="search"
        autocomplete="off"
        aria-label={text('nav_search')}
        placeholder={text('search_field')}
        value={query.value}
        onInput={(event) => {
          query.value = event.currentTarget.value
        }}
      />
      <button type="button" class="round" aria-label={text('search_close')} onClick={closeSearch}>
        <Cross />
      </button>
    </form>
  )
}

const nothing = () => <p class="hint" role="status">{query.value.trim() ? text('search_none') : ''}</p>

/** What a profile no longer sees, found by its name: nothing else can be searched yet. */
export const SearchResults = () => (
  <WithList none={nothing()}>
    {(listed, makeOn) => (
      <WithProfile profiles={listed.overlay.profiles} none={text('search_none')}>
        {(profile, isAlone) => <Results key={profile.id} {...listed} makeOn={makeOn} profile={profile} isAlone={isAlone} asked={queryOf(query.value) ?? null} />}
      </WithProfile>
    )}
  </WithList>
)

/** More of them than anybody reads. */
const most = 50

/** Goes from 0 to `last` once the screen is drawn, what was typed meanwhile being drawn at each: reading a long list is not to wait for the first letter. */
function useSteps(last: number): number {
  const [step, setStep] = useState(0)
  useEffect(() => {
    if (step === last) return
    const next = setTimeout(() => setStep(step + 1))
    return () => clearTimeout(next)
  }, [step, last])
  return step
}

function Results({ asked, ...of }: OfProfile & { asked: Query | null }) {
  const { overlay, read, makeOn, profile, isAlone } = of
  const steps = useSteps(2)
  const hidden = useMemo(() => (steps > 0 ? hiddenLines(overlay, profile.id, read) : null), [steps > 0, overlay, profile.id, read])
  const items = useMemo(() => (hidden && steps > 1 ? itemsToFind(overlay, profile.id, read, hidden) : null), [steps > 1, hidden, language.value])
  const all = useMemo(() => (asked && items ? found(items, asked) : []), [asked, items])
  const drawn = useMemo(() => all.slice(0, most).map(({ item }) => item()), [all])
  const said = useRef<HTMLParagraphElement>(null)
  return (
    <>
      {!isAlone && <p class="hint">{profile.name}</p>}
      <p ref={said} class="hint" role="status" tabIndex={-1}>
        {asked && items && (all.length === 0 ? text('site_search_hidden_none') : plural('site_search_hidden_found', all.length))}
      </p>
      <ItemsToShow overlay={overlay} makeOn={makeOn} profile={profile} items={drawn} rest={said} />
      {all.length > most && <p class="hint">{text('site_search_hidden_more', most)}</p>}
    </>
  )
}
