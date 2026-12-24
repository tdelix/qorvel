import { RefusedBytes } from './refused.ts'

export type JsonObject = { [name: string]: unknown }

/** A number as it was written: 1, 1.0 and 1e0 are one number to a browser, and three texts to the devices, which take the first alone. */
export class JsonNumber {
  readonly text: string

  constructor(text: string) {
    this.text = text
  }
}

/** The object that contains the others is the first level. */
const deepestLevel = 400
const space = /[ \t\n\r]*/y
const word = /true|false|null|-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][-+]?[0-9]+)?/y
const words: Record<string, boolean | null> = { true: true, false: false, null: null }

/** Reads the JSON object that signed bytes hold, as `signedValue`. */
export function signedJson(bytes: Uint8Array): JsonObject {
  const content = asObject(signedValue(bytes))
  if (!content) throw new RefusedBytes('content')
  return content
}

/**
 * Reads the JSON that signed bytes hold, its numbers as `JsonNumber`, or refuses it with `content`. All devices read it or none does:
 * whatever the others refuse is refused here.
 */
export function signedValue(bytes: Uint8Array): unknown {
  try {
    // By default a byte order mark is dropped, and bytes that are no text are replaced.
    return new Reader(new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(bytes)).whole()
  } catch {
    // Neither text nor JSON.
    throw new RefusedBytes('content')
  }
}

/** The JSON of the browser gives numbers and no longer their text. */
class Reader {
  readonly #text: string
  #at = 0

  constructor(text: string) {
    this.#text = text
  }

  whole(): unknown {
    const value = this.#value(1)
    if (this.#at !== this.#text.length) throw new SyntaxError('something follows')
    return value
  }

  /** The value that comes next, and the spaces around it. */
  #value(level: number): unknown {
    this.#match(space)
    const value = this.#bare(level)
    this.#match(space)
    return value
  }

  #bare(level: number): unknown {
    const opening = this.#text[this.#at]
    if (opening === '"') return this.#string()
    if (opening === '{' || opening === '[') {
      if (level > deepestLevel) throw new SyntaxError('too deep')
      this.#at++
      return opening === '{' ? this.#object(level) : this.#list(level)
    }
    const token = this.#match(word)
    if (!token) throw new SyntaxError('no value')
    return token in words ? words[token] : new JsonNumber(token)
  }

  #object(level: number): JsonObject {
    const object: JsonObject = {}
    this.#match(space)
    if (this.#takes('}')) return object
    do {
      this.#match(space)
      const name = this.#string()
      this.#match(space)
      this.#need(':')
      const value = this.#value(level + 1)
      // Of a name given twice, the last one counts. This one is a name as any other only when it is defined so.
      if (name === '__proto__') Object.defineProperty(object, name, { value, enumerable: true, configurable: true, writable: true })
      else object[name] = value
    } while (this.#takes(','))
    this.#need('}')
    return object
  }

  #list(level: number): unknown[] {
    const list: unknown[] = []
    this.#match(space)
    if (this.#takes(']')) return list
    do list.push(this.#value(level + 1))
    while (this.#takes(','))
    this.#need(']')
    return list
  }

  /** Its end is looked for by hand, then the browser reads it: it refuses what may not be in a string, and keeps no hold on the whole text. */
  #string(): string {
    const start = this.#at
    this.#need('"')
    for (let letter = this.#text[this.#at]; letter !== '"'; letter = this.#text[this.#at]) {
      if (letter === undefined) throw new SyntaxError('no end')
      this.#at += letter === '\\' ? 2 : 1
    }
    this.#at++
    return JSON.parse(this.#text.slice(start, this.#at)) as string
  }

  #match(expression: RegExp): string | undefined {
    expression.lastIndex = this.#at
    const found = expression.exec(this.#text)?.[0]
    this.#at += found?.length ?? 0
    return found
  }

  #takes(letter: string): boolean {
    if (this.#text[this.#at] !== letter) return false
    this.#at++
    return true
  }

  #need(letter: string): void {
    if (!this.#takes(letter)) throw new SyntaxError(`no ${letter}`)
  }
}

export const asObject = (value: unknown): JsonObject | null =>
  typeof value === 'object' && value !== null && !Array.isArray(value) && !(value instanceof JsonNumber) ? (value as JsonObject) : null

/** An integer from 0 to 2^53 - 1 written in digits alone, or null. */
export function asInteger(value: unknown): number | null {
  const integer = value instanceof JsonNumber && /^[0-9]+$/.test(value.text) ? Number(value.text) : NaN
  return Number.isSafeInteger(integer) ? integer : null
}

/** The same value with numbers of the browser, to be written again. Refused when one is no integer that every device reads alike: it would be copied as something else. */
export function withIntegersOnly(value: unknown): unknown {
  if (value instanceof JsonNumber) {
    const integer = asInteger(value)
    if (integer === null) throw new RefusedBytes('content')
    return integer
  }
  if (Array.isArray(value)) return value.map(withIntegersOnly)
  const object = asObject(value)
  return object ? Object.fromEntries(Object.entries(object).map(([name, field]) => [name, withIntegersOnly(field)])) : value
}
