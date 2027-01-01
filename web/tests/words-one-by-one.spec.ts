import { expect, type Page } from '@playwright/test'
import { recoveryWords } from '../src/crypto/recovery-code.ts'
import { languages } from '../src/texts/index.ts'
import { choose, expectAccessible, expectToFit, open, screens, test } from './checks.ts'
import { secret } from './crypto/assert.ts'
import { expectNoneTranslated, expectToldOnce, expectWords, givenWords, pasteWords, wordField, wordsOf } from './words-entry.ts'

// The 24 words are typed one after the other, as in the app, wherever the site asks for them. These are invented.

test.use({ locale: 'fr-BE' })

const words = recoveryWords(secret('c1'.repeat(32)))
const asked = (page: Page) => wordsOf(page).locator('label')
const proposed = (page: Page) => wordsOf(page).getByRole('option')
const button = (page: Page, name: string) => wordsOf(page).getByRole('button', { name, exact: true })
/** The letters of `word` that leave it alone, or all of it. */
const start = (word: string) => word.slice(0, 4)

test('a word is chosen by a touch among those that its letters leave, and the next one is asked for in the same place', async ({ page }) => {
  await open(page, screens.words)
  await expect(asked(page)).toHaveText('Tapez le mot 1')
  await expect(wordsOf(page)).toContainText('Mot 1 sur 24')
  await expect(button(page, 'Mot précédent'), 'there is none').toHaveCount(0)
  await expect(button(page, 'Continuer'), 'there is nothing to send').toHaveCount(0)
  await wordField(page).tap()
  const place = await wordField(page).boundingBox()
  await page.keyboard.type('ab')
  await expect(proposed(page)).toHaveText(['abandon', 'ability', 'able', 'about', 'above'])
  await page.keyboard.type('l')
  await expect(proposed(page)).toHaveText(['able'])
  await proposed(page).tap()
  await expect(asked(page)).toHaveText('Tapez le mot 2')
  await expect(wordField(page)).toHaveValue('')
  await expect(wordField(page), 'the phone keeps its keyboard').toBeFocused()
  expect(await wordField(page).boundingBox()).toEqual(place)
  await expect(wordsOf(page).locator('.marks [data-is=given]')).toHaveCount(1)

  // No word starts so: it is said, and nothing is chosen.
  await page.keyboard.type('xq')
  await expect(wordsOf(page).locator('.found')).toHaveText('Aucun mot possible ne commence par ces lettres.')
  await page.keyboard.press('Enter')
  await expect(asked(page)).toHaveText('Tapez le mot 2')
})

test('the keyboard is enough: Enter or a space takes the word that is meant, the arrows go through them, and Backspace goes back', async ({ page }) => {
  await open(page, screens.words)
  await wordField(page).focus()
  await page.keyboard.type('Aban')
  await page.keyboard.press('Enter')
  // Whole, though longer ones start with it.
  await page.keyboard.type('act ')
  await expect(asked(page)).toHaveText('Tapez le mot 3')
  await page.keyboard.type('ab')
  await page.keyboard.press('Enter')
  await expect(asked(page), 'several are left').toHaveText('Tapez le mot 3')
  await page.keyboard.press('ArrowDown')
  await page.keyboard.press('ArrowDown')
  await expect(proposed(page).nth(1)).toHaveAttribute('aria-selected', 'true')
  await expect(wordField(page)).toHaveAttribute('aria-activedescendant', (await proposed(page).nth(1).getAttribute('id'))!)
  await expectAccessible(page, 'proposed')
  await page.keyboard.press('Enter')
  await expect(asked(page)).toHaveText('Tapez le mot 4')
  await page.keyboard.press('Backspace')
  await expect(asked(page)).toHaveText('Tapez le mot 3')
  await expect(wordField(page), 'as it was typed').toHaveValue('ability')
  await button(page, 'Mot précédent').click()
  await expect(wordField(page)).toHaveValue('act')
  await expect(wordField(page)).toBeFocused()
  await expect(page.getByRole('main').getByRole('status'), 'nothing was sent').toHaveText('')

  // Up to where they are sent: these do not go together. All of them are one stop on the way.
  for (const word of ['', ...Array<string>(21).fill('able'), 'zoo']) await page.keyboard.type(`${word} `)
  await expect(wordsOf(page)).toBeFocused()
  await page.keyboard.press('Tab')
  await expect(givenWords(page).first()).toBeFocused()
  await page.keyboard.press('ArrowRight')
  await expect(givenWords(page).nth(1)).toBeFocused()
  await page.keyboard.press('ArrowDown')
  await expect(givenWords(page).nth(3), 'the one under it').toBeFocused()
  await page.keyboard.press('ArrowUp')
  await page.keyboard.press('ArrowLeft')
  await expect(givenWords(page).first()).toBeFocused()
  await page.keyboard.press('End')
  await expect(givenWords(page).last()).toBeFocused()
  await page.keyboard.press('Tab')
  await expect(button(page, 'Continuer')).toBeFocused()
  await page.keyboard.press('Enter')
  await expect(page.getByRole('main').getByRole('status')).toHaveText(/^Ces 24 mots ne vont pas ensemble/)
})

test('all of them are read again before they are sent, and one is corrected in its place', async ({ page }) => {
  await open(page, screens.words)
  await wordField(page).focus()
  for (const word of words) await page.keyboard.type(`${start(word)} `)
  await expect(wordField(page)).toHaveCount(0)
  await expectWords(page, words)
  await expect(wordsOf(page)).toBeFocused()
  await expect(wordsOf(page)).toContainText('Comparez chaque mot avec votre papier. Choisissez-en un pour le corriger.')
  await expect(button(page, 'Continuer')).toBeVisible()
  await expectAccessible(page, 'read again')
  await expectToFit(page, 'read again')

  await givenWords(page).nth(4).tap()
  await expect(asked(page)).toHaveText('Tapez le mot 5')
  await expect(wordField(page)).toBeFocused()
  await expect(button(page, 'Continuer')).toHaveCount(0)
  await button(page, 'Revoir les mots').click()
  await expectWords(page, words)
  await givenWords(page).nth(4).click()
  await page.keyboard.type('zoo ')
  await expectWords(page, words.with(4, 'zoo'))
  await expect(button(page, 'Continuer')).toBeFocused()
})

test('what is said of them goes once one is corrected, until they are tried again', async ({ page }) => {
  await open(page, screens.words)
  await pasteWords(page, [...Array<string>(23).fill('able'), 'zoo'].join(' '))
  await button(page, 'Continuer').click()
  await expectToldOnce(page, page.getByRole('main').getByRole('status'), /^Ces 24 mots ne vont pas ensemble/, () => button(page, 'Continuer').click())
})

test('whoever hears the page is told which word comes next', async ({ page }) => {
  await open(page, screens.words)
  const heard = wordsOf(page).locator('[aria-live=polite]')
  await wordField(page).focus()
  for (const place of [2, 3]) {
    await page.keyboard.type('zoo ')
    await expect(heard).toHaveText(`Mot ${place} sur 24`)
  }
  await page.keyboard.type('sc')
  await expect(heard).toHaveText(/^scale, /)
})

test('a word that the keyboard still composes is taken by Enter, and none is sent or lost', async ({ page, context }) => {
  await open(page, screens.words)
  await wordField(page).focus()
  const keyboard = await context.newCDPSession(page)
  const compose = (text: string) => keyboard.send('Input.imeSetComposition', { text, selectionStart: text.length, selectionEnd: text.length })
  await page.evaluate(() => document.querySelector('.words input')!.addEventListener('keydown', (event) => document.body.setAttribute('data-composing', String((event as KeyboardEvent).isComposing))))
  await compose('ab')
  await expect(proposed(page)).toHaveCount(5)
  await page.keyboard.press('Enter')
  await expect(page.locator('body')).toHaveAttribute('data-composing', 'true')
  await expect(asked(page), 'several are left').toHaveText('Tapez le mot 1')
  await expect(wordField(page)).toHaveValue('ab')
  await compose('aban')
  await expect(proposed(page)).toHaveText(['abandon'])
  await page.keyboard.press('Enter')
  await expect(asked(page)).toHaveText('Tapez le mot 2')
  await expect(wordField(page)).toHaveValue('')
  await compose('abo')
  await expect(proposed(page)).toHaveText(['about', 'above'])
  await expect(page.getByRole('main').getByRole('status'), 'nothing was sent').toHaveText('')
})

test('whoever has them elsewhere pastes them all, in the field or by the button', async ({ page, context }) => {
  await context.grantPermissions(['clipboard-read', 'clipboard-write'])
  await open(page, screens.words)
  const copy = (text: string) => page.evaluate((text) => navigator.clipboard.writeText(text), text)
  await copy('fictive')
  await button(page, 'Coller les 24 mots').click()
  await expect(wordsOf(page).getByRole('alert')).toHaveText('Ce qui a été collé n’est pas les 24 mots d’un coffre. Copiez-les tous, puis collez de nouveau.')
  await expectWords(page, [])
  await copy(words.map((word, index) => `${index + 1}. ${word}`).join('\n'))
  await button(page, 'Coller les 24 mots').click()
  await expectWords(page, words)
  await expect(wordsOf(page).getByRole('alert')).toHaveText('')
  // As the keyboard of a phone writes them, then by the keys over those that are there.
  await page.reload()
  await wordField(page).fill(words.join(' ').toUpperCase())
  await expectWords(page, words)
  await copy(words.toReversed().join(' '))
  await page.keyboard.press('Control+V')
  await expectWords(page, words.toReversed())
  // With nothing but a comma between them, by the keys or by the keyboard of a phone.
  await page.reload()
  await pasteWords(page, words.join(','))
  await expectWords(page, words)
  await page.reload()
  await wordField(page).fill(words.join(','))
  await expectWords(page, words)
  // The start of one alone is typed.
  await page.reload()
  await wordField(page).focus()
  await pasteWords(page, 'abo')
  await expect(proposed(page)).toHaveText(['about', 'above'])
})

test('whoever pasted them is told that they are in the clipboard still, which the page leaves alone', async ({ page, context }) => {
  await context.grantPermissions(['clipboard-read', 'clipboard-write'])
  await open(page, screens.words)
  const still = page.getByText('Les 24 mots sont encore dans le presse-papiers : copiez autre chose pour les remplacer.')
  await page.evaluate((text) => navigator.clipboard.writeText(text), words.join(' '))
  await expect(still).toHaveCount(0)
  await button(page, 'Coller les 24 mots').click()
  await expect(still).toBeVisible()
  await expect(wordsOf(page), 'which has the focus').toHaveAccessibleDescription(/encore dans le presse-papiers/)
  expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(words.join(' '))
  await page.evaluate(() => dispatchEvent(new PageTransitionEvent('pagehide', { persisted: true })))
  await expectWords(page, [])
  await wordField(page).focus()
  for (const word of words) await page.keyboard.type(`${word} `)
  await expectWords(page, words)
  await expect(still, 'these were typed').toHaveCount(0)
})

test.describe('without a yes to read the clipboard', () => {
  test('the button leads to the field, that takes them still', async ({ page }) => {
    await open(page, screens.words)
    await page.evaluate(() => void (navigator.clipboard.readText = () => Promise.reject(new DOMException('no', 'NotAllowedError'))))
    await button(page, 'Coller les 24 mots').click()
    await expect(wordField(page)).toBeFocused()
  })
})

test('neither the browser, nor its keyboard, nor the page has anything of them to keep', async ({ page }) => {
  await open(page, screens.words)
  for (const [name, value] of [['autocomplete', 'off'], ['autocapitalize', 'none'], ['autocorrect', 'off'], ['spellcheck', 'false'], ['type', 'text']] as const) await expect(wordField(page)).toHaveAttribute(name, value)
  expect(await wordField(page).getAttribute('name')).toBeNull()
  // Nor whoever translates the page, whatever shows them: typed, proposed, told aloud, then read again.
  await wordField(page).fill('scrub')
  await expect(proposed(page)).toHaveText(['scrub'])
  await expectNoneTranslated(page, ['scrub'])
  await wordField(page).fill('sc')
  await expect(proposed(page)).toHaveCount(5)
  await expectNoneTranslated(page, await proposed(page).allTextContents())
  await pasteWords(page, words.join(' '))
  await expectWords(page, words)
  await expectNoneTranslated(page, words)
  const kept = await page.evaluate(() => JSON.stringify([{ ...localStorage }, { ...sessionStorage }, history.state, location.href]))
  for (const word of words) expect(kept).not.toMatch(new RegExp(`\\b${word}\\b`))
  // As when the page is kept by the browser, and shown again.
  await page.evaluate(() => dispatchEvent(new PageTransitionEvent('pagehide', { persisted: true })))
  await expectWords(page, [])
  expect(await page.evaluate(() => document.documentElement.outerHTML)).not.toContain(words[0])
})

test('they are forgotten once nobody touched the page for ten minutes, and that is told', async ({ page }) => {
  await page.clock.install()
  await open(page, screens.words)
  const forgotten = 'Les mots tapés ont été oubliés : la page est restée dix minutes sans être touchée.'
  await page.clock.runFor(11 * 60_000)
  await expect(wordsOf(page).getByRole('alert'), 'there was nothing').toHaveText('')
  for (const typed of [words.join(' '), 'abando']) {
    await pasteWords(page, typed)
    await wordsOf(page).click({ position: { x: 1, y: 1 } })
    await page.clock.runFor(9 * 60_000)
    await expect(wordsOf(page).getByRole('alert')).toHaveText('')
    await page.clock.runFor(90_000)
    await expectWords(page, [])
    await expect(wordsOf(page).getByRole('alert')).toHaveText(forgotten)
  }
  await wordField(page).fill('a')
  await expect(wordsOf(page).getByRole('alert')).toHaveText('')
  // Dictated, or touched by what helps a hand: no key, and no pointer.
  for (const act of ['input', 'click']) {
    await page.clock.runFor(9 * 60_000)
    await wordField(page).dispatchEvent(act)
  }
  await page.clock.runFor(9 * 60_000)
  await expect(wordField(page)).toHaveValue('a')
  await expect(wordsOf(page).getByRole('alert')).toHaveText('')
})

test('on a small phone whose keyboard is open, the field and what is proposed stay in sight and in place', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 568 })
  await open(page, screens.words)
  await wordField(page).tap()
  await page.setViewportSize({ width: 320, height: 300 })
  const places = new Set<number>()
  for (const word of words.slice(0, 23)) {
    await page.keyboard.type(word.slice(0, 2))
    await expect(proposed(page).first()).toBeInViewport({ ratio: 1 })
    await expect(wordField(page)).toBeInViewport({ ratio: 1 })
    places.add((await wordField(page).boundingBox())!.y)
    await page.keyboard.type(`${word.slice(2, 4)} `)
    await expect(wordField(page)).toHaveValue('')
    places.add((await wordField(page).boundingBox())!.y)
  }
  expect([...places], 'it does not move').toHaveLength(1)
})

test('it fits and is accessible in every language, and from right to left', async ({ page }) => {
  test.setTimeout(120_000)
  await open(page, screens.words)
  for (const language of [...languages, 'rtl'] as const) {
    await choose(page, 'language', language === 'rtl' ? 'fr' : language)
    await open(page, screens.words)
    if (language === 'rtl') await page.evaluate(() => void (document.documentElement.dir = 'rtl'))
    await pasteWords(page, words.join(' '))
    await expectToFit(page, `read again, ${language}`)
    await expectAccessible(page, `read again, ${language}`)
    await givenWords(page).nth(1).click()
    for (const typed of ['ab', 'xq']) {
      await wordField(page).fill(typed)
      await expectToFit(page, `${typed}, ${language}`)
      await expectAccessible(page, `${typed}, ${language}`)
    }
  }
  const [first, second] = [await wordsOf(page).locator('.marks i').first().boundingBox(), await wordsOf(page).locator('.marks i').nth(1).boundingBox()]
  expect(first!.x, 'the first one is on the right').toBeGreaterThan(second!.x)
})
