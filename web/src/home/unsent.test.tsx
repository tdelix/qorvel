// @vitest-environment happy-dom
import { render } from 'preact'
import { act } from 'preact/test-utils'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { openLanguage } from '../language.ts'
import { sendChanges, sending, type Sending } from '../sync/sending.ts'
import { Unsent } from './unsent.tsx'

vi.mock('../sync/sending.ts', async () => ({ sending: (await import('@preact/signals')).signal(null), sendChanges: vi.fn() }))

const [away, sent]: Sending[] = [
  { isOpen: true, isRunning: false, problem: 'away', ended: 1 },
  { isOpen: true, isRunning: false, problem: null, ended: 2 },
]
const page = document.createElement('div')
const draw = (count: number, now: Sending) =>
  act(() => {
    sending.value = now
    render([<h1 tabIndex={-1}>Sources</h1>, <Unsent count={count} />], page)
  })
const status = () => page.querySelector('[role=status]')

beforeEach(async () => {
  await openLanguage()
  document.body.append(page)
})
afterEach(() => {
  render(null, page)
  page.remove()
})

test('what is said of a sending is said in a place that was there before, its end included', async () => {
  await draw(0, sent!)
  const place = status()
  expect(place?.textContent).toBe('')
  await draw(1, away!)
  expect(status()).toBe(place)
  expect(place?.textContent).toContain('The storage')
  await draw(1, sent!)
  expect(place?.textContent, 'it is not known yet whether all went').toBe('')
  await draw(0, sent!)
  expect(place?.textContent).toBe('Your changes are sent.')
})

test('nothing is said of what left at the first time', async () => {
  await draw(1, sent!)
  await draw(0, sent!)
  expect(status()?.textContent).toBe('')
})

test('whoever tried again goes on from the title once the button is gone, and nobody else is moved', async () => {
  vi.mocked(sendChanges).mockResolvedValue()
  await draw(1, away!)
  const button = page.querySelector('button')!
  button.focus()
  await act(async () => button.click())
  await draw(0, sent!)
  expect(document.activeElement).toBe(page.querySelector('h1'))
  page.querySelector('h1')!.blur()
  await draw(1, away!)
  await draw(0, sent!)
  expect(document.activeElement).toBe(document.body)
})
