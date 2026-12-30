import { execFileSync } from 'node:child_process'
import { join } from 'node:path'
import { expect, type Page } from '@playwright/test'
import { open, screens, test } from '../tests/checks.ts'
import { SiteServer } from '../tests/site-server.ts'
import { apiOfRig, peer } from './rig.ts'

test.use({ locale: 'fr-BE', expectedProblem: /^Failed to load resource/ })

const main = (page: Page) => page.getByRole('main')
const devices = () => peer<Record<string, boolean>>('GET', '/devices')
const upToDate = () => expect.poll(async () => (await peer('GET', '/sync/state'))['state'], { timeout: 30_000 }).toBe('UP_TO_DATE')

async function joinByWords(page: Page, address: string, words: string): Promise<void> {
  await open(page, address + screens.words)
  await page.getByLabel('Les 24 mots, dans l’ordre').fill(words)
  await main(page).getByRole('button', { name: 'Continuer' }).click()
  await main(page).getByRole('button', { name: 'Rejoindre le coffre' }).click()
  await expect(main(page).getByRole('status')).toHaveText('Ce navigateur est relié à votre coffre.', { timeout: 20_000 })
}

// The proxy lets this browser in again before the user leaves the screen, or after.
for (const isBackFirst of [true, false])
  test(`the proxy refuses the change of the words: the removal is noted, and done once the user left the screen ${isBackFirst ? 'after' : 'before'} it lets in again`, async ({ page, browser }) => {
    test.setTimeout(180_000)
    const site = new SiteServer(join(import.meta.dirname, '../dist'), apiOfRig)
    await site.start()
    // RIG_SITE as in first-vault.rig.ts, with RIG_PROXY, a program that has the proxy of that server `refuse` or `allow` everyone.
    const [address, proxy] = [process.env['RIG_SITE'] || site.address, process.env['RIG_PROXY']]
    if (process.env['RIG_SITE'] && !proxy) throw new Error('RIG_SITE needs RIG_PROXY here')
    const refuse = async (isRefused: boolean) => {
      if (proxy) execFileSync(proxy, [isRefused ? 'refuse' : 'allow'])
      else site.isRefused = isRefused
      await expect.poll(() => page.evaluate(async () => (await fetch('/api/v1/health', { cache: 'no-store' })).status), { timeout: 20_000 }).toBe(isRefused ? 403 : 204)
    }
    const theirs = await browser.newContext({ locale: 'fr-BE' })
    try {
      const { words } = await peer<{ words: string }>('POST', '/household')
      expect(await peer('POST', '/put', { origin: address, words })).toEqual({ outcome: 'Done' })
      await upToDate()
      await joinByWords(page, address, words)
      await expect.poll(async () => Object.keys(await devices()).length, { timeout: 30_000 }).toBe(2)
      const before = await devices()
      const intruder = await theirs.newPage()
      await joinByWords(intruder, address, words)
      await expect.poll(async () => Object.keys(await devices()).length, { timeout: 30_000 }).toBe(3)
      const itsName = Object.keys(await devices()).find((name) => !(name in before))!

      await page.goto(address + screens.newCode)
      await page.locator('#words').fill(words)
      await main(page).getByRole('button', { name: 'Continuer' }).click()
      // The TV, then the intruder, then this browser, which is not to be unticked.
      await expect(page.locator('.ticks li')).toHaveCount(3)
      await page.locator('.ticks li').getByRole('checkbox', { disabled: false }).last().uncheck()
      await main(page).getByRole('button', { name: 'Montrer les 24 mots' }).click()
      await expect(page.locator('.paper li')).toHaveCount(24)
      const shown = await page.locator('.paper li').allTextContents()
      await main(page).getByRole('button', { name: 'Je les ai notés' }).click()
      for (const [index, label] of (await page.locator('form:visible label').allTextContents()).entries()) await page.locator(`#asked-${index}`).fill(shown[Number(/\d+/.exec(label)![0]) - 1]!)

      await refuse(true)
      await main(page).getByRole('button', { name: 'Remplacer les mots' }).click()
      const message = page.locator('#words-message')
      await expect(message).toContainText('Vos 24 mots n’ont pas changé. Le retrait de « ', { timeout: 20_000 })
      await expect(message).toContainText('est noté. Il se fera après que vous aurez quitté cet écran')

      if (isBackFirst) await refuse(false)
      await page.goto(address + screens.devices)
      if (!isBackFirst) {
        // It was asked for at once, and is refused still: from here on that is left alone for a while (storage-pace.ts), and the user is told that something waits.
        await expect(main(page)).toContainText('Des changements ne sont pas encore envoyés', { timeout: 20_000 })
        await refuse(false)
        await upToDate()
        expect(await devices(), 'the storage heard of nothing').toMatchObject({ [itsName]: true })
        await main(page).getByRole('button', { name: 'Réessayer' }).click()
      }
      // Far below the quarter of an hour for which what refused is left alone.
      await expect.poll(devices, { timeout: 30_000 }).toEqual({ ...before, [itsName]: false })
      await intruder.goto(address + screens.home)
      await intruder.reload()
      await expect(main(intruder)).toContainText('Ce navigateur n’a plus accès au coffre', { timeout: 20_000 })

      // The words are those of before.
      const other = await theirs.newPage()
      await other.goto(address + screens.words)
      const field = other.getByLabel('Les 24 mots, dans l’ordre')
      await field.fill(shown.join(' '))
      await main(other).getByRole('button', { name: 'Continuer' }).click()
      await expect(other.locator('#words-message')).toContainText('Il n’y a aucun coffre pour ces 24 mots')
      await field.fill(words)
      await main(other).getByRole('button', { name: 'Continuer' }).click()
      await expect(main(other).getByRole('button', { name: 'Rejoindre le coffre' })).toBeVisible()
    } finally {
      if (proxy) execFileSync(proxy, ['allow'])
      await theirs.close()
      await page.goto('about:blank')
      await peer('POST', '/sync/stop')
      await site.stop()
    }
  })
