import { expect, test } from 'vitest'
import { recoveryIdentifier, type Identifier } from '../crypto/identifier.ts'
import type { KeyringDevice } from '../crypto/keyring-body.ts'
import { answered, takenAlong, type Answers } from './answers.ts'

const id = (name: string) => name as Identifier
const vaultOf = (...devices: [name: string, addedBy: string, isOut?: boolean][]) => ({
  own: id('here'),
  outSince: new Set<Identifier>(),
  known: devices.map(([name, addedBy, isOut]) => ({ identifier: name, name, addedBy, seen: isOut ? { max: 0, gaps: [] } : null }) as unknown as KeyringDevice),
})
const none = (): Answers => ({ without: new Set(), along: new Set(), confirmed: new Set(), unanswered: new Set() })
const vault = vaultOf(['here', recoveryIdentifier], ['tv', recoveryIdentifier], ['lost', 'tv', true], ['a', 'lost'], ['b', 'a'], ['other', recoveryIdentifier])

/** Those that lose their place once each of `said` was, in their order: `-tv` loses its own, `+tv` keeps it, and `!tv` does by a confirmed yes. */
const after = (said: string, from = none()) => said.split(' ').reduce((before, one) => answered(vault, before, id(one.slice(1)), one[0] !== '-', one[0] === '!'), from)
const lost = (said: string) => [...after(said).without].sort()

test('those that it let in go with it, through one that is out, and come back with it unless something was said of them', () => {
  expect(lost('-tv')).toEqual(['a', 'b', 'tv'])
  expect(lost('-tv +tv')).toEqual([])
  expect(lost('-b -tv +tv'), 'the user had said so').toEqual(['b'])
  expect(lost('-tv !a')).toEqual(['b', 'tv'])
  expect(lost('-tv -a +tv'), 'by the hand of the user').toEqual(['a', 'b'])
})

test('those that were proposed already take nobody along with another one that leaves', () => {
  const back = vaultOf(['r', recoveryIdentifier], ['here', 'r', true], ['c', 'here'], ['d', 'r'], ['box', recoveryIdentifier], ['e', 'box'])
  const proposed: Answers = { ...none(), without: new Set([id('r')]) }
  expect([...takenAlong(back, proposed)], 'nothing is looked for past the place that this browser had').toEqual(['d'])
  const next = answered(back, proposed, id('box'), false, false)
  expect([...next.without].sort()).toEqual(['box', 'e', 'r'])
  expect([...answered(back, next, id('box'), true, false).without]).toEqual(['r'])
})

test('one that is out since, as the user wanted, has those that it let in asked about as one that leaves', () => {
  const since = { ...vault, outSince: new Set([id('lost')]) }
  expect([...takenAlong(since, none())].sort()).toEqual(['a', 'b'])
  const all = { ...none(), without: new Set([id('a'), id('b'), id('other')]), along: new Set([id('b')]) }
  expect([...answered(since, all, id('other'), true, false).without].sort(), 'none comes back unasked').toEqual(['a', 'b'])
})

test('one that is owed to another that leaves stays out', () => {
  expect(lost('-a -tv +tv')).toEqual(['a', 'b'])
  expect(lost('-tv !b +tv -a'), 'kept by a yes, whichever leaves').toEqual(['a'])
})

test('this browser is taken along by nobody, and those that wait for an answer take nobody along', () => {
  const own = vaultOf(['tv', recoveryIdentifier], ['here', 'tv'], ['a', 'tv'])
  expect([...answered(own, none(), id('tv'), false, false).without]).toEqual(['tv', 'a'])
  const all = new Set(['tv', 'a', 'b', 'other'].map(id))
  const waiting: Answers = { ...none(), without: all, unanswered: all }
  expect([...takenAlong(vault, waiting)]).toEqual([])
  const one = answered(vault, waiting, id('tv'), false, false)
  expect([...takenAlong(vault, one)].sort()).toEqual(['a', 'b'])
  expect([...one.unanswered].sort(), 'each is still to be answered for').toEqual(['a', 'b', 'other'])
})
