import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import { placeOfWord } from '../crypto/recovery-code.ts'
import { recoveryIdentifier, type Identifier } from '../crypto/identifier.ts'
import type { KeyringDevice } from '../crypto/keyring-body.ts'
import { deviceName } from '../device-name.ts'
import { text } from '../language.ts'
import { addresses } from '../navigation.ts'
import { findByWords, WordsVault, type JoinIssue, type WordsIssue } from '../sync/join-by-words.ts'
import { sending } from '../sync/sending.ts'
import type { TakenOut } from '../sync/taken-out.ts'
import { useUnderWay } from '../under-way.ts'
import { unquoted } from './shown-name.ts'
import { Sheet } from '../sheet.tsx'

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
    const isWrong = ['wordCount', 'unknownWord', 'checksum', 'formerWords'].includes(given.kind)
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

/**
 * Those of `vault`, with what is proposed for each, which the user may change. Past what nobody reads nothing is proposed: each is answered for by one of two choices. One that was taken
 * out already keeps its place only once that is confirmed, and so does each one that let in the device by which this browser was taken out, though it is ticked: the button asks first,
 * about one after the other.
 */
function Devices({ vault, onJoin }: { vault: WordsVault; onJoin(without: Set<Identifier>): void }) {
  const { devices, returning, isEndUnreadable, isUnlikeHeld, takenOut } = vault
  const isDoubtful = (name: Identifier) => returning.has(name) || !!takenOut?.suspects.has(name) || !!takenOut?.letInBy.includes(name)
  const known = vault.found.keyring.body.devices
  const [without, setWithout] = useState<ReadonlySet<Identifier>>(vault.leaving)
  const [unanswered, setUnanswered] = useState<ReadonlySet<Identifier>>(() => new Set(isEndUnreadable ? [...vault.leaving].filter((name) => !vault.answered.has(name)) : []))
  const [toConfirm, setToConfirm] = useState<KeyringDevice | null>(null)
  const [isAsked, setIsAsked] = useState(false)
  /** Those that let in whoever took this browser out, and that were not answered for yet. */
  const [toAsk, setToAsk] = useState<ReadonlySet<Identifier>>(() => new Set(takenOut?.letInBy))
  /** The question that is there came by the button: the next one follows its answer. */
  const [isInTurn, setIsInTurn] = useState(false)
  const title = useRef<HTMLHeadingElement>(null)
  const list = useRef<HTMLUListElement>(null)
  useLayoutEffect(() => title.current?.focus(), [])
  /** Asks about the next one that keeps its place, of `left`; false when there is none. */
  const askNext = (left: ReadonlySet<Identifier>, out: ReadonlySet<Identifier>): boolean => {
    const next = takenOut?.letInBy.find((name) => left.has(name) && !out.has(name))
    setToConfirm(devices.find(({ identifier }) => identifier === next) ?? null)
    setIsInTurn(next !== undefined)
    return next !== undefined
  }
  const settle = ({ identifier }: KeyringDevice, isKept: boolean) => {
    const [out, left] = [isKept ? less(without, identifier) : new Set([...without, identifier]), less(toAsk, identifier)]
    setWithout(out)
    setUnanswered(less(unanswered, identifier))
    setToAsk(left)
    if (isInTurn) askNext(left, out)
    else setToConfirm(null)
  }
  /** Nothing is said of it: what goes on after the button asks again. */
  const leaveQuestion = () => {
    setToConfirm(null)
    setIsInTurn(false)
  }
  const answer = (device: KeyringDevice, isKept: boolean) =>
    isKept && isDoubtful(device.identifier) && without.has(device.identifier) ? setToConfirm(device) : settle(device, isKept)
  const join = () => {
    const first = devices.findIndex(({ identifier }) => unanswered.has(identifier))
    if (first < 0) return askNext(toAsk, without) ? undefined : onJoin(new Set(without))
    setIsAsked(true)
    list.current!.children[first]!.querySelector('input')!.focus()
  }
  return (
    <>
      <h2 ref={title} tabIndex={-1}>
        {text('vault_restore_devices')}
      </h2>
      {isEndUnreadable && <p>{text('vault_storage_spoiled_about')}</p>}
      {isUnlikeHeld && <p>{text('vault_storage_unlike_held')}</p>}
      {takenOut && <p>{whoTookOut(takenOut, known)}</p>}
      {returning.size > 0 && (
        <p>
          {text(
            'vault_storage_returning',
            devices
              .filter(({ identifier }) => returning.has(identifier))
              .map(({ name }) => unquoted(name))
              .join(', '),
          )}
        </p>
      )}
      <p>{text(isEndUnreadable ? 'vault_storage_answer_about' : 'site_words_devices_about')}</p>
      {vault.found.own && <p>{text('site_words_back')}</p>}
      <ul ref={list} class="ticks">
        {devices.map((device) => (
          <li key={device.identifier}>
            {isEndUnreadable ? (
              <Choice device={device} addedBy={addedBy(device, known)} isBack={returning.has(device.identifier)} isKept={unanswered.has(device.identifier) ? null : !without.has(device.identifier)} answer={answer} />
            ) : (
              <Tick device={device} addedBy={addedBy(device, known)} isBack={returning.has(device.identifier)} isKept={!without.has(device.identifier)} answer={answer} />
            )}
          </li>
        ))}
      </ul>
      {isAsked && unanswered.size > 0 && (
        <p class="message" role="alert">
          {text('vault_devices_unanswered')}
        </p>
      )}
      <button type="button" class="primary" onClick={join}>
        {text('vault_storage_go')}
      </button>
      {toConfirm && (
        <Sheet key={toConfirm.identifier} title={text('vault_device_put_back', unquoted(toConfirm.name))} leave={text('vault_device_put_back_no')} isCareful close={leaveQuestion} onLeave={() => settle(toConfirm, false)}>
          <p>{[toConfirm.platform, addedBy(toConfirm, known)].filter(Boolean).join(' · ')}</p>
          {devices.some((device) => device !== toConfirm && isLike(device, toConfirm)) && <p>{text('vault_device_same_name')}</p>}
          <p>{text(returning.has(toConfirm.identifier) ? 'vault_device_put_back_about' : takenOut?.suspects.has(toConfirm.identifier) ? 'vault_device_put_back_suspect' : 'vault_device_put_back_let_in')}</p>
          <button type="button" class="secondary" onClick={() => settle(toConfirm, true)}>
            {text('vault_device_put_back_yes')}
          </button>
        </Sheet>
      )}
    </>
  )
}

/** Whether they would be taken for one another at a glance. */
const isLike = (one: KeyringDevice, other: KeyringDevice) => unquoted(one.name).trim().toLowerCase() === unquoted(other.name).trim().toLowerCase()

const less = (all: ReadonlySet<Identifier>, one: Identifier) => new Set([...all].filter((name) => name !== one))

/** Why some lose their place unasked and how to keep them, then who had let in the one that this comes from. */
function whoTookOut({ by, suspects }: TakenOut, known: KeyringDevice[]): string {
  const what = suspects.has(by.identifier) ? 'vault_storage_taken_out' : suspects.size > 0 ? 'vault_storage_taken_out_let_in' : 'vault_storage_taken_out_by'
  const adder = known.find(({ identifier }) => identifier === by.addedBy)
  const name = unquoted(by.name)
  const added = by.addedBy === recoveryIdentifier ? text('vault_storage_taken_out_added_with_words', name) : adder && text('vault_storage_taken_out_added_by', name, unquoted(adder.name))
  return [text(what, name), added].filter(Boolean).join(' ')
}

/** Who let `device` in, by a name that it chose itself; null when `known` has nobody of that identifier. */
function addedBy(device: KeyringDevice, known: KeyringDevice[]): string | null {
  if (device.addedBy === recoveryIdentifier) return text('vault_device_added_with_words')
  const by = known.find(({ identifier }) => identifier === device.addedBy)
  return by ? text('vault_device_added_by', unquoted(by.name)) : null
}

type Place<Kept> = { device: KeyringDevice; addedBy: string | null; isBack: boolean; isKept: Kept; answer(device: KeyringDevice, isKept: boolean): void }

function Tick({ device, addedBy, isBack, isKept, answer }: Place<boolean>) {
  return (
    <label>
      <input type="checkbox" checked={isKept} onChange={() => answer(device, !isKept)} />
      <span>
        <b class="name">{unquoted(device.name)}</b>
        {addedBy && <small>{addedBy}</small>}
        <small class={isKept ? undefined : 'lost'}>{text(isKept ? 'vault_restore_kept' : 'vault_restore_removed')}</small>
        {isBack && <small>{text('vault_device_returning')}</small>}
      </span>
    </label>
  )
}

function Choice({ device, addedBy, isBack, isKept, answer }: Place<boolean | null>) {
  return (
    <fieldset>
      <legend>
        <b class="name">{unquoted(device.name)}</b>
        {addedBy && <small>{addedBy}</small>}
        {isBack && <small>{text('vault_device_returning')}</small>}
        {isKept === null && <small>{text('vault_device_unanswered')}</small>}
      </legend>
      {[true, false].map((isThis) => (
        <label key={isThis}>
          <input type="radio" name={device.identifier} checked={isKept === isThis} onChange={() => answer(device, isThis)} />
          <span>{text(isThis ? 'vault_restore_kept' : 'vault_restore_removed')}</span>
        </label>
      ))}
    </fieldset>
  )
}
