import type { ComponentChildren } from 'preact'
import { useRef, useState } from 'preact/hooks'
import { WrongClock } from './clock.ts'
import { plural, text } from './language.ts'
import type { Going } from './sources/going.ts'
import { NotAllowed } from './profiles/lock.ts'
import { Sheet } from './sheet.tsx'
import { Download } from './vault/vault-screen.tsx'

const losses = {
  favourites: 'site_source_loses_favourites',
  groups: 'site_source_loses_groups',
  playlists: 'site_source_loses_playlists',
  hidden: 'site_source_loses_hidden',
  corrections: 'site_source_loses_corrections',
  places: 'site_source_loses_places',
  resumes: 'site_source_loses_resumes',
  seen: 'site_source_loses_seen',
  reminders: 'site_source_loses_reminders',
} as const satisfies Record<keyof Going, string>

type Asked = {
  title: string
  /** What it does, before what goes and after it. */
  about: string
  goes: string
  /** What goes besides, before `going` and after it. */
  first?: ComponentChildren
  going: Going
  rest: string
  after: string[]
  /** Why there is no deleting it any more, null once it is done. */
  does(): Promise<string | null>
  close(): void
}

/** Asks for a deletion that nothing takes back, in the whole household: what goes is told first, and it is made once it was said to be understood. */
export function CarefulDeletion({ title, about, goes, first, going, rest, after, does, close }: Asked) {
  const [isUnderstood, understand] = useState(false)
  const [problem, setProblem] = useState<string | null>(null)
  const isGoing = useRef(false)
  const go = async ({ detail }: MouseEvent) => {
    // The second click of the two that ticked the box answers nothing.
    if (detail > 1 || isGoing.current) return
    isGoing.current = true
    setProblem(null)
    try {
      setProblem(await does())
    } catch (error) {
      if (!(error instanceof NotAllowed)) {
        const isClock = error instanceof WrongClock
        if (!isClock) console.error('A deletion was not kept', error)
        setProblem(text(isClock ? 'organize_wrong_time' : 'organize_failed'))
      }
    }
    isGoing.current = false
  }
  return (
    <Sheet title={title} isCareful close={close}>
      <p>{about}</p>
      <p id="deletion-goes">{goes}</p>
      <ul class="goes" aria-labelledby="deletion-goes">
        {first}
        {(Object.keys(losses) as (keyof Going)[]).map((kind) => going[kind] > 0 && <li key={kind}>{plural(losses[kind], going[kind])}</li>)}
        <li>{rest}</li>
      </ul>
      {after.map((words) => (
        <p key={words}>{words}</p>
      ))}
      <Download isSecond />
      <div class="ticks">
        <label>
          <input type="checkbox" checked={isUnderstood} onChange={({ currentTarget }) => understand(currentTarget.checked)} />
          <span>{text('site_understood')}</span>
        </label>
      </div>
      <p class="wrong" role="alert">
        {problem}
      </p>
      {isUnderstood && (
        <button type="button" class="secondary lost" onClick={(event) => void go(event)}>
          {text('site_source_delete_confirm')}
        </button>
      )}
    </Sheet>
  )
}
