import { expect, type Page } from '@playwright/test'
import { pbkdf2Sync } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectReached, expectToFit, screens, test } from './checks.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

test.use({ locale: 'fr-BE' })

// What each key of the remote of a television does, set from the site.

const act = actOn<Actions>()
type Record = NonNullable<NonNullable<Parameters<Actions['join']>[0]>['said']>['tv']
const { card } = JSON.parse(readFileSync(join(import.meta.dirname, '../../spec/sync/device-settings-v1.json'), 'utf8')) as { card: object }
const about = { 'about/model': 'Fictive TV 4K', 'about/app_version': '0.0.22', 'about/settings': JSON.stringify(card) }
type Setting = { context?: string; key: number; gesture: string; action: string }
const file = (overrides: Setting[] = [], global: Setting[] = []) => JSON.stringify({ format: 1, overrides, global })
const green = { context: 'live', key: 184, gesture: 'SHORT', action: 'GUIDE' }
const field = 'set/remote_mapping'
const salt = '5'.repeat(32)

const main = (page: Page) => page.getByRole('main')
const sheet = (page: Page) => page.getByRole('dialog')
const told = (page: Page) => page.locator('.told')
const cell = (page: Page, name: string) => main(page).getByRole('button', { name: new RegExp(`^${name} : `) })
const screen = (page: Page, name: string) => page.getByRole('group', { name: 'Écran', exact: true }).getByRole('button', { name, exact: true })
const held = async (page: Page) => {
  const text = (await act(page, 'deviceRecord', 'tv'))[field]
  return typeof text === 'string' ? (JSON.parse(text) as { overrides: Setting[]; global: Setting[] }) : text
}
const send = async (page: Page, text: string, button = main(page).getByRole('button', { name: 'Importer les boutons' })) => {
  const chooser = page.waitForEvent('filechooser')
  await button.click()
  await (await chooser).setFiles({ name: 'qorvel-remote.json', mimeType: 'application/json', buffer: Buffer.from(text) })
}
/** As a visit of its own would. */
const visit = async (page: Page) => {
  const its = page.url()
  await page.goto('about:blank')
  await openPage(page, its)
  await expect(main(page).locator('li.remote').first()).toBeVisible()
}
const withRemote = (page: Page, use: (address: string) => Promise<void>, said: Record = {}) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + screens.manage)
    await act(page, 'join', { wrote: { tv: 1, box: 1 }, said: { tv: { ...about, ...said } } })
    await main(page).getByRole('link', { name: 'Appareils' }).click()
    await main(page).getByRole('link', { name: 'TV du salon' }).click()
    await main(page).getByRole('link', { name: /Boutons de la télécommande/ }).click()
    await expect(page.getByRole('heading', { level: 1 })).toHaveText('Boutons de la télécommande')
    await use(address)
  })

test('a key is set on one screen, told, waited for, and taken back', async ({ page }) => {
  await withRemote(page, async () => {
    await expect(main(page).locator('.card').first()).toContainText('Comme à l’origine')
    await expect(cell(page, 'Haut, Appui court')).toHaveAccessibleName('Haut, Appui court : Chaîne préc.')
    await cell(page, 'Vert, Appui court').click()
    await expect(sheet(page).getByRole('heading')).toHaveText('Vert · Direct · Appui court')
    await expect(sheet(page).locator('[aria-pressed=true]')).toHaveText('Sans réglage ici : Rien de réglé')
    await sheet(page).getByRole('button', { name: 'Dernière chaîne', exact: true }).click()
    await expect(told(page)).toContainText('Vert · Direct · Appui court : Dernière chaîne. En attente de « TV du salon ».')
    await expect(cell(page, 'Vert, Appui court')).toHaveAccessibleName('Vert, Appui court : Dernière chaîne, Personnalisé')
    await expect(cell(page, 'Vert, Appui court')).toBeFocused()
    await expect(main(page).locator('.card').first()).toContainText('1 appui personnaliséEn attente de l’appareil')
    expect(await held(page)).toEqual({ format: 1, overrides: [{ ...green, action: 'LAST_CHANNEL' }], global: [] })
    await screen(page, 'Guide').click()
    await expect(cell(page, 'Vert, Appui court')).toHaveAccessibleName('Vert, Appui court : Rien de réglé')
    await told(page).getByRole('button', { name: 'Annuler' }).click()
    await expect(told(page)).toHaveText('Annulé')
    expect(await held(page)).toBeNull()
    await page.getByRole('banner').getByRole('link').click()
    await expect(page.getByRole('heading', { level: 1 })).toHaveText('TV du salon')
  })
})

test('a key that keeps its role says so and offers nothing', async ({ page }) => {
  await withRemote(page, async () => {
    await screen(page, 'Guide').click()
    await expect(cell(page, 'OK, Appui court')).toHaveAccessibleName('OK, Appui court : Regarder, Garde son rôle')
    await cell(page, 'OK, Appui court').click()
    await expect(sheet(page)).toContainText('Ce bouton garde son rôle ici')
    await expect(sheet(page).getByRole('button')).toHaveText(['Annuler'])
    await page.keyboard.press('Escape')
    await screen(page, 'Tous les écrans').click()
    await expect(cell(page, 'Retour, Appui long')).toHaveAccessibleName('Retour, Appui long : Direct ou quitter, Garde son rôle')
  })
})

test('the same key is looked at on every screen, and set for all of them', async ({ page }) => {
  await withRemote(page, async () => {
    await main(page).getByRole('button', { name: 'Bleu sur tous les écrans' }).click()
    await sheet(page).getByRole('button', { name: 'Appui long' }).click()
    await expect(sheet(page).locator('.menu button')).toHaveCount(11)
    await sheet(page).getByRole('button', { name: /^Tous les écrans/ }).click()
    await expect(sheet(page).getByRole('heading')).toHaveText('Bleu · Tous les écrans · Appui long')
    await sheet(page).getByRole('button', { name: 'Recherche', exact: true }).click()
    await expect(told(page)).toContainText('Recherche')
    expect(await held(page)).toEqual({ format: 1, overrides: [], global: [{ key: 186, gesture: 'LONG', action: 'SEARCH' }] })
    await main(page).getByRole('button', { name: 'Bleu sur tous les écrans' }).click()
    await sheet(page).getByRole('button', { name: 'Appui long' }).click()
    await expect(sheet(page).getByRole('button', { name: /^Direct Recherche/ })).toBeVisible()
    await expect(sheet(page).getByRole('button', { name: /^Tous les écrans/ })).toContainText('Personnalisé')
  })
})

test('a key that is not among the usual ones is added by its name, then set', async ({ page }) => {
  await withRemote(page, async () => {
    await main(page).getByRole('button', { name: 'Ajouter un bouton' }).click()
    await sheet(page).getByRole('button', { name: 'Info', exact: true }).click()
    await sheet(page).getByRole('button', { name: /^Direct Rien/ }).click()
    await sheet(page).getByRole('button', { name: 'Guide', exact: true }).click()
    await expect(cell(page, 'Info, Appui court')).toHaveAccessibleName('Info, Appui court : Guide, Personnalisé')
    expect(await held(page)).toMatchObject({ overrides: [{ context: 'live', key: 165, action: 'GUIDE' }] })
  })
})

test('a key that changed on the device meanwhile is not set over it, and what else changed there stays', async ({ page }) => {
  await withRemote(page, async () => {
    const record = await act(page, 'recordOf', 'tv')
    /** The device changes it while its sheet is open here. */
    const pick = async (key: string, there: string) => {
      await cell(page, `${key}, Appui court`).click()
      const chosen = sheet(page).getByRole('button', { name: 'Dernière chaîne', exact: true })
      await expect(chosen).toBeVisible()
      await act(page, 'write', [{ record, field, value: there }])
      await chosen.click()
    }
    await pick('Vert', file([green]))
    await expect(told(page)).toHaveText('Rien n’a été modifié : ce réglage a changé entre-temps. Vérifiez-le, puis réessayez.')
    expect(await held(page)).toEqual(JSON.parse(file([green])))
    await expect(cell(page, 'Vert, Appui court')).toHaveAccessibleName(/Guide/)
    await pick('Rouge', file([{ ...green, action: 'EXIT' }]))
    await expect(told(page)).toContainText('Rouge')
    expect(await held(page)).toEqual(JSON.parse(file([{ ...green, action: 'EXIT' }, { ...green, key: 183, action: 'LAST_CHANNEL' }])))
  })
})

test('a file is told key by key before it is sent, then taken back', async ({ page }) => {
  await withRemote(
    page,
    async () => {
      const other = file([{ ...green, action: 'EXIT' }], [{ key: 183, gesture: 'LONG', action: 'SEARCH' }])
      await send(page, other)
      await expect(sheet(page)).toContainText('2 changements')
      await expect(sheet(page).getByRole('listitem')).toHaveText([
        'Rouge · Tous les écrans · Appui longAucun réglage → devient Recherche',
        'Vert · Direct · Appui courtGuide → devient Quitter la chaîne',
      ])
      expect(await held(page), 'nothing yet').toEqual(JSON.parse(file([green])))
      await sheet(page).getByRole('button', { name: 'Annuler' }).click()
      expect(await held(page)).toEqual(JSON.parse(file([green])))
      await send(page, other)
      await sheet(page).getByRole('button', { name: 'Importer', exact: true }).click()
      await expect(told(page)).toContainText('Boutons du fichier. En attente de « TV du salon ».')
      expect(await held(page)).toEqual(JSON.parse(other))
      await told(page).getByRole('button', { name: 'Annuler' }).click()
      await expect(told(page)).toHaveText('Annulé')
      expect(await held(page)).toEqual(JSON.parse(file([green])))
      await send(page, file([green]))
      await expect(main(page).getByRole('alert')).toHaveText('Cet appareil a déjà ces boutons.')
    },
    { [field]: file([green]) },
  )
})

test('a file that a device would refuse is not sent, and says why', async ({ page }) => {
  await withRemote(page, async () => {
    const wrong = main(page).getByRole('alert')
    const kept = { context: 'guide', key: 23, gesture: 'SHORT', action: 'SEARCH' }
    for (const [text, why] of [
      ['not a file', 'Rien n’a été importé. Le fichier est illisible'],
      [JSON.stringify({ format: 2 }), 'format 2'],
      [file([{ ...green, action: 'DANCE' }]), '« DANCE »'],
      [file([green, green]), 'deux fois le même bouton : Vert · Direct · Appui court'],
      [file([green, kept]), 'Le fichier change un bouton qui garde son rôle : OK · Guide · Appui court.'],
      [`${file([green])}${' '.repeat(64 * 1024)}`, '64 Kio au plus'],
    ] as const) {
      await send(page, text)
      await expect(wrong).toContainText(why)
      await expect(sheet(page)).toHaveCount(0)
    }
    expect(await held(page)).toBeUndefined()
    // A long Back alone is left out of it, as on the TV.
    await send(page, file([green, { ...green, key: 4, gesture: 'LONG' }]))
    await expect(wrong).toBeEmpty()
    await expect(sheet(page)).toContainText('ont repris leur rôle d’origine : Retour · Direct · Appui long')
    await sheet(page).getByRole('button', { name: 'Importer', exact: true }).click()
    await expect(told(page)).toContainText('Boutons du fichier')
    expect(await held(page)).toEqual(JSON.parse(file([green])))
  })
})

test('what a device says of a remote that it refused is shown with what it has', async ({ page }) => {
  await withRemote(page, async () => {
    await cell(page, 'Vert, Appui court').click()
    await sheet(page).getByRole('button', { name: 'Guide', exact: true }).click()
    await expect(told(page)).toContainText('Guide')
    await act(page, 'answer', 'tv', field, 'refused', file([{ ...green, action: 'EXIT' }]))
    // Any gesture has the page read again.
    await told(page).getByRole('button', { name: 'Annuler' }).click()
    await expect(told(page)).toHaveText('Rien n’a été annulé : ce réglage a changé entre-temps.')
    await expect(main(page).locator('.card').first()).toContainText('Refusé par l’appareil')
    await expect(cell(page, 'Vert, Appui court')).toHaveAccessibleName(/Quitter la chaîne/)
  })
})

test('the buttons and their delay go back to how they came, after a question', async ({ page }) => {
  await withRemote(
    page,
    async () => {
      const reset = main(page).getByRole('button', { name: 'Boutons d’origine' })
      await reset.click()
      await expect(sheet(page).getByRole('button', { name: 'Annuler' })).toBeFocused()
      await sheet(page).getByRole('button', { name: 'Réinitialiser' }).click()
      await expect(told(page)).toContainText('En attente de « TV du salon »')
      expect(await act(page, 'deviceRecord', 'tv')).toMatchObject({ [field]: null, 'set/double_press_millis': null })
      await expect(reset).toHaveAttribute('aria-disabled', 'true')
    },
    { [field]: file([green]), 'set/double_press_millis': 400 },
  )
})

test('the buttons of another version are not drawn as if they were known', async ({ page }) => {
  await withRemote(
    page,
    async () => {
      await expect(main(page)).toContainText('réglés par une autre version de QorveL')
      await expect(cell(page, 'Vert, Appui court')).toHaveCount(0)
      await send(page, file([green]))
      await expect(sheet(page)).toContainText('Ils seront tous remplacés par ceux du fichier.')
      await expect(sheet(page).getByRole('listitem')).toHaveText(['Vert · Direct · Appui courtValeur d’une autre version de QorveL → devient Guide'])
      await expectAccessible(page, 'a file over buttons that cannot be read')
      await sheet(page).getByRole('button', { name: 'Importer', exact: true }).click()
      await expect(cell(page, 'Vert, Appui court')).toHaveAccessibleName(/Guide/)
    },
    { [field]: JSON.stringify({ format: 2 }) },
  )
})

const none = [21, 22, 4].map((key) => ({ context: 'live', key, gesture: 'SHORT', action: 'NONE' }))
test('whoever takes the last way to the list from the keys that every remote has is warned first', async ({ page }) => {
  await withRemote(
    page,
    async () => {
      const [warned, before] = ['ni les flèches, ni OK, ni Retour n’ouvrent la liste', JSON.parse(file(none.slice(0, 2)))]
      const pick = async () => {
        await cell(page, 'Retour, Appui court').click()
        await sheet(page).getByRole('button', { name: 'Rien', exact: true }).click()
        await expect(sheet(page)).toContainText(warned)
      }
      await pick()
      await sheet(page).getByRole('button', { name: 'Annuler' }).click()
      await expect(sheet(page)).toHaveCount(0)
      expect(await held(page)).toEqual(before)
      await pick()
      await expectAccessible(page, 'the warning')
      await sheet(page).getByRole('button', { name: 'Modifier quand même' }).click()
      await expect(told(page)).toContainText('Retour · Direct · Appui court : Rien.')
      expect(await held(page)).toEqual(JSON.parse(file(none)))
      await send(page, file([...none, green]))
      await expect(sheet(page)).toContainText(warned)
      await sheet(page).getByRole('button', { name: 'Annuler' }).click()
      await send(page, file([green]))
      await expect(sheet(page)).toContainText('changements')
      await expect(sheet(page)).not.toContainText(warned)
      for (const language of languages) {
        await choose(page, 'language', language)
        await visit(page)
        await send(page, file([...none, green]), main(page).locator('fieldset:has(input[type=file]) button'))
        await expectToFit(page, `the warning, ${language}`)
        await page.keyboard.press('Escape')
      }
    },
    { [field]: file(none.slice(0, 2)) },
  )
})

test('in a household with a child, the PIN is asked for before a key is set', async ({ page }) => {
  await withRemote(page, async () => {
    const child = { name: 'Petit', is_child: 1, created_at: 2, pin_hash: pbkdf2Sync('2468', Buffer.from(salt, 'hex'), 10_000, 32, 'sha256').toString('hex'), pin_salt: salt }
    await act(page, 'write', Object.entries(child).map(([field, value]) => ({ record: 'profile/child', field, value })))
    await page.evaluate(() => [localStorage, sessionStorage].forEach((kept) => kept.setItem('qorvel.profile', 'viewer')))
    await visit(page)
    await cell(page, 'Vert, Appui court').click()
    await sheet(page).getByRole('button', { name: 'Guide', exact: true }).click()
    await expect(sheet(page)).toContainText('PIN')
    await page.keyboard.press('Escape')
    expect(await held(page)).toBeUndefined()
  })
})

test('the remote is gone through with the keyboard, and fits every phone in the five languages', async ({ page }) => {
  await withRemote(
    page,
    async () => {
      await visit(page)
      await expectReached(page, 'the remote')
      for (const language of languages) {
        await choose(page, 'language', language)
        await visit(page)
        await expectToFit(page, `the remote, ${language}`)
        await main(page).locator('.press').first().click()
        await expectToFit(page, `an action, ${language}`)
        await page.keyboard.press('Escape')
      }
    },
    { [field]: file([green, { ...green, context: 'live', key: 185, action: 'HIDE_OVERLAY_OR_CHANNEL_LIST' }]) },
  )
})

for (const theme of ['dark', 'light'] as const) {
  for (const [size, viewport] of [['phone', { width: 360, height: 740 }], ['computer', { width: 1280, height: 800 }]] as const) {
    test(`the remote looks as validated, ${theme}, ${size}`, async ({ page }) => {
      await page.setViewportSize(viewport)
      await withRemote(
        page,
        async () => {
          await choose(page, 'theme', theme)
          await visit(page)
          await page.evaluate(() => document.fonts.ready)
          await expect(page).toHaveScreenshot(`remote-${theme}-${size}.png`)
          await expectAccessible(page, `the remote, ${theme}`)
          await cell(page, 'Vert, Appui court').click()
          await expect(page).toHaveScreenshot(`remote-press-${theme}-${size}.png`)
          await expectAccessible(page, `an action, ${theme}`)
          await page.keyboard.press('Escape')
          await main(page).getByRole('button', { name: 'Vert sur tous les écrans' }).click()
          await expect(page).toHaveScreenshot(`remote-key-${theme}-${size}.png`)
          await page.keyboard.press('Escape')
          await send(page, file([{ ...green, action: 'EXIT' }], [{ key: 183, gesture: 'LONG', action: 'SEARCH' }]))
          await expect(page).toHaveScreenshot(`remote-file-${theme}-${size}.png`)
          await expectAccessible(page, `a file, ${theme}`)
        },
        { [field]: file([green, { ...green, key: 185, action: 'LAST_CHANNEL' }, { ...green, key: 186, gesture: 'LONG', action: 'SEARCH' }]) },
      )
    })
  }
}
