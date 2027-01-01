import { signal, type ReadonlySignal } from '@preact/signals'

// As in the styles: from this width on, the groups of the list are beside its channels.
const query = matchMedia('(min-width: 56.25em)')
const matches = signal(query.matches)
query.addEventListener('change', () => (matches.value = query.matches))

/** Whether the page has the room of a computer. */
export const isWide: ReadonlySignal<boolean> = matches
