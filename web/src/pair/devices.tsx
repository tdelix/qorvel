import { useLayoutEffect, useRef, useState } from 'preact/hooks'
import { recoveryIdentifier, type Identifier } from '../crypto/identifier.ts'
import type { KeyringDevice } from '../crypto/keyring-body.ts'
import { text } from '../language.ts'
import { Sheet } from '../sheet.tsx'
import type { Places } from '../sync/places.ts'
import type { TakenOut } from '../sync/taken-out.ts'
import { answered, takenAlong, type Answers } from './answers.ts'
import { unquoted } from './shown-name.ts'

/**
 * The devices of a vault before the 24 words sign, with what is proposed for each, which the user may change. Past what nobody reads nothing is proposed: each is answered for by one of two choices. One that was taken
 * out already keeps its place only once that is confirmed, and so does each one that let in the device by which this browser was taken out, though it is ticked: the button asks first,
 * about one after the other. One that loses its place takes along those that it let in: each is said to be so, and keeps its own once that is confirmed. `about` says what losing it does, and
 * the button `go` hands those that do to `onGo`, with all that was said, which is what is shown first when it is given as `former`.
 */
export function Devices({ places, former, about, go, onGo }: { places: Places; former?: Answers | null; about: string; go: string; onGo(without: Set<Identifier>, answers: Answers): void }) {
  const { devices, known, returning, guests, isEndUnreadable, isUnlikeHeld, takenOut } = places
  const [answers, setAnswers] = useState<Answers>(
    () => former ?? { without: places.leaving, along: new Set(), confirmed: new Set([...places.confirmed].filter((name) => !places.leaving.has(name))), unanswered: new Set(isEndUnreadable ? [...places.leaving].filter((name) => !places.answered.has(name)) : []) },
  )
  const { without, unanswered } = answers
  const along = takenAlong(places, answers)
  const isDoubtful = (name: Identifier) => returning.has(name) || guests.has(name) || !!takenOut?.suspects.has(name) || !!takenOut?.letInBy.includes(name) || along.has(name)
  const [toConfirm, setToConfirm] = useState<KeyringDevice | null>(null)
  const [isAsked, setIsAsked] = useState(false)
  /** Those that let in whoever took this browser out, and that were not answered for yet. */
  const [toAsk, setToAsk] = useState<ReadonlySet<Identifier>>(() => new Set(takenOut?.letInBy.filter((name) => !answers.confirmed.has(name))))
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
    const next = answered(places, answers, identifier, isKept, isKept && isDoubtful(identifier))
    const left = new Set([...toAsk].filter((name) => name !== identifier))
    setAnswers(next)
    setToAsk(left)
    if (isInTurn) askNext(left, next.without)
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
    if (first < 0) return askNext(toAsk, without) ? undefined : onGo(new Set(without), answers)
    setIsAsked(true)
    list.current!.children[first]!.querySelector('input')!.focus()
  }
  const whyAsked = (name: Identifier) => {
    if (returning.has(name)) return 'vault_device_put_back_about'
    if (guests.has(name)) return 'site_code_put_back_guest'
    if (takenOut?.suspects.has(name)) return 'vault_device_put_back_suspect'
    return takenOut?.letInBy.includes(name) ? 'vault_device_put_back_let_in' : 'site_code_put_back_guest'
  }
  const noteOf = ({ identifier }: KeyringDevice) => (returning.has(identifier) ? text('vault_device_returning') : guests.has(identifier) || along.has(identifier) ? text('site_code_guest') : null)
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
      <p>{isEndUnreadable ? text('vault_storage_answer_about') : about}</p>
      {places.isBack && <p>{text('site_words_back')}</p>}
      <ul ref={list} class="ticks">
        {devices.map((device) => (
          <li key={device.identifier}>
            {isEndUnreadable ? (
              <Choice device={device} addedBy={addedBy(device, known)} note={noteOf(device)} isKept={unanswered.has(device.identifier) ? null : !without.has(device.identifier)} answer={answer} />
            ) : (
              <Tick device={device} addedBy={addedBy(device, known)} note={noteOf(device)} isKept={!without.has(device.identifier)} answer={answer} />
            )}
          </li>
        ))}
        {[...(places.here ? [places.here] : []), ...places.gone].map((device) => (
          <li key={device.identifier}>
            <Tick device={device} addedBy={addedBy(device, known)} note={text(device === places.here ? 'vault_devices_this' : 'site_code_leaving')} isKept={device === places.here} />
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
          <p>{text(whyAsked(toConfirm.identifier))}</p>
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

/** Why some lose their place unasked and how to keep them, then who had let in the one that this comes from. */
function whoTookOut({ by, suspects }: TakenOut, known: readonly KeyringDevice[]): string {
  const what = suspects.has(by.identifier) ? 'vault_storage_taken_out' : suspects.size > 0 ? 'vault_storage_taken_out_let_in' : 'vault_storage_taken_out_by'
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
function Tick({ device, addedBy, note, isKept, answer }: { device: KeyringDevice; addedBy: string | null; note: string | null; isKept: boolean; answer?: Answer }) {
  return (
    <label>
      <input type="checkbox" checked={isKept} disabled={!answer} onChange={() => answer?.(device, !isKept)} />
      <span>
        <b class="name">{unquoted(device.name)}</b>
        {addedBy && <small>{addedBy}</small>}
        <small class={isKept ? undefined : 'lost'}>{text(isKept ? 'vault_restore_kept' : 'vault_restore_removed')}</small>
        {note && <small>{note}</small>}
      </span>
    </label>
  )
}

function Choice({ device, addedBy, note, isKept, answer }: { device: KeyringDevice; addedBy: string | null; note: string | null; isKept: boolean | null; answer: Answer }) {
  return (
    <fieldset>
      <legend>
        <b class="name">{unquoted(device.name)}</b>
        {addedBy && <small>{addedBy}</small>}
        {note && <small>{note}</small>}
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
