import { join } from 'node:path'
import { expect, type Page } from '@playwright/test'
import { open, screens, test } from '../tests/checks.ts'
import { SiteServer } from '../tests/site-server.ts'
import { apiOfRig, peer } from './rig.ts'

test.use({ locale: 'fr-BE', expectedProblem: /^Failed to load resource/ })

const main = (page: Page) => page.getByRole('main')
const linked = 'Ce navigateur est relié à votre coffre.'

/** Types a short code, which the site then compares on both sides; the QR code goes through the same screens after the camera. */
async function meet(page: Page, address: string): Promise<{ code: string; name: string }> {
  const { shown } = await peer<{ shown: string }>('POST', '/pair/show', { origin: address, typed: 'yes' })
  await open(page, address + screens.pair)
  await page.getByLabel('Code court affiché sur la TV').fill(shown)
  await main(page).getByRole('button', { name: 'Valider' }).click()
  const met = await peer<{ code: string; name: string }>('POST', '/pair/meet')
  await expect(page.locator('.digits')).toHaveText(`${met.code.slice(0, 3)} ${met.code.slice(3)}`, { timeout: 15_000 })
  return met
}

async function pair(page: Page, address: string): Promise<string> {
  await meet(page, address)
  const { outcome, device } = await peer<{ outcome: string; device: string }>('POST', '/pair/admit')
  expect(outcome).toBe('ADMITTED')
  await main(page).getByRole('button', { name: 'Oui, c’est le même' }).click()
  await expect(main(page).getByRole('status')).toHaveText(linked, { timeout: 20_000 })
  return device
}

test('a Kotlin device lets the site in, takes it out, then lets it in again as another device', async ({ page }) => {
  test.setTimeout(180_000)
  await peer('POST', '/vault')
  await peer('POST', '/sync/start')
  const site = new SiteServer(join(import.meta.dirname, '../dist'), apiOfRig)
  await site.start()
  try {
    // One that is cut once the other side has its keys, and once it let it in.
    await meet(page, site.address)
    const cut = await peer<{ outcome: string; device: string }>('POST', '/pair/admit')
    expect(cut.outcome).toBe('ADMITTED')
    // The page stays until the mailbox is closed: now and then the browser drops what it still sends once a page is gone, and the server has one mailbox a vault.
    const closed = page.waitForResponse((response) => response.request().method() === 'DELETE')
    await page.evaluate(() => dispatchEvent(new PageTransitionEvent('pagehide', { persisted: true })))
    await closed
    await page.goto('about:blank')

    const first = await pair(page, site.address)
    await main(page).getByRole('link', { name: 'Entrer' }).click()
    // The site takes out the place that nobody holds.
    await expect.poll(() => peer('GET', '/devices'), { timeout: 30_000 }).toMatchObject({ [cut.device]: false, [first]: true })
    await expect(main(page)).toContainText('2 appareils')

    await peer('POST', '/pair/exclude')
    await expect.poll(async () => (await peer<Record<string, boolean>>('GET', '/devices'))[first], { timeout: 30_000 }).toBe(false)
    await page.reload()
    await main(page).getByRole('button', { name: 'Relier de nouveau' }).click()
    await main(page).getByRole('button', { name: 'Oublier l’ancien accès et relier' }).click()
    await expect(page.getByRole('heading', { level: 1 })).toHaveText('Relier ce site')

    const second = await pair(page, site.address)
    expect(second).not.toBe(first)
    expect((await peer<Record<string, boolean>>('GET', '/devices'))[second]).toBe(true)
  } finally {
    await page.goto('about:blank')
    await site.stop()
    await peer('POST', '/sync/stop')
  }
})
