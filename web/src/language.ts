import { batch, signal, type ReadonlySignal } from '@preact/signals'
import { readChoice, saveChoice } from './saved.ts'
import { languages, load, type Forms, type Language, type PluralValues, type Texts, type TextValues } from './texts/index.ts'

export { languages, type Language }

/** Each language in its own words, the same whatever the language of the page. */
export const languageNames: Record<Language, string> = { en: 'English', fr: 'Français', nl: 'Nederlands', de: 'Deutsch', es: 'Español' }

const current = signal<Language>('en')
const texts = signal<Texts | null>(null)
let asked: Language | undefined

/** The language of the page. A view that calls `text` follows it by itself. */
export const language: ReadonlySignal<Language> = current

/** Draws the page in this language once its texts are there. */
async function show(name: Language): Promise<void> {
  asked = name
  const { default: loaded } = await load[name]()
  // Another language may have been asked for while this one was loading.
  if (asked !== name) return
  batch(() => {
    texts.value = loaded
    current.value = name
  })
  document.documentElement.lang = name
}

const speaks = (tag: string, name: Language) => tag.toLowerCase().split('-')[0] === name

/** Shows the language chosen here before, otherwise the first of the browser's that the site speaks. */
export async function openLanguage(): Promise<void> {
  const saved = readChoice('language')
  const chosen = languages.find((name) => name === saved)
  const preferred = navigator.languages.flatMap((tag) => languages.filter((name) => speaks(tag, name)))
  try {
    await show(chosen ?? preferred[0] ?? 'en')
  } catch {
    await show('en')
  }
}

export async function chooseLanguage(name: Language): Promise<void> {
  try {
    await show(name)
    if (current.value === name) saveChoice('language', name)
  } catch (error) {
    // The network is gone, or the server has another version: the page stays readable as it is.
    console.warn('These texts cannot be loaded', name, error)
  }
}

/** The language with the region the browser gives it, which decides how dates and numbers are written. */
function locale(): string {
  return navigator.languages.find((tag) => speaks(tag, current.value)) ?? current.value
}

function fill(template: string, values: readonly (string | number)[]): string {
  return template.replace(/%(\d+)\$[sd]/g, (_, place: string) => {
    const value = values[Number(place) - 1]
    return typeof value === 'number' ? number(value) : (value ?? '')
  })
}

function entry(key: keyof Texts): string | Forms {
  if (!texts.value) throw new Error('A text was asked for before openLanguage() was done')
  return texts.value[key]
}

export function text<Key extends keyof TextValues>(key: Key, ...values: TextValues[Key]): string {
  return fill(entry(key) as string, values)
}

export function plural<Key extends keyof PluralValues>(key: Key, count: number, ...values: PluralValues[Key]): string {
  const forms = entry(key) as Forms
  const form = new Intl.PluralRules(current.value).select(count)
  return fill(forms[form] ?? forms.other ?? '', [count, ...(values as (string | number)[])])
}

export function number(value: number): string {
  return new Intl.NumberFormat(locale()).format(value)
}

/** `value` hundredths. */
export function percent(value: number): string {
  return new Intl.NumberFormat(locale(), { style: 'percent' }).format(value / 100)
}

export function date(value: Date): string {
  return new Intl.DateTimeFormat(locale(), { dateStyle: 'long' }).format(value)
}

export function time(value: Date): string {
  return new Intl.DateTimeFormat(locale(), { timeStyle: 'short' }).format(value)
}

/** The time alone for a moment of the same day as `now`. */
export function moment(value: Date, now: Date): string {
  if (value.toDateString() === now.toDateString()) return time(value)
  return new Intl.DateTimeFormat(locale(), { dateStyle: 'medium', timeStyle: 'short' }).format(value)
}
