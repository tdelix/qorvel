import { expect, test } from 'vitest'
import { areHeld, countersOf, holds, joined, without } from './counters.ts'

test('counters are told by their highest and what is missing below it', () => {
  expect(countersOf([])).toEqual({ max: 0, gaps: [] })
  expect(countersOf([3, 1, 2])).toEqual({ max: 3, gaps: [] })
  expect(countersOf([9, 3, 4, 7, 3])).toEqual({ max: 9, gaps: [[1, 2], [5, 6], [8, 8]] })
  const counters = countersOf([3, 4, 7])
  expect([0, 1, 2, 3, 4, 5, 6, 7, 8].filter((counter) => holds(counters, counter))).toEqual([3, 4, 7])
})

test('two runs of counters are joined, whatever they lack', () => {
  const all = [[], [1], [3], [1, 2, 3], [2, 5, 6], [4, 9], [1, 7, 8, 9]]
  for (const one of all) for (const other of all) expect(joined(countersOf(one), countersOf(other)), `${one} and ${other}`).toEqual(countersOf([...one, ...other]))
})

test('one number is taken out of a run, wherever it stands', () => {
  for (const all of [[1], [1, 2, 3], [2, 5, 6], [1, 3, 5], [4], [1, 5]])
    for (let left = 0; left < 8; left++) expect(without(countersOf(all), left), `${all} but ${left}`).toEqual(countersOf(all.filter((counter) => counter !== left)))
})

test('counters are held when one or the other of those read holds each', () => {
  const seen = { max: 9, gaps: [[4, 5]] as [number, number][] }
  expect(areHeld(seen, [countersOf([1, 2, 3, 6, 7, 8, 9])])).toBe(true)
  expect(areHeld(seen, [countersOf([1, 2, 3]), countersOf([3, 6, 7, 8, 9, 10])])).toBe(true)
  expect(areHeld(seen, [countersOf([1, 2, 3, 6, 7, 9])])).toBe(false)
  expect(areHeld(seen, [countersOf([1, 2, 3, 4, 5, 6, 7, 8])])).toBe(false)
  expect(areHeld({ max: 0, gaps: [] }, [])).toBe(true)
  // Whoever wrote it may say anything.
  expect(areHeld({ max: Number.MAX_SAFE_INTEGER, gaps: [] }, [{ max: Number.MAX_SAFE_INTEGER, gaps: [] }])).toBe(true)
})
