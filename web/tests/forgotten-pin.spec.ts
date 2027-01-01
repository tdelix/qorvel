import { pbkdf2Sync } from 'node:crypto'
import { expect, type Page } from '@playwright/test'
import { recoveryWords } from '../src/crypto/recovery-code.ts'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectToFit, screens, test } from './checks.ts'
import { secret } from './crypto/assert.ts'
import { words } from './crypto/household.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'
import { expectToldOnce, expectWords, givenWords, pasteWords, wordField } from './words-entry.ts'

// The 24 words of the vault in place of a forgotten PIN: they give a new one to one profile, and open nothing. The household and its words are invented.

test.use({ locale: 'fr-BE', timezoneId: 'Europe/Brussels' })

const act = actOn<Actions>()
const [childPin, adultPin, newPin] = ['2468', '135790', '8642']
const salt = '000102030405060708090a0b0c0d0e0f'
const kept = (pin: string) => ({ pin_hash: pbkdf2Sync(pin, Buffer.from(salt, 'hex'), 10_000, 32, 'sha256').toString('hex'), pin_salt: salt })
type Change = Parameters<Actions['write']>[0][number]
const say = (record: string, fields: Record<string, string | number | null>): Change[] => Object.entries(fields).map(([field, value]) => ({ record, field, value }))
const parents = say('profile/viewer', { name: 'Parents' })
const child = say('profile/child', { name: 'Léa', is_child: 1, created_at: 2, ...kept(childPin) })
const granny = say('profile/granny', { name: 'Mamie', is_child: 0, created_at: 3, ...kept(adultPin) })
const grandpa = say('profile/grandpa', { name: 'Papi', is_child: 0, created_at: 4, ...kept('975310') })
const whole = [...parents, ...child, ...granny]

const inForce = recoveryWords(secret(words('1')))
const right = inForce.join(' ')
const ofAnother = recoveryWords(secret(words('2'))).join(' ')
/** Each is wrong in its own way: a word taken for another, two that are swapped, and those of another vault. */
const wrongOnes = [inForce.with(4, 'zoo').join(' '), [inForce[23], ...inForce.slice(1, 23), inForce[0]].join(' '), ofAnother]
const isWrong = 'Ces mots ne donnent pas de nouveau code. Comparez-les avec votre papier : les 24, dans le même ordre, et ceux du coffre utilisé aujourd’hui. Corrigez ce qui diffère.'
const waits = (minutes: number) => `Trop d’erreurs. Nouvel essai dans ${minutes} min.`

const main = (page: Page) => page.getByRole('main')
const which = (page: Page) => page.getByRole('banner').getByRole('button', { name: /Profil :|Choisir/ })
const asked = (page: Page) => page.getByRole('dialog', { name: 'Donnez un code PIN' })
const forgotten = (page: Page) => page.getByRole('dialog', { name: 'Code PIN oublié' })
const typing = (page: Page) => page.getByRole('dialog', { name: 'Les 24 mots de votre coffre' })
const all = (page: Page) => typing(page).getByRole('group', { name: 'Les 24 mots, dans l’ordre' })
const field = (page: Page) => wordField(typing(page))
const status = (page: Page) => typing(page).getByRole('status')
const choosing = (page: Page) => page.getByRole('dialog', { name: 'Code PIN', exact: true })
const press = (page: Page, name: string) => page.getByRole('dialog').getByRole('button', { name, exact: true }).click()
const be = (page: Page, id: string) => page.evaluate((id) => [localStorage, sessionStorage].forEach((kept) => kept.setItem('qorvel.profile', id)), id)
const pinOf = async (page: Page, id: string) => (await act(page, 'fieldsOf', `profile/${id}`))['pin_hash'] ?? null
const give = (page: Page) => main(page).getByRole('button', { name: 'Donner un code PIN' })
const givePin = async (page: Page, pin: string) => {
  await asked(page).getByLabel('Code PIN', { exact: true }).fill(pin)
  await asked(page).getByRole('button', { name: 'Valider' }).click()
}
const sendWords = async (page: Page, typed: string) => {
  await pasteWords(typing(page), typed)
  await press(page, 'Continuer')
}
const typeNew = async (page: Page, pin: string) => {
  await choosing(page).getByLabel(/^Nouveau code PIN de/).fill(pin)
  await choosing(page).getByLabel('Le même code, encore une fois').fill(pin)
  await press(page, 'Enregistrer')
}
/** From a page where the profile of an adult is closed, to where its words are asked for. */
const forget = async (page: Page) => {
  await give(page).click()
  await press(page, 'Code oublié ?')
  await press(page, 'Utiliser les 24 mots')
  await expect(field(page)).toBeFocused()
}
const fail = async (page: Page, times: number) => {
  for (let tries = 0; tries < times; tries++) {
    await sendWords(page, ofAnother)
    await expect(status(page)).toHaveText(tries < 4 ? isWrong : waits(1))
  }
}
/** Another application or tab takes the place of the page, then gives it back. */
const hide = async (page: Page) => {
  for (const state of ['hidden', 'visible']) {
    await page.evaluate((state) => {
      Object.defineProperty(document, 'visibilityState', { value: state, configurable: true })
      document.dispatchEvent(new Event('visibilitychange'))
    }, state)
  }
}

type Go = (to: string, on?: Page) => Promise<void>
const withProfiles = (page: Page, changes: Change[], use: (go: Go) => Promise<void>) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + screens.home)
    await act(page, 'join', { wrote: { tv: 2, box: 1 } })
    await act(page, 'write', changes)
    await use(async (to, on = page) => {
      await on.goto('about:blank')
      await openPage(on, address + to)
      await on.evaluate(() => document.fonts.ready)
    })
  })
/** On the closed profile of Mamie. */
const withGranny = (page: Page, use: (go: Go) => Promise<void>, changes = whole) =>
  withProfiles(page, changes, async (go) => {
    await be(page, 'granny')
    await go(screens.list)
    await use(go)
  })

const sizes = [['phone', null], ['computer', { width: 1280, height: 800 }]] as const

for (const [size, viewport] of sizes) {
  test(`the 24 words give one profile a new PIN, which is then to be given, ${size}`, async ({ page }) => {
    if (viewport) await page.setViewportSize(viewport)
    const said: string[] = []
    const addresses: string[] = []
    page.on('console', (message) => said.push(message.text()))
    page.on('request', (request) => addresses.push(request.url(), request.postData() ?? ''))
    await withGranny(page, async () => {
      const before = (await act(page, 'told')).fields.length
      await give(page).click()
      await expect(asked(page)).not.toContainText('dans l’app')
      await press(page, 'Code oublié ?')
      await expect(forgotten(page)).toContainText('Les 24 mots de votre coffre donnent un nouveau code à ce profil, même sans réseau. Ils n’ouvrent rien d’autre.')
      await expect(page).toHaveScreenshot(`forgotten-${size}.png`)
      await press(page, 'Utiliser les 24 mots')
      await expect(typing(page)).toContainText('Nouveau code PIN de « Mamie »')
      await sendWords(page, wrongOnes[1]!)
      await expect(status(page)).toHaveText(isWrong)
      // They are there to be corrected.
      await expectWords(typing(page), wrongOnes[1]!.split(' '))
      await expect(all(page)).toBeFocused()
      // Those of the picture are of no vault.
      await sendWords(page, [...Array<string>(23).fill('abandon'), 'zoo'].join(' '))
      await expect(status(page)).toHaveText(isWrong)
      await expect(all(page)).toBeFocused()
      await expect(page).toHaveScreenshot(`forgotten-words-${size}.png`)
      // As they may be typed.
      await sendWords(page, `  ${right.toUpperCase().replaceAll(' ', '\n ')}\n`)
      await expect(choosing(page)).toBeVisible()
      await expect(choosing(page).getByLabel(/^Nouveau code PIN de/)).toBeFocused()
      await expect(page).toHaveScreenshot(`forgotten-new-${size}.png`)
      await choosing(page).getByLabel(/^Nouveau code PIN de/).fill(newPin)
      await press(page, 'Enregistrer')
      await expect(choosing(page)).toContainText('Les deux codes sont différents')
      await typeNew(page, newPin)
      await expect(forgotten(page).getByRole('status')).toHaveText('Le nouveau code PIN est enregistré.')

      // It opens nothing: the PIN is to be given, and the former one is worth nothing.
      await press(page, 'Fermer')
      await expect(give(page)).toBeVisible()
      await givePin(page, adultPin)
      await expect(asked(page).getByRole('alert')).toHaveText('Ce n’est pas le bon code.')
      await givePin(page, newPin)
      await expect(asked(page)).toHaveCount(0)
      await expect(give(page)).toHaveCount(0)

      // That profile alone, and nothing of it but its PIN.
      expect([await pinOf(page, 'child'), await pinOf(page, 'viewer')]).toEqual([kept(childPin).pin_hash, null])
      const changed = (await act(page, 'told')).fields.slice(before)
      expect(changed.map(({ record, field }) => `${record} ${field}`).sort()).toEqual(['profile/granny pin_hash', 'profile/granny pin_salt'])

      const secrets = [right, right.toUpperCase(), words('1'), Buffer.from(words('1'), 'hex').toString('latin1'), wrongOnes[1]!, inForce.slice(0, 3).join(' ')]
      const everywhere = [...(await act(page, 'onDisk')), ...said, ...addresses, await page.evaluate(() => location.href + document.documentElement.outerHTML)].join('\n')
      for (const one of secrets) expect(everywhere.includes(one), 'the words are kept, said or asked nowhere').toBe(false)
    })
  })
}

test('whatever is wrong in the words, the same is said', async ({ page }) => {
  await withGranny(page, async () => {
    await forget(page)
    for (const typed of wrongOnes) {
      await sendWords(page, typed)
      await expect(status(page)).toHaveText(isWrong)
      await expectWords(typing(page), typed.split(' '))
      expect(new Set(await givenWords(typing(page)).evaluateAll((all) => all.map((one) => `${one.className} ${getComputedStyle(one).borderColor} ${[...one.attributes].map(({ name }) => name)}`))).size, 'nothing points at a word').toBe(1)
      // Neither 23 words nor one that is none of them are looked at.
      for (const other of [right.slice(right.indexOf(' ') + 1), inForce.with(4, 'maison').join(' ')]) {
        await pasteWords(typing(page), other)
        await expect(typing(page).getByRole('alert')).toHaveText('Ce qui a été collé n’est pas les 24 mots d’un coffre. Copiez-les tous, puis collez de nouveau.')
      }
      await expectWords(typing(page), typed.split(' '))
    }
    // What was not 24 words of a vault cost nothing: two are left before the wait.
    await sendWords(page, ofAnother)
    await expect(status(page)).toHaveText(isWrong)
    await sendWords(page, ofAnother)
    await expect(status(page)).toHaveText(waits(1))
  })
})

test('what is said of the words goes once one is corrected, until they are tried again', async ({ page }) => {
  await withGranny(page, async () => {
    await forget(page)
    await sendWords(page, ofAnother)
    await expectToldOnce(typing(page), status(page), isWrong, () => press(page, 'Continuer'))
    await pasteWords(typing(page), wrongOnes[0]!)
    await expect(status(page)).toHaveText('')
  })
})

test('five wrong tries cost a wait, that neither another reading of the page, nor another tab, nor another profile ends', async ({ page, context }) => {
  test.setTimeout(90_000)
  const start = new Date('2026-12-30T19:20:00Z').getTime()
  await context.clock.setFixedTime(start)
  await withGranny(page, async (go) => {
    await forget(page)
    await fail(page, 4)
    // The one before the wait, in another page.
    const second = await context.newPage()
    await go(screens.list, second)
    await forget(second)
    await sendWords(second, ofAnother)
    await expect(status(second)).toHaveText(waits(1))
    // The right ones are not looked at.
    for (const on of [page, second]) {
      await sendWords(on, right)
      await expect(status(on)).toHaveText(waits(1))
    }
    await page.reload()
    await forget(page)
    await expect(status(page)).toHaveText(waits(1))
    await sendWords(page, right)
    await expect(status(page)).toHaveText(waits(1))
    // What this browser keeps of its choices has no part in it.
    await page.evaluate(() => localStorage.clear())
    await page.evaluate(() => sessionStorage.setItem('qorvel.profile', 'grandpa'))
    await page.reload()
    await forget(page)
    await expect(typing(page)).toContainText('« Papi »')
    await expect(status(page)).toHaveText(waits(1))

    // Then each one costs twice as much; a clock that is set back makes the wait start again.
    await context.clock.setFixedTime(start + 61_000)
    await sendWords(page, ofAnother)
    await expect(status(page)).toHaveText(waits(2))
    await context.clock.setFixedTime(start - 3_600_000)
    await page.reload()
    await forget(page)
    await expect(status(page)).toHaveText(waits(2))
    await context.clock.setFixedTime(start - 3_600_000 + 121_000)
    await sendWords(page, right)
    await expect(choosing(page)).toBeVisible()
    await press(page, 'Annuler')
    // The right ones make up for all.
    await press(page, 'Utiliser les 24 mots')
    await sendWords(page, ofAnother)
    await expect(status(page)).toHaveText(isWrong)
    await second.close()
  }, [...whole, ...grandpa])
})

test('two pages that try at once do not have more tries than one', async ({ page, context }) => {
  await withGranny(page, async (go) => {
    await forget(page)
    await fail(page, 4)
    const second = await context.newPage()
    await go(screens.list, second)
    await forget(second)
    await Promise.all([page, second].map((on) => pasteWords(typing(on), ofAnother)))
    await Promise.all([page, second].map((on) => press(on, 'Continuer')))
    for (const on of [page, second]) await expect(status(on)).toHaveText(waits(1))
    await second.close()
  })
})

test.describe(() => {
  test.use({ expectedProblem: /^The words could not be looked at QuotaExceededError$/ })
  test('a try is counted before its words are looked at: one that cannot be gives nothing', async ({ page }) => {
    await withGranny(page, async () => {
      await forget(page)
      await page.evaluate(() => {
        const put = IDBObjectStore.prototype.put
        IDBObjectStore.prototype.put = function (this: IDBObjectStore, ...given: Parameters<typeof put>) {
          if (given[1] === 'wordsTries') throw new DOMException('full', 'QuotaExceededError')
          return put.apply(this, given)
        }
      })
      await sendWords(page, right)
      await expect(status(page)).toHaveText('Le code n’a pas pu être vérifié. Réessayez.')
      await expect(choosing(page)).toHaveCount(0)
    })
  })
})

test('a try that is under way when the page is left counts', async ({ page }) => {
  await withGranny(page, async () => {
    await forget(page)
    await fail(page, 4)
    await pasteWords(typing(page), ofAnother)
    // Nothing of what comes after the count is done.
    await page.evaluate(() => {
      const put = IDBObjectStore.prototype.put
      IDBObjectStore.prototype.put = function (this: IDBObjectStore, ...given: Parameters<typeof put>) {
        const request = put.apply(this, given)
        if (given[1] === 'wordsTries') this.transaction.addEventListener('complete', () => location.reload())
        return request
      }
    })
    await Promise.all([page.waitForEvent('load'), press(page, 'Continuer')])
    await forget(page)
    await expect(status(page)).toHaveText(waits(1))
  })
})

test('the words are forgotten as soon as they are left, and so is what they gave', async ({ page }) => {
  await withGranny(page, async () => {
    const isEmptyAgain = async () => {
      await press(page, 'Utiliser les 24 mots')
      await expectWords(typing(page), [])
      await expect(status(page)).toHaveText('')
    }
    await forget(page)
    await pasteWords(typing(page), right)
    // A touch beside would lose them for nothing.
    await page.mouse.click(5, 5)
    await expectWords(typing(page), inForce)
    await press(page, 'Annuler')
    await isEmptyAgain()
    await pasteWords(typing(page), right)
    await page.keyboard.press('Escape')
    await isEmptyAgain()

    await pasteWords(typing(page), right)
    await hide(page)
    await expect(typing(page)).toHaveCount(0)
    await expect(asked(page)).toBeVisible()
    await press(page, 'Code oublié ?')
    await isEmptyAgain()
    await pasteWords(typing(page), right)
    await page.evaluate(() => window.dispatchEvent(new Event('pagehide')))
    await expect(typing(page)).toHaveCount(0)

    // The place where the new PIN is typed is not left open either, nor good again.
    await press(page, 'Code oublié ?')
    await press(page, 'Utiliser les 24 mots')
    await sendWords(page, right)
    await expect(choosing(page)).toBeVisible()
    await hide(page)
    await expect(choosing(page)).toHaveCount(0)
    await expect(asked(page)).toBeVisible()
    expect(await pinOf(page, 'granny')).toBe(kept(adultPin).pin_hash)
  })
})

test('the end of the visit closes the place where the words are typed, and that of the new PIN', async ({ page, context }) => {
  const start = new Date('2026-12-30T19:20:00Z').getTime()
  await context.clock.setFixedTime(start)
  await withGranny(page, async (go) => {
    const other = await context.newPage()
    await go(screens.list, other)
    await page.bringToFront()
    const lockThere = () => other.evaluate(() => {
      const channel = new BroadcastChannel('qorvel-locked')
      channel.postMessage(null)
      channel.close()
    })
    let now = start
    /** Whoever comes later touches the page before anything else. */
    const comeLater = async () => {
      await context.clock.setFixedTime((now += 11 * 60_000))
      await page.keyboard.press('Shift')
    }
    for (const end of [lockThere, comeLater]) {
      await forget(page)
      await pasteWords(typing(page), right)
      await end()
      await expect(typing(page)).toHaveCount(0)
      await expect(page.locator('.words')).toHaveCount(0)
      await press(page, 'Code oublié ?')
      await press(page, 'Utiliser les 24 mots')
      await sendWords(page, right)
      await expect(choosing(page)).toBeVisible()
      await end()
      await expect(choosing(page)).toHaveCount(0)
      await expect(asked(page)).toBeVisible()
      await press(page, 'Annuler')
    }
    // The very touch that ends the visit saves nothing.
    await forget(page)
    await sendWords(page, right)
    await choosing(page).getByLabel(/^Nouveau code PIN de/).fill(newPin)
    await choosing(page).getByLabel('Le même code, encore une fois').fill(newPin)
    await context.clock.setFixedTime(now + 11 * 60_000)
    await press(page, 'Enregistrer')
    await expect(choosing(page)).toHaveCount(0)
    await act(page, 'idle')
    expect(await pinOf(page, 'granny')).toBe(kept(adultPin).pin_hash)
    await other.close()
  })
})

test('words that were not looked at are not said to be wrong once the wait is over', async ({ page, context }) => {
  await withGranny(page, async () => {
    await forget(page)
    await context.clock.install({ time: Date.now() })
    await fail(page, 5)
    await sendWords(page, right)
    // It was answered: the wait was in sight already.
    await expect(all(page)).toBeFocused()
    await expect(status(page)).toHaveText(waits(1))
    await expect(typing(page).locator('.refuted')).toHaveCount(0)
    await context.clock.runFor(61_000)
    await expect(status(page)).toHaveText('')
    await expectWords(typing(page), inForce)
  })
})

test('a vault that is known in part by the time the new PIN is saved gives none', async ({ page }) => {
  await withGranny(page, async () => {
    await forget(page)
    await sendWords(page, right)
    await expect(choosing(page)).toBeVisible()
    await act(page, 'partial')
    await typeNew(page, newPin)
    await expect(forgotten(page).getByRole('alert')).toHaveText('Le nouveau code n’a pas été enregistré. Recommencez.')
    await expect(forgotten(page)).toContainText('Ce navigateur n’a pas encore tout reçu de votre coffre')
    expect(await pinOf(page, 'granny')).toBe(kept(adultPin).pin_hash)
  })
})

test('a new PIN that is saved while the page is out of sight is told when it is back', async ({ page }) => {
  await withGranny(page, async () => {
    await forget(page)
    await sendWords(page, right)
    await choosing(page).getByLabel(/^Nouveau code PIN de/).fill(newPin)
    await choosing(page).getByLabel('Le même code, encore une fois').fill(newPin)
    // The page goes as the new PIN is about to be written.
    await page.evaluate(() => {
      const put = IDBObjectStore.prototype.add
      IDBObjectStore.prototype.add = function (this: IDBObjectStore, ...given: Parameters<typeof put>) {
        Object.defineProperty(document, 'visibilityState', { value: 'hidden', configurable: true })
        document.dispatchEvent(new Event('visibilitychange'))
        return put.apply(this, given)
      }
    })
    await press(page, 'Enregistrer')
    await expect.poll(() => pinOf(page, 'granny')).not.toBe(kept(adultPin).pin_hash)
    await expect(choosing(page)).toHaveCount(0)
    await hide(page)
    await expect(forgotten(page).getByRole('status')).toHaveText('Le nouveau code PIN est enregistré.')
    await press(page, 'Fermer')
    await givePin(page, newPin)
    await expect(give(page)).toHaveCount(0)
  })
})

test('in very large texts, what is wrong is in sight above the words', async ({ page }) => {
  await withGranny(page, async () => {
    await page.evaluate(() => void (document.documentElement.style.fontSize = '200%'))
    await forget(page)
    await sendWords(page, ofAnother)
    await expect(status(page)).toHaveText(isWrong)
    await expect(status(page)).toBeInViewport({ ratio: 0.99 })
    await expect(all(page)).toBeInViewport()
    await expect(all(page)).toBeFocused()
    await expect(page).toHaveScreenshot('forgotten-words-large.png')
    for (let tries = 0; tries < 4; tries++) await sendWords(page, ofAnother)
    await sendWords(page, right)
    await expect(status(page)).toHaveText(waits(1))
    await expect(status(page)).toBeInViewport({ ratio: 0.99 })
  })
})

test('a vault whose words changed while the new PIN was typed gives none', async ({ page }) => {
  await withGranny(page, async () => {
    await act(page, 'openWhole')
    await act(page, 'idle')
    await forget(page)
    await sendWords(page, right)
    await expect(choosing(page)).toBeVisible()
    await act(page, 'changeWords')
    expect(await act(page, 'exchange')).toBeNull()
    await typeNew(page, newPin)
    await expect(forgotten(page).getByRole('alert')).toHaveText('Le nouveau code n’a pas été enregistré. Recommencez.')
    expect(await pinOf(page, 'granny')).toBe(kept(adultPin).pin_hash)
    // From then on, the others are the right ones.
    await press(page, 'Utiliser les 24 mots')
    await sendWords(page, right)
    await expect(status(page)).toHaveText(isWrong)
    await sendWords(page, ofAnother)
    await typeNew(page, newPin)
    await expect(forgotten(page).getByRole('status')).toHaveText('Le nouveau code PIN est enregistré.')
    expect(await pinOf(page, 'granny')).not.toBe(kept(adultPin).pin_hash)
  })
})

test('the words are not asked for where they may have changed since, or something is missing', async ({ page }) => {
  await withGranny(page, async (go) => {
    const says = async (what: string) => {
      await give(page).click()
      await press(page, 'Code oublié ?')
      await expect(forgotten(page)).toContainText(what)
      await expect(forgotten(page).getByRole('button', { name: 'Utiliser les 24 mots' })).toHaveCount(0)
    }
    const out = 'Ce navigateur n’a plus sa place dans le coffre'
    await act(page, 'tellOut')
    await says(out)
    // Without a network, nobody says it again.
    await go(screens.list)
    await says(out)
    await go(screens.list)
    await act(page, 'openWhole')
    await act(page, 'idle')
    await forget(page)
    await go(screens.list)
    await act(page, 'partial')
    await says('Ce navigateur n’a pas encore tout reçu de votre coffre')
  })
})

test('where the PIN of several profiles would do, the words give one to the profile that is chosen', async ({ page }) => {
  await withProfiles(page, whole, async (go) => {
    await be(page, 'child')
    await go(screens.list)
    await which(page).click()
    await page.getByRole('dialog', { name: 'Quel profil ouvrir ?' }).getByRole('button', { name: 'Parents', exact: true }).click()
    await press(page, 'Code oublié ?')
    await expect(forgotten(page)).toContainText('Quel code PIN a été oublié ?')
    // One without a PIN has none to forget.
    await expect(forgotten(page).getByRole('button')).toHaveText(['Léa', 'Mamie', 'Fermer'])
    await press(page, 'Léa')
    await expect(typing(page)).toContainText('« Léa »')
    await sendWords(page, right)
    await typeNew(page, newPin)
    await press(page, 'Fermer')
    expect([(await pinOf(page, 'child')) === kept(childPin).pin_hash, await pinOf(page, 'granny')]).toEqual([false, kept(adultPin).pin_hash])
    await expect(which(page), 'they leave no profile').toContainText('Léa')
    await givePin(page, newPin)
    await expect(which(page)).toContainText('Parents')
  })
})

test('the new PIN is taken at once, though those before it were wrong too often', async ({ page }) => {
  await withGranny(page, async () => {
    await give(page).click()
    for (let tries = 0; tries < 5; tries++) await givePin(page, '9999')
    await expect(asked(page).getByRole('alert')).toHaveText(waits(1))
    await press(page, 'Code oublié ?')
    await press(page, 'Utiliser les 24 mots')
    await sendWords(page, right)
    await typeNew(page, newPin)
    await press(page, 'Fermer')
    await givePin(page, newPin)
    await expect(asked(page)).toHaveCount(0)
    await expect(give(page)).toHaveCount(0)
  })
})

test('all of it is reached by the keyboard, and fits in every language', async ({ page }) => {
  test.setTimeout(240_000)
  await withGranny(page, async (go) => {
    for (const language of languages) {
      await choose(page, 'language', language)
      await go(screens.list)
      await main(page).locator('button').first().click()
      const sheet = page.getByRole('dialog')
      await sheet.locator('form .secondary').click()
      await expect(sheet.locator('.primary')).toBeVisible()
      await expectToFit(page, `forgotten ${language}`)
      await expectAccessible(page, `forgotten ${language}`)
      await sheet.locator('.primary').click()
      await expectToFit(page, `a word ${language}`)
      await expectAccessible(page, `a word ${language}`)
      await pasteWords(sheet, ofAnother)
      await sheet.locator('.primary').click()
      await expect(sheet.locator('.refuted')).toBeVisible()
      await expectToFit(page, `the words ${language}`)
      await expectAccessible(page, `the words ${language}`)
      if (language === 'fr') {
        await sheet.locator('.primary').focus()
        await page.keyboard.press('Shift+Tab')
        await expect(givenWords(sheet).first(), 'one stop for all of them').toBeFocused()
      }
      await pasteWords(sheet, right)
      await sheet.locator('.primary').click()
      await expect(page.locator('#new-pin')).toBeFocused()
      await expectToFit(page, `the new PIN ${language}`)
      await page.locator('#new-pin').fill(newPin)
      await page.locator('#new-pin-again').fill(newPin)
      await page.keyboard.press('Enter')
      await expect(sheet.getByRole('status')).not.toBeEmpty()
      await expectToFit(page, `saved ${language}`)
      await expectAccessible(page, `saved ${language}`)
    }
  }, [...whole, ...say('profile/granny', { name: 'Grands-parents'.repeat(6) })])
})
