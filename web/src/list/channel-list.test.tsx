// @vitest-environment happy-dom
import { render } from 'preact'
import { act } from 'preact/test-utils'
import { beforeAll, expect, test } from 'vitest'
import { openLanguage } from '../language.ts'
import type { ShownChannel, ShownGroup } from '../shared/shared.mjs'
import { ChannelList } from './channel-list.tsx'
import { movedTo, type Moving } from './move.ts'

beforeAll(openLanguage)

test('a line that is as it was is not drawn again when another one moves', () => {
  const drawn: string[] = []
  const channel = (at: number): ShownChannel => ({
    id: `channel/main/${at}`, source: 'main', key: `${at}`, name: `Fictive ${at}`, number: at + 1, country: 'BE', theme: 'sport', qualities: [], mark: null, logo: null,
    get quality() {
      drawn.push(this.key)
      return null
    },
  })
  const channels = Array.from({ length: 500 }, (_, at) => channel(at))
  const from: Moving = { groups: [{ id: 'country/BE', grouping: 'country', name: null, channels } as ShownGroup], group: 'country/BE', items: new Set(['channel/main/2']) }
  const page = document.body.appendChild(document.createElement('main'))
  const show = (moved: Moving) => act(() => render(<ChannelList groups={moved.groups} showsNumbers={false} open={open} moved={moved} />, page))
  const open = () => {}
  const names = () => [...page.querySelectorAll('li b')].map((name) => name.textContent)

  show(from)
  expect(names().length).toBeGreaterThan(5)
  // Those near the screen alone.
  expect(names().length).toBeLessThan(60)
  drawn.length = 0
  show(movedTo(from, 3))
  expect(names().slice(0, 5)).toEqual(['Fictive 0', 'Fictive 1', 'Fictive 3', 'Fictive 2', 'Fictive 4'])
  expect(new Set(drawn)).toEqual(new Set(['2', '3']))
})
