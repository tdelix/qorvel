import { join } from 'node:path'
import { expect, type Page } from '@playwright/test'
import { recoveryWords } from '../src/crypto/recovery-code.ts'
import { languages } from '../src/texts/index.ts'
import { choose, expectAccessible, expectToFit, open, screens, test } from './checks.ts'
import { secret } from './crypto/assert.ts'
import { SiteServer } from './site-server.ts'
import { Tv } from './tv.ts'

// What Chromium itself writes for an answer that is a refusal, or that never comes.
test.use({ locale: 'fr-BE', expectedProblem: /^Failed to load resource/ })

let server: SiteServer
let tv: Tv
test.beforeEach(async () => {
  tv = await Tv.of(() => server.address)
  await tv.letOtherIn()
  server = new SiteServer(join(import.meta.dirname, '../dist'), (request, response) => tv.api(request, response))
  await server.start()
})
test.afterEach(async ({ page }) => {
  await page.goto('about:blank')
  await server.stop()
})

const main = (page: Page) => page.getByRole('main')
const field = (page: Page) => page.getByLabel('Les 24 mots, dans l’ordre')
const button = (page: Page, name: string) => main(page).getByRole('button', { name, exact: true })
const status = (page: Page) => main(page).getByRole('status')
const linked = 'Ce navigateur est relié à votre coffre.'

async function type(page: Page, words = Tv.words): Promise<void> {
  await open(page, server.address + screens.words)
  await field(page).fill(words)
  await button(page, 'Continuer').click()
}
const names = () => tv.devices.map(({ name, isOut }) => (isOut ? `${name} out` : name))

test('the words show the devices of the vault, then make this browser one of them', async ({ page }) => {
  await open(page, server.address + screens.pair)
  await main(page).getByRole('link', { name: 'Avec mes 24 mots' }).click()
  await field(page).fill(` ${Tv.words.toUpperCase().replaceAll(' ', '\n')} `)
  await button(page, 'Continuer').click()
  await expect(page.getByRole('heading', { name: 'Les appareils de ce coffre' })).toBeFocused()
  await expect(page.getByRole('checkbox', { checked: true })).toHaveCount(2)
  await expect(page.getByRole('checkbox', { name: /^Device 1 *Ajouté avec les 24 mots/ })).toBeVisible()
  await expect(page.getByRole('checkbox', { name: /^Device 2 *Ajouté par « Device 1 »/ })).toBeVisible()
  await expect(page.getByText(/a retiré cet appareil/)).toHaveCount(0)
  expect(names(), 'nothing is changed before the user said so').toEqual(['Device 1', 'Device 2'])
  await page.getByRole('checkbox', { name: /^Device 2/ }).uncheck()
  await expect(page.getByText('Perd sa place')).toBeVisible()
  await expectAccessible(page, 'devices')
  await expectToFit(page, 'devices')
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  await expect(status(page)).toBeFocused()
  expect(names()).toEqual(['Device 1', 'Device 2 out', 'Chrome · Android'])
  await page.getByRole('link', { name: 'Entrer' }).click()
  await expect(page.getByText('2 appareils')).toBeVisible()
  await page.reload()
  await expect(page.getByText('2 appareils')).toBeVisible()
  await open(page, server.address + screens.words)
  await field(page).fill(Tv.words)
  await button(page, 'Continuer').click()
  await expect(status(page)).toHaveText('Ce navigateur est déjà relié à un coffre.')
})

test('a word that is wrong is pointed at, and the storage hears nothing', async ({ page }) => {
  const typed = Tv.words.split(' ')
  await type(page, typed.with(2, 'televisoin').join(' '))
  await expect(status(page)).toHaveText(/^Le mot 3 ne fait pas partie des mots possibles/)
  await expect(field(page)).toBeFocused()
  expect(await field(page).evaluate((element: HTMLTextAreaElement) => element.value.slice(element.selectionStart, element.selectionEnd))).toBe('televisoin')
  await expectAccessible(page, 'a wrong word')
  await field(page).fill(typed.slice(1).join(' '))
  await button(page, 'Continuer').click()
  await expect(status(page)).toHaveText('Il faut 24 mots. Nombre de mots saisis : 23.')
  await field(page).fill([typed[1], typed[0], ...typed.slice(2)].join(' '))
  await button(page, 'Continuer').click()
  await expect(status(page)).toHaveText(/^Ces 24 mots ne vont pas ensemble/)
  expect(tv.asked).toEqual([])
  await field(page).fill(recoveryWords(secret('c7'.repeat(32))).join(' '))
  await button(page, 'Continuer').click()
  await expect(status(page)).toHaveText(/^Il n’y a aucun coffre pour ces 24 mots/)
  expect(tv.asked).toEqual(['GET /recovery'])
})

test('devices that changed meanwhile are shown again, without the words being typed again', async ({ page }) => {
  await type(page)
  await expect(page.getByRole('checkbox')).toHaveCount(2)
  await tv.takeOut('Device 2')
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(/^Les appareils du coffre ont changé entre-temps/)
  await expect(field(page)).toBeFocused()
  await button(page, 'Continuer').click()
  await expect(page.getByRole('checkbox')).toHaveCount(1)
  tv.isAway = true
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(/^Le stockage ne répond pas/)
  tv.isAway = false
  await button(page, 'Continuer').click()
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  expect(names()).toEqual(['Device 1', 'Device 2 out', 'Chrome · Android'])
})

test('devices that change while the words sign are not set aside, and are shown again', async ({ page }) => {
  await type(page)
  await expect(page.getByRole('checkbox')).toHaveCount(2)
  tv.beforeWordsSign = async () => {
    tv.beforeWordsSign = async () => {}
    await tv.takeOut('Device 2')
  }
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(/^Les appareils du coffre ont changé entre-temps/)
  await button(page, 'Continuer').click()
  await expect(page.getByRole('checkbox')).toHaveCount(1)
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  expect(names()).toEqual(['Device 1', 'Device 2 out', 'Chrome · Android'])
})

test('a storage that stops answering once the others are cut off has the user know that they are', async ({ page }) => {
  await type(page)
  await page.getByRole('checkbox', { name: /^Device 2/ }).uncheck()
  tv.beforeWordsSign = async () => void (tv.isAway = true)
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText('Les appareils retirés n’ont déjà plus accès au coffre. Cet appareil n’y est pas encore. Vérifiez le réseau, puis recommencez.')
  await expect(status(page)).toBeVisible()
  await expectAccessible(page, 'the others out')
  await expectToFit(page, 'the others out')
  tv.isAway = false
  tv.beforeWordsSign = async () => {}
  await page.reload()
  await field(page).fill(Tv.words)
  await button(page, 'Continuer').click()
  await expect(page.getByRole('checkbox', { name: /^Device 1/ })).toBeChecked()
  await expect(page.getByRole('checkbox', { name: /^Device 2/ }), 'as it was chosen').not.toBeChecked()
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  expect(names()).toEqual(['Device 1', 'Device 2 out', 'Chrome · Android'])
})

test('a storage that stops answering as the others are cut off has the user know that they may be', async ({ page }) => {
  tv.spoilTheEnd()
  await type(page)
  await answers(page, 'Device 1').getByRole('radio', { name: 'Garde sa place' }).check()
  await answers(page, 'Device 2').getByRole('radio', { name: 'Perd sa place' }).check()
  tv.isAway = true
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText('Les appareils retirés n’ont peut-être déjà plus accès au coffre. Cet appareil n’y est pas encore. Vérifiez le réseau, puis recommencez.')
  await expectAccessible(page, 'the others may be out')
  await expectToFit(page, 'the others may be out')
  tv.isAway = false
  await button(page, 'Continuer').click()
  await expect(answers(page, 'Device 2').getByRole('radio', { name: 'Perd sa place' })).toBeChecked()
  await expect(answers(page, 'Device 1').getByRole('radio', { checked: true }), 'still to answer for').toHaveCount(0)
})

test('those that were answered for are to be again once other devices are shown', async ({ page }) => {
  await type(page)
  await page.getByRole('checkbox', { name: /^Device 2/ }).uncheck()
  tv.isAway = true
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(/recommencez/)
  tv.isAway = false
  await tv.letOtherIn('3')
  tv.spoilTheEnd()
  await button(page, 'Continuer').click()
  await expect(answers(page, 'Device 3')).toBeVisible()
  await expect(page.getByRole('radio', { checked: true })).toHaveCount(0)
  await button(page, 'Rejoindre le coffre').click()
  await expect(page.getByRole('alert')).toBeVisible()
})

test('a browser that was taken out is offered the words first, which give it a place without its former one', async ({ page }) => {
  await type(page)
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  await tv.takeOut('Chrome · Android')
  await open(page, server.address)
  await expect(page.getByText('Ce navigateur n’a plus accès au coffre')).toBeVisible()
  await expect(main(page).locator('.card :is(a, button)').first()).toHaveText('Avec mes 24 mots')
  await expectAccessible(page, 'taken out')
  await expectToFit(page, 'taken out')
  await main(page).getByRole('link', { name: 'Avec mes 24 mots' }).click()
  await field(page).fill(Tv.words)
  await button(page, 'Continuer').click()
  await expect(page.getByText(/^Ce navigateur reprend une place/)).toBeVisible()
  // The user did so from there: whoever took it out has to be kept by a yes.
  await says(page, '« Device 1 » perd sa place, comme les appareils qu’il a ajoutés, car il a retiré cet appareil du coffre : pour en garder un, choisissez-le dans la liste.')
  await expect(page.getByRole('checkbox', { checked: true })).toHaveCount(0)
  await expectAccessible(page, 'suspects')
  await expectToFit(page, 'suspects')
  await expect(page).toHaveScreenshot('words-taken-out-dark.png', { fullPage: true })
  for (const name of ['Device 1', 'Device 2']) {
    await page.getByRole('checkbox', { name: new RegExp(`^${name}`) }).click()
    const question = page.getByRole('dialog', { name: `Garder « ${name} » dans le coffre ?` })
    await expect(question).toContainText('Cet appareil a retiré le vôtre du coffre, ou a été ajouté par celui qui l’a fait.')
    await expect(question.getByRole('button', { name: 'Non, il perd sa place' }), 'the careful answer is the one at hand').toBeFocused()
    await question.getByRole('button', { name: 'Oui, il garde sa place' }).click()
  }
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  await page.getByRole('link', { name: 'Entrer' }).click()
  await expect(page.getByText('3 appareils')).toBeVisible()
  await expect(page.getByText('Ce navigateur n’a plus accès au coffre')).toBeHidden()
  expect(names()).toEqual(['Device 1', 'Device 2', 'Chrome · Android out', 'Chrome · Android'])
})

/** This browser is one of the vault, then `take` takes it out, and the words are typed again. */
async function backAfter(page: Page, take: () => Promise<void>): Promise<void> {
  await type(page)
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  await take()
  await open(page, server.address)
  await expect(page.getByText('Ce navigateur n’a plus accès au coffre')).toBeVisible()
  await main(page).getByRole('link', { name: 'Avec mes 24 mots' }).click()
  await field(page).fill(Tv.words)
  await button(page, 'Continuer').click()
  await expect(page.getByRole('heading', { name: 'Les appareils de ce coffre' })).toBeVisible()
}

test('whoever took this browser out loses its place with all that it let in, unless the user says otherwise', async ({ page }) => {
  await backAfter(page, async () => {
    await tv.letOtherIn('3', '2')
    await tv.letOtherIn('4', '3')
    await tv.takeOut('Chrome · Android', '2')
  })
  await expect(page.getByRole('checkbox', { checked: true })).toHaveCount(1)
  await expect(page.getByRole('checkbox', { name: /^Device 1/ })).toBeChecked()
  await button(page, 'Rejoindre le coffre').click()
  await page.getByRole('dialog', { name: 'Garder « Device 1 » dans le coffre ?' }).getByRole('button', { name: 'Oui, il garde sa place' }).click()
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  expect(names()).toEqual(['Device 1', 'Device 2 out', 'Chrome · Android out', 'Device 3 out', 'Device 4 out', 'Chrome · Android'])
})

test('whoever took this browser out and is out since is named, and those that it let in lose their place', async ({ page }) => {
  await backAfter(page, async () => {
    await tv.letOtherIn('3', '2')
    await tv.takeOut('Chrome · Android', '2')
    await tv.takeOut('Device 2')
  })
  await says(page, /^Les appareils ajoutés par « Device 2 » perdent leur place, car il a retiré cet appareil/)
  await expect(page.getByRole('checkbox', { name: /^Device 1/ })).toBeChecked()
  await expect(page.getByRole('checkbox', { name: /^Device 3/ })).not.toBeChecked()
})

test('whoever let in the one that took this browser out is asked about before anything goes on, though it is ticked', async ({ page }) => {
  await backAfter(page, async () => {
    await tv.letOtherIn('3', '2')
    await tv.takeOut('Chrome · Android', '3')
    await tv.takeOut('Device 3', '2')
  })
  await says(page, '« Device 3 » a retiré cet appareil du coffre. « Device 3 » avait été ajouté par « Device 2 ».')
  const two = page.getByRole('checkbox', { name: /^Device 2/ })
  await expect(page.getByRole('checkbox', { checked: true })).toHaveCount(2)
  const question = page.getByRole('dialog', { name: 'Garder « Device 2 » dans le coffre ?' })
  await button(page, 'Rejoindre le coffre').click()
  await expect(question).toContainText('Cet appareil a ajouté celui qui a retiré le vôtre du coffre.')
  await expect(question.getByRole('button', { name: 'Non, il perd sa place' }), 'the careful answer is the one at hand').toBeFocused()
  await expectAccessible(page, 'let in by')
  await expectToFit(page, 'let in by')
  await question.getByRole('button', { name: 'Non, il perd sa place' }).click()
  await page.getByRole('dialog', { name: 'Garder « Device 1 » dans le coffre ?' }).getByRole('button', { name: 'Oui, il garde sa place' }).click()
  await expect(two).not.toBeChecked()
  await two.click()
  await question.getByRole('button', { name: 'Oui, il garde sa place' }).click()
  await expect(two).toBeChecked()
  await two.click()
  await expect(two).not.toBeChecked()
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  expect(names()).toEqual(['Device 1', 'Device 2 out', 'Chrome · Android out', 'Device 3 out', 'Chrome · Android'])
})

for (const how of ['Escape', 'a touch beside it'])
  test(`a question that is left by ${how} is not answered, and is asked again`, async ({ page }) => {
    await backAfter(page, async () => {
      await tv.letOtherIn('3', '2')
      await tv.takeOut('Chrome · Android', '3')
      await tv.takeOut('Device 3', '2')
    })
    const leave = () => (how === 'Escape' ? page.keyboard.press('Escape') : page.mouse.click(5, 5))
    const question = page.getByRole('dialog', { name: 'Garder « Device 2 » dans le coffre ?' })
    for (let time = 0; time < 2; time++) {
      await button(page, 'Rejoindre le coffre').click()
      await expect(question).toBeVisible()
      await leave()
      await expect(question).toHaveCount(0)
      await expect(page.getByRole('checkbox', { checked: true }), 'both keep their place').toHaveCount(2)
    }
    expect(names(), 'nothing went on').toEqual(['Device 1', 'Device 2', 'Chrome · Android out', 'Device 3 out'])
  })

test('the question tells devices of the same name apart, and no name passes for words of the site', async ({ page }) => {
  await backAfter(page, async () => {
    await tv.letOtherIn('3', '2', 'device 1 ')
    await tv.letOtherIn('4', '3', 'Device 4 » avait été ajouté avec les 24 mots. « X')
    await tv.takeOut('Chrome · Android', '4')
    await tv.takeOut('Device 4 » avait été ajouté avec les 24 mots. « X', '3')
  })
  await says(page, "« Device 4 ' avait été ajouté avec les 24 mots. ' X » a retiré cet appareil du coffre. « Device 4 ' avait été ajouté avec les 24 mots. ' X » avait été ajouté par « device 1 ».")
  await button(page, 'Rejoindre le coffre').click()
  const question = page.getByRole('dialog')
  await expect(question).toContainText('web · Ajouté par « Device 2 »')
  await expect(question).toContainText('Un autre appareil de la liste porte le même nom.')
  await expectAccessible(page, 'same name')
  await expectToFit(page, 'same name')
  await expect(page).toHaveScreenshot('words-same-name-dark.png')
  await question.getByRole('button', { name: 'Non, il perd sa place' }).click()
  await expect(question).toContainText('Garder « Device 2 » dans le coffre ?')
  await expect(question).not.toContainText('le même nom')
})

test('past what nobody reads, a question that is left has the device wait for its answer still', async ({ page }) => {
  await backAfter(page, async () => {
    await tv.takeOut('Chrome · Android', '2')
    tv.spoilTheEnd()
  })
  const two = answers(page, 'Device 2')
  await two.getByRole('radio', { name: 'Garde sa place' }).click()
  await page.keyboard.press('Escape')
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await expect(two.getByRole('radio', { checked: true })).toHaveCount(0)
  await answers(page, 'Device 1').getByRole('radio', { name: 'Perd sa place' }).check()
  await button(page, 'Rejoindre le coffre').click()
  await expect(page.getByRole('alert')).toHaveText('Répondez d’abord pour chaque appareil.')
})

for (const isKept of [true, false])
  test(`each one on the way up is asked about in turn, whether the nearest is kept: ${isKept}`, async ({ page }) => {
    await backAfter(page, async () => {
      await tv.letOtherIn('3', '2')
      await tv.letOtherIn('4', '3')
      await tv.takeOut('Chrome · Android', '4')
      await tv.takeOut('Device 4', '3')
    })
    const question = (name: string) => page.getByRole('dialog', { name: `Garder « ${name} » dans le coffre ?` })
    const no = (name: string) => question(name).getByRole('button', { name: 'Non, il perd sa place' })
    await button(page, 'Rejoindre le coffre').click()
    await expect(no('Device 3')).toBeFocused()
    await question('Device 3')
      .getByRole('button', { name: isKept ? 'Oui, il garde sa place' : 'Non, il perd sa place' })
      .click()
    await expect(no('Device 2')).toBeFocused()
    await no('Device 2').click()
    await expect(no('Device 1')).toBeFocused()
    await question('Device 1').getByRole('button', { name: 'Oui, il garde sa place' }).click()
    await expect(page.getByRole('dialog')).toHaveCount(0)
    await button(page, 'Rejoindre le coffre').click()
    await expect(status(page)).toHaveText(linked)
    expect(names()).toEqual(['Device 1', 'Device 2 out', 'Chrome · Android out', isKept ? 'Device 3' : 'Device 3 out', 'Device 4 out', 'Chrome · Android'])
  })

test('the words that took this browser out have nobody suspected', async ({ page }) => {
  await backAfter(page, () => tv.takeOut('Chrome · Android', null))
  await expect(page.getByRole('checkbox', { checked: true })).toHaveCount(2)
  await expect(page.getByText(/a retiré cet appareil/)).toHaveCount(0)
})

const answers = (page: Page, device: string) => page.getByRole('group', { name: new RegExp(`^${device}`) })
const says = (page: Page, message: string | RegExp) => expect(main(page).getByText(message)).toBeVisible()

test('past what nobody reads, each device is answered for by one of two choices, none of which is made for the user', async ({ page }) => {
  tv.spoilTheEnd()
  await type(page)
  await expect(page.getByRole('radio')).toHaveCount(4)
  await expect(page.getByRole('radio', { checked: true })).toHaveCount(0)
  await expect(page.getByRole('checkbox')).toHaveCount(0)
  await says(page, /^Ce qui a été déposé en dernier sur le stockage est illisible/)
  await says(page, /ne gardez que ceux que vous avez en main/)
  await answers(page, 'Device 1').getByRole('radio', { name: 'Garde sa place' }).check()
  await button(page, 'Rejoindre le coffre').click()
  await expect(page.getByRole('alert')).toHaveText('Répondez d’abord pour chaque appareil.')
  await expect(answers(page, 'Device 2').getByRole('radio').first()).toBeFocused()
  expect(names(), 'nothing is changed before the last answer').toEqual(['Device 1', 'Device 2'])
  await answers(page, 'Device 2').getByRole('radio', { name: 'Perd sa place' }).check()
  await expect(page.getByRole('alert')).toHaveCount(0)
  await expectAccessible(page, 'answers')
  await expectToFit(page, 'answers')
  await expect(page).toHaveScreenshot('words-answers-dark.png', { fullPage: true })
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  expect(names()).toEqual(['Device 1', 'Device 2 out', 'Chrome · Android'])
})

test('a storage that is too old to cut devices off safely is said to be so, and nobody loses its place there', async ({ page }) => {
  tv.isOld = true
  await type(page)
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(/^Ce stockage est trop ancien pour cette version de QorveL/)
  expect(names()).toEqual(['Device 1', 'Device 2'])
  expect(tv.asked.filter((one) => one.startsWith('DELETE'))).toHaveLength(1)
})

test('a device that was taken out already, as this browser knew, is named, and kept only once that is confirmed', async ({ page }) => {
  await type(page)
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  await page.getByRole('link', { name: 'Entrer' }).click()
  await expect(page.getByText('3 appareils')).toBeVisible()
  await tv.takeOut('Device 2')
  await page.reload()
  await expect(page.getByText('2 appareils')).toBeVisible()
  await tv.goBack(2)
  await page.reload()
  await expect(page.getByText('Ce navigateur n’a plus accès au coffre')).toBeVisible()
  await main(page).getByRole('link', { name: 'Avec mes 24 mots' }).click()
  await field(page).fill(Tv.words)
  await button(page, 'Continuer').click()
  await says(page, 'Le stockage ne montre pas ce que cet appareil savait du coffre. Vérifiez chaque appareil de la liste.')
  await says(page, 'Déjà retiré de ce coffre, et de nouveau dans la liste : Device 2.')
  const two = page.getByRole('checkbox', { name: /^Device 2/ })
  await expect(two).not.toBeChecked()
  await expect(two).toHaveAccessibleName(/Déjà retiré de ce coffre/)
  const question = page.getByRole('dialog', { name: 'Garder « Device 2 » dans le coffre ?' })
  await two.click()
  await expect(question).toContainText('S’il a été perdu ou volé')
  await expect(question.getByRole('button', { name: 'Non, il perd sa place' }), 'the careful answer is the one at hand').toBeFocused()
  await expectAccessible(page, 'put back')
  await expect(page).toHaveScreenshot('words-back-dark.png')
  await question.getByRole('button', { name: 'Non, il perd sa place' }).click()
  await expect(two).not.toBeChecked()
  await two.click()
  await question.getByRole('button', { name: 'Oui, il garde sa place' }).click()
  await expect(two).toBeChecked()
  await two.click()
  await expect(two, 'without a question').not.toBeChecked()
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  expect(names()).toEqual(['Device 1', 'Device 2 out', 'Chrome · Android'])
})

test('a vault that a later version wrote says so', async ({ page }) => {
  tv.instead = new Uint8Array(400).fill(2)
  await type(page)
  await expect(status(page)).toHaveText(/^Une version plus récente de QorveL a écrit ce coffre/)
  expect(names()).toEqual(['Device 1', 'Device 2'])
})

test('words that changed since, as this browser knew, are told, and others are to be typed', async ({ page }) => {
  await type(page)
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  await tv.changeWords()
  // Seen to be gone, it tells that this browser read what came before too.
  await tv.takeOut('Device 2')
  await page.getByRole('link', { name: 'Entrer' }).click()
  // The exchange that follows a joining may have been over before.
  await page.reload()
  await expect(page.getByText('2 appareils')).toBeVisible()
  await tv.goBack(2)
  await page.reload()
  await expect(page.getByText('Ce navigateur n’a plus accès au coffre')).toBeVisible()
  await main(page).getByRole('link', { name: 'Avec mes 24 mots' }).click()
  await field(page).fill(Tv.words)
  await button(page, 'Continuer').click()
  await expect(status(page)).toHaveText(/^Les 24 mots de ce coffre ont changé. Tapez les nouveaux./)
  await expect(status(page)).toHaveText(/Remettez-y une copie plus récente, ou mettez le coffre sur un autre stockage.$/)
  await expect(field(page)).toBeFocused()
  await expect(field(page)).toHaveAttribute('aria-invalid', 'true')
  await expectAccessible(page, 'former words')
  await expectToFit(page, 'former words')
  await expect(page).toHaveScreenshot('words-former-dark.png')
  expect(names()).toEqual(['Device 1', 'Device 2', 'Chrome · Android'])
})

test('the words are nowhere but in their field, and go with the page or once they served', async ({ page }) => {
  const sent: string[] = []
  page.on('request', (request) => sent.push(request.url(), JSON.stringify(request.headers()), request.postDataBuffer()?.toString('latin1') ?? ''))
  await type(page)
  await expect(page.getByRole('checkbox')).toHaveCount(2)
  await page.evaluate(() => dispatchEvent(new PageTransitionEvent('pagehide', { persisted: true })))
  await expect(field(page)).toHaveValue('')
  await field(page).fill(Tv.words)
  await button(page, 'Continuer').click()
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  expect(await page.locator('#words').inputValue()).toBe('')
  const kept = await page.evaluate(async () => {
    const found = [location.href, JSON.stringify(history.state), JSON.stringify({ ...localStorage }), JSON.stringify({ ...sessionStorage })]
    const result = <Result>(request: IDBRequest<Result>) => new Promise<Result>((resolve) => (request.onsuccess = () => resolve(request.result)))
    const walk = (value: unknown): void => {
      if (value instanceof Uint8Array) found.push(new TextDecoder('latin1').decode(value))
      else if (value instanceof Map) [...value].forEach(walk)
      else if (typeof value === 'object' && value !== null) Object.values(value).forEach(walk)
      else found.push(String(value))
    }
    const database = await result(indexedDB.open('qorvel'))
    for (const name of database.objectStoreNames) walk(await result(database.transaction(name).objectStore(name).getAll()))
    database.close()
    return found
  })
  expect(kept.length).toBeGreaterThan(10)
  const [first, second, third] = Tv.words.split(' ')
  const entropy = Buffer.from('c1'.repeat(32), 'hex')
  for (const secretText of [`${first} ${second}`, `${second} ${third}`, entropy.toString('latin1'), entropy.toString('base64url'), entropy.toString('hex')]) {
    expect([...sent, ...kept].filter((text) => text.includes(secretText))).toEqual([])
  }
})

test('one tab at a time joins, whichever way it takes', async ({ page, context }) => {
  await type(page)
  await expect(page.getByRole('checkbox')).toHaveCount(2)
  const other = await context.newPage()
  await type(other)
  await expect(status(other)).toHaveText(/^Un autre onglet est déjà en train/)
  await page.getByRole('link', { name: 'Liste' }).click()
  await button(other, 'Continuer').click()
  await expect(other.getByRole('checkbox')).toHaveCount(2)
  await other.close()
})

for (const theme of ['dark', 'light']) {
  test(`the words, then the devices, ${theme}: as drawn, accessible, whole in every language`, async ({ page }) => {
    test.setTimeout(120_000)
    for (const language of theme === 'dark' ? languages : (['fr'] as const)) {
      await page.goto(server.address)
      await choose(page, 'theme', theme)
      await choose(page, 'language', language)
      await open(page, server.address + screens.words)
      if (language === 'fr') await expect(page).toHaveScreenshot(`words-${theme}.png`)
      await expectAccessible(page, language)
      await expectToFit(page, language)
      await page.locator('#words').fill(Tv.words)
      await page.locator('form .primary').click()
      await page.getByRole('checkbox').last().uncheck()
      if (language === 'fr') await expect(page).toHaveScreenshot(`words-devices-${theme}.png`)
      await expectAccessible(page, language)
      await expectToFit(page, language)
    }
  })
}
