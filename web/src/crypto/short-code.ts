import { randomBytes, type Bytes } from './bytes.ts'

/**
 * What the TV shows and the user types on a device without a camera: 10 characters, 50 random bits, none that is taken for another. It names
 * the mailbox. Whoever guesses it can spoil the attempt, not pass for a device: that is for the commitment and the confirmation code.
 */
export type ShortCode = string & { readonly brand: 'ShortCode' }

const alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'
const length = 10

/** 32 characters: the last five bits of a byte are one of them, each as likely as another. */
export const drawShortCode = (random: (size: number) => Bytes = randomBytes): ShortCode => Array.from(random(length), (byte) => alphabet[byte & 31]).join('') as ShortCode

/** The code `typed`, in capitals or not, with any white space or hyphen. Null when it is none. */
export function readShortCode(typed: string): ShortCode | null {
  // Letters of ASCII alone: elsewhere, some small letters have one of these as their capital.
  const code = typed.replace(/[-\t-\r\u0085\p{Z}]/gu, '').replace(/[a-z]/g, (letter) => letter.toUpperCase())
  return code.length === length && [...code].every((character) => alphabet.includes(character)) ? (code as ShortCode) : null
}

/** In two groups of five. */
export const shownShortCode = (code: ShortCode): string => `${code.slice(0, 5)} ${code.slice(5)}`
