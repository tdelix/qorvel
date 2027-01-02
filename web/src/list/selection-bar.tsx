import type { ComponentChildren } from 'preact'
import { Cross } from '../icons.tsx'
import { number, plural, text } from '../language.ts'

export type BarAction = { name: string; icon: ComponentChildren; act(): void; /** There is nothing to do of it. */ isIdle?: boolean }

/** What stays at the foot of the list while some are ticked: how many there are, and all that can be done with them. `between` are not, between two that are. `isSaving`: nothing else is taken meanwhile. */
export const SelectionBar = ({ count, actions, between, tickBetween, isSaving, end }: { count: number; actions: BarAction[]; between: number; tickBetween(): void; isSaving: boolean; end(): void }) => (
  <div class="selection" role="group" aria-label={text('menu_select_many')}>
    <p>
      <b role="status">{plural('selection_channels_ticked', count)}</b>
      {between > 0 && (
        <button type="button" onClick={tickBetween}>
          {text('site_select_between', number(between))}
        </button>
      )}
      <button type="button" class="round" aria-label={text('selection_untick_all')} onClick={end}>
        <Cross />
      </button>
    </p>
    <div class="does">
      {actions.map(({ name, icon, act, isIdle }) => (
        <button key={name} type="button" aria-disabled={isSaving || isIdle || undefined} onClick={() => !isSaving && !isIdle && act()}>
          {icon}
          <span>{name}</span>
        </button>
      ))}
    </div>
  </div>
)
