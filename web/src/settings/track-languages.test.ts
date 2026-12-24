import { expect, test } from 'vitest'
import { offeredTrackLanguages, trackLanguageName } from './track-languages.ts'

test('the languages of the app come first, then the others, by the name their reader knows', () => {
  const offered = offeredTrackLanguages(null, 'fr').map((tag) => trackLanguageName(tag, 'fr'))
  expect(offered.slice(0, 8)).toEqual(['Allemand', 'Anglais', 'Espagnol', 'Français', 'Néerlandais', 'Albanais', 'Arabe', 'Bosniaque'])
  expect(offered).toHaveLength(new Set(offered).size)
  expect(offeredTrackLanguages(null, 'de').slice(0, 5)).toEqual(['de', 'en', 'fr', 'nl', 'es'])
})

test('one that another version chose is offered too, once, whatever it is', () => {
  expect(offeredTrackLanguages('ga', 'en')).toContain('ga')
  expect(offeredTrackLanguages('nl', 'en').filter((tag) => tag === 'nl')).toHaveLength(1)
  expect(trackLanguageName('not a tag', 'en')).toBe('Not a tag')
})
