import { expect, test } from 'vitest'
import { SourceChannel, SourceGroup } from '../shared/shared.mjs'
import { differences } from './news.ts'

const channel = (key: string, name: string, { adult = false, group = 'g', shown = null as string | null, line = null as string | null, tvgId = null as string | null } = {}) =>
  new SourceChannel(key, 0, name, shown, group, null, 'BE', 'news', adult, tvgId, line, 6, null)
const groups = [new SourceGroup('g', 'Fictive', 0, false), new SourceGroup('x', 'Fictive adults', 1, true)]
const index = (...channels: SourceChannel[]) => ({ groups, channels })
const names = (former: SourceChannel[], now: SourceChannel[]) => {
  const { arrived, gone } = differences('s0', index(...former), index(...now))
  return [arrived.map(({ name }) => name), gone.map(({ name }) => name)]
}

test('what came and what went are told by the names that the list gives them', () => {
  const { arrived, gone } = differences('s0', index(channel('1', 'One'), channel('2', 'Two')), index(channel('2', 'Two'), channel('3', 'BE: Three', { shown: 'Three' })))
  expect(arrived).toEqual([{ id: 'channel/s0/3', name: 'Three', country: 'BE', theme: 'news' }])
  expect(gone.map(({ id }) => id)).toEqual(['channel/s0/1'])
})

test('a renewed source whose channels have other keys brings nothing new', () => {
  expect(names([channel('1', 'One'), channel('2', 'Two')], [channel('11', 'One'), channel('12', 'Two')])).toEqual([[], []])
  // One of two of the same name went.
  expect(names([channel('1', 'One'), channel('2', 'One')], [channel('11', 'One')])).toEqual([[], ['One']])
  // The same key under another name is the same channel.
  expect(names([channel('1', 'One')], [channel('1', 'One HD')])).toEqual([[], []])
})

test('what is adult is not told, by itself nor by its group', () => {
  expect(names([channel('4', 'Four', { group: 'x' })], [channel('2', 'Two', { adult: true }), channel('3', 'Three', { group: 'x' }), channel('5', 'Five')])).toEqual([['Five'], []])
})

test('a quality of an adult channel is not told, as the list does not show it', () => {
  const adult = channel('1', 'X HD', { adult: true, line: 'x', tvgId: 'x.be' })
  expect(names([adult], [adult, channel('2', 'X 4K', { line: 'x' }), channel('3', 'X other', { line: 'x', tvgId: 'other.be' })])).toEqual([['X other'], []])
  // One that was there alone goes as the adult one comes.
  expect(names([channel('2', 'X 4K', { line: 'x' })], [adult])).toEqual([[], []])
})
