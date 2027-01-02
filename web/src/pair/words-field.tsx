import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import { recoveryWordCount, wordsPasted, wordsStartingWith } from '../crypto/recovery-code.ts'
import { text } from '../language.ts'
import { gestures } from '../profiles/lock.ts'
import type { TypedWords } from './typed-words.ts'

/** As in the app: past that many, another letter is quicker. */
const suggested = 5
/** What was typed waits no longer than that for whoever typed it. */
const longestIdleMillis = 10 * 60_000
const lookEveryMillis = 30_000
const between = /[\s\u0085\p{Z}]/u
/** Not one word alone: they may have a comma between them, and nothing else. */
const isMany = (typed: string): boolean => wordsPasted(typed) !== null || between.test(typed.trim())
const lettersOf = (typed: string): string => typed.replace(/\p{Cf}/gu, '').trim().toLowerCase()

/**
 * Where the 24 words are typed, one after the other, as in the app: the first letters, then one of the words that they leave. Once they are all there, they are shown to be compared with the paper,
 * and `go` sends them. What is wrong with them is told by the element `words-message`, or by that of another `id`: there may be one over another. Without a name, no field is in a request that a
 * browser would make of the form by itself. Whoever has all of them elsewhere pastes them. What was said of them holds no more at `onChange`.
 */
export function WordsField({ id = 'words', words, label, about, isWrong, go, onChange }: { id?: string; words: TypedWords; label: string; about: string; isWrong: boolean; go: string; onChange(): void }) {
  const group = useRef<HTMLDivElement>(null)
  const typing = useRef<HTMLDivElement>(null)
  const field = useRef<HTMLInputElement>(null)
  const review = useRef<HTMLDivElement>(null)
  const now = useRef<HTMLDivElement>(null)
  /** Which of those that are proposed the arrows are on. */
  const [chosen, setChosen] = useState<number | null>(null)
  /** The one of them all that Tab stops at, from 0: the arrows go through the others. */
  const [reached, setReached] = useState(0)
  const [isNotPasted, setNotPasted] = useState(false)
  /** Those that are there were, so that something else has them still. */
  const [isPasted, setPasted] = useState(false)
  const isHere = useRef(true)
  const { letters, given } = words
  const [place, isComplete] = [words.place.value, words.isComplete.value]
  const found = wordsStartingWith(letters).slice(0, suggested)

  const bringNow = () => now.current!.scrollIntoView({ block: 'nearest' })
  const showField = () => {
    field.current!.focus({ preventScroll: true })
    bringNow()
  }
  words.lead = () => {
    if (!words.isComplete.peek()) return showField()
    review.current!.querySelector('.primary')!.scrollIntoView({ block: 'nearest' })
    group.current!.focus()
  }
  words.changed = onChange
  useLayoutEffect(
    () => () => {
      isHere.current = false
      words.lead = words.changed = null
    },
    [],
  )
  useEffect(() => {
    // The keyboard of a phone comes after the focus, and takes its room from the page.
    const fit = () => document.activeElement === field.current && bringNow()
    addEventListener('resize', fit)
    return () => removeEventListener('resize', fit)
  }, [])
  useLayoutEffect(() => {
    if (given.length === 0) setPasted(false)
  }, [given])
  // Of what is typed, the field alone says how: in capitals or not.
  useLayoutEffect(() => {
    const its = field.current!
    if (lettersOf(its.value) !== letters) its.value = letters
  })

  const change = (act: () => void) => {
    const [wasCorrecting, wasComplete] = [words.isCorrecting.peek(), words.isComplete.peek()]
    act()
    setChosen(null)
    setNotPasted(false)
    // What is asked for next is in the same field, for the keyboard of a phone to stay as it is.
    if (!words.isComplete.peek()) return showField()
    setReached(0)
    if (wasComplete) return
    // Before the next frame: the field is there no more to have the focus.
    typing.current!.hidden = true
    review.current!.hidden = false
    if (wasCorrecting) review.current!.querySelector<HTMLElement>('.primary')!.focus()
    else {
      group.current!.focus({ preventScroll: true })
      group.current!.scrollIntoView({ block: 'nearest' })
    }
  }
  const choose = (word: string) => change(() => words.choose(word))
  const correct = (place: number) => {
    // At once: some phones open their keyboard for nothing that comes later.
    review.current!.hidden = true
    typing.current!.hidden = false
    change(() => words.correct(place))
  }
  const paste = (pasted: string) => {
    const all = wordsPasted(pasted)
    if (!all) return setNotPasted(true)
    change(() => words.replace(all))
    setPasted(true)
  }
  const pasteFromClipboard = async () => {
    try {
      const pasted = await navigator.clipboard.readText()
      if (isHere.current) paste(pasted)
    } catch {
      // The browser asked, and was told no. The field takes them still.
      if (isHere.current) words.lead?.()
    }
  }
  const type = (its: HTMLInputElement) => {
    setNotPasted(false)
    const typed = its.value
    // As the keyboard of a phone pastes them.
    if (isMany(typed)) {
      its.value = words.letters
      return paste(typed)
    }
    setChosen(null)
    words.type(lettersOf(typed))
    if (typed === typed.trim()) return
    its.value = words.letters
    // A space ends a word.
    if (words.meant !== null) choose(words.meant)
  }
  const press = (event: KeyboardEvent) => {
    // Many keyboards of phones compose whatever is typed: Enter is for the word there too, and the rest for them.
    if (event.isComposing && event.key !== 'Enter') return
    if (event.key === 'Enter') {
      // It sends nothing: there is a word to type still.
      event.preventDefault()
      const word = chosen === null ? words.meant : found[chosen]
      if (word) choose(word)
    } else if ((event.key === 'ArrowDown' || event.key === 'ArrowUp') && found.length > 0) {
      event.preventDefault()
      const step = event.key === 'ArrowDown' ? 1 : -1
      setChosen(chosen === null ? (step > 0 ? 0 : found.length - 1) : (chosen + step + found.length) % found.length)
    } else if (event.key === 'Backspace' && field.current!.value === '' && (place > 1 || words.isCorrecting.peek())) {
      event.preventDefault()
      // Held down to empty the field, it goes no further.
      if (!event.repeat) change(() => words.back())
    }
  }
  const goThrough = (event: KeyboardEvent) => {
    const all = [...review.current!.querySelectorAll<HTMLElement>('.given button')]
    const isFromRight = getComputedStyle(group.current!).direction === 'rtl'
    const columns = all.filter((one) => one.offsetTop === all[0]!.offsetTop).length
    const steps: Record<string, number> = { ArrowRight: isFromRight ? -1 : 1, ArrowLeft: isFromRight ? 1 : -1, ArrowDown: columns, ArrowUp: -columns, Home: -reached, End: all.length - 1 - reached }
    const step = steps[event.key]
    if (step === undefined || event.altKey || event.ctrlKey || event.metaKey) return
    event.preventDefault()
    all[reached + step]?.focus()
  }

  useEffect(() => {
    let typedAt = Date.now()
    const look = () => {
      if (Math.abs(Date.now() - typedAt) <= longestIdleMillis) return
      typedAt = Date.now()
      const hadFocus = group.current!.contains(document.activeElement)
      words.forget()
      if (!hadFocus) return
      review.current!.hidden = true
      typing.current!.hidden = false
      showField()
    }
    // Before what is touched does anything: a timer may be late, after a sleep above all.
    const touch = () => {
      look()
      typedAt = Date.now()
    }
    const looking = setInterval(look, lookEveryMillis)
    for (const gesture of gestures) document.addEventListener(gesture, touch, { capture: true, passive: true })
    document.addEventListener('visibilitychange', look)
    return () => {
      clearInterval(looking)
      for (const gesture of gestures) document.removeEventListener(gesture, touch, { capture: true })
      document.removeEventListener('visibilitychange', look)
    }
  }, [])

  const pasting = 'clipboard' in navigator && (
    <button type="button" class="secondary" onClick={() => void pasteFromClipboard()}>
      {text('vault_words_paste')}
    </button>
  )
  const notPasted = (
    <p class="wrong" role="alert">
      {isNotPasted ? text('vault_words_not_pasted') : words.isForgotten ? text('site_words_forgotten') : null}
    </p>
  )
  return (
    <div
      ref={group}
      id={`${id}-all`}
      class="words"
      // Whoever translates the page would be sent the words that are on it, those read aloud too.
      translate={false}
      role="group"
      tabIndex={-1}
      aria-labelledby={`${id}-label`}
      aria-describedby={`${id}-message ${isPasted ? `${id}-pasted ` : ''}${id}-about`}
      onPaste={(event) => {
        event.preventDefault()
        const pasted = event.clipboardData?.getData('text') ?? ''
        if (isComplete || isMany(pasted)) return paste(pasted)
        // One word alone, or the start of it.
        field.current!.setRangeText(pasted, field.current!.selectionStart!, field.current!.selectionEnd!, 'end')
        type(field.current!)
      }}
    >
      <p id={`${id}-label`} class="label">
        {label}
      </p>
      {/* The texts tell it. */}
      <div class="marks" aria-hidden="true">
        {Array.from({ length: recoveryWordCount }, (_, index) => (
          <i key={index} data-is={words.isGiven(index + 1) ? 'given' : index + 1 === place ? 'next' : undefined} />
        ))}
      </div>
      {notPasted}
      <div ref={typing} hidden={isComplete}>
        <div ref={now} class="now">
          <label for={id}>{text('vault_check_ask', place)}</label>
          <small id={`${id}-place`}>{text('vault_word_place', place, recoveryWordCount)}</small>
          <input
            ref={field}
            id={id}
            type="text"
            // English words, whatever the language of the page.
            lang="en"
            dir="ltr"
            // Neither the browser nor its spelling service is to keep or send them.
            autocomplete="off"
            autocapitalize="none"
            // So written, it is an attribute: as a property, that text would be a yes.
            autoCorrect="off"
            spellcheck={false}
            enterkeyhint="next"
            role="combobox"
            aria-autocomplete="list"
            aria-expanded={found.length > 0}
            aria-controls={found.length > 0 ? `${id}-found` : undefined}
            aria-activedescendant={chosen === null ? undefined : `${id}-found-${chosen}`}
            aria-describedby={`${id}-place ${id}-help`}
            onFocus={bringNow}
            onInput={({ currentTarget }) => type(currentTarget)}
            onKeyDown={press}
          />
          {/* Room for them from the start: what is under them stays in place. */}
          <div class="found">
            {found.length > 0 && (
              <ul id={`${id}-found`} role="listbox" aria-labelledby={`${id}-help`} lang="en" dir="ltr">
                {found.map((word, index) => (
                  // The field keeps the focus, and the phone its keyboard.
                  <li key={word} id={`${id}-found-${index}`} role="option" aria-selected={index === chosen} onMouseDown={(event) => event.preventDefault()} onClick={() => choose(word)}>
                    {word}
                  </li>
                ))}
              </ul>
            )}
            {letters !== '' && found.length === 0 && <p>{text('site_words_none')}</p>}
          </div>
          {/* Nothing says of itself to whoever hears the page that they changed, nor that a word was taken. */}
          <p class="heard" aria-live="polite">
            {letters === '' ? text('vault_word_place', place, recoveryWordCount) : found.length === 0 ? text('site_words_none') : <span lang="en">{found.join(', ')}</span>}
          </p>
        </div>
        <small id={`${id}-help`}>{text('vault_words_help')}</small>
        <div class="ways">
          {(place > 1 || words.isCorrecting.value) && (
            <button type="button" class="secondary" onClick={() => change(() => words.back())}>
              {text(words.isCorrecting.value ? 'vault_check_again' : 'vault_word_previous')}
            </button>
          )}
          {pasting}
        </div>
      </div>
      <div ref={review} hidden={!isComplete}>
        <p>{text('site_words_review')}</p>
        {isPasted && (
          <p id={`${id}-pasted`} class="hint">
            {text('site_words_pasted')}
          </p>
        )}
        <ol class={isWrong ? 'given refuted' : 'given'} lang="en" onKeyDown={goThrough}>
          {isComplete &&
            given.map((word, index) => (
              <li key={index}>
                <button type="button" dir="ltr" tabIndex={index === reached ? 0 : -1} onFocus={() => setReached(index)} onClick={() => correct(index + 1)}>
                  {index + 1}. {word}
                </button>
              </li>
            ))}
        </ol>
        <button class="primary">{go}</button>
        <div class="ways">{pasting}</div>
      </div>
      <small id={`${id}-about`}>{about}</small>
    </div>
  )
}
