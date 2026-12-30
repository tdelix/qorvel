import { useLayoutEffect, useRef, useState } from 'preact/hooks'
import { recoveryIdentifier, type Identifier } from '../crypto/identifier.ts'
import type { KeyringDevice } from '../crypto/keyring-body.ts'
import type { Doubt } from '../devices/confirmed.ts'
import { accessOf } from '../devices/refused.ts'
import { text } from '../language.ts'
import { Sheet } from '../sheet.tsx'
import type { Places } from '../sync/places.ts'
import type { TakenOut } from '../sync/taken-out.ts'
import { answered, doubtsOf, firstAnswers, isByChoice, owedTo, takenAlong, toAskOf, type Answers } from './answers.ts'
import { unquoted } from './shown-name.ts'

/**
 * The devices of a vault before the 24 words sign, with what is proposed for each, which the user may change. Past what nobody reads nothing is proposed: each is answered for by one of two choices. One that was taken
 * out already keeps its place only once that is confirmed, and so does each one that let in the device by which this browser was taken out, though it is ticked: the button asks first,
 * about one after the other. One that loses its place takes along those that it let in: each is said to be so, and keeps its own once that is confirmed,
 * but for one that a yes was said of about something else, which the button asks about again. `about` says what losing it does, and
 * the button `go` hands those that do to `onGo`, with all that was said, which is what is shown first when it is given as `former`. `onAnswer` is told all that was said at each answer.
 */
export function Devices({ places, former, about, go, onGo, onAnswer }: { places: Places; former?: Answers | null; about: string; go: string; onGo(without: Set<Identifier>, answers: Answers): void; onAnswer?(answers: Answers): void }) {
  const { devices, known, returning, guests, refused, isEndUnreadable, isUnlikeHeld, takenOut } = places
  const [answers, setAnswers] = useState<Answers>(() => former ?? firstAnswers(places))
  const { without, unanswered } = answers
  const along = takenAlong(places, answers)
  const isDoubtful = (name: Identifier) => doubtsOf(places, answers, name).length > 0
  const [toConfirm, setToConfirm] = useState<KeyringDevice | null>(null)
  const [isAsked, setIsAsked] = useState(false)
  /** The question that is there came by the button: the next one follows its answer. */
  const [isInTurn, setIsInTurn] = useState(false)
  const title = useRef<HTMLHeadingElement>(null)
  const list = useRef<HTMLUListElement>(null)
  useLayoutEffect(() => title.current?.focus(), [])
  /** Asks about the next one that `answers` leave to be asked about; false when there is none. */
  const askNext = (answers: Answers): boolean => {
    const next = toAskOf(places, answers)[0]
    setToConfirm(devices.find(({ identifier }) => identifier === next) ?? null)
    setIsInTurn(next !== undefined)
    return next !== undefined
  }
  const settle = ({ identifier }: KeyringDevice, isKept: boolean) => {
    // A yes is to the question that is there, and to nothing without one.
    const next = answered(places, answers, identifier, isKept, toConfirm ? doubtsOf(places, answers, identifier) : [])
    setAnswers(next)
    onAnswer?.(next)
    if (isInTurn) askNext(next)
    else setToConfirm(null)
  }
  /** Nothing is said of it: what goes on after the button asks again. */
  const leaveQuestion = () => {
    setToConfirm(null)
    setIsInTurn(false)
  }
  const answer = (device: KeyringDevice, isKept: boolean) =>
    isKept && isDoubtful(device.identifier) && without.has(device.identifier) ? setToConfirm(device) : settle(device, isKept)
  const goOn = () => {
    const first = devices.findIndex(({ identifier }) => unanswered.has(identifier))
    if (first < 0) return askNext(answers) ? undefined : onGo(new Set(without), answers)
    setIsAsked(true)
    list.current!.children[first]!.querySelector('input')!.focus()
  }
  /** All that a yes answers. */
  const whyAsked = (name: Identifier) => {
    const doubts = doubtsOf(places, answers, name)
    const back = [...without].filter((other) => returning.has(other))
    // Of a suspect, that it came by another one is said already.
    const isSaid = doubts.includes('suspect') && !owedTo(places, back).has(name)
    return doubts.flatMap((doubt) => (doubt !== 'guest' || isByChoice(places, answers, name) ? [asked[doubt]] : isSaid ? [] : ['site_code_guest' as const]))
  }
  const notesOf = ({ identifier }: KeyringDevice): string[] => {
    const why = returning.has(identifier) ? text('vault_device_returning') : guests.has(identifier) || along.has(identifier) ? text('site_code_guest') : null
    const access = without.has(identifier) ? null : accessOf(identifier, refused)
    return [why, access].filter((note) => note !== null)
  }
  return (
    <>
      <h2 ref={title} tabIndex={-1}>
        {text('vault_restore_devices')}
      </h2>
      {isEndUnreadable && <p>{text('vault_storage_spoiled_about')}</p>}
      {isUnlikeHeld && <p>{text('vault_storage_unlike_held')}</p>}
      {takenOut && <p>{whoTookOut(takenOut, known, without)}</p>}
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
      <p>{isEndUnreadable ? text('vault_storage_answer_about') : about}</p>
      {places.isBack && <p>{text('site_words_back')}</p>}
      <ul ref={list} class="ticks">
        {devices.map((device) => (
          <li key={device.identifier}>
            {isEndUnreadable ? (
              <Choice device={device} addedBy={addedBy(device, known)} notes={notesOf(device)} isKept={unanswered.has(device.identifier) ? null : !without.has(device.identifier)} answer={answer} />
            ) : (
              <Tick device={device} addedBy={addedBy(device, known)} notes={notesOf(device)} isKept={!without.has(device.identifier)} answer={answer} />
            )}
          </li>
        ))}
        {[...(places.here ? [places.here] : []), ...places.gone].map((device) => (
          <li key={device.identifier}>
            <Tick device={device} addedBy={addedBy(device, known)} notes={[text(device === places.here ? 'vault_devices_this' : 'site_code_leaving')]} isKept={device === places.here} />
          </li>
        ))}
      </ul>
      {isAsked && unanswered.size > 0 && (
        <p class="message" role="alert">
          {text('vault_devices_unanswered')}
        </p>
      )}
      <button type="button" class="primary" onClick={goOn}>
        {go}
      </button>
      {toConfirm && (
        <Sheet key={toConfirm.identifier} title={text('vault_device_put_back', unquoted(toConfirm.name))} leave={text('vault_device_put_back_no')} isCareful close={leaveQuestion} onLeave={() => settle(toConfirm, false)}>
          <p>{[toConfirm.platform, addedBy(toConfirm, known)].filter(Boolean).join(' · ')}</p>
          {devices.some((device) => device !== toConfirm && isLike(device, toConfirm)) && <p>{text('vault_device_same_name')}</p>}
          {whyAsked(toConfirm.identifier).map((why) => (
            <p key={why}>{text(why)}</p>
          ))}
          {accessOf(toConfirm.identifier, refused) && <p>{accessOf(toConfirm.identifier, refused)}</p>}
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

const asked = {
  returning: 'vault_device_put_back_about',
  guest: 'site_code_put_back_guest',
  remover: 'vault_device_put_back_remover',
  suspect: 'vault_device_put_back_by_remover',
  letIn: 'vault_device_put_back_let_in',
} as const satisfies Record<Doubt, string>

/** Why some lose their place unasked and how to keep them, for as long as they are all in `without`, then who had let in the one that this comes from. */
function whoTookOut({ by, suspects }: TakenOut, known: readonly KeyringDevice[], without: ReadonlySet<Identifier>): string {
  const theirs = [...suspects].filter((name) => name !== by.identifier)
  const areAllOut = theirs.every((name) => without.has(name))
  const isOut = suspects.has(by.identifier) && without.has(by.identifier)
  const what = areAllOut && isOut ? 'vault_storage_taken_out' : areAllOut && theirs.length > 0 ? 'vault_storage_taken_out_let_in' : 'vault_storage_taken_out_by'
  const adder = known.find(({ identifier }) => identifier === by.addedBy)
  const name = unquoted(by.name)
  const added = by.addedBy === recoveryIdentifier ? text('vault_storage_taken_out_added_with_words', name) : adder && text('vault_storage_taken_out_added_by', name, unquoted(adder.name))
  return [text(what, name), added].filter(Boolean).join(' ')
}

/** Who let `device` in, by a name that it chose itself; null when `known` has nobody of that identifier. */
function addedBy(device: KeyringDevice, known: readonly KeyringDevice[]): string | null {
  if (device.addedBy === recoveryIdentifier) return text('vault_device_added_with_words')
  const by = known.find(({ identifier }) => identifier === device.addedBy)
  return by ? text('vault_device_added_by', unquoted(by.name)) : null
}

type Answer = (device: KeyringDevice, isKept: boolean) => void

/** Without `answer`, it is not for the user to change. */
function Tick({ device, addedBy, notes, isKept, answer }: { device: KeyringDevice; addedBy: string | null; notes: readonly string[]; isKept: boolean; answer?: Answer }) {
  return (
    <label>
      <input type="checkbox" checked={isKept} disabled={!answer} onChange={() => answer?.(device, !isKept)} />
      <span>
        <b class="name">{unquoted(device.name)}</b>
        {addedBy && <small>{addedBy}</small>}
        <small class={isKept ? undefined : 'lost'}>{text(isKept ? 'vault_restore_kept' : 'vault_restore_removed')}</small>
        {notes.map((note) => (
          <small key={note}>{note}</small>
        ))}
      </span>
    </label>
  )
}

function Choice({ device, addedBy, notes, isKept, answer }: { device: KeyringDevice; addedBy: string | null; notes: readonly string[]; isKept: boolean | null; answer: Answer }) {
  return (
    <fieldset>
      <legend>
        <b class="name">{unquoted(device.name)}</b>
        {addedBy && <small>{addedBy}</small>}
        {notes.map((note) => (
          <small key={note}>{note}</small>
        ))}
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
