import { pbkdf2Sync } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectToFit, screens, test } from './checks.ts'
import { openLine, openMenu, pick, sheet, told } from './list/in-page.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

// What the PIN of a profile keeps closed: that of an adult is seen with its own alone, that of a child is not left without one, and what a child puts in order for itself asks for none. Fictive
// hosts and accounts only.

test.use({ locale: 'fr-BE', timezoneId: 'Europe/Brussels' })

const act = actOn<Actions>()
const house = { name: 'Maison', isPublished: true, channels: ['Fictive Une', 'Fictive Deux', 'Fictive Trois'], access: 'XTREAM/https/fournisseur.example//compte-fictif/secret-fictif' }
const { card } = JSON.parse(readFileSync(join(import.meta.dirname, '../../spec/sync/device-settings-v1.json'), 'utf8')) as { card: object }
const about = { 'about/model': 'Fictive TV 4K', 'about/app_version': '0.0.33', 'about/render_level': 'rich', 'about/settings': JSON.stringify(card) }
const [childPin, adultPin] = ['2468', '135790']
const salt = '000102030405060708090a0b0c0d0e0f'
const kept = (pin: string) => ({ pin_hash: pbkdf2Sync(pin, Buffer.from(salt, 'hex'), 10_000, 32, 'sha256').toString('hex'), pin_salt: salt })

type Change = Parameters<Actions['write']>[0][number]
const say = (record: string, fields: Record<string, string | number | null>): Change[] => Object.entries(fields).map(([field, value]) => ({ record, field, value }))
const parents = say('profile/viewer', { name: 'Parents' })
const child = say('profile/child', { name: 'Léa', is_child: 1, created_at: 2, ...kept(childPin) })
const granny = say('profile/granny', { name: 'Mamie', is_child: 0, created_at: 3, ...kept(adultPin) })
/** What is of her alone: nothing of it is to be seen. */
const ofGranny: Change[] = [...say('personal_group/granny/g', { name: 'Secrets de Mamie', position: 'V' }), { record: 'personal_group/granny/g', element: 'channel/s0/0', isIn: true }, ...say('playlist/granny/p', { name: 'Soirées de Mamie', first_number: 1 })]
const whole = [...parents, ...child, ...granny, ...ofGranny]

const main = (page: Page) => page.getByRole('main')
const which = (page: Page) => page.getByRole('banner').getByRole('button', { name: /Profil :|Choisir/ })
const asked = (page: Page) => page.getByRole('dialog', { name: 'Donnez un code PIN' })
const give = (page: Page) => main(page).getByRole('button', { name: 'Donner un code PIN' })
const givePin = async (page: Page, pin: string) => {
  await asked(page).getByLabel('Code PIN', { exact: true }).fill(pin)
  await asked(page).getByRole('button', { name: 'Valider' }).click()
}
/** The one that opens. */
const openBy = async (page: Page, pin: string) => {
  await givePin(page, pin)
  await expect(asked(page)).toHaveCount(0)
}
const turnTo = (page: Page, to: string) => page.evaluate((to) => void (location.hash = to.slice(1)), to)
const be = (page: Page, id: string) => page.evaluate((id) => [localStorage, sessionStorage].forEach((kept) => kept.setItem('qorvel.profile', id)), id)
const chosen = (page: Page) => page.evaluate(() => localStorage.getItem('qorvel.profile'))
const take = async (page: Page, name: string) => {
  await which(page).click()
  await page.getByRole('dialog', { name: 'Quel profil ouvrir ?' }).getByRole('button', { name, exact: true }).click()
}
const belgium = `${screens.list}/country/BE`
const lines = (page: Page) => page.locator('.lines li b')

const tvOf = async (page: Page) => (await act(page, 'recordOf', 'tv')).split('/')[1]!
const copyOfTv = (tv: string) => `${screens.copyDevice}${tv}`

type Go = (to: string, on?: Page) => Promise<void>
/** `go` is another visit each time: what a visit knows is gone. */
const withProfiles = (page: Page, changes: Change[], use: (go: Go) => Promise<void>) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + belgium)
    await act(page, 'join', { wrote: { tv: 2, box: 1 }, said: { tv: about, box: about }, sources: [house] })
    await act(page, 'openLists')
    // This browser keeps them from then on.
    await expect(lines(page)).toHaveCount(3)
    await act(page, 'write', changes)
    await use(async (to, on = page) => {
      await on.goto('about:blank')
      await openPage(on, address + to)
      await on.evaluate(() => document.fonts.ready)
    })
  })
const seen = (page: Page) => page.evaluate(() => `${document.title}\n${document.body.innerText}`)

const sizes = [['phone', null], ['computer', { width: 1280, height: 800 }]] as const

for (const [size, viewport] of sizes) {
  test(`a child puts its own channels in order without a PIN, and nothing else, ${size}`, async ({ page }) => {
    if (viewport) await page.setViewportSize(viewport)
    await withProfiles(page, whole, async (go) => {
      await go(screens.home)
      await be(page, 'child')
      await go(belgium)
      await openLine(page, 'Fictive Deux')
      await pick(page, 'Ajouter aux favoris')
      await expect(told(page)).toContainText('Ajouté aux favoris : Fictive Deux')
      expect(await act(page, 'elements', 'favorites/child')).toEqual(['channel/s0/1'])
      await told(page).getByRole('button', { name: 'Annuler' }).click()
      await expect(told(page)).toHaveText('Annulé')
      expect(await act(page, 'elements', 'favorites/child')).toEqual([])
      await openLine(page, 'Fictive Deux')
      await pick(page, 'Nouveau groupe avec cette chaîne')
      await sheet(page).getByRole('textbox').fill('Dessins')
      await page.keyboard.press('Enter')
      await expect(told(page)).toContainText('Dessins')
      expect((await act(page, 'groups')).map(({ record, name }) => [record.split('/')[1], name])).toContainEqual(['child', 'Dessins'])
      await openLine(page, 'Fictive Trois')
      await pick(page, 'Masquer Fictive Trois')
      await expect(told(page)).toContainText('Chaîne masquée : Fictive Trois')
      await expect(told(page).getByRole('button', { name: 'Annuler' }), 'to show it again asks for the PIN').toHaveCount(0)
      expect(await act(page, 'hiddenItems', 'child')).toEqual(['channel/s0/2'])
      await expect(asked(page)).toHaveCount(0)
      expect(await act(page, 'hiddenItems', 'viewer')).toEqual([])

      // What was hidden and its playlists wait for the PIN as before; its colours and its languages are its own, as on the TV.
      await go(screens.hidden)
      await expect(main(page)).toContainText('Pour réafficher un élément, donnez un code PIN.')
      await go(screens.playlists)
      await expect(main(page)).toContainText('Pour modifier ses playlists, donnez un code PIN.')
      await go(screens.profileSettings)
      await page.getByRole('button', { name: 'Couleur d’accent 6 sur 11' }).click()
      await expect(told(page)).toContainText('Couleur d’accent 6 sur 11')
      await told(page).getByRole('button', { name: 'Annuler' }).click()
      await expect(told(page)).toHaveText('Annulé')
      await expect(asked(page)).toHaveCount(0)
      await go('/#/manage/profiles/child')
      await expect(main(page)).toContainText('Pour modifier les profils, donnez un code PIN.')
    })
  })

  test(`a child does not leave its profile without a PIN, ${size}`, async ({ page }) => {
    if (viewport) await page.setViewportSize(viewport)
    await withProfiles(page, [...whole, { record: 'hidden/child', element: 'channel/s0/0', isIn: true }], async (go) => {
      await go(screens.home)
      await be(page, 'child')
      await go(belgium)
      await expect(lines(page)).toHaveText(['Fictive Deux', 'Fictive Trois'])
      await take(page, 'Parents')
      await expect(asked(page)).toContainText('Pour quitter ce profil enfant, donnez son code PIN, ou celui d’un profil d’adulte.')
      await givePin(page, '9999')
      await expect(asked(page).getByRole('alert')).toHaveText('Ce n’est pas le bon code.')
      await page.keyboard.press('Escape')
      await expect(asked(page)).toHaveCount(0)
      await expect(which(page)).toContainText('Léa')
      await expect(which(page), 'the focus is not lost').toBeFocused()
      await expect(lines(page)).toHaveCount(2)
      expect(await chosen(page)).toBe('child')

      // Nor by an address, by reading the page again, nor by going back to where an adult was.
      await go(screens.list)
      await expect(which(page)).toContainText('Léa')
      await page.reload()
      await expect(which(page)).toContainText('Léa')

      await go(belgium)
      await take(page, 'Parents')
      await openBy(page, childPin)
      await expect(which(page)).toContainText('Parents')
      await expect(lines(page)).toHaveCount(3)
      await turnTo(page, screens.profiles)
      await take(page, 'Léa')
      await expect(which(page)).toContainText('Léa')
      await expect(asked(page), 'going to a child asks for nothing').toHaveCount(0)
      await page.goBack()
      await expect(lines(page)).toHaveCount(2)
      await take(page, 'Parents')
      await openBy(page, adultPin)
      await expect(which(page)).toContainText('Parents')
      await take(page, 'Léa')
      await expect(which(page)).toContainText('Léa')
      // To one that has a PIN, that one alone.
      await take(page, 'Mamie')
      await expect(asked(page)).toContainText('Le profil « Mamie » ne s’ouvre qu’avec son code PIN.')
      await givePin(page, childPin)
      await expect(asked(page).getByRole('alert')).toHaveText('Ce n’est pas le bon code.')
      await openBy(page, adultPin)
      await expect(which(page)).toContainText('Mamie')
      await expect(lines(page).first()).toBeVisible()
    })
  })

  test(`nothing is shown of the profile of an adult before its PIN, whichever page is opened, ${size}`, async ({ page }) => {
    test.setTimeout(90_000)
    if (viewport) await page.setViewportSize(viewport)
    // Without a child in the household as well.
    await withProfiles(page, [...parents, ...granny, ...ofGranny], async (go) => {
      await go(screens.home)
      await be(page, 'viewer')
      await go(belgium)
      await expect(lines(page)).toHaveCount(3)
      await take(page, 'Mamie')
      await expect(asked(page)).toContainText('Le profil « Mamie » ne s’ouvre qu’avec son code PIN.')
      await page.keyboard.press('Escape')
      await expect(which(page)).toContainText('Parents')
      expect(await chosen(page)).toBe('viewer')

      await be(page, 'granny')
      const tv = (await act(page, 'recordOf', 'tv')).split('/')[1]
      const ofProfile = [screens.list, belgium, `${screens.list}/personal_group/g`, screens.hidden, screens.news, screens.search, screens.playlists, screens.profileSettings, ...[screens.device, screens.remote, screens.copyDevice].map((of) => `${of}${tv}`)]
      for (const to of ofProfile) {
        await go(to)
        await expect(main(page), to).toContainText('« Mamie » est fermé par un code PIN.')
        await expect(give(page), to).toBeVisible()
        expect(await seen(page), to).not.toMatch(/Fictive|Secrets|Soirées|Couleur d’accent/)
      }
      await go(screens.home)
      expect(await seen(page)).not.toMatch(/Fictive|Secrets|Soirées/)

      await go(screens.playlists)
      await give(page).click()
      await openBy(page, adultPin)
      await expect(main(page)).toContainText('Soirées de Mamie')
      await expect(page.getByRole('heading', { level: 1 })).toBeFocused()
      // Once per visit, whichever page of it.
      await turnTo(page, belgium)
      await expect(lines(page)).toHaveCount(3)
      await take(page, 'Parents')
      await expect(which(page)).toContainText('Parents')
      await take(page, 'Mamie')
      await expect(which(page)).toContainText('Mamie')
      await expect(asked(page)).toHaveCount(0)
      // Another visit asks again, and so does what was read again.
      await page.reload()
      await expect(give(page)).toBeVisible()
      expect(await seen(page)).not.toMatch(/Fictive/)
      // Whoever forgot it goes to another one.
      await take(page, 'Parents')
      await expect(lines(page)).toHaveCount(3)
    })
  })
}

test('a page left alone closes the profile again', async ({ page }) => {
  await withProfiles(page, whole, async (go) => {
    await page.clock.setFixedTime(new Date('2026-12-30T19:20:00Z'))
    await go(screens.home)
    await be(page, 'granny')
    await go(belgium)
    await give(page).click()
    await openBy(page, adultPin)
    await expect(lines(page)).toHaveCount(3)
    await openMenu(page)
    await page.clock.setFixedTime(new Date('2026-12-30T19:31:00Z'))
    await page.evaluate(() => document.dispatchEvent(new Event('visibilitychange')))
    await expect(give(page)).toBeVisible()
    await expect(sheet(page)).toHaveCount(0)
    expect(await seen(page)).not.toMatch(/Fictive/)
  })
})

test('another page of the browser asks for its own PIN, and goes to the child with this one', async ({ page, context }) => {
  await withProfiles(page, whole, async (go) => {
    await go(screens.home)
    await be(page, 'granny')
    await go(belgium)
    await give(page).click()
    await openBy(page, adultPin)
    await expect(lines(page)).toHaveCount(3)
    const second = await context.newPage()
    await go(belgium, second)
    await expect(give(second)).toBeVisible()
    await give(second).click()
    await openBy(second, adultPin)
    await expect(lines(second)).toHaveCount(3)

    // The device is given to the child from one of them.
    await take(page, 'Léa')
    await expect(which(second)).toContainText('Léa')
    await take(second, 'Parents')
    await expect(asked(second)).toBeVisible()
    await second.keyboard.press('Escape')
    await take(page, 'Mamie')
    await openBy(page, adultPin)
    await expect(which(page)).toContainText('Mamie')
    await expect(which(second), 'an adult does not take the others along').toContainText('Léa')

    // Locked on one of them, it is on the others.
    await take(second, 'Mamie')
    await openBy(second, adultPin)
    await expect(lines(second)).toHaveCount(3)
    await turnTo(page, screens.profiles)
    await main(page).getByRole('button', { name: 'Verrouiller maintenant' }).click()
    await expect(give(second)).toBeVisible()
    await second.close()
  })
})

test('whoever gives a PIN here knows it, and a new one from elsewhere is asked for', async ({ page }) => {
  await withProfiles(page, parents, async (go) => {
    await go('/#/manage/profiles/viewer')
    await main(page).getByRole('button', { name: 'Créer un code PIN' }).click()
    await sheet(page).getByLabel(/^Nouveau code PIN de/).fill('4321')
    await sheet(page).getByLabel('Le même code, encore une fois').fill('4321')
    await sheet(page).getByRole('button', { name: 'Enregistrer' }).click()
    await expect(told(page)).toHaveText('Le nouveau code PIN est enregistré.')
    await turnTo(page, belgium)
    await expect(lines(page)).toHaveCount(3)
    await act(page, 'write', say('profile/viewer', kept(adultPin)))
    await act(page, 'openLists')
    await expect(give(page)).toBeVisible()
    await go(belgium)
    await give(page).click()
    await openBy(page, adultPin)
    await expect(lines(page)).toHaveCount(3)
  })
})

const change = (page: Page) => main(page).getByRole('button', { name: 'Changer le code PIN' }).click()

test('the PIN of an adult is changed with its own, or that of another adult, though one has none', async ({ page }) => {
  await withProfiles(page, [...parents, ...granny, ...ofGranny], async (go) => {
    await go(screens.home)
    await be(page, 'viewer')
    await go('/#/manage/profiles/granny')
    await change(page)
    await expect(asked(page)).toContainText('« Mamie »')
    await page.keyboard.press('Escape')
    await expect(sheet(page)).toHaveCount(0)
    await take(page, 'Mamie')
    await expect(asked(page)).toBeVisible()
  })
})

test('the PIN of a child does not change that of an adult', async ({ page }) => {
  await withProfiles(page, whole, async (go) => {
    await go(screens.home)
    await be(page, 'viewer')
    for (const does of ['Changer le code PIN', 'Retirer le code PIN', 'Supprimer le profil']) {
      await go('/#/manage/profiles/granny')
      await main(page).getByRole('button', { name: does }).click()
      await givePin(page, childPin)
      await expect(asked(page).getByRole('alert'), does).toHaveText('Ce n’est pas le bon code.')
    }
  })
})

const makePin = (page: Page) => main(page).getByRole('button', { name: 'Créer un code PIN' }).click()
const typeNew = async (page: Page, pin: string) => {
  await sheet(page).getByLabel(/^Nouveau code PIN de/).fill(pin)
  await sheet(page).getByLabel('Le même code, encore une fois').fill(pin)
  await sheet(page).getByRole('button', { name: 'Enregistrer' }).click()
}
const pinOf = async (page: Page, id: string) => (await act(page, 'fieldsOf', `profile/${id}`))['pin_hash'] ?? null
const refuse = async (page: Page, pin: string) => {
  await expect(asked(page)).toContainText('Cette modification demande le code PIN de « Mamie ».')
  await givePin(page, pin)
  await expect(asked(page).getByRole('alert')).toHaveText('Ce n’est pas le bon code.')
}

for (const [what, household] of [['with', whole], ['without', [...parents, ...granny, ...ofGranny]]] as const) {
  test(`an adult without a PIN does not make one to change that of another adult, ${what} a child`, async ({ page }) => {
    await withProfiles(page, [...household], async (go) => {
      await go(screens.home)
      await be(page, 'viewer')
      // Its own first, then that of a profile made for it.
      await go('/#/manage/profiles/viewer')
      await makePin(page)
      await refuse(page, childPin)
      await expect(asked(page)).toContainText('Code oublié ?')
      await page.keyboard.press('Escape')
      await expect(sheet(page)).toHaveCount(0)
      await go(screens.profiles)
      await main(page).getByRole('button', { name: 'Ajouter un profil', exact: true }).click()
      if (household === whole) await openBy(page, childPin)
      await sheet(page).getByLabel('Nom du profil').fill('Complice')
      await sheet(page).getByRole('button', { name: 'Enregistrer' }).click()
      await main(page).getByRole('link', { name: /Complice/ }).click()
      await makePin(page)
      await refuse(page, childPin)
      await page.keyboard.press('Escape')
      await go('/#/manage/profiles/granny')
      await change(page)
      await refuse(page, childPin)
      expect([await pinOf(page, 'viewer'), await pinOf(page, 'granny')]).toEqual([null, kept(adultPin).pin_hash])
      // With hers, it is made, and changes hers from then on.
      await go('/#/manage/profiles/viewer')
      await makePin(page)
      await openBy(page, adultPin)
      await typeNew(page, '9753')
      await expect(told(page)).toHaveText('Le nouveau code PIN est enregistré.')
      await go('/#/manage/profiles/granny')
      await change(page)
      await openBy(page, '9753')
      await expect(sheet(page).getByLabel(/^Nouveau code PIN de/)).toBeVisible()
    })
  })
}

test('a first PIN that was being typed waits for that of the adult who got one meanwhile', async ({ page, context }) => {
  await withProfiles(page, [...parents, ...say('profile/granny', { name: 'Mamie', created_at: 3 })], async (go) => {
    await go(screens.home)
    await be(page, 'viewer')
    await go('/#/manage/profiles/viewer')
    await makePin(page)
    const second = await context.newPage()
    await go('/#/manage/profiles/granny', second)
    await makePin(second)
    await typeNew(second, adultPin)
    await expect(told(second)).toHaveText('Le nouveau code PIN est enregistré.')
    await second.close()
    await typeNew(page, '9753')
    await refuse(page, '9753')
    expect(await pinOf(page, 'viewer')).toBeNull()
  })
})

test('a page of an adult that is opened again takes the child that has the browser, and shows nothing of the adult before', async ({ page }) => {
  await withProfiles(page, [...whole, ...say('personal_group/viewer/v', { name: 'Secrets des parents', position: 'V' }), { record: 'personal_group/viewer/v', element: 'channel/s0/0', isIn: true }], async (go) => {
    await go(screens.home)
    await be(page, 'viewer')
    await go(screens.list)
    await expect(main(page)).toContainText('Secrets des parents')
    await page.evaluate(() => localStorage.setItem('qorvel.profile', 'child'))
    // All that is ever shown, from the first drawing on.
    await page.addInitScript(() => {
      const shown = ((window as unknown as { shown: string[] }).shown = [] as string[])
      const look = () => {
        shown.push(document.body?.innerText ?? '')
        requestAnimationFrame(look)
      }
      requestAnimationFrame(look)
    })
    await page.reload()
    await expect(which(page)).toContainText('Léa')
    await expect(main(page)).toContainText('Belgique')
    const shown = (await page.evaluate(() => (window as unknown as { shown: string[] }).shown)).join('\n')
    expect(shown).toContain('Léa')
    expect(shown).not.toContain('Parents')
    expect(shown).not.toContain('Secrets')
    expect(await page.evaluate(() => sessionStorage.getItem('qorvel.profile'))).toBe('child')

    // Nor when the browser had only put it aside.
    await be(page, 'viewer')
    await page.reload()
    await expect(main(page)).toContainText('Secrets des parents')
    const left = await page.evaluate(() => {
      localStorage.setItem('qorvel.profile', 'child')
      window.dispatchEvent(new Event('pageshow'))
      return new Promise((drawn) => queueMicrotask(() => drawn(document.body.innerText)))
    })
    expect(left).not.toContain('Secrets')
    await expect(which(page)).toContainText('Léa')
    await expect(main(page)).not.toContainText('Secrets')
  })
})

test('the page of a child stays one of a child when it is read again, whatever another page is on', async ({ page, context }) => {
  await withProfiles(page, whole, async (go) => {
    await go(screens.home)
    await be(page, 'child')
    await go(belgium)
    const second = await context.newPage()
    await go(belgium, second)
    await expect(which(second)).toContainText('Léa')
    await take(second, 'Parents')
    await openBy(second, childPin)
    await expect(which(second)).toContainText('Parents')
    await page.reload()
    await expect(which(page)).toContainText('Léa')
    await second.close()
  })
})

test('a PIN that is given for a change on the profile of a child opens that of no adult', async ({ page }) => {
  await withProfiles(page, whole, async (go) => {
    await go(screens.home)
    await be(page, 'child')
    await go(screens.playlists)
    await give(page).click()
    await openBy(page, adultPin)
    await expect(main(page).getByRole('button', { name: 'Nouvelle playlist' })).toBeVisible()
    await take(page, 'Mamie')
    await expect(asked(page)).toContainText('Le profil « Mamie » ne s’ouvre qu’avec son code PIN.')
  })
})

test('what is typed for a source stays when the visit ends', async ({ page }) => {
  await withProfiles(page, whole, async (go) => {
    await page.clock.setFixedTime(new Date('2026-12-30T19:20:00Z'))
    await go(screens.home)
    await be(page, 'granny')
    await go('/#/manage/sources/edit/s0')
    const name = main(page).getByRole('textbox').first()
    await name.fill('Chalet')
    await page.clock.setFixedTime(new Date('2026-12-30T19:31:00Z'))
    await page.evaluate(() => document.dispatchEvent(new Event('visibilitychange')))
    await expect(name).toHaveValue('Chalet')
    await be(page, 'child')
    await go('/#/manage/sources/edit/s0')
    await expect(main(page)).toContainText('Pour modifier ou supprimer cette source, donnez un code PIN.')
  })
})

test('a copy neither shows nor takes what a closed profile has on the device', async ({ page }) => {
  await withProfiles(page, whole, async (go) => {
    const tv = (await act(page, 'recordOf', 'tv')).split('/')[1]
    await act(page, 'write', say(`device/${tv}`, { 'own/layout/granny/ranking': 'theme', 'own/layout/viewer/show_numbers': 0 }))
    await go(screens.home)
    await be(page, 'viewer')
    await go(`${screens.copyDevice}${tv}`)
    const why = 'Pas copiés, car leur profil est fermé par un code PIN : les réglages propres de Mamie.'
    await expect(main(page)).toContainText(why)
    await main(page).getByRole('checkbox').first().check()
    await main(page).getByRole('button', { name: /^Voir/ }).click()
    await expect(sheet(page)).toContainText('Parents')
    await expect(sheet(page)).not.toContainText('Mamie')
    await page.keyboard.press('Escape')
    await take(page, 'Mamie')
    await openBy(page, adultPin)
    await expect(main(page).getByRole('checkbox').first()).toBeVisible()
    await expect(main(page)).not.toContainText(why)
    await main(page).getByRole('checkbox').first().check()
    await main(page).getByRole('button', { name: /^Voir/ }).click()
    await expect(sheet(page)).toContainText('Mamie')
  })
})

test('the settings of a closed profile on a device wait for its PIN, and a child sees its own alone', async ({ page }) => {
  await withProfiles(page, whole, async (go) => {
    await go(screens.home)
    await be(page, 'viewer')
    const device = `${screens.device}${(await act(page, 'recordOf', 'tv')).split('/')[1]}`
    await go(device)
    const profiles = main(page).getByRole('group', { name: /profil/i })
    await profiles.getByRole('button', { name: 'Mamie' }).click()
    await expect(main(page)).toContainText('« Mamie » est fermé par un code PIN.')
    await expect(main(page).locator('fieldset')).toHaveCount(0)
    await give(page).click()
    await openBy(page, adultPin)
    await expect(main(page).locator('fieldset').first()).toBeVisible()
    expect(await chosen(page), 'the profile that is open stays').toBe('viewer')
    await be(page, 'child')
    await go(device)
    await expect(main(page)).toContainText('Pour modifier ces réglages, donnez un code PIN.')
    await expect(profiles).toHaveCount(0)
  })
})

test('what is closed, and what asks for the PIN, fit in every language', async ({ page }) => {
  test.setTimeout(240_000)
  const long = say('profile/granny', { name: 'Grands-parents'.repeat(6) })
  await withProfiles(page, [...whole, ...long], async (go) => {
    await go(screens.home)
    for (const language of languages) {
      await choose(page, 'language', language)
      await be(page, 'granny')
      await go(screens.list)
      const button = main(page).locator('button').first()
      await expect(button).toBeVisible()
      await expectToFit(page, `closed ${language}`)
      await button.click()
      await expect(page.locator('#pin')).toBeFocused()
      await expectToFit(page, `its PIN ${language}`)
      await page.keyboard.press('Escape')
      await be(page, 'child')
      await go(screens.list)
      await page.locator('.who').click()
      await sheet(page).getByRole('button', { name: 'Parents', exact: true }).click()
      await expect(page.locator('#pin')).toBeFocused()
      await expectToFit(page, `the way out of a child ${language}`)
      await page.keyboard.press('Escape')
      await be(page, 'viewer')
      await go(copyOfTv(await tvOf(page)))
      await expect(main(page).getByRole('checkbox').first()).toBeVisible()
      await expectToFit(page, `a copy without a closed profile ${language}`)
    }
  })
})

for (const [size, viewport] of sizes) {
  for (const theme of ['dark', 'light']) {
    test(`a closed profile, ${theme}, ${size}: as drawn, accessible`, async ({ page }) => {
      if (viewport) await page.setViewportSize(viewport)
      await withProfiles(page, whole, async (go) => {
        await go(screens.home)
        await choose(page, 'theme', theme)
        await be(page, 'granny')
        await go(screens.list)
        await expect(give(page)).toBeVisible()
        await expect(page).toHaveScreenshot(`profile-closed-${theme}-${size}.png`)
        await expectAccessible(page, 'closed')
        await give(page).click()
        await expect(page.locator('#pin')).toBeFocused()
        await expect(page).toHaveScreenshot(`profile-closed-pin-${theme}-${size}.png`)
        await expectAccessible(page, 'its PIN')
        await page.keyboard.press('Escape')
        await be(page, 'child')
        await go(screens.list)
        await take(page, 'Parents')
        await expect(page.locator('#pin')).toBeFocused()
        await expect(page).toHaveScreenshot(`profile-leave-${theme}-${size}.png`)
        await expectAccessible(page, 'the way out of a child')
        await page.keyboard.press('Escape')
        await be(page, 'viewer')
        await go(copyOfTv(await tvOf(page)))
        await main(page).getByRole('checkbox').first().check()
        const closed = main(page).getByText('Pas copiés, car leur profil')
        await closed.scrollIntoViewIfNeeded()
        await expect(page).toHaveScreenshot(`profile-copy-${theme}-${size}.png`)
        await expectAccessible(page, 'a copy without a closed profile')
      })
    })
  }
}
