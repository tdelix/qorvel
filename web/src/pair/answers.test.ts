import { expect, test } from 'vitest'
import { recoveryIdentifier, type Identifier } from '../crypto/identifier.ts'
import type { KeyringDevice } from '../crypto/keyring-body.ts'
import { guestsKept } from '../devices/confirmed.ts'
import { WordsVault } from '../sync/join-by-words.ts'
import type { PlacesChosen } from '../sync/join-tries.ts'
import { answered, doubtsOf, firstAnswers, isByChoice, takenAlong, toAskOf, type Answers, type Doubtful } from './answers.ts'

const id = (name: string) => name as Identifier
const vaultOf = (...devices: [name: string, addedBy: string, isOut?: boolean][]) => ({
  own: id('here'),
  outSince: new Set<Identifier>(),
  known: devices.map(([name, addedBy, isOut]) => ({ identifier: name, name, addedBy, seen: isOut ? { max: 0, gaps: [] } : null }) as unknown as KeyringDevice),
})
const none = (): Answers => ({ without: new Set(), along: new Set(), confirmed: new Set(), unanswered: new Set(), proposed: new Set() })
const vault = vaultOf(['here', recoveryIdentifier], ['tv', recoveryIdentifier], ['lost', 'tv', true], ['a', 'lost'], ['b', 'a'], ['other', recoveryIdentifier])

/** Those that lose their place once each of `said` was, in their order: `-tv` loses its own, `+tv` keeps it, and `!tv` does by a confirmed yes. */
const after = (said: string, from = none()) => said.split(' ').reduce((before, one) => answered(vault, before, id(one.slice(1)), one[0] !== '-', one[0] === '!' ? ['guest'] : []), from)
const lost = (said: string) => [...after(said).without].sort()

test('those that it let in go with it, through one that is out, and come back with it unless something was said of them', () => {
  expect(lost('-tv')).toEqual(['a', 'b', 'tv'])
  expect(lost('-tv +tv')).toEqual([])
  expect(lost('-b -tv +tv'), 'the user had said so').toEqual(['b'])
  expect(lost('-tv !a')).toEqual(['b', 'tv'])
  expect(lost('-tv -a +tv'), 'by the hand of the user').toEqual(['a', 'b'])
})

const places = (shown: ReturnType<typeof vaultOf>, about: Partial<Doubtful> = {}): Doubtful => ({ ...shown, devices: shown.known.filter(({ identifier, seen }) => !seen && identifier !== shown.own), returning: new Set(), guests: new Set(), takenOut: null, ...about })

test('a yes is about the doubts that there were: whoever the user takes out next has it asked again, and neither gone nor kept unasked', () => {
  const here = places(vault, { takenOut: { by: vault.known[2]!, suspects: new Set(), letInBy: [id('a')] } })
  expect(toAskOf(here, none())).toEqual(['a'])
  const kept = answered(vault, none(), id('a'), true, ['letIn'])
  expect(toAskOf(here, kept)).toEqual([])
  const next = answered(vault, kept, id('tv'), false)
  expect([...next.without].sort()).toEqual(['b', 'tv'])
  expect(guestsKept(next.confirmed), 'nobody was asked').toEqual([])
  expect(doubtsOf(here, next, id('a'))).toEqual(['guest', 'letIn'])
  expect(toAskOf(here, next)).toEqual(['a'])
  const all = answered(vault, next, id('a'), true, doubtsOf(here, next, id('a')))
  expect([toAskOf(here, all), guestsKept(all.confirmed)]).toEqual([[], ['a']])
  expect([...answered(vault, all, id('a'), false).confirmed], 'a no takes it all back').toEqual([])
})

test('one that comes by a device that was out already, and is left so, is asked about when a yes was said of something else alone', () => {
  const back = vaultOf(['here', recoveryIdentifier], ['r', recoveryIdentifier], ['g', 'r'], ['h', 'r'])
  const here = places(back, { returning: new Set([id('r')]) })
  const left = (confirmed: Answers['confirmed']): Answers => ({ ...none(), without: new Set([id('r')]), proposed: new Set([id('r')]), confirmed })
  expect(toAskOf(here, left(new Set())), 'the user is asked about them once it is out').toEqual([])
  expect(toAskOf(here, left(new Set(['g suspect'])))).toEqual(['g'])
  expect(toAskOf(here, left(new Set(['g guest'])))).toEqual([])
  expect(isByChoice(here, left(new Set()), id('g'))).toBe(false)
  expect(isByChoice(here, { ...left(new Set()), without: new Set([id('g')]) }, id('g'))).toBe(false)
  expect(isByChoice(here, answered(back, left(new Set()), id('r'), false), id('g')), 'the user said no of it').toBe(true)
  const chosen = places(vault)
  expect(isByChoice(chosen, after('-tv'), id('a'))).toBe(true)
})

/** What the words find on the storage: `here` lost its place by the hand of `remover`, or `returning` had lost theirs, after `former` was said. */
const foundBy = (shown: ReturnType<typeof vaultOf>, { remover, returning = [], former, wanted }: { remover?: string; returning?: readonly string[]; former: Partial<PlacesChosen>; wanted?: Partial<WordsVault['found']['wanted']> }) => {
  const inVault = 'v' as Identifier
  return new WordsVault(
    {
      keyring: { vault: inVault, body: { devices: shown.known } },
      ...{ own: { identifier: shown.own }, removers: new Map(remover ? [[shown.own, remover]] : []), noise: null, former: new Map() },
      difference: { isThere: false, revoked: new Map(returning.map((name) => [name, null])) },
      wanted: { leaving: new Set(), takenOut: new Map(), ...wanted },
      refused: { sure: new Set(), maybe: new Set() },
      formerChoice: { vault: inVault, shown: new Set(), leaving: new Set(), ...former },
    } as unknown as ConstructorParameters<typeof WordsVault>[0],
    [],
  )
}
const ids = (...names: string[]) => new Set(names.map(id))
const taken = vaultOf(['tv', recoveryIdentifier], ['here', 'tv', true], ['a', recoveryIdentifier], ['b', 'a'], ['c', recoveryIdentifier])

test('one that was kept by a yes and is in another doubt since stays where it is, and is asked about before anything goes on', () => {
  for (const [doubt, of] of [['remover', { remover: 'b' }], ['returning', { returning: ['b'] }]] as const) {
    const again = foundBy(taken, { ...of, former: { confirmed: new Set(['b guest']) } })
    const first = firstAnswers(again)
    expect([...first.without], doubt).toEqual([])
    expect(toAskOf(again, first).filter((name) => name !== 'a'), doubt).toEqual(['b'])
    const said = answered(again, first, id('b'), true, doubtsOf(again, first, id('b')))
    expect(toAskOf(again, said).filter((name) => name !== 'a'), doubt).toEqual([])
    const never = firstAnswers(foundBy(taken, { ...of, former: {} }))
    expect([[...never.without], [...never.proposed]], `${doubt}, of which nothing was said`).toEqual([['b'], ['b']])
    const same = foundBy(taken, { ...of, former: { confirmed: new Set([`b ${doubt}` as const]) } })
    expect([[...firstAnswers(same).without], toAskOf(same, firstAnswers(same)).filter((name) => name !== 'a')], `${doubt} again`).toEqual([[], []])
  }
})

test('a yes about one that was let in by whoever took this browser out says nothing of one that did so itself', () => {
  const again = foundBy(taken, { remover: 'b', former: { confirmed: new Set(['b suspect']) } })
  const first = firstAnswers(again)
  expect(doubtsOf(again, first, id('b'))).toEqual(['remover'])
  expect(toAskOf(again, first)).toContain('b')
  const other = foundBy(taken, { remover: 'a', former: {} })
  expect([doubtsOf(other, firstAnswers(other), id('a')), doubtsOf(other, firstAnswers(other), id('b')).includes('suspect')]).toEqual([['remover'], true])
})

test('one that the user took out before this browser lost its place is to leave still, unless the user kept it since', () => {
  const before = foundBy(taken, { former: {}, wanted: { leaving: ids('a') } })
  expect([[...before.leaving], [...before.said], [...before.along]]).toEqual([['a', 'b'], ['a'], ['b']])
  expect([...before.answered], 'past what nobody reads it is asked about').toEqual([])
})

test('those that came by one that the user took out, and that is out already, are asked about', () => {
  const since = vaultOf(['lost', recoveryIdentifier, true], ['here', recoveryIdentifier, true], ['a', 'lost'], ['b', 'lost'], ['c', recoveryIdentifier])
  for (const wanted of [{ leaving: ids('lost') }, { takenOut: new Map([[id('lost'), ids()]]) }]) {
    const again = foundBy(since, { former: {}, wanted })
    const first = firstAnswers(again)
    expect([...first.without]).toEqual(['a', 'b'])
    expect(doubtsOf(again, first, id('a'))).toEqual(['guest'])
  }
  const kept = foundBy(since, { former: {}, wanted: { takenOut: new Map([[id('lost'), ids('a')]]) } })
  expect([[...kept.leaving], toAskOf(kept, firstAnswers(kept))], 'a yes is not asked for again').toEqual([['b'], []])
})

test('one that was kept as the guest of one device is asked about as that of another one, though both are out', () => {
  const chain = vaultOf(['lost', recoveryIdentifier, true], ['here', recoveryIdentifier, true], ['b', 'lost', true], ['c', 'b'])
  const found = (ofB: ReadonlySet<Identifier>) => foundBy(chain, { former: {}, wanted: { takenOut: new Map([[id('lost'), ids('b', 'c')], [id('b'), ofB]]) } })
  const asked = found(ids())
  const first = firstAnswers(asked)
  expect([[...first.without], [...first.confirmed], doubtsOf(asked, first, id('c'))]).toEqual([['c'], [], ['guest']])
  expect([...found(ids('c')).leaving], 'a yes was said for each').toEqual([])
})

test('with nobody to ask, one that was kept by a yes about something else loses its place', () => {
  expect([...foundBy(taken, { remover: 'b', former: { confirmed: new Set(['b guest']) } }).leaving]).toEqual(['b'])
  expect([...foundBy(taken, { returning: ['b'], former: { confirmed: new Set(['b suspect']) } }).leaving]).toEqual(['b'])
  expect([...foundBy(taken, { former: { leaving: ids('a'), confirmed: new Set(['b letIn']) } }).leaving]).toEqual(['a', 'b'])
  expect([...foundBy(taken, { former: { leaving: ids('a'), confirmed: new Set(['b guest']) } }).leaving]).toEqual(['a'])
})

test('one that was only proposed to leave by a former try is not one that the user took out', () => {
  const again = foundBy(taken, { returning: ['a'], former: { leaving: ids('a'), along: ids('a') } })
  const first = firstAnswers(again)
  expect([[...first.without], [...first.proposed]]).toEqual([['a'], ['a']])
  expect(isByChoice(again, first, id('b'))).toBe(false)
  const chosen = foundBy(taken, { returning: ['a'], former: { leaving: ids('a') } })
  expect([...firstAnswers(chosen).without]).toEqual(['a', 'b'])
  expect(isByChoice(chosen, firstAnswers(chosen), id('b'))).toBe(true)
})

test('as the words change too, one that is a guest since a yes about something else is asked about', () => {
  // That screen knows of guests alone: neither who took a browser out nor who is back.
  const here = { ...places(vault, { guests: ids('a') }), ...{ leaving: ids('a', 'other'), said: ids('other'), along: ids(), answered: ids(), confirmed: new Set(['a suspect'] as const), isEndUnreadable: false } }
  const first = firstAnswers(here)
  expect([...first.without]).toEqual(['other'])
  expect(toAskOf(here, first)).toEqual(['a'])
})

test('those that were proposed already take nobody along with another one that leaves', () => {
  const back = vaultOf(['r', recoveryIdentifier], ['here', 'r', true], ['c', 'here'], ['d', 'r'], ['box', recoveryIdentifier], ['e', 'box'])
  const proposed: Answers = { ...none(), without: new Set([id('r')]) }
  expect([...takenAlong(back, proposed)], 'nothing is looked for past the place that this browser had').toEqual(['d'])
  const next = answered(back, proposed, id('box'), false)
  expect([...next.without].sort()).toEqual(['box', 'e', 'r'])
  expect([...answered(back, next, id('box'), true).without]).toEqual(['r'])
})

test('one that is out since, as the user wanted, has those that it let in asked about as one that leaves', () => {
  const since = { ...vault, outSince: new Set([id('lost')]) }
  expect([...takenAlong(since, none())].sort()).toEqual(['a', 'b'])
  const all = { ...none(), without: new Set([id('a'), id('b'), id('other')]), along: new Set([id('b')]) }
  expect([...answered(since, all, id('other'), true).without].sort(), 'none comes back unasked').toEqual(['a', 'b'])
})

test('one that is owed to another that leaves stays out', () => {
  expect(lost('-a -tv +tv')).toEqual(['a', 'b'])
  expect(lost('-tv !b +tv -a'), 'kept by a yes, whichever leaves').toEqual(['a'])
})

test('this browser is taken along by nobody, and those that wait for an answer take nobody along', () => {
  const own = vaultOf(['tv', recoveryIdentifier], ['here', 'tv'], ['a', 'tv'])
  expect([...answered(own, none(), id('tv'), false).without]).toEqual(['tv', 'a'])
  const all = new Set(['tv', 'a', 'b', 'other'].map(id))
  const waiting: Answers = { ...none(), without: all, unanswered: all }
  expect([...takenAlong(vault, waiting)]).toEqual([])
  const one = answered(vault, waiting, id('tv'), false)
  expect([...takenAlong(vault, one)].sort()).toEqual(['a', 'b'])
  expect([...one.unanswered].sort(), 'each is still to be answered for').toEqual(['a', 'b', 'other'])
})
