import { RefusedBytes } from './refused.ts'

export type JsonObject = { [name: string]: unknown }
/** The object that contains the others is the first level. */
const deepestLevel = 400
const number = /[-+.0-9eE]+/y

/**
 * Reads the JSON object that signed bytes hold, or refuses it with `content`. All devices read it or none does: whatever the others refuse
 * is refused here. Once parsed, 1.0 and 1e0 are 1, and only the text told them apart: `integers` is the same object with null in the place
 * of every number not written in digits alone.
 */
export function signedJson(bytes: Uint8Array): { content: JsonObject; integers: JsonObject } {
  try {
    // By default a byte order mark is dropped, and bytes that are no text are replaced.
    const text = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(bytes)
    const content = asObject(JSON.parse(text))
    const { levels, integersOnly } = look(text)
    if (content && levels <= deepestLevel) return { content, integers: JSON.parse(integersOnly) }
  } catch {
    // Neither text nor JSON.
  }
  throw new RefusedBytes('content')
}

/**
 * How deep a JSON text goes, and the same text with null in the place of every number not written in digits alone. Read letter by letter: a
 * regular expression that steps over a string runs out of room on a very long one.
 */
function look(text: string): { levels: number; integersOnly: string } {
  let depth = 0
  let levels = 0
  let integersOnly = ''
  let copied = 0
  for (let at = 0; at < text.length; at++) {
    const letter = text[at]!
    if (letter === '"') {
      for (at++; text[at] !== '"'; at++) if (text[at] === '\\') at++
    } else if (letter === '{' || letter === '[') levels = Math.max(levels, ++depth)
    else if (letter === '}' || letter === ']') depth--
    else if (/[-0-9]/.test(letter)) {
      number.lastIndex = at
      const token = number.exec(text)![0]
      if (!/^[0-9]+$/.test(token)) {
        integersOnly += `${text.slice(copied, at)}null`
        copied = at + token.length
      }
      at += token.length - 1
    }
  }
  return { levels, integersOnly: integersOnly + text.slice(copied) }
}

export const asObject = (value: unknown): JsonObject | null => (typeof value === 'object' && value !== null && !Array.isArray(value) ? (value as JsonObject) : null)

/** An integer from 0 on that every device reads alike, or null. `value` comes from `integers`. */
export const asInteger = (value: unknown): number | null => (Number.isSafeInteger(value) ? (value as number) : null)
