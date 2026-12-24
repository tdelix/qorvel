// @vitest-environment happy-dom
import { beforeAll, expect, test } from 'vitest'
import { openLanguage } from '../language.ts'
import type { ListedSource } from '../list/effective-list.ts'
import type { ShownChannel, ShownGroup, ShownPlaylist } from '../shared/shared.mjs'
import { asGroups, holds } from './as-groups.ts'
import { firstNumber, newPlaylist, numberTyped, renamePlaylist } from './ask.ts'

beforeAll(openLanguage)

const channel = (id: string, quality: string | null): ShownChannel => ({
  id, source: id.split('/')[1]!, key: id, name: id, number: 7, country: null, theme: null, qualities: [], quality, mark: null, logo: null,
})
const [a, b] = [channel('channel/house/a', 'HD'), channel('channel/cabin/b', null)]
const groups = [{ grouping: 'country', id: 'country/BE', name: null, channels: [a, b] }] as ShownGroup[]
const sources = (state: ListedSource['state']): ListedSource[] => [{ id: 'house', name: 'House', state }, { id: 'cabin', name: 'Cabin', state: 'ready' }]
const playlist = (id: string, name: string, channels: ShownPlaylist['channels'] = [], first = 1): ShownPlaylist => ({ id, name, firstNumber: first, channels })
const line = (channel: string, number: number, name: string | null, missing = false) => ({ channel, number, name, missing })
const marks = (its: ShownPlaylist, state: ListedSource['state'] = 'ready') => asGroups({ playlists: [its], groups, sources: sources(state) })[0]!.channels.map(({ name, number, mark }) => [name, number, mark])

test('a playlist has its own numbers and names, and tells its sources apart when it has several', () => {
  expect(marks(playlist('p', 'Evening', [line(a.id, 10, 'Mine')]))).toEqual([['Mine', 10, 'HD']])
  expect(marks(playlist('p', 'Evening', [line(a.id, 10, 'Mine'), line(b.id, 11, 'B')]))).toEqual([['Mine', 10, 'House · HD'], ['B', 11, 'Cabin']])
})

test('what is missing is not said to be gone while its source is not read', () => {
  const its = playlist('p', 'Evening', [line('channel/house/gone', 1, null, true)])
  const [read, unread] = [marks(its)[0]!, marks(its, 'waiting')[0]!]
  expect(read[2]).toBeTruthy()
  expect(unread[2]).toBeTruthy()
  expect(unread[2]).not.toBe(read[2])
})

test('a playlist holds what it has', () => {
  const its = playlist('p', 'Evening', [line(a.id, 1, 'A')])
  expect([holds(its, a.id), holds(its, b.id)]).toEqual([true, false])
})

test('the name proposed is free, and one that is taken, empty or too long is refused', () => {
  const first = newPlaylist(null, []).proposed
  const others = [playlist('p', first.toUpperCase()), playlist('q', 'Evening')]
  const ask = newPlaylist(null, others)
  expect(ask.proposed).not.toBe(first)
  expect(ask.refuse!(ask.proposed)).toBeNull()
  expect(new Set(['', 'evening ', 'x'.repeat(41)].map((typed) => ask.refuse!(typed))).size).toBe(3)
  expect(ask.refuse!('x'.repeat(40))).toBeNull()
  // Its own name is not taken by itself.
  expect(renamePlaylist(others[1]!, others).refuse!('EVENING')).toBeNull()
})

test('a first number is a whole one that a remote control can type', () => {
  expect(['1', ' 42 ', '999999', '0', '1000000', '-3', '1.5', '1e3', '', 'x'].map(numberTyped)).toEqual([1, 42, 999_999, null, null, null, null, null, null, null])
  const ask = firstNumber(playlist('p', 'Evening', [], 100))
  expect([ask.proposed, ask.refuse!('0') === null, ask.refuse!('5')]).toEqual(['100', false, null])
})
