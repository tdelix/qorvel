import { signal } from '@preact/signals'
import { Cross } from './icons.tsx'
import { text } from './language.ts'
import { closeSearch, openSearch, screen } from './navigation.ts'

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

export function SearchResults() {
  return <p class="hint" role="status">{query.value.trim() ? text('search_none') : ''}</p>
}
