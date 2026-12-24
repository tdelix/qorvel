import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import { deviceName } from '../device-name.ts'
import { text } from '../language.ts'
import { addresses } from '../navigation.ts'
import { meet, type MetDevice, type PairingIssue, type ShownCode } from '../sync/join-by-pairing.ts'

const issues = {
  otherOrigin: 'site_pair_other_origin',
  hasVault: 'site_pair_has',
  busy: 'site_pair_busy',
  over: 'site_pair_over',
  spoiled: 'vault_code_spoiled',
  notTheVault: 'site_pair_not_the_vault',
  notKept: 'site_pair_failed',
  away: 'site_pair_away',
  differs: 'vault_code_differs',
} as const satisfies Record<PairingIssue | 'differs', string>

type Step = 'waiting' | { met: MetDevice; isSaid: boolean } | { end: 'done' | keyof typeof issues }

/** Pairs with the device that shows `found`: the same digits on both, then this browser is of its vault. It is given up when the screen goes, or the page. */
export function Meeting({ found, onAgain }: { found: ShownCode; onAgain: () => void }) {
  const [step, setStep] = useState<Step>('waiting')
  const leaving = useRef(new AbortController())
  const status = useRef<HTMLParagraphElement>(null)
  const no = useRef<HTMLButtonElement>(null)

  const { signal } = leaving.current
  const finish = (issue: PairingIssue | 'differs' | null) => setStep({ end: issue ?? 'done' })
  const join = async (met: MetDevice, isSaid: boolean) => {
    setStep({ met, isSaid })
    finish(await met.join(isSaid))
  }
  /** Whoever left has nothing to be told; the page may come back, though. */
  const orFailed = (error: unknown) => finish(signal.aborted && error === signal.reason ? 'over' : 'notKept')

  useEffect(() => {
    const leave = () => leaving.current.abort()
    addEventListener('pagehide', leave)
    const begin = async () => {
      const met = await meet(found, deviceName(), signal)
      if (typeof met === 'string') finish(met)
      else if (met.asksUser) setStep({ met, isSaid: false })
      else await join(met, false)
    }
    begin().catch(orFailed)
    return () => {
      removeEventListener('pagehide', leave)
      leave()
    }
  }, [])

  const met = typeof step === 'object' && 'met' in step ? step.met : null
  const isAsked = met !== null && met.asksUser && !(step as { isSaid: boolean }).isSaid
  const end = typeof step === 'object' && 'end' in step ? step.end : null

  // The storage has forgotten the mailbox by then, whatever the user says.
  useEffect(() => {
    if (!isAsked) return
    const timer = setTimeout(() => {
      met.refuse()
      finish('over')
    }, met.endsAt - Date.now())
    return () => clearTimeout(timer)
  }, [isAsked])

  // What had the focus is gone. The answer that changes nothing is the first one at hand.
  useLayoutEffect(() => (isAsked ? no : status).current?.focus(), [isAsked, end])

  const said = end ? (end === 'done' ? 'site_pair_done' : issues[end]) : !met ? 'site_pair_wait' : met.asksUser && !isAsked ? 'site_pair_said' : 'site_pair_compare'
  return (
    <>
      <p ref={status} class="message" role="status" tabIndex={-1}>
        {text(said)}
      </p>
      {met && <p class="digits">{`${met.code.slice(0, 3)} ${met.code.slice(3)}`}</p>}
      {met && (isAsked || !met.asksUser) && <p class="trust">{text(isAsked ? 'vault_code_same_help' : 'site_pair_compare_there')}</p>}
      {isAsked && (
        <>
          <button
            ref={no}
            type="button"
            class="secondary"
            onClick={() => {
              met.refuse()
              finish('differs')
            }}
          >
            {text('vault_code_no')}
          </button>
          <button type="button" class="secondary" onClick={() => void join(met, true).catch(orFailed)}>
            {text('vault_code_yes')}
          </button>
        </>
      )}
      {(end === 'done' || end === 'hasVault') && (
        <a class="primary" href={addresses.home}>
          {text('site_pair_enter')}
        </a>
      )}
      {end && end !== 'done' && end !== 'hasVault' && (
        <button type="button" class="secondary" onClick={onAgain}>
          {text('site_pair_again')}
        </button>
      )}
    </>
  )
}
