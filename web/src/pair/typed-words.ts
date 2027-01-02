import { computed, signal } from '@preact/signals'
import { isRecoveryWord, recoveryWordCount, wordsStartingWith } from '../crypto/recovery-code.ts'

/** The 24 words of a recovery code as they are typed, one after the other: in memory alone, until `clear`. As `TypedWords` in the app. */
export class TypedWords {
  readonly #given = signal<readonly string[]>([])
  readonly #letters = signal('')
  readonly #corrected = signal<number | null>(null)
  readonly #isForgotten = signal(false)

  /** The place of the one to type, from 1. */
  readonly place = computed(() => this.#corrected.value ?? Math.min(this.#given.value.length + 1, recoveryWordCount))
  /** There are 24, and none is being typed again. */
  readonly isComplete = computed(() => this.#corrected.value === null && this.#given.value.length === recoveryWordCount)
  readonly isCorrecting = computed(() => this.#corrected.value !== null)
  /** Leads to the words on the screen, for whoever has something to say of them. Null while there are none there. */
  lead: (() => void) | null = null
  /** Told that they are no more those that something was said of, as soon as one is to be typed again. Null as `lead`. */
  changed: (() => void) | null = null

  get given(): readonly string[] {
    return this.#given.value
  }
  /** The start of the one that is being typed. */
  get letters(): string {
    return this.#letters.value
  }
  /** Nothing was typed since they were forgotten for nobody going on. */
  get isForgotten(): boolean {
    return this.#isForgotten.value
  }
  /** There is something to lose. */
  get isStarted(): boolean {
    return this.#given.value.length > 0 || this.#letters.value !== ''
  }
  isGiven = (place: number): boolean => place <= this.#given.value.length && place !== this.#corrected.value

  type(letters: string): void {
    this.#letters.value = letters
    this.#isForgotten.value = false
  }

  /** The word that the letters stand for: the only one that they leave, or that they are all of. */
  get meant(): string | null {
    const found = wordsStartingWith(this.letters)
    return found.length === 1 || found[0] === this.letters ? (found[0] ?? null) : null
  }

  choose(word: string): void {
    if (this.isComplete.peek() || !isRecoveryWord(word)) return
    const place = this.#corrected.peek()
    const given = this.#given.peek()
    this.#set(place === null ? [...given, word] : given.with(place - 1, word))
  }

  /** `all` of them at once, in place of what there was. */
  replace(all: readonly string[]): void {
    if (all.length !== recoveryWordCount) throw new RangeError('not a whole code')
    this.#set(all)
  }

  /** Has the word at `place` typed again. */
  correct(place: number): void {
    if (!this.isComplete.peek()) return
    this.#corrected.value = place
    this.changed?.()
  }

  /** Back to the word before, as it was typed, or from one that was to be corrected to all of them. */
  back(): void {
    const given = this.#given.peek()
    if (this.#corrected.peek() !== null) this.#set(given)
    else if (given.length > 0 && !this.isComplete.peek()) this.#set(given.slice(0, -1), given.at(-1))
  }

  clear(): void {
    this.#set([])
  }

  /** As `clear`, which is told to whoever comes back. */
  forget(): void {
    if (!this.isStarted) return
    this.clear()
    this.#isForgotten.value = true
  }

  /** All of them, as they are read. */
  get all(): string {
    return this.#given.peek().join(' ')
  }

  #set(given: readonly string[], letters = ''): void {
    this.#given.value = given
    this.#letters.value = letters
    this.#corrected.value = null
    this.#isForgotten.value = false
    this.changed?.()
  }
}
