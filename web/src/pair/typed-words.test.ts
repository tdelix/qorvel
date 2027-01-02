import { describe, expect, test } from 'vitest'
import { wordsPasted, wordsStartingWith } from '../crypto/recovery-code.ts'
import { TypedWords } from './typed-words.ts'

// Words of the list in their order: they open nothing.
const words = [...'abcdefghijklmnopqrstuvwyz'].flatMap((letter) => wordsStartingWith(letter).slice(0, 1)).slice(0, 24)

const typed = (given: readonly string[]) => {
  const its = new TypedWords()
  for (const word of given) its.choose(word)
  return its
}

describe('one after the other', () => {
  test('each takes the next place, up to 24', () => {
    const its = new TypedWords()
    expect([its.place.value, its.isStarted, its.isComplete.value]).toEqual([1, false, false])
    for (const [index, word] of words.entries()) {
      expect(its.place.value).toBe(index + 1)
      its.type(word.slice(0, 3))
      its.choose(word)
      expect(its.letters).toBe('')
    }
    expect([its.isComplete.value, its.all]).toEqual([true, words.join(' ')])
    its.choose(words[0]!)
    expect(its.given).toHaveLength(24)
  })

  test('a word that is none of the list is not taken', () => {
    expect(typed(['maison']).given).toEqual([])
  })

  test('the letters stand for the only word that they leave, and for the one that they are all of', () => {
    const its = new TypedWords()
    for (const [letters, word] of [['aban', 'abandon'], ['ab', null], ['act', 'act'], ['acti', 'action'], ['xq', null], ['', null]] as const) {
      its.type(letters)
      expect(its.meant, letters).toBe(word)
    }
  })

  test('the word before comes back as it was typed', () => {
    const its = typed(words.slice(0, 3))
    its.type('zo')
    its.back()
    expect([its.place.value, its.letters, its.given]).toEqual([3, words[2], words.slice(0, 2)])
    its.back()
    its.back()
    its.back()
    expect([its.place.value, its.letters]).toEqual([1, words[0]])
  })

  test('one of the 24 is corrected in its place, or left as it was', () => {
    const its = typed(words)
    its.back()
    expect(its.given).toHaveLength(24)
    its.correct(5)
    expect([its.place.value, its.isComplete.value, its.isGiven(5), its.isGiven(6)]).toEqual([5, false, false, true])
    its.type('zo')
    its.back()
    expect([its.isComplete.value, its.letters, its.all]).toEqual([true, '', words.join(' ')])
    its.correct(5)
    its.choose('zoo')
    expect([its.isComplete.value, its.given]).toEqual([true, words.with(4, 'zoo')])
  })

  test('nothing is left of those that are forgotten, which is told until something is typed', () => {
    const its = typed(words)
    its.correct(2)
    its.type('zo')
    its.forget()
    expect([its.isStarted, its.place.value, its.letters, its.isForgotten]).toEqual([false, 1, '', true])
    its.type('a')
    expect(its.isForgotten).toBe(false)
    its.clear()
    its.forget()
    expect(its.isForgotten, 'there was nothing').toBe(false)
  })
})

describe('all at once', () => {
  test('they are read however they were kept', () => {
    for (const kept of [
      words.join(' '),
      `\n  ${words.join('   ')}\r\n`,
      words.join(', ').toUpperCase(),
      words.join('  '),
      `﻿${words.join(' ')}​`,
      words.map((word, index) => `${index + 1}. ${word}`).join('\n'),
      words.map((word, index) => `${index + 1}.${word}`).join(' '),
      words.map((word, index) => `${index + 1}) ${word}`).join('\t'),
      words.map((word, index) => `${index + 1} ${word}`).join('\n'),
    ])
      expect(wordsPasted(kept), kept).toEqual(words)
  })

  test('anything else is none', () => {
    for (const other of ['', '1. 2. 3.', words.slice(1).join(' '), [...words, 'zoo'].join(' '), words.with(0, 'fictive').join(' '), words.join(''), words.join(' ') + ' '.repeat(5_000)]) expect(wordsPasted(other)).toBeNull()
  })

  test('they take the place of what there was', () => {
    const its = typed(['zoo'])
    its.type('ab')
    its.replace(words)
    expect([its.isComplete.value, its.all.split(' ').length, its.letters]).toEqual([true, 24, ''])
    expect(() => its.replace(words.slice(1))).toThrow(RangeError)
  })
})
