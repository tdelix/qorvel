import { signal } from '@preact/signals'
import { useMemo, useRef } from 'preact/hooks'
import { found, itemsToFind } from './hidden/found.ts'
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

function Results({ asked, ...of }: OfProfile & { asked: Query | null }) {
  const { overlay, read, makeOn, profile, isAlone } = of
  const isAsked = asked !== null
  const items = useMemo(() => (isAsked ? itemsToFind(overlay, profile.id, read) : []), [isAsked, overlay, profile.id, read, language.value])
  const all = asked ? found(items, asked) : []
  const said = useRef<HTMLParagraphElement>(null)
  return (
    <>
      {!isAlone && <p class="hint">{profile.name}</p>}
      <p ref={said} class="hint" role="status" tabIndex={-1}>
        {asked && (all.length === 0 ? text('site_search_hidden_none') : plural('site_search_hidden_found', all.length))}
      </p>
      <ItemsToShow overlay={overlay} makeOn={makeOn} profile={profile} items={all.slice(0, most)} rest={said} />
      {all.length > most && <p class="hint">{text('site_search_hidden_more', most)}</p>}
    </>
  )
}
