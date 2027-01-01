import { readFileSync } from 'node:fs'
import type { RequestListener } from 'node:http'
import { expect, type Page } from '@playwright/test'
import { base64url } from '../src/crypto/bytes.ts'
import { readRecoveryWords } from '../src/crypto/recovery-code.ts'
import { RecoveryKeys } from '../src/crypto/recovery-keys.ts'
import { withBuiltPage } from '../tests/built-page.ts'
import { screens, test } from '../tests/checks.ts'
import { actOn, openPage } from '../tests/page-actions.ts'
import type { Actions } from '../tests/vault/page.tsx'
import { apiOfRig, peer, serverAddress } from './rig.ts'

// The site and a device of the app in one vault, over the real server: what one does to the list is on the other.

test.use({ locale: 'fr-BE', expectedProblem: /^Failed to load resource/ })

const act = actOn<Actions>()
const main = (page: Page) => page.getByRole('main')
const section = (page: Page, group: string) => page.locator('.channels section', { has: page.getByRole('heading', { name: group, exact: true }) })
const namesOf = (page: Page, group: string) => section(page, group).locator('li b')
const undo = (page: Page) => page.locator('.told').getByRole('button', { name: 'Annuler' }).click()
const bar = (page: Page) => page.getByRole('group', { name: 'Déplacer dans la liste' }).getByRole('button')
const pick = async (page: Page, group: string, name: string | null, entry: string, at = 0) => {
  await section(page, group).getByRole('button', { name: `Actions sur ${name ?? group}`, exact: true }).nth(at).click()
  if (name && entry === `Masquer ${name}`) await page.getByRole('dialog').getByRole('button', { name: 'Masquer…' }).click()
  await page.getByRole('dialog').getByRole('button', { name: entry }).click()
}
const type = async (page: Page, name: string) => {
  await page.getByRole('textbox').fill(name)
  await page.keyboard.press('Enter')
}

const [one, two, three, four] = ['Fictive One', 'Fictive Two', 'Fictive Three', 'Fictive Four']

type Group = { id: string; name: string | null; channels: string[] }
type Told = { groups: Record<string, Group[]>; channels: Record<string, { name: string }>; playlists: object[] }
type Household = { page: Page; address: string; profile: string; house: string; cabin: string; words: string; setAway(isAway: boolean): void; device: string }

const join = async (page: Page, address: string, words: string) => {
  await openPage(page, address + screens.words)
  await page.getByLabel('Les 24 mots, dans l’ordre').fill(words)
  await main(page).getByRole('button', { name: 'Continuer' }).click()
  await main(page).getByRole('button', { name: 'Rejoindre le coffre' }).click()
  await expect(main(page).getByRole('status')).toHaveText('Ce navigateur est relié à votre coffre.', { timeout: 20_000 })
}

/** A device of the app that read two sources, and the site, that joined its vault by the words and shows the list. */
async function together(page: Page, use: (household: Household) => Promise<void>): Promise<void> {
  const { words, device } = await peer<{ words: string; device: string }>('POST', '/vault')
  const { profile, sources } = await peer<{ profile: string; sources: [string, string] }>('POST', '/sources')
  await peer('POST', '/sync/start')
  await peer('POST', '/sync/settle')
  const read = readRecoveryWords(words)
  if (read.kind !== 'valid') throw new Error('the rig gives 24 words')
  const keys = new RecoveryKeys(read.entropy)
  const tokenAt = (origin: string) => `Bearer ${keys.storeToken(origin).read(base64url)}`
  let isAway = false
  const api: RequestListener = (request, response) => {
    if (isAway) return void response.destroy()
    // The vault was made at the address of the server alone: the token of the words is another one here.
    if (request.headers.authorization === tokenAt(`http://${request.headers.host}`)) request.headers.authorization = tokenAt(serverAddress())
    return apiOfRig(request, response)
  }
  try {
    await withBuiltPage(
      page,
      'tests/vault',
      async (address) => {
        await join(page, address, words)
        await page.evaluate((hash) => void (location.hash = hash), screens.list.replace(/^.*#/, '#'))
        await expect(namesOf(page, 'France').first()).toBeVisible()
        await use({ page, address, profile, house: sources[0], cabin: sources[1], words, device, setAway: (is) => void (isAway = is) })
      },
      api,
    )
  } finally {
    await peer('POST', '/sync/stop')
  }
}

const ofDevice = (profile: string) => peer<Told>('GET', `/list?profile=${profile}`)
const elementsThere = async (record: string) => (await peer<{ elements: string[] }>('GET', `/elements?record=${encodeURIComponent(record)}`)).elements
const fieldsThere = (record: string) => peer('GET', `/read?record=${encodeURIComponent(record)}`)

/** Has both read all that the other wrote, then checks that they hold and show the same, whose list is given. */
async function level({ page, profile }: Household, records: string[] = []): Promise<Told> {
  expect(await act(page, 'exchange')).toBeNull()
  await peer('POST', '/sync/start')
  await peer('POST', '/sync/settle')
  expect(await act(page, 'exchange')).toBeNull()
  const there = await ofDevice(profile)
  expect(await act(page, 'shown', profile)).toEqual(there)
  for (const record of [`hidden/${profile}`, `favorites/${profile}`, ...records]) {
    expect(await act(page, 'elements', record), record).toEqual(await elementsThere(record))
    expect(await act(page, 'fieldsOf', record), record).toEqual(await fieldsThere(record))
  }
  return there
}
const given: Record<string, string> = { 'country/FR': 'France', 'country/BE': 'Belgique', favorites: 'Favoris' }
const nameOf = ({ id, name }: Group) => name ?? given[id]
const namesIn = ({ groups, channels }: Told, name: string) => groups['country']!.find((group) => nameOf(group) === name)?.channels.map((channel) => channels[channel]!.name)
const groupNames = ({ groups }: Told) => groups['country']!.map(nameOf)
const recordOf = async (page: Page, name: string) => (await act(page, 'groups')).find((group) => group.name === name)!.record

test('what the site hides, adds and arranges is on the device the same, and what is taken back is gone there too', async ({ page }) => {
  test.setTimeout(180_000)
  await together(page, async (household) => {
    const { profile, house, cabin } = household
    const first = await level(household)
    // Each source has a line of its own for the one that both have.
    expect(namesIn(first, 'France')).toEqual([one, two, three, two, four])

    await pick(page, 'France', one, `Masquer ${one}`)
    await expect(namesOf(page, 'France')).not.toContainText([one])
    const hidden = await level(household)
    expect(namesIn(hidden, 'France')).not.toContain(one)
    await undo(page)
    await expect(namesOf(page, 'France')).toContainText([one])
    expect(await level(household), 'taken back').toEqual(first)
    await pick(page, 'France', one, `Masquer ${one}`)

    await pick(page, 'France', two, 'Ajouter aux favoris')
    await pick(page, 'France', three, 'Ajouter aux favoris')
    const favourites = await level(household)
    expect(namesIn(favourites, 'France')).not.toContain(one)
    await undo(page)
    const fewer = await level(household)
    expect(fewer.groups['country']![0]!.channels).toHaveLength(1)
    await pick(page, 'France', three, 'Ajouter aux favoris')
    expect(await level(household)).toEqual(favourites)

    await pick(page, 'France', two, 'Nouveau groupe avec cette chaîne')
    await type(page, 'Soir')
    await expect(namesOf(page, 'Soir')).toHaveText([two])
    await pick(page, 'France', four, 'Ajouter à « Soir »')
    await pick(page, 'Soir', null, 'Nouveau groupe')
    await type(page, 'Matin')
    await expect(section(page, 'Matin')).toBeVisible()
    const [evening, morning] = [await recordOf(page, 'Soir'), await recordOf(page, 'Matin')]
    const made = await level(household, [evening, morning, `layout/${profile}`])
    expect(namesIn(made, 'Soir')).toEqual([two, four])
    expect(await elementsThere(evening)).toEqual([`channel/${house}/two`, `channel/${cabin}/four`].toSorted())

    await pick(page, 'Matin', null, 'Déplacer dans la liste')
    await bar(page).nth(0).click()
    await bar(page).nth(2).click()
    await expect(page.locator('.told')).toContainText('Nouvel ordre enregistré')
    const moved = await level(household, [evening, morning, `layout/${profile}`])
    expect(groupNames(moved).slice(1, 3)).toEqual(['Matin', 'Soir'])
    await undo(page)
    expect(await level(household, [evening, morning]), 'taken back').toEqual(made)

    await pick(page, 'Soir', two, 'Retirer du groupe')
    expect(namesIn(await level(household, [evening]), 'Soir')).toEqual([four])
    await undo(page)
    expect(await level(household, [evening]), 'each source has the place that it had').toEqual(made)
    await pick(page, 'Soir', null, 'Supprimer')
    expect(groupNames(await level(household, [evening]))).not.toContain('Soir')
    await undo(page)
    expect(await level(household, [evening])).toEqual(made)
  })
})

test('the site shows again the line that the device shows again, and keeps what the device took away on one source alone', async ({ page }) => {
  test.setTimeout(180_000)
  await together(page, async (household) => {
    const { profile, house, cabin } = household
    const first = await level(household)
    await pick(page, 'France', one, `Masquer ${one}`)
    await level(household)
    await peer('POST', '/gesture', { does: 'show', profile, channels: [`channel/${house}/one-hd`, `channel/${house}/one-fhd`] })
    expect(await level(household)).toEqual(first)
    await expect(namesOf(page, 'France')).toContainText([one])

    await pick(page, 'France', two, 'Nouveau groupe avec cette chaîne')
    await type(page, 'Soir')
    await pick(page, 'France', two, 'Ajouter à « Soir »', 1)
    await expect(namesOf(page, 'Soir')).toHaveText([two, two])
    const evening = await recordOf(page, 'Soir')
    await level(household, [evening])
    expect(await elementsThere(evening)).toHaveLength(2)
    await peer('POST', '/gesture', { does: 'removeMembers', profile, group: evening.split('/').at(-1), channels: [`channel/${house}/two`] })
    await level(household, [evening])
    expect(await elementsThere(evening)).toEqual([`channel/${cabin}/two-too`])
  })
})

test('what both did to one thing without hearing of each other ends the same on both', async ({ page }) => {
  test.setTimeout(180_000)
  await together(page, async (household) => {
    const { profile, house, setAway } = household
    await level(household)
    await pick(page, 'France', two, 'Ajouter aux favoris')
    await pick(page, 'France', two, 'Nouveau groupe avec cette chaîne')
    await type(page, 'Soir')
    await expect(namesOf(page, 'Soir')).toHaveText([two])
    const evening = await recordOf(page, 'Soir')
    const group = evening.split('/').at(-1)
    await level(household, [evening])

    const apart = async () => {
      setAway(true)
      await peer('POST', '/sync/stop')
    }
    const again = () => {
      setAway(false)
      return level(household, [evening])
    }

    // The last one to write a name has it, whichever that is.
    await apart()
    await peer('POST', '/gesture', { does: 'renameGroup', profile, group, name: 'Nuit' })
    await pick(page, 'Soir', null, 'Renommer')
    await type(page, 'Matin')
    await expect(section(page, 'Matin')).toBeVisible()
    expect(groupNames(await again())).toContain('Matin')
    await apart()
    await pick(page, 'Matin', null, 'Renommer')
    await type(page, 'Midi')
    await expect(section(page, 'Midi')).toBeVisible()
    await peer('POST', '/gesture', { does: 'renameGroup', profile, group, name: 'Nuit' })
    expect(groupNames(await again())).toContain('Nuit')
    await expect(section(page, 'Nuit')).toBeVisible()

    // What one adds again outlives the removal of the other, which knew the former addition alone.
    await apart()
    await pick(page, 'Favoris', two, 'Retirer des favoris')
    const favourite = [`channel/${house}/two`]
    await peer('POST', '/gesture', { does: 'removeFavourites', profile, channels: favourite })
    await peer('POST', '/gesture', { does: 'addFavourites', profile, channels: favourite })
    await again()
    expect(await elementsThere(`favorites/${profile}`)).toEqual(favourite)

    // The same channel put in the same group, twice.
    await apart()
    await pick(page, 'France', three, 'Ajouter à « Nuit »')
    await expect(namesOf(page, 'Nuit')).toHaveText([two, three])
    await peer('POST', '/gesture', { does: 'addMembers', profile, group, channels: [`channel/${house}/bee`] })
    await peer('POST', '/gesture', { does: 'addMembers', profile, group, channels: [`channel/${house}/three`] })
    const joined = await again()
    expect(joined.groups['country']!.find(({ name }) => name === 'Nuit')!.channels).toHaveLength(3)

    // Hidden here, shown again there, then taken back here.
    await pick(page, 'France', one, `Masquer ${one}`)
    await level(household)
    await apart()
    await undo(page)
    await expect(namesOf(page, 'France')).toContainText([one])
    await peer('POST', '/gesture', { does: 'show', profile, channels: [`channel/${house}/one-hd`, `channel/${house}/one-fhd`] })
    expect(await again()).toEqual(joined)
  })
})

test('a device takes the snapshot of the site, of which what no device can keep is left out once its author is', async ({ page, browser }) => {
  test.setTimeout(180_000)
  await together(page, async (household) => {
    const { address, words, profile } = household
    const context = await browser.newContext({ locale: 'fr-BE' })
    try {
      const other = await context.newPage()
      await join(other, address, words)
      const good = { record: 'epg_source/g', field: 'name', value: 'Fictive' }
      await act(other, 'write', [good, { record: 'epg_source/g', field: 'guide_url', value: 'not an address' }])
      expect(await act(other, 'exchange')).toBeNull()
      expect(await act(page, 'exchange')).toBeNull()
      expect(await act(page, 'fieldsOf', 'epg_source/g')).toEqual({})
      const theirs = (await act(other, 'here')).device
      await other.close()

      await page.evaluate(({ hash }) => void (location.hash = hash), { hash: `${screens.device.replace(/^.*#/, '#')}${theirs}` })
      await main(page).getByRole('button', { name: /^Retirer du coffre/ }).click()
      await page.getByRole('dialog').getByRole('button', { name: 'Retirer du coffre' }).click()
      await expect.poll(async () => (await peer<Record<string, boolean>>('GET', '/devices'))[theirs], { timeout: 30_000 }).toBe(false)
      await level(household)
      const snapshot = await peer<{ taken: boolean; author: string; covered: Record<string, { max: number; gaps: number[][] }> }>('GET', '/snapshot')
      expect(snapshot).toMatchObject({ taken: true, author: (await act(page, 'here')).device })
      expect(snapshot.covered[theirs]?.max ?? 0, 'the entry that said it is not in it').toBe(0)
      expect((await ofDevice(profile)).groups['country']!.length).toBeGreaterThan(0)
    } finally {
      await context.close()
    }
  })
})

const goTo = (page: Page, screen: keyof typeof screens) => page.evaluate((hash) => void (location.hash = hash), screens[screen].replace(/^.*#/, '#'))
/** The file that the site gives, in hexadecimal. */
async function download(page: Page): Promise<string> {
  await goTo(page, 'vault')
  const [file] = await Promise.all([page.waitForEvent('download'), main(page).getByRole('button', { name: 'Télécharger une sauvegarde' }).click()])
  return readFileSync(await file.path()).toString('hex')
}
const restore = (file: string, words: string) => peer<{ outcome: string; vault?: string; devices?: number; sources?: string[] }>('POST', '/backup/restore', { file, words })
const text = (page: Page, record: string, value: string) => act(page, 'write', [{ record, field: 'name', value }])

test('a backup of the site brings the vault back on a device that has nothing, and each merges that of the other', async ({ page }) => {
  test.setTimeout(180_000)
  await together(page, async (household) => {
    const { words, profile, setAway } = household
    const group = (name: string) => `personal_group/${profile}/${name}`
    await level(household)
    setAway(true)
    await peer('POST', '/sync/stop')
    await text(page, group('site'), 'Du site')
    await text(page, group('both'), 'Du site, avant')
    await peer('POST', '/write', { record: group('app'), field: 'name', text: 'De la TV' })
    await peer('POST', '/write', { record: group('both'), field: 'name', text: 'De la TV, après' })
    const [ofSite, ofDevice] = [await download(page), (await peer<{ file: string }>('GET', '/backup')).file]

    const back = await restore(ofSite, words)
    expect(back).toMatchObject({ outcome: 'RESTORED', devices: 2 })
    expect(back.sources).toHaveLength(2)
    // No word of the list: 24 that are go together now and then.
    expect(await restore(ofSite, [...words.split(' ').slice(1), 'fictif'].join(' '))).toEqual({ outcome: 'WRONG_WORDS' })

    expect(await peer('POST', '/backup/import', { file: ofSite, words })).toEqual({ outcome: 'DONE' })
    const names = async () => Promise.all(['site', 'app', 'both'].map(async (name) => (await peer<{ name?: string }>('GET', `/read?record=${encodeURIComponent(group(name))}`)).name))
    expect(await names()).toEqual(['Du site', 'De la TV', 'De la TV, après'])

    await goTo(page, 'importBackup')
    await page.locator('input[type=file]').setInputFiles({ name: 'tv.qorvel', mimeType: 'application/octet-stream', buffer: Buffer.from(ofDevice, 'hex') })
    await page.locator('#words').fill(words)
    await main(page).getByRole('button', { name: 'Importer une sauvegarde' }).click()
    await expect(page.locator('#words-message')).toContainText('La sauvegarde est importée.')
    const here = async () => Promise.all(['site', 'app', 'both'].map(async (name) => (await act(page, 'fieldsOf', group(name)))['name']))
    expect(await here()).toEqual(['Du site', 'De la TV', 'De la TV, après'])

    setAway(false)
    await level(household, [group('both')])
    expect([await names(), await here()]).toEqual(Array(2).fill(['Du site', 'De la TV', 'De la TV, après']))
  })
})

test('the words are changed on the site: the vault and its device go on, and the former ones lead nowhere', async ({ page, browser }) => {
  test.setTimeout(180_000)
  await together(page, async (household) => {
    const { address, words, profile } = household
    const former = await download(page)
    await level(household)
    // Whoever saw the words let a browser of theirs in.
    const theirs = await browser.newContext({ locale: 'fr-BE' })
    const intruder = await theirs.newPage()
    await join(intruder, address, words)
    expect(await act(intruder, 'exchange')).toBeNull()
    const itsName = (await act(intruder, 'here')).device
    await level(household)
    const { epoch } = await peer<{ epoch: number }>('GET', '/snapshot')
    await goTo(page, 'newCode')
    await page.locator('#words').fill(words)
    await main(page).getByRole('button', { name: 'Continuer' }).click()
    // The device first, then the browsers in the order that they came.
    await expect(page.locator('.ticks li')).toHaveCount(3)
    await page.locator('.ticks li').nth(1).getByRole('checkbox').uncheck()
    await main(page).getByRole('button', { name: 'Montrer les 24 mots' }).click()
    await expect(page.locator('.paper li')).toHaveCount(24)
    const shown = await page.locator('.paper li').allTextContents()
    await main(page).getByRole('button', { name: 'Je les ai notés' }).click()
    for (const [index, label] of (await page.locator('form:visible label').allTextContents()).entries()) await page.locator(`#asked-${index}`).fill(shown[Number(/\d+/.exec(label)![0]) - 1]!)
    await main(page).getByRole('button', { name: 'Remplacer les mots' }).click()
    await expect(page.locator('#words-message')).toContainText('Vos 24 mots sont changés.', { timeout: 20_000 })

    const next = shown.join(' ')
    await goTo(page, 'list')
    await text(page, `personal_group/${profile}/after`, 'Après')
    await level(household, [`personal_group/${profile}/after`])
    expect([await peer('POST', '/words', { words: next }), await peer('POST', '/words', { words })]).toEqual([{ inForce: true }, { inForce: false }])
    expect(await peer('GET', '/snapshot')).toMatchObject({ taken: true, epoch: epoch + 1 })

    expect(await peer('GET', '/devices')).toMatchObject({ [itsName]: false, [(await act(page, 'here')).device]: true })
    expect(await act(intruder, 'exchange'), 'it reads nothing more').toBe('out')
    expect(await act(intruder, 'fieldsOf', `personal_group/${profile}/after`)).toEqual({})
    await theirs.close()

    const later = await download(page)
    const [back, before] = [await restore(later, next), await restore(former, words)]
    expect([back.outcome, before.outcome, back.vault]).toEqual(['RESTORED', 'RESTORED', before.vault])
    expect([await restore(later, words), await restore(former, next)]).toEqual(Array(2).fill({ outcome: 'NOT_OPENED' }))

    const context = await browser.newContext({ locale: 'fr-BE' })
    try {
      const other = await context.newPage()
      await openPage(other, address + screens.words)
      await other.getByLabel('Les 24 mots, dans l’ordre').fill(words)
      await main(other).getByRole('button', { name: 'Continuer' }).click()
      await expect(other.locator('#words-message')).toContainText('Il n’y a aucun coffre pour ces 24 mots')
      await join(other, address, next)
      expect(await act(other, 'exchange')).toBeNull()
      expect(await act(other, 'fieldsOf', `personal_group/${profile}/after`)).toMatchObject({ name: 'Après' })
    } finally {
      await context.close()
    }
  })
})
