import { readFileSync } from 'node:fs'
import { join } from 'node:path'

export const languages = ['en', 'fr', 'nl', 'de', 'es'] as const
export type Language = (typeof languages)[number]
export type Forms = Partial<Record<Intl.LDMLPluralRule, string>>
export type Texts = Map<string, string | Forms>

const entities: Record<string, string> = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'" }

/** The values a text takes: `%1$s` a string, `%1$d` a number. */
const placeholder = /%(\d+)\$([sd])/g

function unescape(raw: string, where: string): string {
  if (raw.includes('<')) throw new Error(`${where}: markup in a text: ${raw}`)
  const plain = raw
    .replace(/&(#?\w+);/g, (_, name: string) => {
      if (/^#x[\da-f]+$/i.test(name)) return String.fromCodePoint(parseInt(name.slice(2), 16))
      if (/^#\d+$/.test(name)) return String.fromCodePoint(parseInt(name.slice(1), 10))
      const character = entities[name]
      if (character === undefined) throw new Error(`${where}: unknown entity &${name};`)
      return character
    })
    .replace(/\\(u[\da-fA-F]{4}|.|$)/g, (_, escape: string) => {
      if (escape === 'n') return '\n'
      if (escape === 't') return '\t'
      if (escape === '\\') return '\\'
      if (escape.length === 5) return String.fromCharCode(parseInt(escape.slice(1), 16))
      throw new Error(`${where}: unknown escape \\${escape}`)
    })
  if (plain.replace(placeholder, '').includes('%')) throw new Error(`${where}: a % that is no placeholder: ${plain}`)
  return plain
}

/** Reads the texts of one strings.xml. Anything beside plain strings and plurals is refused rather than skipped. */
export function parse(xml: string, file: string): Texts {
  const texts: Texts = new Map()
  const add = (name: string, value: string | Forms) => {
    if (texts.has(name)) throw new Error(`${file}: ${name}: written twice`)
    texts.set(name, value)
  }
  const rest = xml
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/<string name="(\w+)">([\s\S]*?)<\/string>/g, (_, name: string, raw: string) => {
      add(name, unescape(raw, `${file}: ${name}`))
      return ''
    })
    .replace(/<plurals name="(\w+)">([\s\S]*?)<\/plurals>/g, (_, name: string, items: string) => {
      const forms: Forms = {}
      const left = items.replace(/<item quantity="(zero|one|two|few|many|other)">([\s\S]*?)<\/item>/g, (_, form: Intl.LDMLPluralRule, raw: string) => {
        forms[form] = unescape(raw, `${file}: ${name}`)
        return ''
      })
      if (left.trim()) throw new Error(`${file}: ${name}: not understood: ${left.trim()}`)
      add(name, forms)
      return ''
    })
    .replace(/^\s*<\?xml[^>]*\?>/, '')
    .replace(/^\s*<resources>([\s\S]*)<\/resources>\s*$/, '$1')
    .trim()
  if (rest) throw new Error(`${file}: not understood: ${rest.slice(0, 200)}`)
  return texts
}

export function readFolder(folder: string): Record<Language, Texts> {
  const read = (language: Language) => {
    const file = join(folder, language === 'en' ? 'values' : `values-${language}`, 'strings.xml')
    return [language, parse(readFileSync(file, 'utf8'), file)] as const
  }
  return Object.fromEntries(languages.map(read)) as Record<Language, Texts>
}

/** The kinds of the values a text takes, in order: `['s', 'd']`. */
function values(text: string, name: string): string[] {
  const kinds: string[] = []
  for (const [, place, kind] of text.matchAll(placeholder)) {
    const index = Number(place) - 1
    if (kinds[index] !== undefined && kinds[index] !== kind) throw new Error(`${name}: %${place} is both a string and a number`)
    kinds[index] = kind as string
  }
  for (let index = 0; index < kinds.length; index++) {
    if (kinds[index] === undefined) throw new Error(`${name}: no %${index + 1}`)
  }
  return kinds
}

const kindsOf = (value: string | Forms, name: string) => values(typeof value === 'string' ? value : (value.other ?? ''), name).join()

/** The texts of the site: its own, and those it shares with the app. Every one must exist in every language. */
export function collect(from: { app: Record<Language, Texts>; site: Record<Language, Texts>; shared: string[] }): Record<Language, Texts> {
  const { app, site, shared } = from
  const collected = Object.fromEntries(languages.map((language) => [language, new Map()])) as Record<Language, Texts>
  const add = (name: string, source: Record<Language, Texts>) => {
    for (const language of languages) {
      const value = source[language].get(name)
      const forms = typeof value === 'string' ? [value] : Object.values(value ?? {})
      if (value === undefined || forms.length === 0 || forms.some((form) => !form.trim())) throw new Error(`${name}: missing in ${language}`)
      const english = source.en.get(name) as string | Forms
      if (typeof value !== typeof english) throw new Error(`${name}: a plural in one of ${language} and en only`)
      if (typeof value !== 'string') {
        const missing = new Intl.PluralRules(language).resolvedOptions().pluralCategories.filter((form) => value[form] === undefined)
        if (missing.length > 0) throw new Error(`${name}: ${language} lacks the form ${missing.join(', ')}`)
        // A form may leave a value out, as in "one day", but not bring one in.
        const known = new Set(value.other?.match(placeholder))
        for (const [form, words] of Object.entries(value)) {
          if (words.match(placeholder)?.some((taken) => !known.has(taken))) throw new Error(`${name}: the form ${form} of ${language} takes a value of its own`)
        }
      }
      if (kindsOf(value, name) !== kindsOf(english, name)) throw new Error(`${name}: ${language} takes other values than en`)
      collected[language].set(name, value)
    }
  }
  for (const name of new Set(languages.flatMap((language) => [...site[language].keys()]))) {
    if (languages.some((language) => app[language].has(name))) throw new Error(`${name}: already a text of the app; share it instead`)
    add(name, site)
  }
  for (const name of shared) add(name, app)
  return collected
}

/** The generated files, by name: one module per language, so that a browser loads only its own, and their types. */
export function modules(texts: Record<Language, Texts>): Record<string, string> {
  const head = '// Generated by scripts/generate-texts.ts. Do not edit.\n'
  const files: Record<string, string> = {}
  for (const language of languages) {
    files[`${language}.ts`] = `${head}import type { Texts } from './index.ts'\n\nexport default ${JSON.stringify(Object.fromEntries(texts[language]), null, 2)} satisfies Texts\n`
  }
  const english = [...texts.en].sort(([a], [b]) => (a < b ? -1 : 1))
  const signature = ([name, value]: [string, string | Forms]) => {
    const kinds = values(typeof value === 'string' ? value : (value.other ?? ''), name)
    // The first value of a plural is its count.
    const taken = typeof value === 'string' ? kinds : kinds.slice(1)
    return `  ${name}: [${taken.map((kind) => (kind === 'd' ? 'number' : 'string')).join(', ')}]\n`
  }
  const strings = english.filter(([, value]) => typeof value === 'string')
  const plurals = english.filter(([, value]) => typeof value !== 'string')
  files['index.ts'] = `${head}
/** Every text, with the values it takes. */
export type TextValues = {
${strings.map(signature).join('')}}

/** Every text that follows a count, with the values it takes beside that count. */
export type PluralValues = {
${plurals.map(signature).join('')}}

export type Forms = Partial<Record<Intl.LDMLPluralRule, string>>
export type Texts = Record<keyof TextValues, string> & Record<keyof PluralValues, Forms>

export const languages = ${JSON.stringify(languages)} as const
export type Language = (typeof languages)[number]

export const load: Record<Language, () => Promise<{ default: Texts }>> = {
${languages.map((language) => `  ${language}: () => import('./${language}.ts'),\n`).join('')}}
`
  return files
}
