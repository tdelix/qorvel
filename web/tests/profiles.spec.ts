import { pbkdf2Sync } from 'node:crypto'
import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectReached, expectToFit, focused, screens, test } from './checks.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'
import { pasteWords } from './words-entry.ts'

// The profiles of the household, and the PIN that changes wait for once there is one of a child. Fictive hosts and accounts only.

test.use({ locale: 'fr-BE', timezoneId: 'Europe/Brussels' })

const act = actOn<Actions>()
const house = { name: 'Maison', isPublished: true, channels: ['Fictive Une', 'Fictive Deux'], access: 'XTREAM/https/fournisseur.example//compte-fictif/secret-fictif' }
const [childPin, adultPin] = ['2468', '135790']
const salt = '000102030405060708090a0b0c0d0e0f'
/** What the apps keep of a PIN, by another implementation than that of the site. */
const kept = (pin: string, salted = salt) => ({ pin_hash: pbkdf2Sync(pin, Buffer.from(salted, 'hex'), 10_000, 32, 'sha256').toString('hex'), pin_salt: salted })

type Change = Parameters<Actions['write']>[0][number]
const say = (record: string, fields: Record<string, string | number | null>): Change[] => Object.entries(fields).map(([field, value]) => ({ record, field, value }))
const child = say('profile/child', { name: 'Petit', is_child: 1, created_at: 2, ...kept(childPin) })
const other = say('profile/other', { name: 'Autre', is_child: 0, created_at: 3 })

const main = (page: Page) => page.getByRole('main')
const heading = (page: Page) => page.getByRole('heading', { level: 1 })
const sheet = (page: Page) => page.getByRole('dialog')
const told = (page: Page) => page.locator('.told')
const alerts = (page: Page) => sheet(page).getByRole('alert').filter({ hasText: /./ })
const button = (page: Page, name: string | RegExp) => main(page).getByRole('button', { name, exact: true })
const asked = (page: Page) => page.getByRole('dialog', { name: 'Donnez un code PIN' })
const pinField = (page: Page) => asked(page).getByLabel('Code PIN', { exact: true })
const profile = (id: string) => `/#/manage/profiles/${id}`
const source = '/#/manage/sources/s0'
const named = (page: Page, id: string) => act(page, 'fieldsOf', `profile/${id}`)

type Go = (to: string) => Promise<void>
/** `go` is another visit each time: what a visit knows is gone. */
const withProfiles = (page: Page, changes: Change[], use: (go: Go) => Promise<void>, now = '2026-12-29T19:20:00Z') =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    await page.clock.setFixedTime(new Date(now))
    await openPage(page, address)
    await act(page, 'join', { wrote: { tv: 2 }, sources: [house] })
    if (changes.length > 0) await act(page, 'write', changes)
    await act(page, 'openLists')
    await use(async (to) => {
      await page.goto('about:blank')
      await openPage(page, address + to)
      await act(page, 'openLists')
      await page.evaluate(() => document.fonts.ready)
    })
  })
/** Another page of the same visit. */
const turnTo = (page: Page, to: string) => page.evaluate((to) => void (location.hash = to.slice(1)), to)
const be = (page: Page, id: string) => page.evaluate((id) => [localStorage, sessionStorage].forEach((kept) => kept.setItem('qorvel.profile', id)), id)
const givePin = async (page: Page, pin: string) => {
  await pinField(page).fill(pin)
  await asked(page).getByRole('button', { name: 'Valider' }).click()
}
/** The one that opens. */
const openBy = async (page: Page, pin: string) => {
  await givePin(page, pin)
  await expect(asked(page)).toHaveCount(0)
}
const twice = async (page: Page, pin: string, first = /^(Nouveau code PIN de|Code PIN du profil enfant)/) => {
  await sheet(page).getByLabel(first).fill(pin)
  await sheet(page).getByLabel('Le même code, encore une fois').fill(pin)
}
const save = (page: Page) => sheet(page).getByRole('button', { name: 'Enregistrer' }).click()
const inPage = (page: Page) => page.evaluate(() => [document.documentElement.outerHTML, document.title, location.href, ...[...document.querySelectorAll('input')].map(({ value }) => value)].join('\n'))
const expectNoPin = async (page: Page, ...pins: string[]) => {
  const [shown, disk] = [await inPage(page), await act(page, 'onDisk')]
  for (const pin of pins) {
    expect(shown).not.toContain(pin)
    // In whole: a random number may hold four digits.
    expect(disk.filter((one) => one === pin || one.includes(`"${pin}"`))).toEqual([])
  }
}
const rename = async (page: Page, name: string) => {
  await button(page, /^Nom du profil/).click()
  await sheet(page).getByLabel('Nom du profil').fill(name)
  await save(page)
}
const accent = (page: Page) => page.getByRole('button', { name: 'Couleur d’accent 6 sur 11' })

test('in a household with a child, the PIN is asked once per visit, before the first change whatever it is', async ({ page }) => {
  await withProfiles(page, child, async (go) => {
    await go(screens.list)
    await be(page, 'viewer')
    const firsts: [to: string, change: () => Promise<unknown>][] = [
      [screens.profileSettings, () => accent(page).click()],
      [screens.playlists, async () => {
        await button(page, 'Nouvelle playlist').click()
        await save(page)
      }],
      [source, async () => {
        await main(page).getByRole('button', { name: 'Supprimer la source' }).click()
        await sheet(page).getByRole('checkbox').check()
        await sheet(page).getByRole('button', { name: 'Supprimer partout' }).click()
      }],
      [screens.addSource, async () => {
        await main(page).getByLabel('Adresse du serveur, ou lien get.php').fill('https://autre.example')
        await main(page).getByLabel('Nom d’utilisateur').fill('compte')
        await main(page).getByLabel('Mot de passe').fill('secret')
        await main(page).getByRole('button', { name: 'Chiffrer et enregistrer' }).click()
      }],
      [`${screens.device}${'d2'.repeat(16)}`, async () => {
        await page.getByRole('button', { name: /^Retirer/ }).click()
        await sheet(page).getByRole('button', { name: /^Retirer/ }).click()
      }],
      [screens.newCode, async () => {
        await pasteWords(page, Array(24).fill('zoo').join(' '))
        await main(page).locator('button.primary:visible').click()
      }],
      [profile('viewer'), () => button(page, /^Nom du profil/).click()],
      [screens.profiles, () => button(page, 'Ajouter un profil').click()],
    ]
    for (const [to, change] of firsts) {
      await go(to)
      const before = await act(page, 'told')
      await change()
      await expect(pinField(page), to).toBeFocused()
      await page.keyboard.press('Escape')
      await expect(asked(page)).toHaveCount(0)
      await page.waitForTimeout(100)
      expect(await act(page, 'told'), `${to}: nothing is written`).toEqual(before)
      expect((await told(page).allTextContents()).join(''), `${to}: nor told`).toBe('')
      expect((await act(page, 'leaving')).pending).toEqual([])
    }
    await go(screens.profileSettings)
    await accent(page).click()
    await givePin(page, childPin)
    await expect(asked(page)).toHaveCount(0)
    await expect(told(page)).toContainText('Couleur d’accent 6 sur 11')
    expect(await named(page, 'viewer')).toMatchObject({ accent: '#5b7cfa' })
    await expectNoPin(page, childPin)
    // Not again in this visit, on another page either, nor to take a change back.
    await told(page).getByRole('button', { name: 'Annuler' }).click()
    await expect(told(page)).toHaveText('Annulé')
    await turnTo(page, profile('viewer'))
    await rename(page, 'Parents')
    await expect(told(page)).toContainText('Nouveau nom : Parents')
    // Another visit.
    await go(screens.profileSettings)
    await accent(page).click()
    await expect(pinField(page)).toBeVisible()
  })
})

test('any PIN of the household opens, and none is asked for without a child', async ({ page }) => {
  await withProfiles(page, say('profile/viewer', kept(adultPin)), async (go) => {
    await go(screens.list)
    await be(page, 'viewer')
    await go(screens.profileSettings)
    await button(page, 'Donner un code PIN').click()
    await openBy(page, adultPin)
    await accent(page).click()
    await expect(told(page)).toContainText('Couleur d’accent 6 sur 11')
    // A child comes from a television, while this page is open.
    await act(page, 'write', child)
    await page.getByRole('button', { name: 'Couleur d’accent 7 sur 11' }).click()
    await givePin(page, adultPin)
    await expect(told(page)).toContainText('Couleur d’accent 7 sur 11')
  })
})

test('wrong tries make the next one wait, longer each time, whatever the page', async ({ page }) => {
  await withProfiles(page, child, async (go) => {
    await go(screens.list)
    await be(page, 'viewer')
    await go(screens.profileSettings)
    await accent(page).click()
    await givePin(page, '12')
    await expect(asked(page)).toContainText('Le code compte de 4 à 8 chiffres.')
    for (let tries = 1; tries < 5; tries++) {
      await givePin(page, '1111')
      await expect(asked(page).getByRole('alert')).toHaveText('Ce n’est pas le bon code.')
      await expect(pinField(page)).toHaveValue('')
      await expect(pinField(page)).toBeFocused()
      await pinField(page).fill('9')
    }
    await givePin(page, '1111')
    const waits = (minutes: number) => expect(asked(page).getByRole('alert')).toHaveText(`Trop d’erreurs. Nouvel essai dans ${minutes} min.`)
    await waits(1)
    await expectNoPin(page, '1111')
    // The right one is not looked at meanwhile, on another visit either.
    await go(screens.profileSettings)
    await accent(page).click()
    await waits(1)
    await givePin(page, childPin)
    await waits(1)
    await page.clock.setFixedTime(new Date('2026-12-29T19:21:01Z'))
    await givePin(page, '1111')
    await waits(2)
    // A clock that was set back does not make it longer than it is.
    await page.clock.setFixedTime(new Date('2026-12-29T10:00:00Z'))
    await givePin(page, childPin)
    await waits(2)
    await page.clock.setFixedTime(new Date('2026-12-29T19:24:00Z'))
    await givePin(page, childPin)
    await expect(told(page)).toContainText('Couleur d’accent 6 sur 11')
    // Once right, they start again from nothing.
    expect(await page.evaluate(() => Object.keys(localStorage).filter((key) => key.includes('pin')))).toEqual([])
  })
})

test('a child is sent to the PIN, and is held back no more once it is given', async ({ page }) => {
  await withProfiles(page, child, async (go) => {
    await go(screens.list)
    await be(page, 'child')
    for (const [to, why] of [[source, 'Pour modifier ou supprimer cette source, donnez un code PIN.'], [screens.playlists, 'Pour modifier ses playlists, donnez un code PIN.'], [screens.profiles, 'Pour modifier les profils, donnez un code PIN.'], [profile('viewer'), 'Pour modifier les profils, donnez un code PIN.']] as const) {
      await go(to)
      await expect(main(page)).toContainText(why)
      await expect(main(page).getByRole('button', { name: /Supprimer|Nouvelle|Ajouter|Nom du/ })).toHaveCount(0)
      await button(page, 'Donner un code PIN').click()
      await givePin(page, childPin)
      await expect(main(page)).not.toContainText(why)
      await expect(main(page).getByRole('button', { name: /Supprimer|Nouvelle|Ajouter|Nom du/ }).first()).toBeVisible()
      await expect(heading(page)).toBeFocused()
    }
    await be(page, 'viewer')
    await go(screens.profiles)
    await expect(main(page)).toContainText('Le code PIN ferme un profil d’adulte, et tient un enfant à l’écart des modifications sur ce site. Il ne protège pas vos données : ce navigateur a la clé de votre coffre.')
    await expect(button(page, 'Verrouiller maintenant')).toHaveCount(0)
    await button(page, 'Ajouter un profil').click()
    await openBy(page, childPin)
    await expect(sheet(page)).toBeVisible()
    await page.keyboard.press('Escape')
    await button(page, 'Verrouiller maintenant').click()
    await expect(told(page)).toHaveText('Verrouillé : le code PIN sera redemandé.')
    await button(page, 'Ajouter un profil').click()
    await expect(pinField(page)).toBeVisible()
  })
})

test('a child whose PIN is not known here is not let through', async ({ page }) => {
  const bare = say('profile/child', { name: 'Petit', is_child: 1, created_at: 2 })
  await withProfiles(page, bare, async (go) => {
    await go(screens.list)
    await be(page, 'child')
    await go(screens.profiles)
    await button(page, 'Donner un code PIN').click()
    await expect(sheet(page)).toContainText('Aucun profil n’a de code PIN.')
    await page.keyboard.press('Escape')
    await expect(main(page)).toContainText('donnez un code PIN')
    // It may be on its way.
    await act(page, 'partial')
    await be(page, 'viewer')
    await go(screens.profileSettings)
    await accent(page).click()
    await expect(sheet(page)).toContainText('Une partie du coffre n’est pas encore arrivée ici')
    await page.keyboard.press('Escape')
    await expect(told(page)).toHaveText('')
    expect(await named(page, 'viewer')).not.toMatchObject({ accent: '#5b7cfa' })
  })
})

test('a visit that was left alone for long is over', async ({ page }) => {
  await withProfiles(page, child, async (go) => {
    await go(screens.list)
    await be(page, 'viewer')
    await go(screens.profiles)
    const leaveFor = async (from: string, to: string) => {
      for (const [state, time] of [['hidden', from], ['visible', to]] as const) {
        await page.clock.setFixedTime(new Date(time))
        await page.evaluate((state) => {
          Object.defineProperty(document, 'visibilityState', { value: state, configurable: true })
          document.dispatchEvent(new Event('visibilitychange'))
        }, state)
      }
    }
    await button(page, 'Ajouter un profil').click()
    await openBy(page, childPin)
    await expect(sheet(page)).toBeVisible()
    await page.keyboard.press('Escape')
    await leaveFor('2026-12-29T19:20:00Z', '2026-12-29T19:29:00Z')
    await expect(button(page, 'Verrouiller maintenant')).toBeVisible()
    await leaveFor('2026-12-29T19:30:00Z', '2026-12-29T19:41:00Z')
    await expect(button(page, 'Verrouiller maintenant')).toHaveCount(0)
  })
})

test('a profile is created, and one of a child with a PIN that a television opens', async ({ page }) => {
  await withProfiles(page, say('profile/viewer', { name: '@default' }), async (go) => {
    await go(screens.profiles)
    const rows = main(page).locator('.row.profile')
    await expect(rows).toHaveCount(1)
    await expect(rows.first()).toContainText('Profil principal')
    await expect(rows.first()).toContainText('En cours')
    await expect(page.locator('.who')).toContainText('Profil principal')
    await button(page, 'Ajouter un profil').click()
    await save(page)
    await expect(sheet(page)).toContainText('Écrivez un nom.')
    await sheet(page).getByLabel('Nom du profil').fill('  Invités ')
    await save(page)
    await expect(told(page)).toHaveText('Profil créé : Invités')
    await expect(rows).toHaveCount(2)
    await expect(rows.last()).toContainText('Profil d’adulte · Sans code PIN')

    await button(page, 'Ajouter un profil enfant').click()
    await sheet(page).getByLabel('Nom du profil').fill('Léa')
    await save(page)
    await expect(alerts(page)).toHaveText('Le code compte de 4 à 8 chiffres.')
    await sheet(page).getByLabel('Code PIN du profil enfant').fill('0042')
    await sheet(page).getByLabel('Le même code, encore une fois').fill('0043')
    await save(page)
    await expect(alerts(page)).toHaveText('Les deux codes sont différents.')
    await twice(page, '0042')
    await save(page)
    await expect(told(page)).toHaveText('Profil créé : Léa')
    await expect(rows.last()).toContainText('Profil enfant · Avec code PIN')
    // Whoever chose the PIN knows it.
    await button(page, 'Ajouter un profil').click()
    await expect(asked(page)).toHaveCount(0)
    await page.keyboard.press('Escape')
    // Another one of an adult would open what the PIN closes.
    await expect(main(page)).toContainText('Donner aussi un code à « Profil principal » ?')
    await expectNoPin(page, '0042')

    const id = (await rows.last().getAttribute('href'))!.split('/').at(-1)!
    const made = await named(page, id)
    expect(made).toMatchObject({ name: 'Léa', is_child: 1, rating_cap: null, accent: null })
    expect(made['pin_salt']).toMatch(/^[0-9a-f]{32}$/)
    expect(made['pin_hash']).toBe(kept('0042', made['pin_salt'] as string).pin_hash)
    expect(made['created_at']).toBeGreaterThan((await named(page, (await rows.nth(1).getAttribute('href'))!.split('/').at(-1)!))['created_at'] as number)
  })
})

test('a name is changed alone, taken back, and never over that of another device', async ({ page }) => {
  await withProfiles(page, [...say('profile/viewer', { name: '@default' }), ...other], async (go) => {
    await go(screens.list)
    await be(page, 'viewer')
    await go(profile('viewer'))
    await expect(main(page).getByRole('heading', { level: 2 }).first()).toHaveText('Profil principal')
    // Left as it is, it stays the one that every language calls its own way.
    await button(page, /^Nom du profil/).click()
    await save(page)
    await expect(sheet(page)).toHaveCount(0)
    expect(await named(page, 'viewer')).toMatchObject({ name: '@default' })
    await act(page, 'write', say('profile/viewer', { accent: '#123456' }))
    await rename(page, 'Parents')
    await expect(told(page)).toContainText('Nouveau nom : Parents')
    await expect(page.locator('.who')).toContainText('Parents')
    expect(await named(page, 'viewer')).toMatchObject({ name: 'Parents', accent: '#123456' })
    await told(page).getByRole('button', { name: 'Annuler' }).click()
    await expect(told(page)).toHaveText('Annulé')
    expect(await named(page, 'viewer')).toMatchObject({ name: '@default', accent: '#123456' })

    await go(profile('other'))
    await button(page, /^Nom du profil/).click()
    await act(page, 'idle')
    await act(page, 'write', say('profile/other', { name: 'Mamie' }))
    await sheet(page).getByLabel('Nom du profil').fill('Papy')
    await save(page)
    await expect(told(page)).toContainText('Un autre appareil a modifié ce profil entre-temps.')
    await expect(main(page).getByRole('heading', { level: 2 }).first()).toHaveText('Mamie')
    expect(await named(page, 'other')).toMatchObject({ name: 'Mamie' })

    await button(page, /^Nom du profil/).click()
    // The screen that hears of it by itself closes the sheet, which is not what is tried here.
    await act(page, 'idle')
    await act(page, 'write', [{ record: 'deleted_profiles', element: 'other', isIn: true }])
    await sheet(page).getByLabel('Nom du profil').fill('Papy')
    await save(page)
    await expect(main(page)).toContainText('Ce profil n’est plus dans votre coffre.')
    expect(await named(page, 'other')).toEqual({})
  })
})

test('a PIN is made, changed and removed, and an age limit keeps it', async ({ page }) => {
  await withProfiles(page, other, async (go) => {
    await go(profile('other'))
    const limit = button(page, /^Limite d’âge/)
    await expect(main(page)).toContainText('Pour choisir une limite d’âge, créez d’abord un code PIN.')
    await expect(limit).toHaveCount(0)
    await button(page, 'Créer un code PIN').click()
    await twice(page, adultPin)
    await save(page)
    await expect(told(page)).toHaveText('Le nouveau code PIN est enregistré.')
    const first = await named(page, 'other')
    expect(first['pin_hash']).toBe(kept(adultPin, first['pin_salt'] as string).pin_hash)
    await limit.click()
    await sheet(page).getByRole('button', { name: '12 ans' }).click()
    await expect(told(page)).toContainText('Limite d’âge : 12 ans')
    expect(await named(page, 'other')).toMatchObject({ rating_cap: 12 })
    await expect(main(page)).toContainText('Pour retirer le code PIN, retirez d’abord la limite d’âge.')
    await expect(button(page, 'Retirer le code PIN')).toHaveCount(0)
    await told(page).getByRole('button', { name: 'Annuler' }).click()
    await expect(told(page)).toHaveText('Annulé')
    expect(await named(page, 'other')).toMatchObject({ rating_cap: null })

    await button(page, 'Changer le code PIN').click()
    await openBy(page, adultPin)
    // Another device gives it one meanwhile: theirs stays.
    await act(page, 'write', say('profile/other', kept('7777')))
    await twice(page, '8888')
    await save(page)
    await givePin(page, '7777')
    await expect(told(page)).toContainText('Un autre appareil a modifié ce profil entre-temps.')
    expect(await named(page, 'other')).toMatchObject(kept('7777'))
    await button(page, 'Changer le code PIN').click()
    await openBy(page, '7777')
    await twice(page, '8888')
    await save(page)
    await expect(told(page)).toHaveText('Le nouveau code PIN est enregistré.')
    const second = await named(page, 'other')
    expect(second['pin_salt']).not.toBe(salt)
    expect(second['pin_hash']).toBe(kept('8888', second['pin_salt'] as string).pin_hash)
    await expectNoPin(page, '8888', adultPin)
    // One that this site does not offer, of a television.
    await act(page, 'write', say('profile/other', { rating_cap: 7 }))
    await go(profile('other'))
    await expect(limit).toContainText('7 ans')
    await expect(button(page, 'Retirer le code PIN')).toHaveCount(0)
    await limit.click()
    await sheet(page).getByRole('button', { name: 'Aucune' }).click()
    await expect(told(page)).toContainText('Limite d’âge : Aucune')
    // Whoever takes it away knows it.
    await button(page, 'Retirer le code PIN').click()
    await expect(asked(page)).toContainText('Cette modification demande le code PIN de « Autre ».')
    await givePin(page, '8888')
    await expect(told(page)).toContainText('Le code PIN est retiré.')
    expect(await named(page, 'other')).toMatchObject({ pin_hash: null, pin_salt: null })
  })
})

test('the PIN of a child is changed, never removed', async ({ page }) => {
  await withProfiles(page, child, async (go) => {
    await go(screens.list)
    await be(page, 'viewer')
    await go(profile('child'))
    await expect(main(page)).toContainText('Un profil enfant garde toujours un code PIN.')
    await expect(button(page, 'Retirer le code PIN')).toHaveCount(0)
    await button(page, 'Changer le code PIN').click()
    await givePin(page, childPin)
    await twice(page, '9753')
    await save(page)
    await expect(told(page)).toHaveText('Le nouveau code PIN est enregistré.')
    await go(screens.profileSettings)
    await accent(page).click()
    await givePin(page, childPin)
    await expect(asked(page).getByRole('alert')).toHaveText('Ce n’est pas le bon code.')
    await givePin(page, '9753')
    await expect(told(page)).toContainText('Couleur d’accent 6 sur 11')
  })
})

const deletion = async (page: Page) => {
  await button(page, 'Supprimer le profil').click()
  await expect(sheet(page)).toBeVisible()
}
const deleteIt = async (page: Page) => {
  await deletion(page)
  await sheet(page).getByRole('checkbox', { name: 'J’ai compris' }).check()
  await sheet(page).getByRole('button', { name: 'Supprimer partout' }).click()
}
const protectedOther = say('profile/other', { name: 'Autre', is_child: 0, created_at: 3, ...kept(adultPin) })

test('the PIN of a child does nothing to an adult who has one', async ({ page }) => {
  const viewerPin = '1357'
  await withProfiles(page, [...child, ...protectedOther, ...say('profile/viewer', { name: 'Parents', ...kept(viewerPin) })], async (go) => {
    await go(screens.list)
    await be(page, 'viewer')
    await go(profile('other'))
    const refused = async () => {
      await givePin(page, childPin)
      await expect(asked(page).getByRole('alert')).toHaveText('Ce n’est pas le bon code.')
      await page.keyboard.press('Escape')
      await expect(sheet(page)).toHaveCount(0)
    }
    // The visit opens with it all the same.
    await button(page, /^Nom du profil/).click()
    await openBy(page, childPin)
    await page.keyboard.press('Escape')
    for (const name of ['Retirer le code PIN', 'Supprimer le profil']) {
      await button(page, name).click()
      await expect(asked(page)).toContainText('Cette modification demande le code PIN de « Autre ».')
      await refused()
    }
    await button(page, 'Changer le code PIN').click()
    await expect(asked(page)).toContainText('ou celui d’un autre profil d’adulte')
    await refused()
    expect(await named(page, 'other')).toMatchObject({ name: 'Autre', ...kept(adultPin) })
    // One that was forgotten is replaced with that of another adult, which does not delete.
    await button(page, 'Supprimer le profil').click()
    await givePin(page, viewerPin)
    await expect(asked(page).getByRole('alert')).toHaveText('Ce n’est pas le bon code.')
    await page.keyboard.press('Escape')
    await button(page, 'Changer le code PIN').click()
    await openBy(page, viewerPin)
    await twice(page, '9753')
    await save(page)
    await expect(told(page)).toHaveText('Le nouveau code PIN est enregistré.')
    await button(page, 'Supprimer le profil').click()
    await openBy(page, '9753')
    await expect(sheet(page)).toContainText('l’appareil passe au plus ancien des profils restants')
    await sheet(page).getByRole('checkbox').check()
    await sheet(page).getByRole('button', { name: 'Supprimer partout' }).click()
    await expect(heading(page)).toHaveText('Profils')
    await go(profile('child'))
    await button(page, 'Supprimer le profil').click()
    await openBy(page, childPin)
    await expect(sheet(page)).toContainText('l’appareil demandera quel profil prendre')
  })
})

test('without a child, the PIN of a profile is asked for its deletion alone, and opens nothing else', async ({ page }) => {
  await withProfiles(page, protectedOther, async (go) => {
    await go(profile('other'))
    await rename(page, 'Mamie')
    await expect(told(page)).toContainText('Nouveau nom : Mamie')
    await button(page, 'Supprimer le profil').click()
    await openBy(page, adultPin)
    await expect(sheet(page).getByRole('checkbox')).toBeVisible()
    await page.keyboard.press('Escape')
    await button(page, 'Supprimer le profil').click()
    await expect(pinField(page)).toBeFocused()
    await page.keyboard.press('Escape')
    await turnTo(page, screens.profiles)
    await expect(button(page, 'Ajouter un profil')).toBeVisible()
    // That profile is open all the same, until this page is locked.
    await expect(main(page)).not.toContainText('tout peut être modifié ici')
    await button(page, 'Verrouiller maintenant').click()
    await expect(button(page, 'Verrouiller maintenant')).toHaveCount(0)
  })
})

test('an age limit that lost its PIN is shown, and may go', async ({ page }) => {
  await withProfiles(page, [...other, ...say('profile/other', { rating_cap: 12 })], async (go) => {
    await go(profile('other'))
    const limit = button(page, /^Limite d’âge/)
    await expect(limit).toContainText('12 ans')
    await expect(main(page)).toContainText('Ce profil a une limite d’âge sans code PIN. Créez un code PIN, ou retirez la limite.')
    await limit.click()
    await sheet(page).getByRole('button', { name: 'Aucune' }).click()
    await expect(told(page)).toContainText('Limite d’âge : Aucune')
    await expect(limit).toHaveCount(0)
    expect(await named(page, 'other')).toMatchObject({ rating_cap: null })
  })
})

test('a device leaves even when a PIN may be missing here', async ({ page }) => {
  await withProfiles(page, say('profile/child', { name: 'Petit', is_child: 1, created_at: 2 }), async (go) => {
    await act(page, 'partial')
    await go(screens.list)
    await be(page, 'viewer')
    await go(`${screens.device}${'d2'.repeat(16)}`)
    await act(page, 'openWhole')
    await page.getByRole('button', { name: /^Retirer/ }).click()
    await sheet(page).getByRole('button', { name: /^Retirer/ }).click()
    await expect(heading(page)).toHaveText('Appareils')
    await expect.poll(async () => (await act(page, 'leaving')).out).toHaveLength(1)
  })
})

test('a visit is over once nobody touched the page for long, and when it is given to a child', async ({ page }) => {
  await withProfiles(page, child, async (go) => {
    await go(screens.list)
    await be(page, 'viewer')
    await go(screens.profiles)
    const open = async () => {
      await button(page, 'Ajouter un profil').click()
      await openBy(page, childPin)
      await page.keyboard.press('Escape')
      await expect(button(page, 'Verrouiller maintenant')).toBeVisible()
    }
    await open()
    // In sight all along; the first touch after that finds it locked.
    await page.clock.setFixedTime(new Date('2026-12-29T19:29:00Z'))
    await page.keyboard.press('Shift')
    await page.clock.setFixedTime(new Date('2026-12-29T19:38:00Z'))
    await page.keyboard.press('Shift')
    await expect(button(page, 'Verrouiller maintenant')).toBeVisible()
    await page.clock.setFixedTime(new Date('2026-12-29T19:49:00Z'))
    await button(page, 'Ajouter un profil').click()
    await openBy(page, childPin)
    await page.keyboard.press('Escape')
    await page.locator('.who').click()
    await sheet(page).getByRole('button', { name: 'Petit' }).click()
    await expect(main(page)).toContainText('Pour modifier les profils, donnez un code PIN.')
    await expect(button(page, 'Verrouiller maintenant')).toHaveCount(0)
  })
})

const ofOther: Change[] = [
  { record: 'favorites/other', element: 'channel/s0/0', isIn: true },
  { record: 'favorites/viewer', element: 'channel/s0/0', isIn: true },
  { record: 'hidden/other', element: 'channel/s0/1', isIn: true },
  ...say('channel_meta/s0/0', { name: 'La mienne' }),
]

test('a deletion says what goes, and is made once it was said to be understood', async ({ page }) => {
  await withProfiles(page, [...other, ...ofOther], async (go) => {
    await go(profile('other'))
    await act(page, 'openWhole')
    await deletion(page)
    await expect(sheet(page).getByRole('heading')).toHaveText('Supprimer « Autre » ?')
    await expect(sheet(page)).toContainText('Il est supprimé de tous vos appareils. C’est sans retour.')
    await expect(sheet(page).locator('li')).toHaveText(['1 favori', '1 élément masqué', 'Ses réglages et son code PIN, sur tous les appareils'])
    await expect(sheet(page)).toContainText('Les sources et les noms donnés aux chaînes restent.')
    await expect(sheet(page).getByRole('button', { name: 'Télécharger une sauvegarde' })).toBeVisible()
    expect((await focused(page))?.name).toBe('Annuler')
    await expect(sheet(page).getByRole('button', { name: 'Supprimer partout' })).toHaveCount(0)
    await page.keyboard.press('Escape')
    await deleteIt(page)
    await expect(heading(page)).toHaveText('Profils')
    await expect(told(page)).toHaveText('Profil supprimé : Autre')
    await expect(main(page).locator('.row.profile')).toHaveCount(1)
    expect(await named(page, 'other')).toEqual({})
    expect(await act(page, 'elements', 'favorites/other')).toEqual([])
    expect(await act(page, 'elements', 'favorites/viewer')).toEqual(['channel/s0/0'])
    // A television that was off since says things of it: nothing comes back.
    await act(page, 'receive', [...say('profile/other', { name: 'Revenu', created_at: 9, is_child: 0 }), { record: 'favorites/other', element: 'channel/s0/1', isIn: true }], -1)
    await go(screens.profiles)
    await expect(main(page).locator('.row.profile')).toHaveCount(1)
    expect(await act(page, 'elements', 'favorites/other')).toEqual([])
    await go(profile('other'))
    await expect(main(page)).toContainText('Ce profil n’est plus dans votre coffre.')
  })
})

test('a deletion without the network leaves later, and one that the storage refuses is told so', async ({ page }) => {
  const third = say('profile/third', { name: 'Trois', is_child: 0, created_at: 4 })
  await withProfiles(page, [...other, ...third], async (go) => {
    await go(profile('other'))
    await act(page, 'openWhole', true)
    await deleteIt(page)
    await expect(told(page)).toHaveText('Profil supprimé ici : Autre. Vos autres appareils le sauront au retour du réseau.')
    // Nothing but that is told to the others, after what was there before.
    expect((await act(page, 'told')).entries).toMatchObject([{ record: 'deleted_profiles', element: 'other' }])
    await go(profile('third'))
    await act(page, 'openWhole')
    await act(page, 'refuseEntries', 507, 'storage_full')
    await deleteIt(page)
    await expect(told(page)).toHaveText('Profil supprimé ici : Trois. Vos autres appareils ne le savent pas encore.')
  })
})

test('the last profile of an adult is not deleted, whatever another device did meanwhile', async ({ page }) => {
  await withProfiles(page, [...other, ...child], async (go) => {
    await go(screens.list)
    await be(page, 'viewer')
    await go(profile('other'))
    await button(page, 'Supprimer le profil').click()
    await givePin(page, childPin)
    await act(page, 'write', [{ record: 'deleted_profiles', element: 'viewer', isIn: true }])
    await sheet(page).getByRole('checkbox').check()
    await sheet(page).getByRole('button', { name: 'Supprimer partout' }).click()
    await expect(alerts(page)).toHaveText('C’est le seul profil d’adulte : il ne peut pas être supprimé.')
    expect(await named(page, 'other')).toMatchObject({ name: 'Autre' })
    await go(profile('other'))
    await expect(main(page)).toContainText('C’est le seul profil d’adulte : il ne peut pas être supprimé.')
    await expect(button(page, 'Supprimer le profil')).toHaveCount(0)
    // One of a child may go.
    await go(profile('child'))
    await button(page, 'Supprimer le profil').click()
    await givePin(page, childPin)
    await sheet(page).getByRole('checkbox').check()
    await sheet(page).getByRole('button', { name: 'Supprimer partout' }).click()
    await expect(heading(page)).toHaveText('Profils')
  })
})

test('a profile that is deleted elsewhere while it is open here is left, and another one is asked for', async ({ page }) => {
  const third = say('profile/third', { name: 'Trois', is_child: 0, created_at: 4 })
  await withProfiles(page, [...other, ...third], async (go) => {
    await go(screens.list)
    await be(page, 'other')
    await go(screens.list)
    await act(page, 'openWhole')
    await expect(page.locator('.who')).toContainText('Autre')
    await act(page, 'write', [{ record: 'deleted_profiles', element: 'other', isIn: true }])
    await act(page, 'exchange')
    await expect(main(page)).toContainText('Quel profil ouvrir ?')
    await button(page, 'Trois').click()
    await expect(page.locator('.who')).toContainText('Trois')
  })
})

test('a household without any profile makes one, once all of the vault is here', async ({ page }) => {
  await withProfiles(page, [{ record: 'deleted_profiles', element: 'viewer', isIn: true }], async (go) => {
    await act(page, 'partial')
    await go(screens.profiles)
    await expect(main(page)).toContainText('Aucun profil n’est connu ici, et une partie du coffre manque encore.')
    await expect(button(page, 'Ajouter un profil')).toHaveCount(0)
  })
  await withProfiles(page, [], async (go) => {
    await act(page, 'write', [{ record: 'deleted_profiles', element: 'viewer', isIn: true }])
    await go(screens.profiles)
    // The first one is of an adult.
    await expect(button(page, 'Ajouter un profil enfant')).toHaveCount(0)
    await button(page, 'Ajouter un profil').click()
    await sheet(page).getByLabel('Nom du profil').fill('Maison')
    await save(page)
    await expect(told(page)).toHaveText('Profil créé : Maison')
    await expect(page.locator('.who')).toContainText('Maison')
  })
})

const long = say('profile/other', { name: 'Grands-parents'.repeat(6), is_child: 0, created_at: 3, rating_cap: 12, ...kept(adultPin) })
test('the pages of the profiles fit in every language, and are gone through with the keyboard', async ({ page }) => {
  test.setTimeout(300_000)
  await withProfiles(page, [...child, ...long], async (go) => {
    await go(screens.list)
    await be(page, 'viewer')
    for (const language of languages) {
      await choose(page, 'language', language)
      for (const to of [screens.profiles, profile('other'), profile('viewer')]) {
        await go(to)
        await expect(main(page).locator('button').first()).toBeVisible()
        await expectToFit(page, `${to} ${language}`)
      }
      await go(profile('other'))
      await main(page).locator('button.row').first().click()
      await expectToFit(page, `the PIN ${language}`)
      await page.locator('#pin').fill(adultPin)
      await page.keyboard.press('Enter')
      await expect(sheet(page).locator('#asked-name')).toBeVisible()
      await page.keyboard.press('Escape')
      await main(page).locator('button.lost').click()
      await expectToFit(page, `the PIN of the profile ${language}`)
      await page.locator('#pin').fill(adultPin)
      await page.keyboard.press('Enter')
      await sheet(page).getByRole('checkbox').check()
      await expectToFit(page, `the deletion ${language}`)
      await page.keyboard.press('Escape')
      await turnTo(page, screens.profiles)
      await main(page).locator('button.add').last().click()
      await expectToFit(page, `a new one of a child ${language}`)
    }
    await choose(page, 'language', 'fr')
    for (const to of [screens.profiles, profile('other')]) {
      await go(to)
      await expect(main(page).locator('button').first()).toBeVisible()
      await page.evaluate(() => {
        document.body.tabIndex = -1
        document.body.focus()
      })
      await expectReached(page, to)
    }
  })
})

for (const [size, viewport] of [['phone', null], ['computer', { width: 1280, height: 800 }]] as const) {
  for (const theme of ['dark', 'light']) {
    test(`the pages of the profiles, ${theme}, ${size}: as drawn, accessible`, async ({ page }) => {
      if (viewport) await page.setViewportSize(viewport)
      await withProfiles(page, [...child, ...say('profile/other', { name: 'Autre', is_child: 0, created_at: 3, rating_cap: 12, ...kept(adultPin) }), ...ofOther], async (go) => {
        await go(screens.list)
        await be(page, 'viewer')
        await choose(page, 'theme', theme)
        const as = async (name: string) => {
          await expect(page).toHaveScreenshot(`profile-${name}-${theme}-${size}.png`)
          await expectAccessible(page, name)
        }
        await go(screens.profiles)
        await expect(main(page).locator('.row.profile')).toHaveCount(3)
        await as('all')
        await go(profile('other'))
        await expect(button(page, /^Nom du profil/)).toBeVisible()
        await as('one')
        await deletion(page).catch(() => {})
        await expect(pinField(page)).toBeFocused()
        await as('pin')
        await givePin(page, adultPin)
        await sheet(page).getByRole('checkbox').check()
        await as('deletion')
        await page.keyboard.press('Escape')
        await turnTo(page, screens.profiles)
        await button(page, 'Ajouter un profil enfant').click()
        await expect(sheet(page).getByLabel('Nom du profil')).toBeFocused()
        await as('new')
      })
    })
  }
}
