import { useLayoutEffect, useRef, useState } from 'preact/hooks'
import type { Identifier } from '../crypto/identifier.ts'
import { placeOfWord } from '../crypto/recovery-code.ts'
import { WithVault } from '../home/vault.tsx'
import { text } from '../language.ts'
import { addresses } from '../navigation.ts'
import type { Answers } from '../pair/answers.ts'
import { Devices } from '../pair/devices.tsx'
import { unquoted } from '../pair/shown-name.ts'
import { WordsField } from '../pair/words-field.tsx'
import { told } from '../pair/words.tsx'
import { NewCode, prepareNewCode, type NoNewCode } from '../sync/new-code.ts'
import { useLeaving, useUnderWay } from '../under-way.ts'

export const ChangeCode = () => <WithVault>{() => <CodeForm />}</WithVault>

function toldOf(issue: NoNewCode): string {
  switch (issue.kind) {
    case 'noVault':
      return text('vault_backup_no_vault')
    case 'out':
      return text('site_out')
    case 'otherWords':
      return text('vault_storage_other_words')
    default:
      return told(issue)
  }
}

/** `typing` the words in force, `choosing` the devices that keep their place, then `writing` the others on paper, then `checking` some of them. */
type Step = 'typing' | 'waiting' | 'choosing' | 'writing' | 'checking' | 'done'
type Wrong = [start: number, end: number] | []

/** The words of either paper are in the memory of this screen alone: leaving it, or the page, forgets them. */
function CodeForm() {
  const [step, setStep] = useState<Step>('typing')
  const [message, setMessage] = useState('')
  const [wrong, setWrong] = useState<Wrong | null>(null)
  const code = useRef<NewCode | null>(null)
  /** Those that lose their place with the words. */
  const without = useRef<ReadonlySet<Identifier>>(new Set())
  /** All that was said of the devices, for whoever looks at them again. */
  const answers = useRef<Answers | null>(null)
  const areNoted = useRef(false)
  const field = useRef<HTMLTextAreaElement>(null)
  const status = useRef<HTMLParagraphElement>(null)
  const title = useRef<HTMLHeadingElement>(null)
  const asked = useRef<(HTMLInputElement | null)[]>([])
  /** Counts the times that the user left: what was asked for before is for nobody. */
  const left = useRef(0)
  useUnderWay(step !== 'done')

  const letGo = () => {
    code.current?.close()
    code.current = null
    areNoted.current = false
    answers.current = null
    if (field.current) field.current.value = ''
    clearAsked()
  }
  const clearAsked = () => {
    for (const input of asked.current) if (input) input.value = ''
  }
  useLeaving((isPage) => {
    left.current++
    letGo()
    if (!isPage) return
    setStep((step) => (step === 'done' ? step : 'typing'))
    setMessage('')
    setWrong(null)
  })
  // What had the focus is gone.
  useLayoutEffect(() => {
    if (step === 'waiting' || step === 'done') status.current?.focus()
    if (step === 'writing') title.current?.focus()
    if (step === 'checking') asked.current[0]?.focus()
    if (step !== 'typing' || message === '') return
    field.current?.focus()
    if (wrong?.length) field.current?.setSelectionRange(...wrong)
  }, [step])

  const go = (step: Step, message = '', wrong: Wrong | null = null) => {
    setMessage(message)
    setWrong(wrong)
    setStep(step)
  }
  /** Does `act`, and what it gives next unless the user left meanwhile. */
  const wait = async (act: () => Promise<() => void>) => {
    const visit = left.current
    go('waiting')
    let next: () => void
    try {
      next = await act()
    } catch (error) {
      console.warn('The words were not changed', error instanceof Error ? error.name : error)
      next = () => go(code.current ? 'checking' : 'typing', text(code.current?.isSent ? 'site_code_unanswered' : 'vault_backup_failed'))
    }
    if (visit === left.current) next()
  }
  const prepare = () => {
    const [typed, visit] = [field.current!.value, left.current]
    return wait(async () => {
      const given = await prepareNewCode(typed, location.origin)
      if (!(given instanceof NewCode)) {
        const isWrong = ['wordCount', 'unknownWord', 'checksum', 'otherWords', 'formerWords'].includes(given.kind)
        return () => go('typing', toldOf(given), given.kind === 'unknownWord' ? placeOfWord(typed, given.position) : isWrong ? [] : null)
      }
      if (visit !== left.current) given.close()
      return () => {
        field.current!.value = ''
        code.current = given
        go('choosing')
      }
    })
  }
  const confirm = (given: NewCode) =>
    wait(async () => {
      const check = await given.confirm(asked.current.slice(0, given.asked.length).map((input) => input!.value), without.current, answers.current?.confirmed)
      return () => {
        if (check === 'unanswered') return go('checking', text('site_code_unanswered'))
        if (check === 'oldStorage') return go('checking', text('vault_storage_too_old'))
        if (check === 'away') return go('checking', text(given.isCutOff ? 'site_code_away_without' : 'site_words_away'))
        if (check === 'wrong') {
          clearAsked()
          return go('checking', text(given.isSent ? 'site_code_wrong_unanswered' : 'site_code_wrong'), [])
        }
        if (check === 'changed') {
          clearAsked()
          answers.current = null
          return go('choosing', text('site_code_changed'))
        }
        letGo()
        if (check === 'refused') return go('typing', text('site_code_refused'))
        go('done', text('site_code_done'))
      }
    })

  const given = code.current
  const leaving = given ? given.places.devices.filter(({ identifier }) => without.current.has(identifier)) : []
  // One that the storage may refuse already is not to be thought back in by a tick.
  const lookAgain = given && !given.isCutOff && !given.isSent && (
    <button
      type="button"
      class="secondary next"
      onClick={() => {
        clearAsked()
        go('choosing')
      }}
    >
      {text('site_code_devices_again')}
    </button>
  )
  return (
    <>
      <p id="words-message" ref={status} class="message" role="status" tabIndex={-1}>
        {step === 'waiting' ? text('site_words_wait') : message}
      </p>
      <form
        class="field"
        autocomplete="off"
        hidden={step !== 'typing'}
        onSubmit={(event) => {
          event.preventDefault()
          void prepare()
        }}
      >
        <p class="hint">{text('site_code_about')}</p>
        <WordsField field={field} label={text('site_code_current')} about={text('site_code_current_about')} isWrong={step === 'typing' && wrong !== null} />
        <button class="primary">{text('vault_storage_next')}</button>
      </form>
      {step === 'choosing' && given && (
        <>
          <Devices
            places={given.places}
            former={answers.current}
            about={text('site_code_devices_about')}
            go={text(areNoted.current ? 'vault_storage_next' : 'vault_new_show')}
            onGo={(leaving, said) => {
              without.current = leaving
              answers.current = said
              go(areNoted.current ? 'checking' : 'writing')
            }}
          />
          {!areNoted.current && <p class="hint">{text('vault_new_paper')}</p>}
        </>
      )}
      {step === 'writing' && given && (
        <>
          <h2 ref={title} tabIndex={-1}>
            {text('site_words_title')}
          </h2>
          <p>{text('site_code_write')}</p>
          {/* English words, whatever the language of the page. */}
          <ol class="paper" lang="en" translate={false}>
            {given.words.map((word, index) => (
              <li key={index}>{word}</li>
            ))}
          </ol>
          <button type="button" class="primary" onClick={() => {
              areNoted.current = true
              go('checking')
            }}
          >
            {text('site_code_noted')}
          </button>
          {lookAgain}
        </>
      )}
      {given && (
        <form
          autocomplete="off"
          hidden={step !== 'checking'}
          onSubmit={(event) => {
            event.preventDefault()
            void confirm(given)
          }}
        >
          <p id="asked-about">{text('site_code_check')}</p>
          {given.asked.map((place, index) => (
            <div key={index} class="field">
              <label for={`asked-${index}`}>{text('vault_check_ask', place)}</label>
              <input
                ref={(element) => {
                  asked.current[index] = element
                }}
                id={`asked-${index}`}
                type="text"
                autocomplete="off"
                autocapitalize="none"
                autocorrect="off"
                spellcheck={false}
                translate={false}
                aria-invalid={(step === 'checking' && wrong !== null) || undefined}
                aria-describedby="words-message asked-about"
              />
            </div>
          ))}
          {leaving.length > 0 && <p>{text(given.isCutOff ? 'site_code_lose_anyway' : 'site_code_lose', leaving.map(({ name }) => unquoted(name)).join(', '))}</p>}
          <button class="primary">{text('site_code_replace')}</button>
          <button
            type="button"
            class="secondary next"
            onClick={() => {
              clearAsked()
              go('writing')
            }}
          >
            {text('vault_check_again')}
          </button>
          {lookAgain}
        </form>
      )}
      {step === 'done' && (
        <>
          <p>{text('site_code_former')}</p>
          <a class="primary" href={addresses.vault}>
            {text('vault_backup_title')}
          </a>
        </>
      )}
    </>
  )
}
