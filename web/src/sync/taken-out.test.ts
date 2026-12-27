import { expect, test } from 'vitest'
import { recoveryIdentifier, type Identifier } from '../crypto/identifier.ts'
import type { KeyringBody, KeyringDevice } from '../crypto/keyring-body.ts'
import { takenOutBy } from './taken-out.ts'

const body = (...devices: [name: string, addedBy: string, isOut?: boolean][]) =>
  ({ devices: devices.map(([name, addedBy, isOut]) => ({ identifier: name, name, addedBy, seen: isOut ? { max: 0, gaps: [] } : null }) as unknown as KeyringDevice) }) as unknown as KeyringBody
const suspects = (remover: string, of: KeyringBody, own = 'own') => [...takenOutBy(remover as Identifier, own as Identifier, of)!.suspects]

test('whoever it let in goes with it, through ones that are out, though it is out itself', () => {
  expect(suspects('b', body(['a', recoveryIdentifier], ['b', recoveryIdentifier], ['c', 'b', true], ['d', 'c']))).toEqual(['b', 'd'])
  expect(suspects('b', body(['a', recoveryIdentifier], ['b', recoveryIdentifier, true], ['c', 'b']))).toEqual(['c'])
})

test('whoever let it in is told, through ones that are out, unless it is a suspect already', () => {
  const letInBy = (remover: string, of: KeyringBody, own = 'own') => takenOutBy(remover as Identifier, own as Identifier, of)!.letInBy
  const hidden = body(['v', recoveryIdentifier], ['d', 'v', true], ['e', 'd', true])
  expect(['d', 'e', 'v'].map((remover) => letInBy(remover, hidden))).toEqual([['v'], ['v'], []])
  expect(suspects('d', hidden)).toEqual([])
  expect(letInBy('b', body(['b', 'c', true], ['c', 'd', true], ['d', 'c', true]))).toEqual([])
  expect(letInBy('b', body(['b', 'c'], ['c', 'b']))).toEqual([])
  // The one in the wrong hands may be further up than one that is there still, whether the one that did it is out or not.
  for (const isOut of [true, false]) expect(letInBy('f', body(['v', recoveryIdentifier], ['c', 'v'], ['d', 'c', true], ['e', 'd'], ['f', 'e', isOut], ['g', 'v']))).toEqual(['e', 'c', 'v'])
})

test('nothing is looked for past the device that comes back: neither what it let in itself, nor who let it in', () => {
  expect(suspects('v', body(['v', recoveryIdentifier], ['own', 'v', true], ['a', 'own'], ['b', 'a'], ['c', 'v']))).toEqual(['v', 'c'])
  expect(takenOutBy('d' as Identifier, 'own' as Identifier, body(['v', recoveryIdentifier], ['own', 'v', true], ['d', 'own', true]))!.letInBy).toEqual([])
})

test('devices that say that they let each other in have an end, whatever their order', () => {
  expect(suspects('b', body(['a', 'a'], ['d', 'c'], ['c', 'b'], ['b', 'd']))).toEqual(['d', 'c', 'b'])
  expect(suspects('a', body(['a', 'a'], ['b', 'z']))).toEqual(['a'])
})

test('the words are no suspect, nor is a device that is not there named', () => {
  for (const remover of [recoveryIdentifier, 'z' as Identifier]) expect(takenOutBy(remover, 'own' as Identifier, body(['a', recoveryIdentifier]))).toBeNull()
})
