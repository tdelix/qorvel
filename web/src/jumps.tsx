import { text } from './language.ts'

/** Ways to the headings of a long screen, in a line that goes sideways. */
export const Jumps = ({ to }: { to: { key: string | number; title: string; go(): void }[] }) => (
  <div class="jumps" role="group" aria-label={text('site_list_jump')} onFocusIn={showWhole}>
    {to.map(({ key, title, go }) => (
      <button key={key} type="button" onClick={go}>
        {title}
      </button>
    ))}
  </div>
)

/** For a keyboard alone: a browser is content with a part of what takes the focus, and what is touched stays under the finger. */
export function showWhole({ target }: FocusEvent): void {
  if (target instanceof HTMLElement && target.matches(':focus-visible')) target.scrollIntoView({ block: 'nearest', inline: 'nearest' })
}
