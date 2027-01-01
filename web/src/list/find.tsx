import type { RefObject } from 'preact'
import { Cross } from '../icons.tsx'
import { text } from '../language.ts'

type FindShown = { field: RefObject<HTMLInputElement | null>; label: string; typed: string; type(typed: string): void; close: (() => void) | null }

/** Where a channel is looked for in the list; without `close`, it is always there. */
export const Find = ({ field, label, typed, type, close }: FindShown) => (
  <form
    class="find"
    role="search"
    onSubmit={(event) => {
      event.preventDefault()
      field.current?.blur()
    }}
  >
    <input ref={field} type="search" enterkeyhint="search" autocomplete="off" aria-label={label} placeholder={label} value={typed} onInput={({ currentTarget }) => type(currentTarget.value)} />
    {close && (
      <button type="button" class="round" aria-label={text('search_close')} onClick={close}>
        <Cross />
      </button>
    )}
  </form>
)
