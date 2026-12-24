import { expect, test } from 'vitest'
import vectors from '../../../spec/crypto/vectors-v1.json' with { type: 'json' }
import { hex } from '../crypto/bytes.ts'
import { readShortCode } from '../crypto/short-code.ts'
import { readPairingCode } from './code.ts'

const mailbox = Uint8Array.from({ length: 16 }, (_, index) => index)
const key = Uint8Array.from({ length: 32 }, (_, index) => 100 + index)
const secret = Uint8Array.from({ length: 16 }, (_, index) => 255 - index)
const ascii = (text: string) => [...new TextEncoder().encode(text)]
const written = (bytes: Iterable<number>) => `QORVEL:${Buffer.from([...bytes]).toString('base64url')}`
const bytes = (origin: string, length = ascii(origin).length) => [1, 1, ...mailbox, ...key, ...secret, length >> 8, length & 255, ...ascii(origin)]

test('a code of the TV gives the mailbox, the key, the secret and the address of the storage', () => {
  for (const origin of ['https://vault.example.org', 'https://vault.example.org:8443', 'http://127.0.0.1:8080', 'https://192.168.1.10', 'https://[2001:db8::1]']) {
    const code = readPairingCode(written(bytes(origin)))!
    expect([code.mailbox, hex(code.hostKey), code.secret.read(hex), code.origin]).toEqual([hex(mailbox), hex(key), hex(secret), origin])
  }
})

test('anything else is refused', () => {
  const good = bytes('https://vault.example.org')
  const text = written(good)
  const wrong = {
    'nothing': '',
    'the prefix alone': 'QORVEL:',
    'no prefix': text.slice(7),
    'another prefix': text.replace('QORVEL:', 'qorvel:'),
    'an address': 'https://vault.example.org/',
    'text before': ` ${text}`,
    'text after': `${text}\n`,
    'padding': `${written(bytes('https://vault.example'))}=`,
    'the other base64': written([...good.slice(0, 2), ...new Array(64).fill(255), ...good.slice(66)]).replaceAll('_', '/'),
    'letters outside base64url': `${text.slice(0, -1)}é`,
    'an impossible length': `${text}A`.slice(0, 7 + 4 * Math.floor((text.length - 7) / 4) + 1),
    'another version': written([2, ...good.slice(1)]),
    'the code of a TV that joins': written([1, 2, ...good.slice(2)]),
    'an unknown case': written([1, 3, ...good.slice(2)]),
    'a cut code': written(good.slice(0, 40)),
    'no length': written(good.slice(0, 66)),
    'a length too long': written(bytes('https://vault.example.org', 26)),
    'a length too short': written(bytes('https://vault.example.org', 24)),
    'a byte outside ASCII': written([...bytes('https://vault.example.or', 25), 0xe9]),
  }
  for (const [what, code] of Object.entries(wrong)) expect(readPairingCode(code), what).toBeNull()
})

test('two texts never stand for the same code', () => {
  // Two or four bits are left over at the end: only zeros are the code as it was written.
  const text = written(bytes('https://vault.example'))
  expect((text.length - 7) % 4).not.toBe(0)
  const letters = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_'
  const last = letters.indexOf(text.at(-1)!)
  expect(readPairingCode(text)).not.toBeNull()
  expect(readPairingCode(text.slice(0, -1) + letters[last + 1])).toBeNull()
})

test('the address of the storage is written in its one form', () => {
  expect(vectors.originsRefused.length).toBeGreaterThan(20)
  for (const origin of [...vectors.originsRefused, 'javascript:alert(1)', 'null']) expect(readPairingCode(written(bytes(origin))), origin).toBeNull()
})

test('the short code is typed in any case, with or without its hyphen and spaces', () => {
  for (const typed of ['ABCDE23456', 'abcde 23456', ' aBcDe-23456 ', 'ab cd e2 34 56']) expect(readShortCode(typed)).toBe('ABCDE23456')
  for (const typed of ['', 'ABCDE2345', 'ABCDE234567', 'ABCDE2345O', 'ABCDE23450', 'ABCDE2345I', 'ABCDE23451', 'ABCDE_2345', 'ABCDÉ23456', 'ßBCDE2345', 'ıBCDE23456']) {
    expect(readShortCode(typed), typed).toBeNull()
  }
})
