import { expect, test } from 'vitest'
import { readCounters } from './keyring-body.ts'
import { asInteger, JsonNumber, signedJson, withIntegersOnly } from './signed-json.ts'

const read = (text: string) => signedJson(new TextEncoder().encode(text))
/** As the JSON of the browser gives it. */
const plain = (value: unknown): unknown => JSON.parse(JSON.stringify(value, (_, one) => (one instanceof JsonNumber ? Number(one.text) : one)))
const outcome = (act: () => unknown): unknown => {
  try {
    return { is: act() }
  } catch {
    return 'refused'
  }
}

test('a text is read or refused as the browser does, whatever one letter becomes', () => {
  const text = ' {"a" : [1,-0.5e+3, true,null ,{}, [ ]],\n"\\u0061":"\\"\\\\é\\ud83d", "__proto__":{"b":[[false]]},"":"\t"} '.replace('\t', '\\t')
  expect(plain(read(text))).toEqual(JSON.parse(text))
  const letters = ['', ...' \t ﻿\u0000\\"\'{}[],:.-+0123eEuntfals/*']
  let taken = 0
  for (let at = 0; at <= text.length; at++) {
    for (const letter of letters) {
      for (const removed of [0, 1]) {
        const changed = text.slice(0, at) + letter + text.slice(at + removed)
        const expected = outcome(() => JSON.parse(changed))
        if (expected !== 'refused') taken++
        // Only an object is signed.
        const isObject = changed.trim().startsWith('{')
        expect(outcome(() => plain(read(changed))), changed).toEqual(isObject ? expected : 'refused')
      }
    }
  }
  expect(taken).toBeGreaterThan(1000)
})

test('a name of the browser gives nothing to the object that has it', () => {
  const object = read('{"__proto__":{"record":"r"}}')
  expect([Object.keys(object), object['record']]).toEqual([['__proto__'], undefined])
})

test('neighbours are no levels', () => {
  expect(read(JSON.stringify({ side: Array(1000).fill([]) }))['side']).toHaveLength(1000)
})

test('an integer is written in digits alone, and a browser holds it', () => {
  const of = (text: string) => asInteger(read(`{"n":${text}}`)['n'])
  expect(['0', '7', '9007199254740991'].map(of)).toEqual([0, 7, 9007199254740991])
  for (const text of ['-0', '-1', '1.0', '1e0', '1E0', '0.0', '10e-1', '9007199254740992', '9007199254740993', '1e400', '"1"', 'true', 'null', '[1]', '{}']) expect(of(text), text).toBeNull()
  for (const counters of ['{"max":1.0,"gaps":[]}', '{"max":5,"gaps":[[1e0,2]]}', '{"max":-0,"gaps":[]}', '{"max":1,"max":1.0,"gaps":[]}']) {
    expect(() => readCounters(read(counters)), counters).toThrow('refused: content')
  }
  expect(readCounters(read('{"max":1.0,"max":5,"gaps":[[1,2]]}'))).toEqual({ max: 5, gaps: [[1, 2]] })
})

test('what is copied has only integers that every device reads alike, and nothing else of it changes', () => {
  const text = '{"a":[1,{"b":0}],"__proto__":{"c":"1.0"},"d":[true,null]}'
  expect(JSON.stringify(withIntegersOnly(read(text)))).toBe(text)
  for (const number of ['1.0', '1e0', '-0', '-1', '9007199254740992']) expect(() => withIntegersOnly(read(`{"a":[{"b":${number}}]}`)), number).toThrow('refused: content')
})
