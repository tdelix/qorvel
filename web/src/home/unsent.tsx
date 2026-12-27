import { useLayoutEffect, useRef, useState } from 'preact/hooks'
import { text } from '../language.ts'
import { sending, sendChanges, type SendingProblem } from '../sync/sending.ts'
import { LeftOut } from './left-out.tsx'

const reasons = { away: 'site_unsent_away', full: 'site_unsent_full', clock: 'site_unsent_clock', failed: 'site_unsent_failed' } as const satisfies Record<Exclude<SendingProblem, 'out'>, string>

/** Says that this browser lost its access to the vault, or else why `count` changes made here, removals of devices included, cannot be on the other devices yet, then that they left. Those on their way for the first time are no matter to tell. */
export function Unsent({ count }: { count: number }) {
  const { isOpen, problem } = sending.value
  /** Only what was asked for is shown as it goes: what this page tries by itself would have the text change for nothing. */
  const [isAsked, setAsked] = useState(false)
  const again = async () => {
    wasPressed.current = true
    setAsked(true)
    await sendChanges()
    setAsked(false)
  }
  const isOut = problem === 'out'
  const isTold = count > 0 && !isOut && (!isOpen || problem !== null)
  const [isSent, setSent] = useState(false)
  const wasTold = useRef(false)
  const wasPressed = useRef(false)
  useLayoutEffect(() => {
    if (isTold) {
      wasTold.current = true
      setSent(false)
    } else if (wasPressed.current) {
      // The button that had the focus is gone.
      if (document.activeElement === document.body) document.querySelector('h1')?.focus()
      wasPressed.current = false
    }
    if (count === 0 && wasTold.current) {
      wasTold.current = false
      setSent(true)
    }
  }, [isTold, count])
  // Always in the page: what appears together with its place is not read aloud everywhere.
  return (
    <div role="status">
      {isOut && <LeftOut />}
      {isTold && (
        <div class="card">
          <b>{text('site_unsent')}</b>
          <small>{text(isAsked ? 'site_unsent_sending' : problem && !isOut ? reasons[problem] : 'site_unsent_kept')}</small>
          {isOpen && (
            <button type="button" class="secondary" onClick={() => void again()}>
              {text('app_retry')}
            </button>
          )}
        </div>
      )}
      {isSent && <p class="heard">{text('site_unsent_sent')}</p>}
    </div>
  )
}
