import { useLayoutEffect, useRef, useState } from 'preact/hooks'
import { placeOfWord } from '../crypto/recovery-code.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { deviceName } from '../device-name.ts'
import { text } from '../language.ts'
import { addresses } from '../navigation.ts'
import { findByWords, WordsVault, type JoinIssue, type WordsIssue } from '../sync/join-by-words.ts'
import { sending } from '../sync/sending.ts'
import { useLeaving, useUnderWay } from '../under-way.ts'
import { accessOfKept } from '../devices/refused.ts'
import type { Answers } from './answers.ts'
import { Devices } from './devices.tsx'
import { WordsField } from './words-field.tsx'

const issues = {
  checksum: 'site_words_checksum',
  hasVault: 'site_pair_has',
  otherVault: 'vault_storage_other_words',
  busy: 'site_pair_busy',
  unusableOrigin: 'site_words_no_vault',
  unknownWords: 'site_words_no_vault',
  notTheVault: 'vault_storage_not_the_vault',
  newerFormat: 'site_words_newer',
  formerWords: 'vault_storage_former_words',
  away: 'site_words_away',
  changed: 'site_words_changed',
  othersOut: 'vault_storage_others_out',
  othersMayBeOut: 'vault_storage_others_may_be_out',
  othersOutNotKept: 'site_words_others_out_failed',
  oldStorage: 'vault_storage_too_old',
  notKept: 'site_words_failed',
} as const satisfies Record<Exclude<WordsIssue['kind'], 'wordCount' | 'unknownWord'> | JoinIssue, string>

export function told(issue: WordsIssue): string {
  if (issue.kind === 'wordCount') return text('site_words_count', issue.count)
  if (issue.kind === 'unknownWord') return text('site_words_unknown', issue.position)
  return text(issues[issue.kind])
}

type Step = 'typing' | 'waiting' | WordsVault | 'done' | 'hasVault'

/** Makes this browser a device of the vault of the 24 words, once the user saw the devices it has. The words stay in their field, for a second try, until this browser joined or the screen goes, or the page. */
export function Words() {
  const [step, setStep] = useState<Step>('typing')
  useUnderWay()
  const [message, setMessage] = useState('')
  /** The words are to be corrected, from the start to the end that are given when it is about one of them. */
  const [wrong, setWrong] = useState<[start: number, end: number] | [] | null>(null)
  const field = useRef<HTMLTextAreaElement>(null)
  const status = useRef<HTMLParagraphElement>(null)
  /** What is to be known of those that were kept, once this browser joined. */
  const [access, setAccess] = useState<string[]>([])
  /** What is to be closed, or null. */
  const found = useRef<WordsVault | null>(null)
  /** Counts the times that the user left: what was asked for before is for nobody. */
  const left = useRef(0)

  const typeAgain = (message: string, wrong: [start: number, end: number] | [] | null = null) => {
    setMessage(message)
    setWrong(wrong)
    setStep('typing')
  }
  useLeaving((isPage) => {
    left.current++
    found.current?.close()
    found.current = null
    if (field.current) field.current.value = ''
    if (!isPage) return
    // It comes back without the words, then.
    setStep((step) => (step === 'done' || step === 'hasVault' ? step : 'typing'))
    setMessage('')
    setWrong(null)
  })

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
    const isWrong = ['wordCount', 'unknownWord', 'checksum', 'formerWords'].includes(given.kind)
    typeAgain(told(given), given.kind === 'unknownWord' ? placeOfWord(typed, given.position) : isWrong ? [] : null)
  }
  const join = async (vault: WordsVault, without: Set<Identifier>, { confirmed, along, proposed }: Answers) => {
    const visit = left.current
    const toTell = accessOfKept(vault, without)
    // It goes to its end by itself.
    found.current = null
    setStep('waiting')
    const issue = await vault.join(deviceName(), without, confirmed, new Set([...along, ...proposed]))
    if (visit !== left.current) return
    if (issue) return typeAgain(text(issues[issue]))
    field.current!.value = ''
    setAccess(toTell)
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
        {step === 'typing' ? message : step === 'waiting' ? text('site_words_wait') : step === 'done' ? [text('site_pair_done'), ...access].join('\n\n') : step === 'hasVault' ? text('site_pair_has') : ''}
      </p>
      <form
        class="field"
        hidden={step !== 'typing'}
        onSubmit={(event) => {
          event.preventDefault()
          find().catch(orFailed(left.current))
        }}
      >
        <WordsField field={field} label={text('site_words_label')} about={text('site_words_about')} isWrong={wrong !== null} />
        <button class="primary">{text('vault_storage_next')}</button>
      </form>
      {step instanceof WordsVault && <Devices places={step} about={text('site_words_devices_about')} go={text('vault_storage_go')} onGo={(without, answers) => void join(step, without, answers).catch(orFailed(left.current))} />}
      {isOver && (
        <a class="primary" href={addresses.home}>
          {text('site_pair_enter')}
        </a>
      )}
      {!isOver && <p class="trust">{text('site_pair_trust')}</p>}
    </>
  )
}
