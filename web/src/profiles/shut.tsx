import { text } from '../language.ts'
import { openProfile, unlock } from './lock.ts'
import { nameOfProfile } from './profile-detail.ts'

/** In the place of all that is of a profile whose PIN was not given: the way to it. Whoever forgot it takes another one, at the top of the page. */
export const Shut = ({ profile: { id, name } }: { profile: { id: string; name: string } }) => (
  <div class="held">
    <p class="hint">{text('site_pin_shut', nameOfProfile({ name }))}</p>
    <button
      type="button"
      class="secondary"
      onClick={() => {
        unlock(id).then(
          // The button goes away under the focus.
          (isOpen) => isOpen && queueMicrotask(() => document.querySelector('h1')?.focus()),
          (error: unknown) => console.warn('No PIN could be asked for', error),
        )
      }}
    >
      {text('site_pin_give')}
    </button>
  </div>
)

/** Has this browser be on profile `id`, as whoever is there asks. */
export const goToProfile = (id: string): void => void openProfile(id).catch((error: unknown) => console.warn('The profile could not be opened', error))
