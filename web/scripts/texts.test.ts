import { fileURLToPath } from 'node:url'
import { expect, test } from 'vitest'
import { collect, languages, modules, parse, readFolder, type Texts } from './texts.ts'

const xml = (body: string) => `<?xml version="1.0" encoding="utf-8"?>\n<resources>\n${body}\n</resources>`
const hello = (words: string) => parse(xml(`<string name="hello">${words}</string>`), 'test')
const everywhere = (texts: Texts) => Object.fromEntries(languages.map((language) => [language, texts])) as Record<(typeof languages)[number], Texts>
const nothing = everywhere(new Map())

test('entities, escapes and comments are read as the app reads them', () => {
  expect(hello('A &amp; B \\n\\u00e9 &lt;c&gt;<!-- aside -->')).toEqual(new Map([['hello', 'A & B \né <c>']]))
})

test('what the reader does not know stops the build', () => {
  expect(() => parse(xml('<string-array name="a"/>'), 'x.xml')).toThrow('x.xml: not understood: <string-array name="a"/>')
  expect(() => hello('a \\q b')).toThrow('escape')
  expect(() => hello('a &nbsp; b')).toThrow('entity')
  expect(() => hello('a <b>bold</b>')).toThrow('markup')
  expect(() => hello('100%')).toThrow('placeholder')
  expect(() => parse(xml('<string name="a">1</string><string name="a">2</string>'), 'x.xml')).toThrow('a: written twice')
})

test('a text missing from one language stops the build', () => {
  const app = { ...everywhere(hello('Hi')), nl: new Map() }
  expect(() => collect({ app, site: nothing, shared: ['hello'] })).toThrow('hello: missing in nl')
  expect(() => collect({ app: nothing, site: { ...everywhere(hello('Hi')), de: new Map() }, shared: [] })).toThrow('hello: missing in de')
  expect(() => collect({ app: nothing, site: { ...nothing, es: hello('Hola') }, shared: [] })).toThrow('hello: missing in en')
})

test('an empty text counts as missing', () => {
  expect(() => collect({ app: { ...everywhere(hello('Hi')), es: hello('  ') }, site: nothing, shared: ['hello'] })).toThrow('hello: missing in es')
})

test('a translation takes the same values as the English text', () => {
  const app = { ...everywhere(hello('Hi %1$s')), fr: hello('Salut %1$d') }
  expect(() => collect({ app, site: nothing, shared: ['hello'] })).toThrow('hello: fr takes other values than en')
})

test('a text may leave out a value its place in the list keeps', () => {
  const texts = collect({ app: everywhere(hello('%2$s or Back')), site: nothing, shared: ['hello'] })
  expect(modules(texts)['index.ts']).toContain('hello: [string | number, string]')
  const app = { ...everywhere(hello('%2$s or Back')), fr: hello('%1$s ou Retour') }
  expect(() => collect({ app, site: nothing, shared: ['hello'] })).toThrow('hello: fr takes other values than en')
})

test('a plural has every form its language needs', () => {
  const plural = (...forms: string[]) => parse(xml(`<plurals name="days">${forms.map((form) => `<item quantity="${form}">%1$d d</item>`).join('')}</plurals>`), 'test')
  const app = { ...everywhere(plural('one', 'other')), fr: plural('one', 'many', 'other'), es: plural('one', 'other') }
  expect(() => collect({ app, site: nothing, shared: ['days'] })).toThrow('days: es lacks the form many')
})

test('no form of a plural takes a value the others do not know', () => {
  const plural = parse(xml('<plurals name="days"><item quantity="one">%2$s</item><item quantity="other">%1$d</item></plurals>'), 'test')
  const app = { ...everywhere(plural), fr: plural }
  expect(() => collect({ app, site: nothing, shared: ['days'] })).toThrow('days: the form one of en takes a value of its own')
})

test('the site does not write again a text of the app', () => {
  expect(() => collect({ app: everywhere(hello('Hi')), site: everywhere(hello('Hi')), shared: [] })).toThrow('hello: already a text of the app')
})

test('every text of the app can be read', () => {
  const app = readFolder(fileURLToPath(new URL('../../resources/src/commonMain/composeResources', import.meta.url)))
  // The app gives both arrows to every line of help, and some name the second alone: the site cannot share those.
  const namesTheSecondAlone = (text: unknown) => typeof text === 'string' && text.includes('%2$s') && !text.includes('%1$')
  const shared = [...app.en].filter(([, text]) => !namesTheSecondAlone(text)).map(([name]) => name)
  expect(shared.length).toBeGreaterThan(700)
  expect(collect({ app, site: nothing, shared }).fr.size).toBe(shared.length)
})
