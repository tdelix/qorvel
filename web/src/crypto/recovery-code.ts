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
const wordsIn = (typed: string) => [...typed.matchAll(/[^\t-\r \u0085\p{Z}]+/gu)]

/** Where the word at `position`, from 1, starts and ends in `typed`. */
export function placeOfWord(typed: string, position: number): [start: number, end: number] | null {
  const word = wordsIn(typed)[position - 1]
  return word ? [word.index, word.index + word[0].length] : null
}

/** Reads a code as typed, in capitals or not, with any white space around the words. */
export function readRecoveryWords(typed: string): Reading {
  const words = wordsIn(typed).map(([word]) => word.toLowerCase())
  if (words.length !== recoveryWordCount) return { kind: 'wordCount', count: words.length }
  const known = new Set(wordlist)
  const unknown = words.findIndex((word) => !known.has(word))
  if (unknown >= 0) return { kind: 'unknownWord', position: unknown + 1 }
  try {
    return { kind: 'valid', entropy: new Secret(mnemonicToEntropy(words.join(' '), wordlist)) }
  } catch {
    // Its own error is not passed on: it is about the words.
    return { kind: 'checksum' }
  }
}
