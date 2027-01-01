// @vitest-environment happy-dom
import { beforeAll, expect, test } from 'vitest'
import { openLanguage } from '../language.ts'
import { CoveredLine, HiddenLine, Source, type Overlay } from '../shared/shared.mjs'
import { itemsToFind } from './found.ts'

beforeAll(() => openLanguage())

/** What hides a channel may be left out of what is hidden, as an adult group that its provider does not tell to be one. */
test('a channel that would still be nowhere once the rest is shown again is not offered', () => {
  const hidden = [new HiddenLine('group/s/g', 'group', null, null, 'Fictive group', 1, false)]
  const overlay = {
    writes: [],
    covered: () => [new CoveredLine('channel/s/1', 'Fictive One', ['group/s/g']), new CoveredLine('channel/s/2', 'Fictive Two', ['group/s/untold', 'group/s/g'])],
  } as unknown as Overlay
  const source = new Source('s', 1, [], [])
  expect([...itemsToFind(overlay, 'viewer', { delivered: [source] }, hidden)].flatMap((its) => its ?? []).map(({ item }) => ({ id: item().id, shows: item().shows }))).toEqual([
    { id: 'group/s/g', shows: ['group/s/g'] },
    { id: 'channel/s/1', shows: ['group/s/g'] },
  ])
})
