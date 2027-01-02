import { expect, test } from 'vitest'
import { emptyOverlay, FieldWrite } from '../shared/shared.mjs'
import { whosePin, type Guarded } from './whose-pin.ts'

/** Each profile by a word: `adult`, `child`, with `pin` and `cap` when it has them. */
const household = (profiles: Record<string, string>) =>
  emptyOverlay().mergedWith(
    Object.entries(profiles).flatMap(([id, words], at) => {
      const has = (word: string) => words.includes(word)
      const fields = { name: id, created_at: at + 1, is_child: has('child') ? 1 : 0, pin_hash: has('pin') ? `${at}`.repeat(64) : null, pin_salt: has('pin') ? 'cd'.repeat(16) : null, rating_cap: has('cap') ? 12 : null }
      return Object.entries(fields).map(([field, value]) => new FieldWrite(`profile/${id}`, field, value, '000000000000010:0000000000:tv'))
    }),
    [],
  )
const asked = (profiles: Record<string, string>, id: string) =>
  Object.fromEntries((['deletion', 'noPin', 'pin', 'cap'] as Guarded[]).map((what) => [what, whosePin(household(profiles), id, what)?.map((profile) => profile.id) ?? null]))

test('a profile goes, or loses its PIN, with this PIN alone', () => {
  const profiles = { A: 'adult pin', B: 'adult pin', K: 'child pin' }
  expect(asked(profiles, 'A')).toMatchObject({ deletion: ['A'], noPin: ['A'] })
  expect(asked(profiles, 'K')).toMatchObject({ deletion: ['K'], noPin: ['K'] })
})

test('a new PIN asks for the former one, or for that of another adult, never for that of a child', () => {
  expect(asked({ A: 'adult pin', B: 'adult pin', K: 'child pin', L: 'child pin' }, 'A').pin).toEqual(['A', 'B'])
  expect(asked({ A: 'adult pin', B: 'adult pin', K: 'child pin', L: 'child pin' }, 'K').pin).toEqual(['K', 'A', 'B'])
  expect(asked({ A: 'adult pin', K: 'child pin' }, 'A').pin).toEqual(['A'])
})

test('an adult without a PIN gives a child a new one, and no other adult', () => {
  expect(asked({ A: 'adult pin', B: 'adult', C: 'adult pin' }, 'A').pin).toEqual(['A', 'C'])
  expect(asked({ A: 'adult pin', B: 'adult', K: 'child pin' }, 'A')).toMatchObject({ pin: ['A'], noPin: ['A'], deletion: ['A'] })
  expect(asked({ B: 'adult', C: 'adult pin', K: 'child pin' }, 'K').pin).toBeNull()
})

test('a limit asks for the PIN of the only adult, once there is one', () => {
  expect(asked({ A: 'adult pin cap', K: 'child pin' }, 'A').cap).toEqual(['A'])
  expect(asked({ A: 'adult pin', K: 'child pin' }, 'A').cap).toBeNull()
  expect(asked({ A: 'adult pin cap', B: 'adult pin' }, 'A').cap).toBeNull()
  expect(asked({ A: 'adult', K: 'child pin cap' }, 'K').cap).toBeNull()
})

test('the first PIN of an adult asks for that of another one, once one has any, never for that of a child', () => {
  expect(asked({ A: 'adult', B: 'adult pin' }, 'A').pin).toEqual(['B'])
  expect(asked({ A: 'adult', B: 'adult pin', C: 'adult', D: 'adult pin', K: 'child pin' }, 'A').pin).toEqual(['B', 'D'])
  expect(asked({ A: 'adult', B: 'adult' }, 'A').pin).toBeNull()
  expect(asked({ A: 'adult', B: 'adult', K: 'child pin' }, 'A').pin).toBeNull()
  // One of a child without any, which no app makes, is nobody's way to an adult.
  expect(asked({ A: 'adult pin', K: 'child' }, 'K').pin).toBeNull()
})

test('no three gestures of whoever knows no PIN of an adult lead to that of one', () => {
  const [closed, known] = [{ B: 'adult pin', C: 'adult pin' }, new Set(['K', 'L'])]
  const homes: Record<string, string>[] = [closed, { A: 'adult', ...closed }, { A: 'adult', ...closed, K: 'child pin' }, { A: 'adult', E: 'adult', ...closed, K: 'child pin', L: 'child pin' }, { ...closed, K: 'child pin' }]
  const isLet = (home: Record<string, string>, id: string, what: Guarded, ofKnown: ReadonlySet<string>) => {
    const whose = whosePin(household(home), id, what)
    return whose === null || whose.some((one) => ofKnown.has(one.id))
  }
  /** What one gesture makes of a home, with those whose PIN is known then. */
  const after = (home: Record<string, string>, ofKnown: ReadonlySet<string>): [typeof home, ReadonlySet<string>][] => {
    const made: [typeof home, ReadonlySet<string>][] = [
      [{ ...home, N: 'adult' }, ofKnown],
      [{ ...home, M: 'child pin' }, new Set([...ofKnown, 'M'])],
    ]
    for (const [id, words] of Object.entries(home)) {
      const { [id]: _, ...others } = home
      if (isLet(home, id, 'pin', ofKnown)) made.push([{ ...home, [id]: `${words.replace(' pin', '')} pin` }, new Set([...ofKnown, id])])
      if (words === 'adult pin' && isLet(home, id, 'noPin', ofKnown)) made.push([{ ...home, [id]: 'adult' }, ofKnown])
      if (isLet(home, id, 'deletion', ofKnown)) made.push([others, ofKnown])
    }
    return made
  }
  for (const home of homes) {
    let states: [typeof home, ReadonlySet<string>][] = [[home, known]]
    for (let gestures = 0; gestures < 3; gestures++) states = states.flatMap(([one, ofKnown]) => after(one, ofKnown))
    for (const [one, ofKnown] of states) {
      expect(one, JSON.stringify(home)).toMatchObject(closed)
      expect(Object.keys(one).filter((id) => ofKnown.has(id) && one[id]!.startsWith('adult'))).toEqual([])
    }
  }
})

test('nothing more is asked for a profile without a PIN, or that is gone', () => {
  const none = { deletion: null, noPin: null, pin: null, cap: null }
  expect(asked({ A: 'adult cap', K: 'child pin' }, 'A')).toEqual(none)
  expect(asked({ A: 'adult cap', B: 'adult pin' }, 'A')).toEqual({ ...none, pin: ['B'] })
  expect(asked({ A: 'adult pin' }, 'Z')).toEqual(none)
})
