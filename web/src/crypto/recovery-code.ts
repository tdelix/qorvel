import { entropyToMnemonic, mnemonicToEntropy } from '@scure/bip39'
import { wordlist } from '@scure/bip39/wordlists/english.js'
import { requireSize, Secret } from './secret.ts'

export const recoveryWordCount = 24

/** What was typed, read. A refusal names a number or a place, never a word. */
export type Reading =
  /** The caller closes `entropy`. */
  | { kind: 'valid'; entropy: Secret }
  | { kind: 'wordCount'; count: number }
  /** The first word outside the list, from 1. */
  | { kind: 'unknownWord'; position: number }
  /** Every word exists, but not together: one was taken for another, or two are swapped. */
  | { kind: 'checksum' }

/**
 * The 24 English words of BIP-39 that carry these 32 bytes. The words are the secret: shown once, never stored nor logged. As texts, they
 * cannot be wiped.
 */
export function recoveryWords(entropy: Secret): string[] {
  requireSize('a recovery code', entropy, 32)
  return entropy.read((bytes) => entropyToMnemonic(bytes, wordlist)).split(' ')
}

/** The words as they stand in `typed`, any white space being between them. */
const wordsIn = (typed: string): string[] => typed.match(/[^\t-\r \u0085\p{Z}]+/gu) ?? []

const known = new Set(wordlist)
export const isRecoveryWord = (word: string): boolean => known.has(word)

/** The words of the list that start with `typed`, in alphabetical order; four letters leave one. None as long as nothing is typed. */
export const wordsStartingWith = (typed: string): string[] => (typed === '' ? [] : wordlist.filter((word) => word.startsWith(typed)))

/** Far more than 24 words with their numbers: a text that is none of a code is not looked at. */
const longestPasted = 2_000

/**
 * The 24 words in `pasted`, as a password manager, a note or a list gives them: in capitals or not, with any white space around them, and with or without their numbers. Null for anything else.
 * Whether they go together is for whoever reads the code to tell; nothing of `pasted` is. As `wordsPasted` in the app.
 */
export function wordsPasted(pasted: string): string[] | null {
  if (pasted.length > longestPasted) return null
  const words = pasted
    .replace(/\p{Cf}/gu, '')
    .toLowerCase()
    .split(/[\s\u0085\p{Z},;]+/u)
    // That of a word, against it or apart.
    .map((word) => word.replace(/^\d{1,2}[.:)]?/, ''))
    .filter((word) => word !== '')
  return words.length === recoveryWordCount && words.every(isRecoveryWord) ? words : null
}

/** Reads a code as typed, in capitals or not, with any white space around the words. */
export function readRecoveryWords(typed: string): Reading {
  const words = wordsIn(typed).map((word) => word.toLowerCase())
  if (words.length !== recoveryWordCount) return { kind: 'wordCount', count: words.length }
  const unknown = words.findIndex((word) => !known.has(word))
  if (unknown >= 0) return { kind: 'unknownWord', position: unknown + 1 }
  try {
    return { kind: 'valid', entropy: new Secret(mnemonicToEntropy(words.join(' '), wordlist)) }
  } catch {
    // Its own error is not passed on: it is about the words.
    return { kind: 'checksum' }
  }
}
