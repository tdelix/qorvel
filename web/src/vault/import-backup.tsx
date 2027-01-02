import { useLayoutEffect, useRef, useState } from 'preact/hooks'
import { importBackup, type ImportOutcome } from '../backup-store.ts'
import { WithVault } from '../home/vault.tsx'
import { text } from '../language.ts'
import { addresses } from '../navigation.ts'
import { TypedWords } from '../pair/typed-words.ts'
import { WordsField } from '../pair/words-field.tsx'
import { told } from '../pair/words.tsx'
import { allowedIfMissing } from '../profiles/lock.ts'
import { sendChanges } from '../sync/sending.ts'
import { useLeaving, useUnderWay } from '../under-way.ts'

export const ImportBackup = () => <WithVault>{() => <ImportForm />}</WithVault>

const problems = {
  noVault: 'vault_backup_no_vault',
  clock: 'vault_backup_clock',
  unread: 'vault_file_unread',
  notOpened: 'vault_file_not_opened',
  otherVault: 'vault_file_other_vault',
  otherAuthor: 'vault_file_other_author',
  unknown: 'vault_file_unknown',
  damaged: 'vault_file_damaged',
} as const

/** The words stay, for a second try, until the file is merged or the screen goes, or the page. */
function ImportForm() {
  const [step, setStep] = useState<'typing' | 'waiting' | 'done'>('typing')
  const [message, setMessage] = useState('')
  /** The words are to be corrected. */
  const [isWrong, setWrong] = useState(false)
  const [words] = useState(() => new TypedWords())
  const [file, setFile] = useState<File | null>(null)
  const status = useRef<HTMLParagraphElement>(null)
  const chooser = useRef<HTMLInputElement>(null)
  const choice = useRef<HTMLButtonElement>(null)
  /** Counts the times that the user left: what was asked for before is for nobody. */
  const left = useRef(0)
  useUnderWay(step !== 'done')
  /** What is said is of the file or of the vault alone: other words change nothing to it. */
  const isOfFile = useRef(false)
  const nothingSaid = () => {
    if (!isOfFile.current) setMessage('')
    setWrong(false)
  }
  useLeaving((isPage) => {
    left.current++
    words.clear()
    if (!isPage) return
    setStep((step) => (step === 'done' ? step : 'typing'))
    setMessage('')
    setWrong(false)
  })
  // What had the focus is gone.
  useLayoutEffect(() => {
    if (step !== 'typing') status.current?.focus()
    if (step !== 'typing' || (message === '' && !words.isForgotten)) return
    if (isWrong || words.isForgotten) words.lead?.()
    else choice.current?.focus()
  }, [step])

  const typeAgain = (message: string, isWrong = false, isFile = false) => {
    isOfFile.current = isFile
    setMessage(message)
    setWrong(isWrong)
    setStep('typing')
  }
  const start = async () => {
    if (!words.isComplete.peek()) return
    if (!file) {
      isOfFile.current = true
      setMessage(text('site_backup_file_missing'))
      return choice.current?.focus()
    }
    const visit = left.current
    setStep('waiting')
    let outcome: ImportOutcome | null = null
    try {
      const isAllowed = await allowedIfMissing()
      // Left alone meanwhile, they are forgotten, which their place says.
      if (!isAllowed || !words.isComplete.peek()) return visit === left.current ? typeAgain('') : undefined
      outcome = await importBackup(file, words.all)
      if (outcome.kind === 'done') void sendChanges()
    } catch (error) {
      console.warn('The backup was not imported', error instanceof Error ? error.name : error)
    }
    if (visit !== left.current) return
    if (!outcome) return typeAgain(text('vault_backup_failed'), false, true)
    if (outcome.kind === 'done') {
      words.clear()
      setMessage([text('vault_backup_imported'), outcome.isOld && text('site_backup_old'), outcome.isPartial && text('site_backup_partial')].filter(Boolean).join(' '))
      return setStep('done')
    }
    if (outcome.kind === 'wordCount' || outcome.kind === 'unknownWord' || outcome.kind === 'checksum') return typeAgain(told(outcome), true)
    typeAgain(text(problems[outcome.kind]), false, outcome.kind !== 'notOpened')
  }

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
          void start()
        }}
      >
        <p class="hint">{text('site_backup_import_about')}</p>
        {/* Any file: phones grey out those whose type they do not know. Without a name, it is in no request either. */}
        <input
          ref={chooser}
          type="file"
          hidden
          onChange={(event) => {
            const chosen = event.currentTarget.files?.[0]
            // The same one may be chosen again, once changed.
            event.currentTarget.value = ''
            if (!chosen) return
            setFile(chosen)
            setMessage('')
          }}
        />
        {file && <p class="name">{file.name}</p>}
        <button ref={choice} type="button" class="secondary" aria-describedby="words-message" onClick={() => chooser.current?.click()}>
          {text('site_backup_file_choose')}
        </button>
        <WordsField words={words} label={text('site_words_label')} about={text('site_backup_words_about')} isWrong={isWrong} go={text('vault_backup_import')} onChange={nothingSaid} />
      </form>
      {step === 'done' && (
        <a class="secondary" href={addresses.vault}>
          {text('vault_title')}
        </a>
      )}
    </>
  )
}
