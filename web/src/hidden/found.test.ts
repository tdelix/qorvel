// @vitest-environment happy-dom
import { beforeAll, expect, test } from 'vitest'
import { openLanguage } from '../language.ts'
import { CoveredLine, HiddenLine, type Overlay } from '../shared/shared.mjs'
import { itemsToFind } from './found.ts'

beforeAll(() => openLanguage())

/** What hides a channel may be left out of what is hidden, as an adult group that its provider does not tell to be one. */
test('a channel that would still be nowhere once the rest is shown again is not offered', () => {
  const hidden = [new HiddenLine('group/s/g', 'group', null, null, 'Fictive group', 1, false)]
  const overlay = {
    covered: () => [new CoveredLine('channel/s/1', 'Fictive One', ['group/s/g']), new CoveredLine('channel/s/2', 'Fictive Two', ['group/s/untold', 'group/s/g'])],
  } as unknown as Overlay
  expect(itemsToFind(overlay, 'viewer', { delivered: [] }, hidden).map(({ item }) => ({ id: item().id, shows: item().shows }))).toEqual([
    { id: 'group/s/g', shows: ['group/s/g'] },
    { id: 'channel/s/1', shows: ['group/s/g'] },
  ])
})
