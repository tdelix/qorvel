import { createHash, pbkdf2Sync } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { expect, type Page, type Request } from '@playwright/test'
import { recoveryWords } from '../src/crypto/recovery-code.ts'
import { RecoveryKeys } from '../src/crypto/recovery-keys.ts'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectReached, expectToFit, screens, test } from './checks.ts'
import { secret } from './crypto/assert.ts'
import { vault, words } from './crypto/household.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'
import { expectNoneTranslated, expectToldOnce, expectWords, givenWords, pasteWords } from './words-entry.ts'

// What Chromium itself writes for an answer that is lost, or a refusal, and what the site does for a disk that fails.
test.use({ locale: 'fr-BE', expectedProblem: /^(Failed to load resource: (net::ERR_FAILED|the server responded with a status of 4(01|03|09|12))|The words were not changed StorageRefusal|What was said of the devices was not kept QuotaExceededError)/ })

const act = actOn<Actions>()
const main = (page: Page) => page.getByRole('main')
const status = (page: Page) => page.locator('#words-message')
const button = (page: Page, name: string) => main(page).getByRole('button', { name, exact: true })
const inForce = recoveryWords(secret(words('1')))
const others = recoveryWords(secret(words('2')))
const written = (bytes: Uint8Array) => Buffer.from(bytes).toString('base64url')
const hashOf = (token: string) => createHash('sha256').update(Buffer.from(token, 'base64url')).digest('base64url')

/** What of the storage the words speak to, as the server answers. */
class Recovery {
  /** The hash of the token of the words in force there. */
  known: string
  version = 1
  /** Each change that was asked for. */
  readonly changes: { ifMatch: string | undefined; keyring: string; isTaken: boolean }[] = []
  /** The devices that it kept, each time that it was asked to refuse all the others. */
  readonly kept: string[][] = []
  /**
   * `away`: nothing is done, and nothing is answered. `unknown`: the same, but for the devices to keep. `lost`: as that one, but the change is done, and its answer lost. `silent`: the others are refused, and the answer
   * never comes. `another`: a proxy that lets nobody in answers in the place of the storage, which hears of nothing. `refusing`: the storage itself takes
   * nothing of what is asked to keep the devices.
   */
  trouble: 'away' | 'another' | 'refusing' | 'unknown' | 'lost' | 'silent' | null = null

  constructor(origin: string) {
    this.known = hashOf(new RecoveryKeys(secret(words('1'))).storeToken(origin).read(written))
  }

  async answer(page: Page): Promise<void> {
    await page.route('**/api/v1/**', async (route) => {
      const request = route.request()
      const isTheirs = hashOf((await request.headerValue('authorization'))!.replace('Bearer ', '')) === this.known
      if (this.trouble === 'away') return route.abort()
      if (this.trouble === 'another') return route.fulfill({ status: 403, contentType: 'text/html', body: '<html><body>openresty</body></html>' })
      // What is asked with the token of a device, that nobody has here.
      if (!/\/(recovery|kept-devices)$/.test(new URL(request.url()).pathname)) return route.fulfill({ status: 401, json: { code: 'token_invalid' } })
      if (request.method() === 'GET') return this.trouble ? route.abort() : route.fulfill(isTheirs ? { json: { vault } } : { status: 401, json: { code: 'token_invalid' } })
      if (request.url().endsWith('/kept-devices')) {
        const { kept, version, hash } = request.postDataJSON() as { kept: string[]; version: number; hash: string }
        if (!isTheirs) return route.fulfill({ status: 401, json: { code: 'token_invalid' } })
        if (this.trouble === 'refusing') return route.fulfill({ status: 409, json: { code: 'not_now' } })
        if (version !== this.version) return route.fulfill({ status: 412, json: { code: 'keyring_changed' } })
        this.kept.push(kept)
        if (this.trouble === 'silent') return
        return route.fulfill({ status: 204, headers: { 'X-QorveL-Keyring-Hash': hash } })
      }
      const { keyring, recoveryTokenHash } = request.postDataJSON() as { keyring: string; recoveryTokenHash: string }
      const ifMatch = (await request.headerValue('if-match')) ?? undefined
      if (this.trouble === 'unknown') return route.abort()
      const isTaken = isTheirs && ifMatch === `"${this.version}"`
      this.changes.push({ ifMatch, keyring, isTaken })
      if (isTaken) [this.known, this.version] = [recoveryTokenHash, this.version + 1]
      if (this.trouble === 'lost') return route.abort()
      return route.fulfill(isTaken ? { status: 204 } : isTheirs ? { status: 412, json: { code: 'keyring_changed' } } : { status: 401, json: { code: 'token_invalid' } })
    })
  }
}

type Site = { address: string; recovery: Recovery; asked: Request[] }

const withVault = (page: Page, use: (site: Site) => Promise<void>, household: object = {}) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    const asked: Request[] = []
    page.on('request', (request) => void asked.push(request))
    const recovery = new Recovery(address)
    await recovery.answer(page)
    await openPage(page, address + screens.vault)
    await act(page, 'join', { wrote: { tv: 1, box: 1 }, sources: [{ name: 'Maison', isPublished: true }], ...household })
    await use({ address, recovery, asked })
  })
/** As a first visit would. */
const go = async (page: Page, address: string, isFull = false) => {
  await page.goto('about:blank')
  await openPage(page, address)
  await expect(main(page)).not.toBeEmpty()
  await page.evaluate(() => document.fonts.ready)
  // What the others changed is read from there before the words are.
  if (address.endsWith(screens.newCode)) await act(page, 'openWhole', false, isFull)
}

const type = (page: Page, typed: string[]) => pasteWords(page, typed.join(' '))
const all = (page: Page) => page.getByRole('group', { name: /24/ })
const list = (page: Page) => main(page).locator('.ticks li')
const box = (page: Page, name: string) => list(page).filter({ has: page.locator('.name').getByText(name, { exact: true }) }).getByRole('checkbox')
/** Up to the devices of the vault. */
async function toDevices(page: Page, address: string, isFull = false): Promise<void> {
  await go(page, address + screens.newCode, isFull)
  await type(page, inForce)
  await button(page, 'Continuer').click()
  await expect(page.getByRole('heading', { name: 'Les appareils de ce coffre' })).toBeFocused()
}
/** Up to the new words, which it gives. */
async function show(page: Page, address: string): Promise<string[]> {
  await toDevices(page, address)
  return showNext(page)
}
async function showNext(page: Page): Promise<string[]> {
  await button(page, 'Montrer les 24 mots').click()
  await expect(page.locator('.paper li')).toHaveCount(24)
  return page.locator('.paper li').allTextContents()
}
const askedOf = async (page: Page): Promise<number[]> => (await page.locator('form:visible label').allTextContents()).map((label) => Number(/\d+/.exec(label)![0]))
async function typeAsked(page: Page, shown: string[]): Promise<void> {
  for (const [index, place] of (await askedOf(page)).entries()) await page.locator(`#asked-${index}`).fill(shown[place - 1]!)
}

test.describe('backup', () => {
  const download = async (page: Page) => {
    const [file] = await Promise.all([page.waitForEvent('download'), button(page, 'Télécharger une sauvegarde').click()])
    return { name: file.suggestedFilename(), content: readFileSync(await file.path()).toString('hex') }
  }

  test('the file that is downloaded holds all that this browser knows, for the words alone', async ({ page }) => {
    await withVault(page, async ({ address, asked }) => {
      await act(page, 'write', [{ record: 'personal_group/viewer/a', field: 'name', value: 'Écrit ici' }])
      await go(page, address + screens.vault)
      const before = asked.length
      const { name, content } = await download(page)
      expect(name).toMatch(/^qorvel-[0-9a-f]{8}-export-\d{4}-\d{2}-\d{2}\.qorvel$/)
      await expect(main(page).getByRole('status').filter({ hasText: name })).toBeVisible()
      const read = await act(page, 'readBackup', content, '1')
      expect(read).toMatchObject({ author: 'Navigateur', version: 1 })
      expect(read.records).toEqual(expect.arrayContaining(['source/s0 name Maison', 'personal_group/viewer/a name Écrit ici']))
      expect(Object.values(read.covered)).toEqual(Array(3).fill({ max: 1, gaps: [] }))
      expect(Buffer.from(content, 'hex').toString('latin1')).not.toContain('Maison')
      await expect(act(page, 'readBackup', content, '2')).rejects.toThrow('refused: decryption')
      expect(asked.slice(before).filter((request) => !request.url().startsWith('blob:')), 'nobody is asked').toEqual([])
    })
  })

  test('a browser whose clock is wrong makes no file', async ({ page }) => {
    await withVault(page, async ({ address }) => {
      await act(page, 'write', [{ record: 'personal_group/viewer/a', field: 'name', value: 'Écrit ici' }])
      await act(page, 'skew', 3_600_000)
      await go(page, address + screens.vault)
      await button(page, 'Télécharger une sauvegarde').click()
      await expect(main(page)).toContainText('L’heure est fausse')
    })
  })
})

test.describe('import', () => {
  const give = async (page: Page, address: string, content: string, typed = inForce) => {
    await go(page, address + screens.importBackup)
    await page.locator('input[type=file]').setInputFiles({ name: 'une sauvegarde.qorvel', mimeType: 'application/octet-stream', buffer: Buffer.from(content, 'hex') })
    await expect(main(page)).toContainText('une sauvegarde.qorvel')
    await type(page, typed)
    await button(page, 'Importer une sauvegarde').click()
  }
  const group = (id: string, name: string, clock: string) => ({ record: `personal_group/viewer/${id}`, field: 'name', value: name, clock })

  test('a file is merged: the latest of each thing stays, and the other devices are told what is new', async ({ page }) => {
    await withVault(page, async ({ address }) => {
      await act(page, 'write', [{ record: 'personal_group/viewer/a', field: 'name', value: 'Changé ici' }, { record: 'personal_group/viewer/here', field: 'name', value: 'Ici seulement' }])
      const [old, older] = [await act(page, 'clockOfTv', 3), await act(page, 'clockOfTv', 4)]
      const waiting = await act(page, 'waiting')
      const said = [group('a', 'Avant', old), group('b', 'Du fichier', old), { record: 'favorites/viewer', element: 'channel/s0/one', tag: older, removedAt: null }]
      await give(page, address, await act(page, 'backupBy', 'tv', said))
      await expect(status(page)).toHaveText('La sauvegarde est importée. Ce qui est plus récent sur cet appareil a été gardé.')
      await expect(status(page)).toBeFocused()
      expect(await act(page, 'groups')).toEqual(expect.arrayContaining([{ record: 'personal_group/viewer/a', name: 'Changé ici' }, { record: 'personal_group/viewer/b', name: 'Du fichier' }, { record: 'personal_group/viewer/here', name: 'Ici seulement' }]))
      expect(await act(page, 'elements', 'favorites/viewer')).toEqual(['channel/s0/one'])
      expect(await act(page, 'waiting')).toBe(waiting + 1)
      const { fields, entries } = await act(page, 'told')
      expect(fields.filter(({ record }) => record !== 'personal_group/viewer/a' && record !== 'personal_group/viewer/here'), 'dated as in the file').toEqual([expect.objectContaining(group('b', 'Du fichier', old))])
      expect(entries).toEqual([expect.objectContaining({ element: 'channel/s0/one', tag: older })])
      expect(await act(page, 'inForce', inForce.join(' ')), 'the keyring of the file is not taken').toMatchObject({ version: 1, isTheirs: true })

      await give(page, address, await act(page, 'backupBy', 'tv', said))
      await expect(status(page)).toContainText('La sauvegarde est importée.')
      expect(await act(page, 'waiting'), 'nothing is told twice').toBe(waiting + 1)
    })
  })

  test('a file brings back neither the former PIN of an adult nor a profile that was deleted', async ({ page }) => {
    await withVault(page, async ({ address }) => {
      const [now, gone] = [{ pin_hash: 'ab'.repeat(32), pin_salt: 'cd'.repeat(16) }, 'profile/gone']
      const old = await act(page, 'clockOfTv', 3)
      await act(page, 'write', [...Object.entries({ name: 'Mamie', created_at: 3, ...now }).map(([field, value]) => ({ record: 'profile/granny', field, value })), { record: 'deleted_profiles', element: 'gone', isIn: true }])
      const said = (record: string, fields: object) => Object.entries(fields).map(([field, value]) => ({ record, field, value, clock: old }))
      const former = { name: 'Avant', is_child: 0, created_at: 2, pin_hash: '12'.repeat(32), pin_salt: '34'.repeat(16) }
      await give(page, address, await act(page, 'backupBy', 'tv', [...said('profile/granny', former), ...said(gone, former), group('b', 'Du fichier', old)]))
      await expect(status(page)).toContainText('La sauvegarde est importée.')
      expect(await act(page, 'groups')).toContainEqual({ record: 'personal_group/viewer/b', name: 'Du fichier' })
      expect(await act(page, 'fieldsOf', 'profile/granny')).toMatchObject({ name: 'Mamie', ...now })
      await go(page, address + screens.profiles)
      await expect(main(page)).toContainText('Mamie')
      await expect(main(page)).not.toContainText('Avant')
    })
  })

  test('what no device can keep is left out of a file, and said', async ({ page }) => {
    await withVault(page, async ({ address }) => {
      const at = await act(page, 'clockOfTv', 3)
      const guide = (id: string, value: string) => ({ record: `epg_source/${id}`, field: 'guide_url', value, clock: at })
      await give(page, address, await act(page, 'backupBy', 'tv', [group('b', 'Du fichier', at), guide('bad', 'not an address'), guide('odd', 'http://u@mail.invalid:p@example.invalid/100%/x')]))
      await expect(status(page)).toHaveText(/^La sauvegarde est importée\..* Ce qui y était abîmé a été laissé de côté : aucun appareil n’aurait pu le garder\.$/)
      expect(await act(page, 'groups')).toEqual([{ record: 'personal_group/viewer/b', name: 'Du fichier' }])
      expect(await act(page, 'fieldsOf', 'epg_source/bad')).toEqual({})
      expect(Object.keys(await act(page, 'fieldsOf', 'epg_source/odd')), 'the devices take it, so does the site').toEqual(['guide_url'])
      expect((await act(page, 'told')).fields.map(({ record }) => record).sort()).toEqual(['epg_source/odd', 'personal_group/viewer/b'])
    })
  })

  test('a file whose last change is of more than 180 days ago may bring back what was removed since, and says so', async ({ page }) => {
    await withVault(page, async ({ address }) => {
      const warning = /Son dernier changement a plus de 180 jours : des favoris ou des éléments masqués retirés depuis ont pu revenir\./
      const favourite = async (id: string, days: number) => ({ record: 'favorites/viewer', element: `channel/s0/${id}`, tag: await act(page, 'clockOfTv', days), removedAt: null })
      await give(page, address, await act(page, 'backupBy', 'tv', [await favourite('one', 181), await favourite('two', 179)]))
      await expect(status(page)).toContainText('La sauvegarde est importée.')
      await expect(status(page), 'it is of 179 days ago at most').not.toContainText(warning)
      const old = await act(page, 'backupBy', 'tv', [await favourite('three', 181)])
      await give(page, address, old)
      await expect(status(page)).toContainText(warning)
      await give(page, address, old)
      await expect(status(page)).toContainText('La sauvegarde est importée.')
      await expect(status(page), 'nothing came back').not.toContainText(warning)
    })
  })

  test('a file that cannot be merged changes nothing, and says why', async ({ page }) => {
    await withVault(page, async ({ address }) => {
      const at = await act(page, 'clockOfTv', 3)
      const good = await act(page, 'backupBy', 'tv', [group('b', 'Du fichier', at)])
      const [flipped, elsewhere] = [Buffer.from(good, 'hex'), Buffer.from(good, 'hex')]
      flipped[flipped.length - 5]! ^= 1
      elsewhere[10]! ^= 1
      const cases: [why: string, content: string, typed: string[], told: string][] = [
        ['other words', good, others, 'Ces mots n’ouvrent pas ce fichier'],
        ['changed', flipped.toString('hex'), inForce, 'Ces mots n’ouvrent pas ce fichier'],
        ['another vault', elsewhere.toString('hex'), inForce, 'Cette sauvegarde vient d’un autre coffre.'],
        ['a stranger', await act(page, 'backupBy', 'late', [group('b', 'Du fichier', at)]), inForce, 'Cette sauvegarde vient d’un appareil qui n’est pas dans votre coffre.'],
        ['no backup', Buffer.from('#EXTM3U and more').toString('hex'), inForce, 'Ce fichier n’est pas une sauvegarde'],
        ['cut', good.slice(0, 200), inForce, 'Ce fichier est abîmé.'],
        ['two words swapped', good, inForce.with(0, inForce[1]!).with(1, inForce[0]!), 'Ces 24 mots ne vont pas ensemble'],
      ]
      for (const [why, content, typed, told] of cases) {
        await give(page, address, content, typed)
        await expect(status(page), why).toContainText(told)
        await expectWords(page, typed)
        expect(await act(page, 'groups'), why).toEqual([])
        expect(await act(page, 'waiting'), why).toBe(0)
      }
      await expectToldOnce(page, status(page), /^Ces 24 mots ne vont pas ensemble/, () => button(page, 'Importer une sauvegarde').click())
      await go(page, address + screens.importBackup)
      await type(page, inForce)
      await button(page, 'Importer une sauvegarde').click()
      await expect(status(page)).toHaveText('Choisissez d’abord le fichier de la sauvegarde.')
      await expect(button(page, 'Choisir le fichier')).toBeFocused()
    })
  })

  test('what is said of the file stays while the words change, and what is said of the words with it goes', async ({ page }) => {
    await withVault(page, async ({ address }) => {
      const good = await act(page, 'backupBy', 'tv', [group('b', 'Du fichier', await act(page, 'clockOfTv', 3))])
      const cases: [content: string | null, typed: string[], told: string, stays: boolean][] = [
        [null, inForce, 'Choisissez d’abord le fichier de la sauvegarde.', true],
        [good.slice(0, 200), inForce, 'Ce fichier est abîmé.', true],
        [good, others, 'Ces mots n’ouvrent pas ce fichier', false],
      ]
      for (const [content, typed, told, stays] of cases) {
        if (content) await give(page, address, content, typed)
        else {
          await go(page, address + screens.importBackup)
          await type(page, typed)
          await button(page, 'Importer une sauvegarde').click()
        }
        await expect(status(page)).toContainText(told)
        await givenWords(page).nth(4).click()
        await page.locator('#words').pressSequentially('zoo ')
        await expectWords(page, typed.with(4, 'zoo'))
        if (stays) await expect(status(page)).toContainText(told)
        else await expect(status(page)).toHaveText('')
      }
      // Another file is another matter.
      await give(page, address, good.slice(0, 200))
      await expect(status(page)).toContainText('Ce fichier est abîmé.')
      await page.locator('input[type=file]').setInputFiles({ name: 'une autre.qorvel', mimeType: 'application/octet-stream', buffer: Buffer.from(good, 'hex') })
      await expect(status(page)).toHaveText('')
    })
  })
})

test.describe('new words', () => {
  /** Has one that is to leave with whoever let it in keep its place. */
  const keep = async (page: Page, name: string) => {
    await box(page, name).click()
    await page.getByRole('dialog', { name: `Garder « ${name} » dans le coffre ?` }).getByRole('button', { name: 'Oui, il garde sa place' }).click()
    await expect(box(page, name)).toBeChecked()
  }
  /** On the screen of the devices, once it shows the tablet that was kept. */
  const nobodyIsAskedAbout = async (page: Page) => {
    await expect(main(page).locator('a.device').filter({ has: page.locator('b').getByText('Tablette de passage', { exact: true }) })).toBeVisible()
    await expect(main(page).getByText(/^Ces appareils sont entrés dans le coffre par/)).toHaveCount(0)
  }
  const replace = async (page: Page, shown: string[]) => {
    await typeAsked(page, shown)
    await button(page, 'Remplacer les mots').click()
  }

  test('the devices are shown before anything is signed, and one that the user does not know leaves with the former words', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      recovery.version = 3
      await toDevices(page, address)
      expect(recovery.kept, 'nothing is asked yet').toEqual([])
      expect((await list(page).allInnerTexts()).map((one) => one.split('\n').filter(Boolean))).toEqual([
        ['TV du salon', 'Ajouté avec les 24 mots', 'Garde sa place'],
        ['Ancienne box', 'Ajouté avec les 24 mots', 'Garde sa place'],
        ['Tablette de passage', 'Ajouté par « TV du salon »', 'Garde sa place'],
        ['Navigateur inconnu', 'Ajouté par « Tablette de passage »', 'Garde sa place'],
        ['Navigateur', 'Ajouté avec les 24 mots', 'Garde sa place', 'Cet appareil'],
      ])
      await expect(list(page).last().getByRole('checkbox')).toBeDisabled()
      await box(page, 'Navigateur inconnu').uncheck()
      const shown = await showNext(page)
      await button(page, 'Je les ai notés').click()
      await replace(page, shown)
      await expect(status(page)).toContainText('Vos 24 mots sont changés.')

      expect(recovery.kept.map((kept) => kept.length), 'the others are cut off at once').toEqual([4])
      expect(recovery.changes, 'by one signature').toHaveLength(1)
      expect(await act(page, 'inForce', shown.join(' '))).toMatchObject({ version: 4, epoch: 2, devices: 4, isTheirs: true })
      expect((await act(page, 'leaving')).out).toEqual(['Navigateur inconnu'])
    }, { hasGuests: true })
  })

  const kept = (pin: string) => ({ pin_hash: pbkdf2Sync(pin, Buffer.from('ab'.repeat(16), 'hex'), 10_000, 32, 'sha256').toString('hex'), pin_salt: 'ab'.repeat(16) })
  const profile = (id: string, fields: object) => Object.entries(fields).map(([field, value]) => ({ record: `profile/${id}`, field, value }))
  const granny = profile('granny', { name: 'Mamie', is_child: 0, created_at: 3, ...kept('135790') })
  const child = profile('child', { name: 'Léa', is_child: 1, created_at: 2, ...kept('2468') })
  const pin = (page: Page) => page.getByRole('dialog', { name: 'Donnez un code PIN' })
  const givePin = async (page: Page, typed: string) => {
    await pin(page).getByLabel('Code PIN', { exact: true }).fill(typed)
    await pin(page).getByRole('button', { name: 'Valider' }).click()
  }

  for (const [who, changes, here] of [['nobody else', granny, null], ['a child', [...child, ...granny], null], ['a child, on its profile', [...child, ...granny], 'child']] as const) {
    test(`the words are changed with the PIN of an adult who has one, beside ${who}`, async ({ page }) => {
      await withVault(page, async ({ address, recovery, asked }) => {
        await act(page, 'write', [...changes])
        if (here) await page.evaluate((id) => [localStorage, sessionStorage].forEach((kept) => kept.setItem('qorvel.profile', id)), here)
        await go(page, address + screens.newCode)
        await type(page, inForce)
        const before = asked.length
        await button(page, 'Continuer').click()
        await expect(pin(page)).toContainText('« Mamie »')
        await givePin(page, '2468')
        await expect(pin(page).getByRole('alert')).toHaveText('Ce n’est pas le bon code.')
        await page.keyboard.press('Escape')
        await expect(pin(page)).toHaveCount(0)
        await expectWords(page, inForce)
        expect(asked.slice(before).filter((request) => request.url().includes('/recovery')), 'the storage hears of nothing').toEqual([])

        await button(page, 'Continuer').click()
        await givePin(page, '135790')
        await expect(page.getByRole('heading', { name: 'Les appareils de ce coffre' })).toBeFocused()
        const shown = await showNext(page)
        await button(page, 'Je les ai notés').click()
        await replace(page, shown)
        await expect(status(page), 'one PIN is enough').toContainText('Vos 24 mots sont changés.')
        expect(recovery.changes).toHaveLength(1)
      })
    })
  }

  test('the PIN that an adult made meanwhile is asked for before the words are replaced', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      const shown = await show(page, address)
      await button(page, 'Je les ai notés').click()
      await act(page, 'write', granny)
      await replace(page, shown)
      await expect(pin(page)).toContainText('« Mamie »')
      await page.keyboard.press('Escape')
      await expect(button(page, 'Remplacer les mots')).toBeVisible()
      expect([recovery.kept, recovery.changes], 'nothing is changed').toEqual([[], []])
      expect(await act(page, 'inForce', inForce.join(' '))).toMatchObject({ version: 1, isTheirs: true })

      await button(page, 'Remplacer les mots').click()
      await givePin(page, '135790')
      await expect(status(page)).toContainText('Vos 24 mots sont changés.')
    })
  })

  /** Up to the button that replaces the words, the PIN of the adult having been given. */
  const toReplace = async (page: Page, address: string): Promise<string[]> => {
    await act(page, 'write', granny)
    await go(page, address + screens.newCode)
    await type(page, inForce)
    await button(page, 'Continuer').click()
    await givePin(page, '135790')
    const shown = await showNext(page)
    await button(page, 'Je les ai notés').click()
    return shown
  }
  /** Nobody touches the page for eleven minutes: the visit ends. */
  const leaveAlone = (page: Page) => page.evaluate(() => {
    const now = Date.now
    Date.now = () => now() + 11 * 60_000
  })

  test('the PIN is asked for again once the visit ended, and one that is not given leaves said that the storage did not answer', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      const shown = await toReplace(page, address)
      await leaveAlone(page)
      await replace(page, shown)
      await expect(pin(page)).toContainText('« Mamie »')
      await page.keyboard.press('Escape')
      await expect(status(page), 'the storage was asked for nothing').toHaveText('')
      expect([recovery.kept, recovery.changes]).toEqual([[], []])

      recovery.trouble = 'unknown'
      await button(page, 'Remplacer les mots').click()
      await givePin(page, '135790')
      await expect(status(page)).toContainText('rien ne dit quels mots sont en vigueur')
      await leaveAlone(page)
      await button(page, 'Remplacer les mots').click()
      await expect(pin(page)).toContainText('« Mamie »')
      await page.keyboard.press('Escape')
      await expect(status(page), 'both papers are to be kept still').toContainText('rien ne dit quels mots sont en vigueur')

      recovery.trouble = null
      await button(page, 'Remplacer les mots').click()
      await givePin(page, '135790')
      await expect(status(page)).toContainText('Vos 24 mots sont changés.')
    })
  })

  for (const [screen, name] of [['importBackup', 'Importer une sauvegarde'], ['newCode', 'Continuer']] as const) {
    test(`words that were forgotten while the PIN was asked for are said to be, and are looked at no more: ${screen}`, async ({ page }) => {
      await withVault(page, async ({ address, recovery, asked }) => {
        await act(page, 'write', [...child, ...granny])
        await go(page, address + screens[screen])
        if (screen === 'importBackup') await page.locator('input[type=file]').setInputFiles({ name: 'une sauvegarde.qorvel', mimeType: 'application/octet-stream', buffer: Buffer.from('#EXTM3U') })
        await type(page, inForce)
        const before = asked.length
        await button(page, name).click()
        await expect(pin(page)).toBeVisible()
        await leaveAlone(page)
        await givePin(page, '135790')
        await expect(pin(page)).toHaveCount(0)
        await expect(page.locator('.words').getByRole('alert')).toHaveText('Les mots tapés ont été oubliés : la page est restée dix minutes sans être touchée.')
        await expect(page.locator('#words')).toBeFocused()
        await expect(status(page)).toHaveText('')
        await expectWords(page, [])
        expect([asked.length, recovery.kept]).toEqual([before, []])
      })
    })
  }

  test('a PIN that was changed since it was given is asked for as it is now', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      const shown = await toReplace(page, address)
      await act(page, 'write', profile('granny', kept('97531')))
      await replace(page, shown)
      await givePin(page, '135790')
      await expect(pin(page).getByRole('alert')).toHaveText('Ce n’est pas le bon code.')
      expect([recovery.kept, recovery.changes]).toEqual([[], []])
      await givePin(page, '97531')
      await expect(status(page)).toContainText('Vos 24 mots sont changés.')
    })
  })

  test('those that came in by a device that was taken out from here are to leave, unless the user says so twice', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      await act(page, 'openWhole')
      await act(page, 'takeOut', 'tv')
      recovery.version = 4
      await toDevices(page, address)
      await expect(list(page)).toHaveCount(4)
      for (const [name, isKept] of [['Ancienne box', true], ['Tablette de passage', false], ['Navigateur inconnu', false]] as const) await expect(box(page, name), name).toBeChecked({ checked: isKept })
      await box(page, 'Tablette de passage').click()
      await expect(page.getByRole('dialog')).toContainText('Vous avez retiré l’appareil qui avait ajouté celui-ci.')
      await page.getByRole('dialog').getByRole('button', { name: 'Oui, il garde sa place' }).click()
      await expect(box(page, 'Tablette de passage')).toBeChecked()
      const shown = await showNext(page)
      await button(page, 'Je les ai notés').click()
      await replace(page, shown)
      await expect(status(page)).toContainText('Vos 24 mots sont changés.')
      expect((await act(page, 'leaving')).out).toEqual(['TV du salon', 'Navigateur inconnu'])
      await go(page, address + screens.devices)
      await nobodyIsAskedAbout(page)
    }, { hasGuests: true })
  })

  test('a device that came in meanwhile is shown before anything is signed, and the words that are on paper stay good', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      const shown = await show(page, address)
      await act(page, 'openWhole')
      await act(page, 'letIn')
      recovery.version = 2
      await button(page, 'Je les ai notés').click()
      await replace(page, shown)
      await expect(status(page)).toContainText('Les appareils du coffre ont changé entre-temps')
      expect([recovery.kept, recovery.changes], 'nobody is cut off, and nothing is signed').toEqual([[], []])
      await box(page, 'Tablette tardive').uncheck()
      await button(page, 'Continuer').click()
      await expect(page.locator('.paper')).toHaveCount(0)
      await replace(page, shown)
      await expect(status(page)).toContainText('Vos 24 mots sont changés.')
      expect(recovery.changes).toHaveLength(1)
      expect(await act(page, 'inForce', shown.join(' '))).toMatchObject({ version: 3, epoch: 2, devices: 3, isTheirs: true })
    })
  })

  test('what is typed, chosen or written stays as the browser hears of what another device changed', async ({ page }) => {
    await withVault(page, async ({ address }) => {
      await go(page, address + screens.newCode)
      await act(page, 'openWhole')
      let version = 1
      /** The browser has it, and the screens had the time to show it. */
      const hearOfAChange = async () => {
        await act(page, 'signAgain')
        await act(page, 'hear')
        version++
        await expect.poll(async () => (await act(page, 'inForce', inForce.join(' '))).version).toBe(version)
        await page.waitForTimeout(300)
      }
      const typing = page.locator('#words')
      await typing.pressSequentially(`${inForce.slice(0, 2).join(' ')} ${inForce[2]!.slice(0, 2)}`)
      await hearOfAChange()
      await expect(typing).toHaveValue(inForce[2]!.slice(0, 2))
      await expect(all(page)).toContainText('Tapez le mot 3')
      await expect(typing).toBeFocused()

      await type(page, inForce)
      await button(page, 'Continuer').click()
      await box(page, 'Ancienne box').uncheck()
      await hearOfAChange()
      await expect(box(page, 'Ancienne box')).not.toBeChecked()
      await expect(box(page, 'Ancienne box')).toBeFocused()

      const shown = await showNext(page)
      await hearOfAChange()
      expect(await page.locator('.paper li').allTextContents()).toEqual(shown)
      await button(page, 'Je les ai notés').click()
      const asked = await askedOf(page)
      await page.locator('#asked-0').fill('abc')
      await hearOfAChange()
      expect(await askedOf(page)).toEqual(asked)
      await expect(page.locator('#asked-0')).toHaveValue('abc')
      await expect(page.locator('#asked-0')).toBeFocused()
    })
  })

  test('a device that the storage refuses already leaves the vault, though the words are not changed in the end', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      await toDevices(page, address)
      await box(page, 'Ancienne box').uncheck()
      const shown = await showNext(page)
      await button(page, 'Je les ai notés').click()
      recovery.trouble = 'away'
      await replace(page, shown)
      await expect(status(page)).toHaveText('Le stockage ne répond pas. Vos mots n’ont pas encore changé. Les appareils retirés n’ont peut-être déjà plus accès au coffre, et ils en sortent même si vous vous arrêtez ici. Vérifiez le réseau, puis réessayez.')
      await expect(main(page)).toContainText('Perdent leur place, même si vous vous arrêtez ici : Ancienne box.')
      await expect(button(page, 'Revoir les appareils'), 'it may be refused already').toHaveCount(0)
      await button(page, 'Revoir les mots').click()
      await expect(button(page, 'Revoir les appareils')).toHaveCount(0)
      expect((await act(page, 'leaving')).pending).toEqual([])
      await act(page, 'openWhole')
      await page.locator('header a.round').first().click()
      await expect.poll(async () => (await act(page, 'leaving')).out).toEqual(['Ancienne box'])
      expect(await act(page, 'inForce', inForce.join(' '))).toMatchObject({ version: 2, epoch: 2, devices: 2 })
      expect(recovery.changes).toEqual([])
    })
  })

  test('one that loses its place takes along those that it let in, each of which the user may keep by saying so', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      recovery.version = 3
      await toDevices(page, address)
      const areKept = async () => Object.fromEntries(await Promise.all(['TV du salon', 'Ancienne box', 'Tablette de passage', 'Navigateur inconnu'].map(async (name) => [name, await box(page, name).isChecked()] as const)))
      const note = 'Ajouté, directement ou non, par un appareil retiré'
      await expect(main(page).getByText(note)).toHaveCount(0)
      await box(page, 'TV du salon').click()
      const without = { 'TV du salon': false, 'Ancienne box': true, 'Tablette de passage': false, 'Navigateur inconnu': false }
      expect(await areKept()).toEqual(without)
      for (const name of ['Tablette de passage', 'Navigateur inconnu']) await expect(list(page).filter({ has: page.locator('.name').getByText(name, { exact: true }) })).toContainText(`Perd sa place${note}`)
      await expect(main(page).getByText(note)).toHaveCount(2)
      await expectAccessible(page, 'taken along')
      await expectToFit(page, 'taken along')
      await expect(page).toHaveScreenshot('of-vault-newCode-along-dark.png', { fullPage: true })

      await box(page, 'TV du salon').click()
      expect(await areKept(), 'nothing was said of them').toEqual({ 'TV du salon': true, 'Ancienne box': true, 'Tablette de passage': true, 'Navigateur inconnu': true })
      await box(page, 'TV du salon').click()
      await box(page, 'Tablette de passage').click()
      const question = page.getByRole('dialog', { name: 'Garder « Tablette de passage » dans le coffre ?' })
      await expect(question).toContainText('Vous avez retiré l’appareil qui avait ajouté celui-ci.')
      await question.getByRole('button', { name: 'Oui, il garde sa place' }).click()
      expect(await areKept()).toEqual({ ...without, 'Tablette de passage': true })

      const shown = await showNext(page)
      await button(page, 'Je les ai notés').click()
      await replace(page, shown)
      await expect(status(page)).toContainText('Vos 24 mots sont changés.')
      expect(recovery.changes, 'by one signature').toHaveLength(1)
      expect(await act(page, 'leaving')).toMatchObject({ pending: [], out: ['TV du salon', 'Navigateur inconnu'] })
      await go(page, address + screens.devices)
      await nobodyIsAskedAbout(page)
    }, { hasGuests: true })
  })

  test('what was said of a device holds once others come, and whoever is let in meanwhile by one that leaves is to leave as well', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      recovery.version = 3
      await toDevices(page, address)
      await box(page, 'TV du salon').click()
      await keep(page, 'Tablette de passage')
      const shown = await showNext(page)
      await button(page, 'Je les ai notés').click()
      await act(page, 'openWhole')
      await act(page, 'letIn')
      recovery.version = 4
      await replace(page, shown)
      await expect(status(page)).toContainText('Les appareils du coffre ont changé entre-temps')
      for (const [name, isKept] of [['TV du salon', false], ['Tablette de passage', true], ['Navigateur inconnu', false], ['Tablette tardive', false]] as const) await expect(box(page, name), name).toBeChecked({ checked: isKept })
      await button(page, 'Continuer').click()
      await replace(page, shown)
      await expect(status(page)).toContainText('Vos 24 mots sont changés.')
      expect((await act(page, 'leaving')).out).toEqual(['TV du salon', 'Navigateur inconnu', 'Tablette tardive'])
      await go(page, address + screens.devices)
      await nobodyIsAskedAbout(page)
    }, { hasGuests: true })
  })

  test('one that came by a device that is to leave is asked about, though another one took that device out first', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      await toDevices(page, address)
      await box(page, 'TV du salon').click()
      const shown = await showNext(page)
      await button(page, 'Je les ai notés').click()
      await act(page, 'openWhole')
      await act(page, 'letInThenOut')
      recovery.version = 3
      await replace(page, shown)
      await expect(status(page)).toContainText('Les appareils du coffre ont changé entre-temps')
      await expect(list(page)).toHaveCount(3)
      await expect(box(page, 'Tablette tardive')).not.toBeChecked()
      await expect(list(page).filter({ hasText: 'Tablette tardive' })).toContainText('Ajouté, directement ou non, par un appareil retiré')
      await keep(page, 'Tablette tardive')
      await button(page, 'Continuer').click()
      await replace(page, shown)
      await expect(status(page)).toContainText('Vos 24 mots sont changés.')
      expect((await act(page, 'leaving')).out).toEqual(['TV du salon'])
      await go(page, address + screens.devices)
      await expect(main(page).locator('a.device')).toHaveCount(2)
      await expect(main(page).getByText(/^Ces appareils sont entrés dans le coffre par/)).toHaveCount(0)
    })
  })

  test('those that the user kept on the screen of the devices are kept once the vault changed', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      recovery.version = 3
      await act(page, 'openWhole', true)
      await act(page, 'takeOut', 'tv')
      await go(page, address + screens.devices)
      await button(page, 'Les garder').click()
      await expect(button(page, 'Les garder')).toHaveCount(0)
      // The television waits to leave for as long as the storage has no room.
      await toDevices(page, address, true)
      for (const name of ['Tablette de passage', 'Navigateur inconnu']) await expect(box(page, name)).toBeChecked()
      const shown = await showNext(page)
      await button(page, 'Je les ai notés').click()
      await act(page, 'openWhole')
      recovery.version = 4
      await replace(page, shown)
      await expect(status(page)).toContainText('Les appareils du coffre ont changé entre-temps')
      await expect(list(page), 'the television is out').toHaveCount(4)
      for (const name of ['Tablette de passage', 'Navigateur inconnu']) await expect(box(page, name), name).toBeChecked()
      await button(page, 'Continuer').click()
      await replace(page, shown)
      await expect(status(page)).toContainText('Vos 24 mots sont changés.')
      expect((await act(page, 'leaving')).out).toEqual(['TV du salon'])
      await go(page, address + screens.devices)
      await nobodyIsAskedAbout(page)
    }, { hasGuests: true })
  })

  test('one that was kept as the guest of a device is asked about once another tab takes out whoever let it in', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      recovery.version = 3
      await toDevices(page, address)
      await box(page, 'TV du salon').click()
      for (const name of ['Tablette de passage', 'Navigateur inconnu']) await keep(page, name)
      const shown = await showNext(page)
      await button(page, 'Je les ai notés').click()
      await act(page, 'noteTabletOut')
      await act(page, 'openWhole')
      await replace(page, shown)
      await expect(status(page)).toContainText('Les appareils du coffre ont changé entre-temps')
      await expect(box(page, 'Navigateur inconnu')).not.toBeChecked()
      await go(page, address + screens.devices)
      await expect(page.getByRole('region', { name: /^Ces appareils sont entrés dans le coffre par « Tablette de passage »/ })).toContainText('Navigateur inconnu')
    }, { hasGuests: true })
  })

  test('what was said of a device holds though the page ends before the words are changed', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      recovery.version = 3
      await toDevices(page, address)
      await box(page, 'TV du salon').click()
      await keep(page, 'Tablette de passage')
      const shown = await showNext(page)
      await button(page, 'Je les ai notés').click()
      recovery.trouble = 'silent'
      await replace(page, shown)
      await expect.poll(() => recovery.kept.length).toBe(1)
      await go(page, address + screens.devices)
      await act(page, 'openKept')
      await act(page, 'openWhole')
      expect((await act(page, 'leaving')).out).toEqual(['TV du salon', 'Navigateur inconnu'])
      await nobodyIsAskedAbout(page)
    }, { hasGuests: true })
  })

  test('a note of before, that does not tell what a yes was about, has the user asked again', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      recovery.version = 3
      await toDevices(page, address)
      await box(page, 'TV du salon').click()
      await keep(page, 'Tablette de passage')
      const shown = await showNext(page)
      await button(page, 'Je les ai notés').click()
      recovery.trouble = 'silent'
      await replace(page, shown)
      await expect.poll(() => recovery.kept.length).toBe(1)
      await act(page, 'forgetWhy')
      await go(page, address + screens.devices)
      await act(page, 'openKept')
      await act(page, 'openWhole')
      expect((await act(page, 'leaving')).out).toEqual(['TV du salon', 'Navigateur inconnu'])
      await expect(page.getByRole('region', { name: /^Ces appareils sont entrés dans le coffre par « TV du salon »/ })).toContainText('Tablette de passage')
    }, { hasGuests: true })
  })

  test('a note that cannot be read stops nothing, and one that can be in part tells who is to leave', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      await act(page, 'spoilNote', null)
      await act(page, 'openKept')
      await toDevices(page, address)
      await box(page, 'Ancienne box').click()
      const shown = await showNext(page)
      await button(page, 'Je les ai notés').click()
      recovery.trouble = 'another'
      await replace(page, shown)
      await expect(status(page)).toContainText('Le retrait de « Ancienne box » est noté.')
      await act(page, 'spoilNote', 'tv')
      await go(page, address + screens.vault)
      await act(page, 'openKept')
      expect((await act(page, 'leaving')).pending).toEqual(['TV du salon'])
    })
  })

  test('the devices are there to be looked at again as they were answered for, until the storage is asked for anything', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      await toDevices(page, address)
      await box(page, 'Ancienne box').click()
      const shown = await showNext(page)
      await button(page, 'Revoir les appareils').click()
      await expect(page.getByRole('heading', { name: 'Les appareils de ce coffre' })).toBeFocused()
      await expect(box(page, 'Ancienne box')).not.toBeChecked()
      expect(await showNext(page), 'the same words').toEqual(shown)
      await button(page, 'Je les ai notés').click()
      await expect(main(page)).toContainText('Perdent leur place avec les anciens mots : Ancienne box.')
      await expectAccessible(page, 'who leaves')
      await expectToFit(page, 'who leaves')
      await expect(page).toHaveScreenshot('of-vault-newCode-leaving-dark.png', { fullPage: true, mask: [page.locator('form:visible label')] })
      await button(page, 'Revoir les appareils').click()
      await box(page, 'Ancienne box').click()
      await button(page, 'Continuer').click()
      await expect(page.locator('#asked-0'), 'the words are on paper').toBeFocused()
      await expect(main(page)).not.toContainText('Perdent leur place')
      await replace(page, shown)
      await expect(status(page)).toContainText('Vos 24 mots sont changés.')
      expect(recovery.kept.map((kept) => kept.length)).toEqual([3])
      expect((await act(page, 'leaving')).out).toEqual([])
    })
  })

  test('a page that ends once the storage was asked to refuse a device has it out by the next opening, which another tab does not hasten', async ({ page, context }) => {
    await withVault(page, async ({ address, recovery }) => {
      await toDevices(page, address)
      await box(page, 'Ancienne box').click()
      const shown = await showNext(page)
      await button(page, 'Je les ai notés').click()
      recovery.trouble = 'silent'
      await replace(page, shown)
      await expect.poll(() => recovery.kept.length).toBe(1)
      const tab = await context.newPage()
      await recovery.answer(tab)
      await openPage(tab, address + screens.vault)
      await act(tab, 'openKept')
      expect((await act(tab, 'leaving')).pending, 'the page that does it is there').toEqual([])
      await tab.close()

      await go(page, address + screens.vault)
      expect((await act(page, 'leaving')).pending).toEqual([])
      await act(page, 'openKept')
      expect((await act(page, 'leaving')).pending).toEqual(['Ancienne box'])
      await act(page, 'openWhole')
      expect(await act(page, 'leaving')).toMatchObject({ pending: [], out: ['Ancienne box'] })
      expect(await act(page, 'inForce', inForce.join(' '))).toMatchObject({ version: 2, epoch: 2, devices: 2 })
    })
  })

  test('a storage that refused nobody has nobody taken out later', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      await toDevices(page, address)
      await box(page, 'Ancienne box').click()
      const shown = await showNext(page)
      await button(page, 'Je les ai notés').click()
      recovery.version = 7
      await replace(page, shown)
      await expect(status(page)).toContainText('les mots que vous venez de noter ne valent rien')
      await go(page, address + screens.vault)
      await act(page, 'openKept')
      expect(await act(page, 'leaving')).toMatchObject({ pending: [], out: [] })
    })
  })

  test.describe('when something else answers in the place of the storage', () => {
    const noted = 'Vos 24 mots n’ont pas changé. Le retrait de « Ancienne box » est noté. Il se fera après que vous aurez quitté cet écran, dès que le stockage répondra, QorveL ouverte.'
    /** Up to the words that are not changed, with `names` that were to lose their place. */
    const refused = async (page: Page, { address, recovery }: Site, names = ['Ancienne box'], trouble: Recovery['trouble'] = 'another'): Promise<string[]> => {
      await toDevices(page, address)
      for (const name of names) await box(page, name).click()
      const shown = await showNext(page)
      await button(page, 'Je les ai notés').click()
      recovery.trouble = trouble
      await replace(page, shown)
      return shown
    }
    const leave = (page: Page) => page.locator('header a.round').first().click()

    test('the removal is noted, and goes with the next exchange once the user leaves', async ({ page }) => {
      await withVault(page, async (site) => {
        await refused(page, site)
        await expect(status(page)).toHaveText(noted)
        await expect(main(page)).toContainText('Perdent leur place, même si vous vous arrêtez ici : Ancienne box.')
        expect((await act(page, 'leaving')).pending, 'the page goes on with it').toEqual([])
        await leave(page)
        await expect.poll(async () => (await act(page, 'leaving')).out).toEqual(['Ancienne box'])
        expect(await act(page, 'inForce', inForce.join(' '))).toMatchObject({ version: 2, epoch: 2, devices: 2 })
      })
    })

    test('the removal goes with the next exchange though the page ends', async ({ page }) => {
      await withVault(page, async (site) => {
        await refused(page, site, ['TV du salon', 'Ancienne box'])
        await expect(status(page)).toHaveText('Vos 24 mots n’ont pas changé. Les retraits de TV du salon, Ancienne box sont notés. Ils se feront après que vous aurez quitté cet écran, dès que le stockage répondra, QorveL ouverte.')
        await go(page, site.address + screens.vault)
        await act(page, 'openKept')
        expect((await act(page, 'leaving')).pending).toEqual(['TV du salon', 'Ancienne box'])
      })
    })

    /** What was asked with the token of this browser. */
    const askedByDevice = ({ asked }: Site) => asked.filter((request) => /\/api\/v1\/vaults\//.test(request.url()) && !/\/(recovery|kept-devices)$/.test(new URL(request.url()).pathname))

    test('leaving the screen asks at once, once, and what still refuses is then left alone', async ({ page }) => {
      await withVault(page, async (site) => {
        await refused(page, site)
        await expect(status(page)).toHaveText(noted)
        await act(page, 'openKept')
        expect(askedByDevice(site), 'it is left alone as long as the screen is there').toHaveLength(0)
        await leave(page)
        await expect.poll(() => askedByDevice(site).length).toBe(1)
        await expect.poll(async () => (await act(page, 'leaving')).pending).toEqual(['Ancienne box'])
        await page.waitForTimeout(3_000)
        expect(askedByDevice(site)).toHaveLength(1)
      })
    })

    test('the next opening of the site asks at once for a removal that was noted, and the ones after leave alone what refuses still', async ({ page }) => {
      await withVault(page, async (site) => {
        await refused(page, site)
        await expect(status(page)).toHaveText(noted)
        for (let times = 0; times < 4; times++) {
          await go(page, site.address + screens.vault)
          await act(page, 'openKept')
          expect((await act(page, 'leaving')).pending).toEqual(['Ancienne box'])
          expect(askedByDevice(site), `visit ${times + 1}`).toHaveLength(1)
        }
      })
    })

    test('the next try asks the storage at once', async ({ page }) => {
      await withVault(page, async (site) => {
        const shown = await refused(page, site)
        await expect(status(page)).toHaveText(noted)
        site.recovery.trouble = null
        await replace(page, shown)
        await expect(status(page)).toContainText('Vos 24 mots sont changés.')
        expect(site.recovery.kept).toHaveLength(1)
        expect(await act(page, 'leaving')).toMatchObject({ pending: [], out: ['Ancienne box'] })
      })
    })

    test('one that is kept after all is noted no more, and the next choice takes the place of the former one', async ({ page }) => {
      await withVault(page, async (site) => {
        const shown = await refused(page, site)
        await button(page, 'Revoir les appareils').click()
        await expect(box(page, 'Ancienne box')).not.toBeChecked()
        await box(page, 'Ancienne box').click()
        await expect(box(page, 'Ancienne box')).toBeChecked()
        await box(page, 'TV du salon').click()
        await button(page, 'Continuer').click()
        await expect(main(page)).toContainText('Perdent leur place avec les anciens mots : TV du salon.')
        await expect(main(page)).not.toContainText('même si vous vous arrêtez ici')
        await replace(page, shown)
        await expect(status(page)).toHaveText(noted.replace('Ancienne box', 'TV du salon'))
        await go(page, site.address + screens.vault)
        await act(page, 'openKept')
        expect((await act(page, 'leaving')).pending).toEqual(['TV du salon'])
      })
    })

    test('what was said of a guest before another tab took out whoever let it in goes with the note that is replaced', async ({ page }) => {
      await withVault(page, async (site) => {
        site.recovery.version = 3
        await toDevices(page, site.address)
        for (const name of ['TV du salon', 'Ancienne box']) await box(page, name).click()
        for (const name of ['Tablette de passage', 'Navigateur inconnu']) await keep(page, name)
        const shown = await showNext(page)
        await button(page, 'Je les ai notés').click()
        site.recovery.trouble = 'another'
        await replace(page, shown)
        await expect.poll(() => act(page, 'noted')).toBe(2)
        await act(page, 'noteTabletOut')
        await act(page, 'openWhole')
        site.recovery.trouble = null
        await replace(page, shown)
        await expect(status(page)).toContainText('Les appareils du coffre ont changé entre-temps')
        await expect(box(page, 'Navigateur inconnu')).not.toBeChecked()
        await box(page, 'Ancienne box').click()
        await expect.poll(() => act(page, 'noted')).toBe(1)
        await go(page, site.address + screens.devices)
        await act(page, 'openKept')
        await act(page, 'openWhole')
        await expect.poll(async () => (await act(page, 'leaving')).out).toContain('TV du salon')
        await expect(page.getByRole('region', { name: /^Ces appareils sont entrés dans le coffre par/ })).toContainText('Navigateur inconnu')
      }, { hasGuests: true })
    })

    test('nobody is taken out once the user keeps them all and leaves', async ({ page }) => {
      await withVault(page, async (site) => {
        await refused(page, site)
        await expect(status(page)).toHaveText(noted)
        await button(page, 'Revoir les appareils').click()
        await box(page, 'Ancienne box').click()
        await expect(box(page, 'Ancienne box')).toBeChecked()
        await expect.poll(() => act(page, 'noted')).toBe(0)
        await go(page, site.address + screens.vault)
        await act(page, 'openKept')
        expect(await act(page, 'leaving')).toMatchObject({ pending: [], out: [] })
      })
    })

    const failed = 'L’opération n’a pas abouti. Réessayez.'
    /** The next try asks for the television as well, which the user was told nothing of. */
    const tryWithTv = async (page: Page, shown: string[]) => {
      await button(page, 'Revoir les appareils').click()
      await box(page, 'TV du salon').click()
      await button(page, 'Continuer').click()
      await replace(page, shown)
    }

    test('what was said to be noted holds though the words were changed elsewhere since, and nobody else is taken out', async ({ page }) => {
      await withVault(page, async (site) => {
        const shown = await refused(page, site)
        await expect(status(page)).toHaveText(noted)
        site.recovery.trouble = null
        site.recovery.known = 'of others'
        await tryWithTv(page, shown)
        await expect(status(page)).toContainText('les mots que vous venez de noter ne valent rien')
        await leave(page)
        await expect.poll(async () => (await act(page, 'leaving')).out).toEqual(['Ancienne box'])
        expect(await act(page, 'noted')).toBe(0)
      })
    })

    test('what was said to be noted holds though the storage refuses the next try, and nobody else is taken out', async ({ page }) => {
      await withVault(page, async (site) => {
        const shown = await refused(page, site)
        await expect(status(page)).toHaveText(noted)
        site.recovery.trouble = 'refusing'
        await tryWithTv(page, shown)
        await expect(status(page)).toContainText(failed)
        await expect(main(page)).toContainText('Perdent leur place, même si vous vous arrêtez ici : Ancienne box.')
        await expect(main(page)).toContainText('Perdent leur place avec les anciens mots : TV du salon.')
        expect(await act(page, 'noted')).toBe(1)
        await leave(page)
        await expect.poll(async () => (await act(page, 'leaving')).out).toEqual(['Ancienne box'])
        expect(await act(page, 'noted')).toBe(0)
      })
    })

    test('what the storage itself refuses at once has nobody taken out', async ({ page }) => {
      await withVault(page, async (site) => {
        await refused(page, site, ['Ancienne box'], 'refusing')
        await expect(status(page)).toContainText(failed)
        expect(await act(page, 'noted')).toBe(0)
        await go(page, site.address + screens.vault)
        await act(page, 'openKept')
        expect(await act(page, 'leaving')).toMatchObject({ pending: [], out: [] })
      })
    })

    test('one that is kept after all keeps its place though the disk failed to take it, by the next try or by leaving', async ({ page }) => {
      for (const isTriedAgain of [true, false]) {
        await withVault(page, async (site) => {
          const shown = await refused(page, site)
          await expect(status(page)).toHaveText(noted)
          await button(page, 'Revoir les appareils').click()
          await act(page, 'failNoted')
          const warned = page.waitForEvent('console', (message) => message.text().includes('What was said of the devices was not kept'))
          await box(page, 'Ancienne box').click()
          await warned
          expect(await act(page, 'noted')).toBe(1)
          if (isTriedAgain) {
            await button(page, 'Continuer').click()
            await replace(page, shown)
            await expect(status(page)).toHaveText('Le stockage ne répond pas. Vérifiez le réseau, puis réessayez.')
            expect(await act(page, 'noted')).toBe(0)
          }
          await leave(page)
          await expect.poll(() => act(page, 'noted')).toBe(0)
          expect(await act(page, 'leaving')).toMatchObject({ pending: [], out: [] })
        })
      }
    })

    test('with nobody to take out, the words alone are said to be as they were', async ({ page }) => {
      await withVault(page, async (site) => {
        await refused(page, site, [])
        await expect(status(page)).toHaveText('Le stockage ne répond pas. Vérifiez le réseau, puis réessayez.')
      })
    })
  })

  test('devices whose list cannot be checked are not said to be a storage that is away, and no words are shown', async ({ page }) => {
    await withVault(page, async ({ address }) => {
      await go(page, address + screens.newCode)
      await act(page, 'spoilThere')
      await type(page, inForce)
      await button(page, 'Continuer').click()
      await expect(status(page)).toHaveText('Ce navigateur ne peut pas vérifier la liste des appareils du coffre. Rien n’a été changé ici. Rechargez la page, puis réessayez. Si le problème persiste, essayez depuis un autre navigateur relié au coffre.')
      await expect(page.locator('.paper')).toHaveCount(0)
    })
  })

  test('both messages fit a narrow phone, in French and in German', async ({ page }) => {
    await page.setViewportSize({ width: 360, height: 740 })
    await withVault(page, async ({ address, recovery }) => {
      const next = () => page.locator('main button.primary:visible').click()
      for (const language of ['fr', 'de'] as const) {
        await choose(page, 'language', language)
        recovery.trouble = null
        await go(page, address + screens.newCode)
        await type(page, inForce)
        await next()
        await box(page, 'Ancienne box').click()
        await next()
        await expect(page.locator('.paper li')).toHaveCount(24)
        const shown = await page.locator('.paper li').allTextContents()
        await next()
        await typeAsked(page, shown)
        recovery.trouble = 'another'
        await next()
        await expect(status(page)).toContainText('Ancienne box')
        await expectAccessible(page, `noted, ${language}`)
        await expectToFit(page, `noted, ${language}`)
        await expect(page).toHaveScreenshot(`of-vault-newCode-noted-${language}-360.png`, { fullPage: true, mask: [page.locator('form:visible .field')] })
        await go(page, address + screens.newCode)
        await act(page, 'spoilThere')
        await type(page, inForce)
        await next()
        await expect(all(page)).toBeFocused()
        await expect(page.locator('form:visible button.primary'), 'what sends them is under no edge').toBeInViewport({ ratio: 1 })
        await expect(status(page)).toContainText(language === 'fr' ? 'Rien n’a été changé ici.' : 'Hier wurde nichts geändert.')
        // As it opens: another width would have it elsewhere.
        await expect(page).toHaveScreenshot(`of-vault-newCode-unchecked-${language}-360.png`, { fullPage: true, mask: [page.locator('.given')] })
        await expectAccessible(page, `unchecked, ${language}`)
        await expectToFit(page, `unchecked, ${language}`)
      }
    })
  })

  test('they take the place of the former ones in one request, and the vault stays the same', async ({ page }) => {
    await withVault(page, async ({ address, recovery, asked }) => {
      const spoken: string[] = []
      page.on('console', (message) => void spoken.push(message.text()))
      const shown = await show(page, address)
      expect(new Set([...shown, ...inForce]).size, 'others').toBeGreaterThan(30)
      await expectNoneTranslated(page, shown)
      const before = await act(page, 'inForce', inForce.join(' '))
      await button(page, 'Je les ai notés').click()
      expect(await askedOf(page)).toHaveLength(3)
      await expect(page.locator('#asked-0')).toBeFocused()
      expect(recovery.changes, 'nothing yet').toEqual([])

      await page.locator('#asked-0').fill('fictif')
      await button(page, 'Remplacer les mots').click()
      await expect(status(page)).toContainText('Un mot au moins est faux.')
      await expect(page.locator('#asked-0')).toHaveValue('')
      expect(recovery.changes, 'nor for a wrong word').toEqual([])

      await button(page, 'Revoir les mots').click()
      expect(await page.locator('.paper li').allTextContents()).toEqual(shown)
      await button(page, 'Je les ai notés').click()
      await typeAsked(page, shown.map((word) => ` ${word.toUpperCase()} `))
      await button(page, 'Remplacer les mots').click()
      await expect(status(page)).toContainText('Vos 24 mots sont changés.')
      await expect(status(page)).toBeFocused()
      await expect(main(page)).toContainText('Les sauvegardes faites avant s’ouvrent encore avec les anciens mots')

      expect(recovery.changes).toEqual([{ ifMatch: '"1"', keyring: expect.any(String), isTaken: true }])
      expect(await act(page, 'inForce', shown.join(' '))).toEqual({ ...before, version: 2, epoch: 2, isTheirs: true })
      expect(await act(page, 'inForce', inForce.join(' '))).toMatchObject({ isTheirs: false })
      expect(asked.filter((request) => request.url().includes('/api/')).map((request) => `${request.method()} ${new URL(request.url()).pathname}`)).toEqual(['GET /api/v1/recovery', `PUT /api/v1/vaults/${vault}/kept-devices`, `PUT /api/v1/vaults/${vault}/recovery`])

      const places = [...(await act(page, 'onDisk')), ...spoken, page.url(), ...asked.map((request) => `${request.url()} ${JSON.stringify(request.headers())} ${request.postData() ?? ''}`), await page.content()]
      for (const phrase of [shown, inForce]) expect(places.filter((place) => place.includes(phrase.slice(0, 2).join(' ')) || phrase.filter((word) => new RegExp(`\\b${word}\\b`).test(place)).length > 12)).toEqual([])
    })
  })

  test('nobody changes them without those in force', async ({ page }) => {
    await withVault(page, async ({ address, recovery, asked }) => {
      await go(page, address + screens.newCode)
      const before = asked.length
      for (const [typed, told] of [[others, 'Ces 24 mots ne sont pas ceux du coffre de cet appareil.'], [[...inForce.slice(1), inForce[0]!], 'Ces 24 mots ne vont pas ensemble']] as const) {
        await type(page, [...typed])
        await button(page, 'Continuer').click()
        await expect(status(page)).toContainText(told)
        await expect(all(page)).toBeFocused()
        await expect(list(page)).toHaveCount(0)
      }
      await expectToldOnce(page, status(page), /^Ces 24 mots ne vont pas ensemble/, () => button(page, 'Continuer').click())
      expect(asked.length, 'nobody is asked').toBe(before)

      recovery.known = 'of others'
      await type(page, inForce)
      await button(page, 'Continuer').click()
      await expect(status(page)).toContainText('Les 24 mots de ce coffre ont changé.')
      recovery.trouble = 'away'
      await button(page, 'Continuer').click()
      await expect(status(page)).toContainText('Le stockage ne répond pas.')
      await expect(list(page), 'nothing is shown for nothing').toHaveCount(0)
    })
  })

  test('a vault that changed meanwhile keeps its words, and says so', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      const shown = await show(page, address)
      recovery.version = 7
      await button(page, 'Je les ai notés').click()
      await typeAsked(page, shown)
      await button(page, 'Remplacer les mots').click()
      await expect(status(page)).toContainText('les mots que vous venez de noter ne valent rien')
      await expectWords(page, [])
      expect(await act(page, 'inForce', inForce.join(' '))).toMatchObject({ version: 1, isTheirs: true })
    })
  })

  for (const trouble of ['lost', 'unknown'] as const) {
    test(`an answer that does not come leaves both papers good to keep, and the next try ends it: ${trouble}`, async ({ page }) => {
      await withVault(page, async ({ address, recovery }) => {
        const shown = await show(page, address)
        await button(page, 'Je les ai notés').click()
        await typeAsked(page, shown)
        recovery.trouble = trouble
        await button(page, 'Remplacer les mots').click()
        await expect(status(page)).toContainText('Gardez les deux papiers')
        expect(await act(page, 'inForce', inForce.join(' ')), 'nothing here before the storage').toMatchObject({ version: 1, isTheirs: true })
        await page.locator('#asked-0').fill('fictif')
        await button(page, 'Remplacer les mots').click()
        await expect(status(page), 'they may be in force').toContainText('Les nouveaux mots sont peut-être déjà en vigueur')
        await expect(status(page)).not.toContainText('Rien n’a changé')
        recovery.trouble = null
        await typeAsked(page, shown)
        await button(page, 'Remplacer les mots').click()
        await expect(status(page)).toContainText('Vos 24 mots sont changés.')
        expect(new Set(recovery.changes.map(({ keyring }) => keyring)).size, 'the same change each time').toBe(1)
        expect(recovery.changes.filter(({ isTaken }) => isTaken)).toHaveLength(1)
        expect(await act(page, 'inForce', shown.join(' '))).toMatchObject({ version: 2, isTheirs: true })
      })
    })
  }

  test('whoever leaves the screen or the page leaves no word behind', async ({ page }) => {
    await withVault(page, async ({ address, recovery }) => {
      await show(page, address)
      await page.evaluate(() => dispatchEvent(new PageTransitionEvent('pagehide', { persisted: true })))
      await expect(page.locator('.paper')).toHaveCount(0)
      await expectWords(page, [])
      await type(page, inForce)
      await page.getByRole('link', { name: 'Revenir' }).or(page.locator('header a.round')).first().click()
      await expect(page.getByRole('heading', { level: 1, name: 'Coffre' })).toBeVisible()
      await page.goBack()
      await expectWords(page, [])
      expect(recovery.changes).toEqual([])
    })
  })
})

test('the screens of the vault are accessible, fit and are reached by the keyboard, in every language and colour', async ({ page }) => {
  test.setTimeout(300_000)
  await withVault(page, async ({ address }) => {
    for (const language of languages) {
      for (const theme of language === 'fr' ? (['dark', 'light'] as const) : (['dark'] as const)) {
        const where = `${language}, ${theme}`
        await choose(page, 'language', language)
        await choose(page, 'theme', theme)
        for (const screen of ['vault', 'importBackup', 'newCode'] as const) {
          await go(page, address + screens[screen])
          await page.getByRole('heading', { level: 1 }).focus()
          await expectAccessible(page, `${screen}, ${where}`)
          await expectToFit(page, `${screen}, ${where}`)
          if (language === 'fr') await expect(page).toHaveScreenshot(`of-vault-${screen}-${theme}.png`, { fullPage: true })
        }
        await type(page, inForce)
        await page.locator('form:visible button.primary').click()
        await expect(list(page)).toHaveCount(3)
        await expectAccessible(page, `choosing, ${where}`)
        await expectToFit(page, `choosing, ${where}`)
        if (language === 'fr') await expect(page).toHaveScreenshot(`of-vault-newCode-devices-${theme}.png`, { fullPage: true })
        await main(page).locator('button.primary:visible').click()
        await expect(page.locator('.paper li')).toHaveCount(24)
        await expectAccessible(page, `writing, ${where}`)
        await expectToFit(page, `writing, ${where}`)
        await main(page).locator('button.primary:visible').click()
        await expect(page.locator('#asked-0')).toBeFocused()
        await expectAccessible(page, `checking, ${where}`)
        await expectToFit(page, `checking, ${where}`)
      }
    }
    await choose(page, 'language', 'fr')
    await go(page, address + screens.vault)
    await expectReached(page, 'vault')
  })
})
