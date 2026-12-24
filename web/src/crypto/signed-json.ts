import { RefusedBytes } from './refused.ts'

export type JsonObject = { [name: string]: unknown }
/** The object that contains the others is the first level. */
const deepestLevel = 400
const stringOrNumber = /"[^"\\]*(?:\\.[^"\\]*)*"|-?[0-9][-+.0-9eE]*/g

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
    if (content && levelsOf(text) <= deepestLevel) {
      const integers = JSON.parse(text.replace(stringOrNumber, (token) => (token[0] === '"' || /^[0-9]+$/.test(token) ? token : 'null')))
      return { content, integers }
    }
  } catch {
    // Neither text nor JSON.
  }
  throw new RefusedBytes('content')
}

function levelsOf(text: string): number {
  let depth = 0
  let levels = 0
  for (const letter of text.replace(stringOrNumber, '')) {
    if (letter === '{' || letter === '[') levels = Math.max(levels, ++depth)
    else if (letter === '}' || letter === ']') depth--
  }
  return levels
}

export const asObject = (value: unknown): JsonObject | null => (typeof value === 'object' && value !== null && !Array.isArray(value) ? (value as JsonObject) : null)

/** An integer from 0 on that every device reads alike, or null. `value` comes from `integers`. */
export const asInteger = (value: unknown): number | null => (Number.isSafeInteger(value) ? (value as number) : null)

/** Whether every number of `content` is an integer that every device reads alike: this one would copy any other as something else. */
export function hasIntegersOnly(content: unknown, integers: unknown): boolean {
  if (typeof content === 'number') return (asInteger(integers) ?? -1) >= 0
  if (typeof content !== 'object' || content === null) return true
  return Object.entries(content).every(([name, value]) => hasIntegersOnly(value, (integers as JsonObject)[name]))
}
