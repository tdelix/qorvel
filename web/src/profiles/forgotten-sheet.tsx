import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import { WrongClock } from '../clock.ts'
import { text } from '../language.ts'
import { TypedWords } from '../pair/typed-words.ts'
import { WordsField } from '../pair/words-field.tsx'
import { Sheet } from '../sheet.tsx'
import { useLeaving, useUnderWay } from '../under-way.ts'
import { tryWords, wordsState, wordsWaitLeft, type WordsPass, type WordsState } from './forgotten.ts'
import { givePinByWords, profilesNow, visitNow } from './lock.ts'
import type { KeptPin } from './pin.ts'
import { nameOfProfile, type ProfileDetail } from './profile-detail.ts'
import { NewPinSheet } from './profile-sheets.tsx'

const minute = 60_000

/** Rounded up, for it to be told again each minute and no more. */
export const waiting = (millis: number): string => text('pin_wait', Math.ceil(millis / minute))

/** `asked` are the profiles whose PIN may be the one that was forgotten, and `hasOther` whether another adult may give the only one a new PIN. */
type Known = { words: WordsState; asked: ProfileDetail[]; hasOther: boolean }
type Step = { kind: 'start'; problem?: string } | { kind: 'words'; of: ProfileDetail } | { kind: 'new'; of: ProfileDetail; pass: WordsPass } | { kind: 'saving' | 'saved' }

const whyNot = { out: 'site_pin_forgotten_removed', inPart: 'site_pin_forgotten_part', none: 'pin_failed' } as const satisfies Record<Exclude<WordsState, 'asked'>, string>

/** What to do about a forgotten PIN, that of one of the profiles `of`, any of them when it is null. The words give a new one, and `close` leads back to where it is to be typed. */
export function ForgottenSheet({ of, close }: { of: ProfileDetail[] | null; close(): void }) {
  const [step, go] = useState<Step>({ kind: 'start' })
  const [known, setKnown] = useState<Known | 'failed' | null>(null)
  const look = async () => {
    const [words, profiles] = [await wordsState(), await profilesNow()]
    const asked = profiles.filter(({ id, pin }) => pin && (of === null || of.some((one) => one.id === id)))
    setKnown({ words, asked, hasOther: asked.length === 1 && profiles.some(({ id, isChild, pin }) => id !== asked[0]!.id && !isChild && pin) })
  }
  useEffect(() => {
    if (step.kind !== 'start') return
    look().catch((error: unknown) => {
      console.warn('What gives a new PIN could not be read', error instanceof Error ? error.name : 'unknown')
      setKnown('failed')
    })
  }, [step.kind])
  const isSaving = useRef(false)
  const [visit] = useState(() => visitNow.peek())
  // Whoever comes back to the page may be somebody else: neither the words nor what they gave wait there. What became of a new PIN that was being saved, which tells nothing of it, does.
  const leave = () => {
    if (isSaving.current) go({ kind: 'saving' })
    else if (step.kind !== 'saved') close()
  }
  useLeaving((isPage) => isPage && leave())
  const leaving = useRef(leave)
  leaving.current = leave
  useEffect(() => {
    const look = () => document.visibilityState === 'hidden' && leaving.current()
    document.addEventListener('visibilitychange', look)
    const endVisit = visitNow.subscribe((now) => now !== visit && leaving.current())
    return () => {
      document.removeEventListener('visibilitychange', look)
      endVisit()
    }
  }, [])
  const start = (problem?: string) => go({ kind: 'start', ...(problem !== undefined && { problem }) })

  if (step.kind === 'words') return <WordsAsked of={step.of} visit={visit} onRight={(pass) => go({ kind: 'new', of: step.of, pass })} onEnd={start} />
  if (step.kind === 'new') {
    const save = async (kept: KeptPin) => {
      isSaving.current = true
      try {
        if (await givePinByWords(step.pass, kept)) return go({ kind: 'saved' })
        start(text('pin_forgotten_not_saved'))
      } catch (error) {
        console.warn('The new PIN was not kept', error instanceof Error ? error.name : 'unknown')
        start(text(error instanceof WrongClock ? 'organize_wrong_time' : 'pin_forgotten_not_saved'))
      } finally {
        isSaving.current = false
      }
    }
    return <NewPinSheet key="new" name={nameOfProfile(step.of)} save={save} close={() => start()} />
  }
  if (step.kind === 'saved')
    return (
      <Sheet key="saved" title={text('pin_forgotten_title')} leave={text('update_close')} close={close}>
        <p role="status">{text('profiles_pin_saved')}</p>
      </Sheet>
    )
  if (step.kind !== 'start' || !known) return null
  const { words, asked, hasOther } = known === 'failed' ? { words: 'none' as const, asked: [], hasOther: false } : known
  const isOne = asked.length === 1
  return (
    <Sheet key="start" title={text('pin_forgotten_title')} leave={text('update_close')} close={close}>
      <p class="wrong" role="alert">
        {step.problem}
      </p>
      <p>{text(words === 'asked' ? 'pin_forgotten_words' : whyNot[words])}</p>
      {words === 'asked' && !isOne && <p>{text('site_pin_forgotten_whose')}</p>}
      {words === 'asked' &&
        asked.map((one) => (
          <button key={one.id} type="button" class="primary" onClick={() => go({ kind: 'words', of: one })}>
            {isOne ? text('pin_forgotten_words_use') : nameOfProfile(one)}
          </button>
        ))}
      {hasOther && <p class="hint">{text('site_pin_forgotten_other')}</p>}
    </Sheet>
  )
}

/** Asks for the words, that are in its memory alone and go with it. `onEnd` is told why they are not asked for any more, if they are not. */
function WordsAsked({ of, visit, onRight, onEnd }: { of: ProfileDetail; visit: number; onRight(pass: WordsPass): void; onEnd(why?: string): void }) {
  const [words] = useState(() => new TypedWords())
  const status = useRef<HTMLParagraphElement>(null)
  const [message, setMessage] = useState<{ said: string; isWrong: boolean } | null>(null)
  /** How many times something was said. */
  const [times, setTimes] = useState(0)
  /** How long none are looked at: it is told in the place of the message. */
  const [wait, setWait] = useState(0)
  const isTrying = useRef(false)
  const isLeft = useRef(false)
  useUnderWay()
  useLayoutEffect(() => words.lead!(), [])
  useLeaving(() => {
    isLeft.current = true
    words.clear()
  })
  useEffect(() => {
    if (wait === 0) return void wordsWaitLeft().then((left) => !isLeft.current && setWait(left), () => {})
    // Until what is told changes. The clock says the rest, which the device may have slept through.
    const timer = setTimeout(() => void wordsWaitLeft().then((left) => !isLeft.current && setWait(left), () => {}), wait % minute || minute)
    return () => clearTimeout(timer)
  }, [wait])
  // In large texts, going back to the words alone would leave it above what is in sight.
  useLayoutEffect(() => {
    if (times > 0) status.current!.scrollIntoView({ block: 'nearest' })
  }, [times])
  /** Null for the wait alone, which goes once it is over. */
  const say = (said: string | null, isWrong = false) => {
    setMessage(said === null ? null : { said, isWrong })
    setTimes((times) => times + 1)
    words.lead?.()
  }
  const go = async () => {
    // Less than 24 are no try.
    if (isTrying.current || !words.isComplete.peek()) return
    isTrying.current = true
    // For the same thing to be read aloud again.
    setMessage(null)
    try {
      const tried = await tryWords(of.id, visit, words.all)
      if (isLeft.current) return
      if (tried.kind === 'right') return onRight(tried.pass)
      if (tried.kind === 'notAsked') return onEnd()
      setWait(tried.millis)
      // Those of a wait were not looked at.
      if (tried.kind === 'waiting') say(null)
      else say(text('site_pin_forgotten_wrong'), true)
    } catch (error) {
      console.warn('The words could not be looked at', error instanceof Error ? error.name : 'unknown')
      if (!isLeft.current) say(text('pin_failed'))
    } finally {
      isTrying.current = false
    }
  }
  return (
    <Sheet key="words" title={text('pin_forgotten_words_title')} close={() => onEnd()} isKept>
      <form
        class="field"
        autocomplete="off"
        noValidate
        onSubmit={(event) => {
          event.preventDefault()
          void go()
        }}
      >
        <p class="about">{text('pin_new_of', nameOfProfile(of))}</p>
        <p ref={status} id="pin-words-message" class="wrong" role="status">
          {wait > 0 ? waiting(wait) : message?.said}
        </p>
        <WordsField id="pin-words" words={words} label={text('site_words_label')} about={text('site_words_about')} isWrong={message?.isWrong === true} go={text('vault_storage_next')} onChange={() => setMessage(null)} />
      </form>
    </Sheet>
  )
}
