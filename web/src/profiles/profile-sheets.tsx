import { useLayoutEffect, useRef, useState } from 'preact/hooks'
import { WrongClock } from '../clock.ts'
import { text } from '../language.ts'
import { Sheet } from '../sheet.tsx'
import { useUnderWay } from '../under-way.ts'
import { NotAllowed } from './lock.ts'
import { useNewPin } from './pin-input.tsx'
import { keptPin, type KeptPin } from './pin.ts'

/** As long as the name of a group may be. */
const longest = 100

/** What was typed is kept by `does`, whatever comes of it: the sheet stays when it fails. */
function useSaving(does: () => Promise<void>) {
  const [problem, setProblem] = useState<'organize_wrong_time' | 'organize_failed' | null>(null)
  const isSaving = useRef(false)
  const save = async () => {
    if (isSaving.current) return
    isSaving.current = true
    setProblem(null)
    try {
      await does()
    } catch (error) {
      if (!(error instanceof NotAllowed)) {
        const isClock = error instanceof WrongClock
        if (!isClock) console.error('A profile was not kept', error)
        setProblem(isClock ? 'organize_wrong_time' : 'organize_failed')
      }
    }
    isSaving.current = false
  }
  const alert = (
    <p class="wrong" role="alert">
      {problem && text(problem)}
    </p>
  )
  return { save, alert }
}

/** Asks for the name of a new profile and, for a child, for its PIN. */
export function NewProfileSheet({ isChild, save, close }: { isChild: boolean; save(name: string, pin: KeptPin | null): Promise<void>; close(): void }) {
  const name = useRef<HTMLInputElement>(null)
  const [isNameless, setNameless] = useState(false)
  const pin = useNewPin(text('pin_new'))
  useUnderWay()
  useLayoutEffect(() => name.current!.focus(), [])
  const saving = useSaving(async () => {
    const called = name.current!.value.trim()
    setNameless(called === '')
    if (called === '') return name.current!.focus()
    const typed = isChild ? pin.read() : null
    if (isChild && typed === null) return
    await save(called, typed === null ? null : await keptPin(typed))
  })
  return (
    <Sheet title={text(isChild ? 'profiles_add_child' : 'profiles_add')} close={close}>
      <form
        autocomplete="off"
        noValidate
        onSubmit={(event) => {
          event.preventDefault()
          void saving.save()
        }}
      >
        <div class="field">
          <label for="new-name">{text('profiles_name')}</label>
          <input
            ref={name}
            id="new-name"
            type="text"
            autocomplete="off"
            autocapitalize="sentences"
            enterkeyhint="done"
            maxLength={longest}
            aria-invalid={isNameless || undefined}
            aria-describedby={isNameless ? 'new-name-wrong' : undefined}
            onInput={() => setNameless(false)}
          />
        </div>
        <p id="new-name-wrong" class="wrong" role="alert">
          {isNameless && text('ask_name_missing')}
        </p>
        {isChild && (
          <>
            {pin.inputs}
            <p class="hint">{text('site_pin_rules')}</p>
            <p class="hint">{text('site_pin_guard')}</p>
          </>
        )}
        {saving.alert}
        <button class="primary">{text('ask_save')}</button>
      </form>
    </Sheet>
  )
}

/** Asks for the new PIN of the profile called `name`. */
export function NewPinSheet({ name, save, close }: { name: string; save(pin: KeptPin): Promise<void>; close(): void }) {
  const pin = useNewPin(text('pin_new_of', name))
  useUnderWay()
  useLayoutEffect(() => pin.first.current!.focus(), [])
  const saving = useSaving(async () => {
    const typed = pin.read()
    if (typed !== null) await save(await keptPin(typed))
  })
  return (
    <Sheet title={text('pin_label')} close={close}>
      <form
        autocomplete="off"
        noValidate
        onSubmit={(event) => {
          event.preventDefault()
          void saving.save()
        }}
      >
        {pin.inputs}
        <p class="hint">{text('site_pin_rules')}</p>
        <p class="hint">{text('site_pin_guard')}</p>
        {saving.alert}
        <button class="primary">{text('ask_save')}</button>
      </form>
    </Sheet>
  )
}
