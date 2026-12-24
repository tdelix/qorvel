import { expect, test } from 'vitest'
import { emptyOverlay, settingsRegistry } from '../shared/shared.mjs'
import { controls } from './controls.tsx'
import { ofProfile } from './registry.ts'

test('every setting that a profile shares has its place on the screen, and no other', () => {
  const offered = [...ofProfile.values()].flat()
  expect(Object.keys(controls).sort()).toEqual([...offered].sort())
  expect(
    emptyOverlay()
      .settingsOf('nobody')
      .map(({ key }) => key)
      .sort(),
  ).toEqual([...offered].sort())
  expect([...ofProfile.keys()]).toEqual(['appearance', 'playback', 'lists'])
})

test('the registry says in which record each of them is written', () => {
  const { settings } = JSON.parse(settingsRegistry()) as { settings: { key: string; place: string }[] }
  const placed = (place: string) => settings.filter((one) => one.place === place && one.key in controls).map(({ key }) => key)
  expect(placed('profile')).toEqual(['ui_language', 'audio_languages', 'subtitle_languages', 'accent', 'background'])
  expect(placed('layout')).toEqual(['ranking', 'group_mode', 'group_variants', 'simple_names', 'show_numbers'])
  expect(placed('setting')).toEqual([])
})
