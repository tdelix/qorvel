import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import { text } from '../language.ts'
import { Sheet } from '../sheet.tsx'
import { followPlace } from './forgotten.ts'
import { ForgottenSheet, waiting } from './forgotten-sheet.tsx'
import { aloneOf, askingNow, followVisit, tryPin, type Asking } from './lock.ts'
import { isPin } from './pin.ts'
import { PinInput } from './pin-input.tsx'
import { nameOfProfile } from './profile-detail.ts'
import { waitLeft } from './tries.ts'

/** Over whatever page: the PIN that a change or a profile waits for, or why there is none to give. */
export function PinAsked() {
  useEffect(followVisit, [])
  useEffect(followPlace, [])
  const asking = askingNow.value
  if (!asking) return null
  if (asking.kind === 'pin') return <PinSheet of={asking.of} why={asking.why} answer={asking.answer} />
  return (
    <Sheet title={text('site_pin_title')} leave={text('update_close')} close={() => asking.answer(false)}>
      <p>{text(asking.kind === 'missing' ? 'site_pin_missing' : 'site_pin_none')}</p>
    </Sheet>
  )
}

function aboutOf(of: Asking['of'], why: Asking['why']): string {
  if (!of) return text('site_pin_why')
  if (why === 'leave') return text('site_pin_leave')
  return text(why === 'open' ? 'site_pin_opens' : of.length > 1 ? 'site_pin_of_adult' : 'site_pin_of', nameOfProfile(of[0]!))
}

type Its = Pick<Asking, 'of' | 'why' | 'answer'>

/** The PIN, or the way past it once it is forgotten: that leads back to the PIN, which alone opens anything. */
function PinSheet(its: Its) {
  const [isForgotten, setForgotten] = useState(false)
  return isForgotten ? <ForgottenSheet of={its.of} close={() => setForgotten(false)} /> : <PinTyped {...its} forget={() => setForgotten(true)} />
}

/** What is typed is in its field alone, which is emptied each time that it was tried. */
function PinTyped({ of, why, answer, forget }: Its & { forget(): void }) {
  const input = useRef<HTMLInputElement>(null)
  const [wrong, setWrong] = useState<string | null>(() => {
    const left = waitLeft(Date.now(), aloneOf(of))
    return left > 0 ? waiting(left) : null
  })
  const isTrying = useRef(false)
  const isHere = useRef(true)
  useLayoutEffect(() => {
    input.current!.focus()
    return () => void (isHere.current = false)
  }, [])
  const refuse = (message: string) => {
    isTrying.current = false
    setWrong(message)
    input.current?.focus()
  }
  const go = async () => {
    if (isTrying.current) return
    const typed = input.current!.value
    if (!isPin(typed)) return refuse(text('pin_length'))
    isTrying.current = true
    // For the same thing to be read aloud again.
    setWrong(null)
    input.current!.value = ''
    try {
      const tried = await tryPin(typed, of)
      if (!isHere.current) return
      if (tried.kind === 'right') return answer(true, tried.pass)
      refuse(tried.millis > 0 ? waiting(tried.millis) : text('pin_wrong'))
    } catch (error) {
      console.warn('A PIN could not be checked', error instanceof Error ? error.name : 'unknown')
      refuse(text('pin_failed'))
    }
  }
  return (
    <Sheet title={text('site_pin_title')} close={() => answer(false)}>
      <form
        autocomplete="off"
        noValidate
        onSubmit={(event) => {
          event.preventDefault()
          void go()
        }}
      >
        <p class="about">{aboutOf(of, why)}</p>
        <PinInput id="pin" label={text('pin_label')} input={input} wrong={wrong} />
        <button class="primary">{text('pin_ok')}</button>
        <button type="button" class="secondary" onClick={forget}>
          {text('pin_forgotten')}
        </button>
      </form>
    </Sheet>
  )
}
