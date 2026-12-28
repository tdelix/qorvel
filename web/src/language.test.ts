// @vitest-environment happy-dom
import { beforeEach, expect, test, vi } from 'vitest'

const load = async (...preferred: string[]) => {
  vi.resetModules()
  vi.spyOn(navigator, 'languages', 'get').mockReturnValue(preferred)
  const language = await import('./language.ts')
  await language.openLanguage()
  return language
}

beforeEach(() => localStorage.clear())

test('the first language of the browser that the site speaks, English otherwise', async () => {
  expect((await load('pt-BR', 'nl-BE', 'fr')).language.value).toBe('nl')
  expect((await load('pt-BR')).language.value).toBe('en')
})

test('a chosen language takes over at once and is remembered', async () => {
  const site = await load('fr-BE')
  expect(site.text('settings_app_language')).toBe('Langue de l’app')
  await site.chooseLanguage('de')
  expect(site.text('settings_app_language')).toBe('Sprache der App')
  expect(document.documentElement.lang).toBe('de')
  expect((await load('fr-BE')).language.value).toBe('de')
})

test('the last of two quick choices wins', async () => {
  const site = await load('fr')
  await Promise.all([site.chooseLanguage('es'), site.chooseLanguage('nl')])
  expect(site.language.value).toBe('nl')
  expect(site.text('settings_app_language')).toBe('Taal van de app')
})

test('a language that cannot be loaded leaves the page as it is, or in English at the start', async () => {
  const texts = await import('./texts/index.ts')
  vi.spyOn(console, 'warn').mockImplementation(() => {})
  vi.doMock('./texts/index.ts', () => ({ ...texts, load: { ...texts.load, de: () => Promise.reject(new Error('gone')) } }))
  try {
    const site = await load('fr')
    await site.chooseLanguage('de')
    expect(site.language.value).toBe('fr')
    expect(localStorage.getItem('qorvel.language')).toBeNull()
    expect((await load('de')).language.value).toBe('en')
  } finally {
    vi.doUnmock('./texts/index.ts')
  }
})

test('plurals and numbers follow the language', async () => {
  const site = await load('fr-BE')
  expect(site.plural('list_group_channels', 0)).toBe('0 chaîne')
  expect(site.plural('list_group_channels', 2)).toBe('2 chaînes')
  expect(site.plural('list_group_channels', 1_000_000)).toMatch(/^1\s000\s000 de chaînes$/)
  await site.chooseLanguage('en')
  expect(site.plural('list_group_channels', 0)).toBe('0 channels')
  expect(site.plural('list_group_channels', 1234)).toBe('1,234 channels')
})

test('dates and times follow the language, and the region of the browser', async () => {
  const site = await load('en-US', 'nl-BE')
  const moment = new Date(2026, 2, 7, 20, 5)
  expect(site.date(moment)).toBe('March 7, 2026')
  expect(site.time(moment)).toMatch(/^8:05\sPM$/)
  await site.chooseLanguage('nl')
  expect(site.date(moment)).toBe('7 maart 2026')
  expect(site.time(moment)).toBe('20:05')
})
