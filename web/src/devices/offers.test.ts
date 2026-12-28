// @vitest-environment happy-dom
import { beforeAll, expect, test } from 'vitest'
import { openLanguage } from '../language.ts'
import type { Choices, DeviceSetting } from './device-settings.ts'
import { hasName, levelName, offerOf } from './offers.ts'

const setting = (key: string, choices: Choices, value: DeviceSetting['value'] = null, isUnknown = false): DeviceSetting => ({ key, heading: 'app', choices, value, isUnknown, standing: 'settled' })
beforeAll(openLanguage)

const offered = (one: DeviceSetting, level: string | null = null) => offerOf(one, level)?.choices.map(({ name }) => name)

test('the values offered are those that the device says, after the one it came with', () => {
  expect(offered(setting('idle_stop_hours', { from: 0, to: 2 }))).toEqual(['As it came', 'Off', '1 hour', '2 hours'])
  expect(offered(setting('double_press_millis', { from: 200, to: 600 }))).toEqual(['As it came', '200 ms', '300 ms', '400 ms', '500 ms', '600 ms'])
  expect(offered(setting('screen_margin', { from: 0, to: 2 }))).toEqual(['As it came', '0%', '1%', '2%'])
  expect(offered(setting('start_screen', { among: ['guide', 'list'] }))).toEqual(['As it came', 'Guide', 'Channel list'])
  const offer = offerOf(setting('screen_margin', { from: 0, to: 5 }, 3), null)!
  expect([offer.current, offer.valueOf('0'), offer.valueOf(null)]).toEqual(['3', 0, null])
})

test('what the device measured is told by the choice that goes by it', () => {
  const its = { among: ['auto', 'light', 'rich'] }
  expect(offered(setting('render_setting', its), levelName('rich'))).toEqual(['Automatic (Rich)', 'Light', 'Rich'])
  expect(offerOf(setting('render_setting', its), null)?.current, 'nothing chosen is automatic').toBe('auto')
  expect([levelName('dazzling'), levelName('auto'), levelName(null)]).toEqual([null, null, null])
  expect(offered(setting('render_setting', { among: ['light', 'rich'] })), 'a device without the automatic choice').toEqual(['As it came', 'Light', 'Rich'])
})

test('bounds that nobody would give draw no endless list', () => {
  for (const to of [1e6, Number.MAX_SAFE_INTEGER]) expect(offered(setting('screen_margin', { from: 0, to }))).toHaveLength(21)
  expect(offered(setting('screen_margin', { from: 0, to: 1e6 }, 90)), 'the one in use is there').toContain('90%')
  expect(offered(setting('double_press_millis', { from: 200, to: 600 }, 250))).toContain('250 ms')
})

test('what has no words here is not offered, and what is in use without them is said', () => {
  expect(offered(setting('start_screen', { among: ['guide', 'cinema', 'toString'] }))).toEqual(['As it came', 'Guide'])
  expect(offerOf(setting('start_screen', { among: ['cinema'] }), null)).toBeNull()
  expect(offerOf(setting('remote_mapping', { format: 1 }), null)).toBeNull()
  expect(offerOf(setting('toString', { from: 0, to: 1 }), null)).toBeNull()
  const without = [setting('start_screen', { among: ['guide'] }, null, true), setting('start_screen', { among: ['guide', 'cinema'] }, 'cinema')].map((one) => offerOf(one, null)!)
  expect(without.map((offer) => [hasName(offer), offer.choices.some(({ value }) => value === offer.current)])).toEqual([[false, false], [false, false]])
  expect(hasName(offerOf(setting('start_screen', { among: ['guide'] }), null)!), 'nothing chosen has one').toBe(true)
})
