import { expect, type Locator, type Page } from '@playwright/test'
import { languages, load } from '../src/texts/index.ts'

// The place where the 24 words are typed, one after the other, wherever it is.

export const wordsOf = (scope: Page | Locator): Locator => scope.locator('.words:visible')
/** Where one word is typed. */
export const wordField = (scope: Page | Locator): Locator => wordsOf(scope).getByRole('combobox')
/** All of them, once they are there, each to be corrected. */
export const givenWords = (scope: Page | Locator): Locator => wordsOf(scope).locator('.given button')

/** Pastes `text`, as whoever keeps the words elsewhere does, over what there is. */
export async function pasteWords(scope: Page | Locator, text: string): Promise<void> {
  const field = wordField(scope)
  await wordsOf(scope).waitFor()
  await ((await field.isVisible()) ? field : wordsOf(scope)).evaluate((its, text) => {
    const clipboardData = new DataTransfer()
    clipboardData.setData('text/plain', text)
    its.dispatchEvent(new ClipboardEvent('paste', { clipboardData, bubbles: true, cancelable: true }))
  }, text)
}

/** These are there to be compared with the paper; nothing is, for none. */
export async function expectWords(scope: Page | Locator, words: readonly string[]): Promise<void> {
  if (words.length > 0) return expect(givenWords(scope)).toHaveText(words.map((word, index) => `${index + 1}. ${word}`))
  await expect(wordField(scope)).toHaveValue('')
  await expect(wordsOf(scope).locator('label')).toHaveText(/\b1\b/)
  await expect(wordsOf(scope).locator('.marks [data-is=given]')).toHaveCount(0)
}

/** What the site itself says in several words, in every language: some of them are also among those that a vault may be given. */
const sentences = (await Promise.all(languages.map((language) => load[language]()))).flatMap(({ default: texts }) => Object.values(texts).filter((text) => typeof text === 'string' && /\s/.test(text)))

/** Nothing on the page that shows or holds one of `words` is given to whoever translates pages, but for the sentences of the site. */
export async function expectNoneTranslated(page: Page, words: readonly string[]): Promise<void> {
  const found = await page.evaluate(({ words, sentences }) => {
    const has = (text: string) => !sentences.includes(text) && text.split(/[^a-z]+/i).some((part) => words.includes(part.toLowerCase()))
    const holds = (its: Element) => (its instanceof HTMLInputElement ? has(its.value) : [...its.childNodes].some((node) => node.nodeType === Node.TEXT_NODE && has(node.textContent ?? '')))
    const holding = [...document.body.querySelectorAll<HTMLElement>('*')].filter(holds)
    return { holding: holding.length, translated: holding.filter((its) => its.translate).map((its) => its.outerHTML) }
  }, { words, sentences })
  expect(found.holding, 'they are there').toBeGreaterThan(0)
  expect(found.translated).toEqual([])
}

/** What is said of the words, `told`, and their mark go once one is corrected, and come back with another try alone. */
export async function expectToldOnce(scope: Page | Locator, status: Locator, told: string | RegExp, send: () => Promise<void>): Promise<void> {
  const marked = wordsOf(scope).locator('.refuted')
  await expect(status).toHaveText(told)
  await expect(marked).toHaveCount(1)
  await givenWords(scope).nth(4).click()
  await expect(status).toHaveText('')
  await wordsOf(scope).getByRole('button', { name: 'Revoir les mots' }).click()
  await expect(givenWords(scope)).toHaveCount(24)
  await expect(status).toHaveText('')
  await expect(marked).toHaveCount(0)
  await send()
  await expect(status).toHaveText(told)
  await expect(marked).toHaveCount(1)
}
