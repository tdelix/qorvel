import { text } from '../language.ts'
import { givePin } from './lock.ts'

type Why = 'site_source_child' | 'site_hidden_child' | 'site_playlists_child' | 'site_device_child' | 'site_profile_child'

/** Why a child changes nothing here, and the way to it: the PIN, which its button asks for. */
export const HeldBack = ({ why }: { why: Why }) => (
  <div class="held">
    <p class="hint">{text(why)}</p>
    <button
      type="button"
      class="secondary"
      onClick={() => {
        givePin().then(
          // The button goes away under the focus.
          (isGiven) => isGiven && queueMicrotask(() => document.querySelector('h1')?.focus()),
          (error: unknown) => console.warn('No PIN could be asked for', error),
        )
      }}
    >
      {text('site_pin_give')}
    </button>
  </div>
)
