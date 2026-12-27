import type { RequestListener } from 'node:http'
import { join } from 'node:path'
import { expect, type Page } from '@playwright/test'
import { base64url } from '../src/crypto/bytes.ts'
import { readRecoveryWords } from '../src/crypto/recovery-code.ts'
import { RecoveryKeys } from '../src/crypto/recovery-keys.ts'
import { open, screens, test } from '../tests/checks.ts'
import { SiteServer } from '../tests/site-server.ts'
import { apiOfRig, peer, serverAddress } from './rig.ts'

test.use({ locale: 'fr-BE', expectedProblem: /^Failed to load resource/ })

const main = (page: Page) => page.getByRole('main')
const devices = async () => Object.values(await peer<Record<string, boolean>>('GET', '/devices'))

async function joinByWords(page: Page, address: string, words: string): Promise<void> {
  await open(page, address + screens.words)
  await page.getByLabel('Les 24 mots, dans l’ordre').fill(words)
  await main(page).getByRole('button', { name: 'Continuer' }).click()
  await main(page).getByRole('button', { name: 'Rejoindre le coffre' }).click()
  await expect(main(page).getByRole('status')).toHaveText('Ce navigateur est relié à votre coffre.', { timeout: 20_000 })
}

test('the site joins the vault of a Kotlin device with its words, and again once its access is gone', async ({ page }) => {
  test.setTimeout(180_000)
  const { vault, deviceToken, words } = await peer<{ vault: string; deviceToken: string; words: string }>('POST', '/vault')
  await peer('POST', '/sync/start')
  const read = readRecoveryWords(words)
  if (read.kind !== 'valid') throw new Error('the rig gives 24 words')
  const keys = new RecoveryKeys(read.entropy)
  const tokenAt = (origin: string) => `Bearer ${keys.storeToken(origin).read(base64url)}`
  const tokens = new Set<string>()
  // The rig made its vault at the address of the server alone, where the site is served too for users: the token of the words is another one there.
  const api: RequestListener = (request, response) => {
    if (request.headers.authorization === tokenAt(site.address)) request.headers.authorization = tokenAt(serverAddress())
    else if (request.headers.authorization) tokens.add(request.headers.authorization)
    return apiOfRig(request, response)
  }
  const site: SiteServer = new SiteServer(join(import.meta.dirname, '../dist'), api)
  await site.start()
  try {
    await joinByWords(page, site.address, words)
    await expect.poll(devices, { timeout: 30_000 }).toEqual([true, true])
    await main(page).getByRole('link', { name: 'Entrer' }).click()
    await expect(main(page)).toContainText('2 appareils')

    const known = await peer<Record<string, boolean>>('GET', '/devices')
    const [, first] = Object.keys(known)
    await fetch(`${serverAddress()}/api/v1/vaults/${vault}/devices/${first}`, { method: 'DELETE', headers: { Authorization: `Bearer ${deviceToken}` } })
    await page.reload()
    await expect(main(page)).toContainText('Ce navigateur n’a plus accès au coffre')
    await main(page).getByRole('link', { name: 'Avec mes 24 mots' }).click()
    await page.getByLabel('Les 24 mots, dans l’ordre').fill(words)
    await main(page).getByRole('button', { name: 'Continuer' }).click()
    await expect(page.getByRole('checkbox'), 'its former place goes by itself').toHaveCount(1)
    await main(page).getByRole('button', { name: 'Rejoindre le coffre' }).click()
    await expect(main(page).getByRole('status')).toHaveText('Ce navigateur est relié à votre coffre.', { timeout: 20_000 })
    await expect.poll(devices, { timeout: 30_000 }).toEqual([true, false, true])
    expect(tokens.size, 'one token for each place').toBe(2)
  } finally {
    await page.goto('about:blank')
    await site.stop()
    await peer('POST', '/sync/stop')
  }
})
