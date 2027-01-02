import type { RefObject } from 'preact'
import { useRef, useState } from 'preact/hooks'
import { text } from '../language.ts'
import { isPin } from './pin.ts'

/** A PIN to be typed. It is no password for the browser, which would offer to keep it; and without a name, it is in no request that a browser would make of the form by itself. */
export const PinInput = ({ id, label, input, wrong, change }: { id: string; label: string; input: RefObject<HTMLInputElement | null>; /** Why what was typed is not taken. */ wrong: string | null; change?(): void }) => (
  <>
    <div class="field">
      <label for={id}>{label}</label>
      <input
        ref={input}
        id={id}
        class="pin"
        type="text"
        inputMode="numeric"
        autocomplete="off"
        autocapitalize="none"
        autoCorrect="off"
        spellcheck={false}
        enterkeyhint="done"
        maxLength={8}
        aria-invalid={wrong !== null || undefined}
        aria-describedby={wrong !== null ? `${id}-wrong` : undefined}
        onInput={change}
      />
    </div>
    <p id={`${id}-wrong`} class="wrong" role="alert">
      {wrong}
    </p>
  </>
)

/** A new PIN, typed twice: `read` gives it, or null once it is told why there is none to take. */
export function useNewPin(label: string) {
  const [first, again] = [useRef<HTMLInputElement>(null), useRef<HTMLInputElement>(null)]
  const [wrong, setWrong] = useState<'pin_length' | 'pin_different' | null>(null)
  const read = (): string | null => {
    const [typed, same] = [first.current!.value, again.current!.value]
    const problem = !isPin(typed) ? 'pin_length' : typed !== same ? 'pin_different' : null
    setWrong(problem)
    if (problem) (problem === 'pin_length' ? first : again).current!.focus()
    return problem ? null : typed
  }
  const inputs = (
    <>
      <PinInput id="new-pin" label={label} input={first} wrong={wrong === 'pin_length' ? text(wrong) : null} change={() => setWrong(null)} />
      <PinInput id="new-pin-again" label={text('pin_again')} input={again} wrong={wrong === 'pin_different' ? text(wrong) : null} change={() => setWrong(null)} />
    </>
  )
  return { first, inputs, read }
}
