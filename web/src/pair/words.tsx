import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import { placeOfWord } from '../crypto/recovery-code.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { deviceName } from '../device-name.ts'
import { text } from '../language.ts'
import { addresses } from '../navigation.ts'
import { findByWords, WordsVault, type JoinIssue, type WordsIssue } from '../sync/join-by-words.ts'
import { sending } from '../sync/sending.ts'

const issues = {
  checksum: 'site_words_checksum',
  hasVault: 'site_pair_has',
  otherVault: 'vault_storage_other_words',
  busy: 'site_pair_busy',
  unusableOrigin: 'site_words_no_vault',
  unknownWords: 'site_words_no_vault',
  notTheVault: 'vault_storage_not_the_vault',
  away: 'site_words_away',
  changed: 'site_words_changed',
  notKept: 'site_words_failed',
} as const satisfies Record<Exclude<WordsIssue['kind'], 'wordCount' | 'unknownWord'> | JoinIssue, string>

function told(issue: WordsIssue): string {
  if (issue.kind === 'wordCount') return text('site_words_count', issue.count)
  if (issue.kind === 'unknownWord') return text('site_words_unknown', issue.position)
  return text(issues[issue.kind])
}

type Step = 'typing' | 'waiting' | WordsVault | 'done' | 'hasVault'

/** Makes this browser a device of the vault of the 24 words, once the user saw the devices it has. The words stay in their field, for a second try, until this browser joined or the screen goes, or the page. */
export function Words() {
  const [step, setStep] = useState<Step>('typing')
  const [message, setMessage] = useState('')
  /** The words are to be corrected, from the start to the end that are given when it is about one of them. */
  const [wrong, setWrong] = useState<[start: number, end: number] | [] | null>(null)
  const field = useRef<HTMLTextAreaElement>(null)
  const status = useRef<HTMLParagraphElement>(null)
  /** What is to be closed, or null. */
  const found = useRef<WordsVault | null>(null)
  /** Counts the times that the user left: what was asked for before is for nobody. */
  const left = useRef(0)

  const typeAgain = (message: string, wrong: [start: number, end: number] | [] | null = null) => {
    setMessage(message)
    setWrong(wrong)
    setStep('typing')
  }
  useEffect(() => {
    const leave = () => {
      left.current++
      found.current?.close()
      found.current = null
      if (field.current) field.current.value = ''
    }
    // The page may come back as it was: without the words, then.
    const leavePage = () => {
      leave()
      setStep((step) => (step === 'done' || step === 'hasVault' ? step : 'typing'))
      setMessage('')
      setWrong(null)
    }
    addEventListener('pagehide', leavePage)
    return () => {
      removeEventListener('pagehide', leavePage)
      leave()
    }
  }, [])

  const find = async () => {
    const [typed, visit] = [field.current!.value, left.current]
    setStep('waiting')
    const given = await findByWords(typed, location.origin, { isOut: sending.value.problem === 'out' })
    if (visit !== left.current) return given instanceof WordsVault ? given.close() : undefined
    if (given instanceof WordsVault) {
      found.current = given
      return setStep(given)
    }
    if (given.kind === 'hasVault') return setStep('hasVault')
    const isWrong = ['wordCount', 'unknownWord', 'checksum'].includes(given.kind)
    typeAgain(told(given), given.kind === 'unknownWord' ? placeOfWord(typed, given.position) : isWrong ? [] : null)
  }
  const join = async (vault: WordsVault, without: Set<Identifier>) => {
    const visit = left.current
    // It goes to its end by itself.
    found.current = null
    setStep('waiting')
    const issue = await vault.join(deviceName(), without)
    if (visit !== left.current) return
    if (issue) return typeAgain(text(issues[issue]))
    field.current!.value = ''
    setStep('done')
  }
  const orFailed = (visit: number) => () => {
    if (visit === left.current) typeAgain(text('site_words_failed'))
  }

  const isOver = step === 'done' || step === 'hasVault'
  // What had the focus is gone.
  useLayoutEffect(() => {
    if (step === 'waiting' || isOver) status.current?.focus()
    if (step !== 'typing' || message === '') return
    field.current?.focus()
    if (wrong?.length) field.current?.setSelectionRange(...wrong)
  }, [step])

  return (
    <>
      <p id="words-message" ref={status} class="message" role="status" tabIndex={-1}>
        {step === 'typing' ? message : step === 'waiting' ? text('site_words_wait') : step === 'done' ? text('site_pair_done') : step === 'hasVault' ? text('site_pair_has') : ''}
      </p>
      <form
        class="field"
        hidden={step !== 'typing'}
        onSubmit={(event) => {
          event.preventDefault()
          find().catch(orFailed(left.current))
        }}
      >
        <label for="words">{text('site_words_label')}</label>
        <textarea
          ref={field}
          id="words"
          // Neither the browser nor its spelling service is to keep or send them.
          autocomplete="off"
          autocapitalize="none"
          autocorrect="off"
          spellcheck={false}
          translate={false}
          aria-invalid={wrong !== null || undefined}
          aria-describedby="words-message words-about"
        />
        <small id="words-about">{text('site_words_about')}</small>
        <button class="primary">{text('vault_storage_next')}</button>
      </form>
      {step instanceof WordsVault && <Devices vault={step} onJoin={(without) => void join(step, without).catch(orFailed(left.current))} />}
      {isOver && (
        <a class="primary" href={addresses.home}>
          {text('site_pair_enter')}
        </a>
      )}
      {!isOver && <p class="trust">{text('site_pair_trust')}</p>}
    </>
  )
}

/** Those of `vault`, each to be kept unless the user says otherwise. */
function Devices({ vault, onJoin }: { vault: WordsVault; onJoin(without: Set<Identifier>): void }) {
  const [without, setWithout] = useState<ReadonlySet<Identifier>>(new Set())
  const title = useRef<HTMLHeadingElement>(null)
  useLayoutEffect(() => title.current?.focus(), [])
  const turn = (identifier: Identifier) => setWithout(new Set(without.has(identifier) ? [...without].filter((one) => one !== identifier) : [...without, identifier]))
  return (
    <>
      <h2 ref={title} tabIndex={-1}>
        {text('vault_restore_devices')}
      </h2>
      <p>{text('site_words_devices_about')}</p>
      {vault.found.own && <p>{text('site_words_back')}</p>}
      <ul class="ticks">
        {vault.devices.map(({ identifier, name }) => {
          const isOut = without.has(identifier)
          return (
            <li key={identifier}>
              <label>
                <input type="checkbox" checked={!isOut} onChange={() => turn(identifier)} />
                <span>
                  <b class="name">{name}</b>
                  <small class={isOut ? 'lost' : undefined}>{text(isOut ? 'vault_restore_removed' : 'vault_restore_kept')}</small>
                </span>
              </label>
            </li>
          )
        })}
      </ul>
      <button type="button" class="primary" onClick={() => onJoin(new Set(without))}>
        {text('vault_storage_go')}
      </button>
    </>
  )
}
