import { expect } from '@playwright/test'
import { withBuiltPage } from '../tests/built-page.ts'
import { test } from '../tests/checks.ts'
import { openPage } from '../tests/page-actions.ts'
import { apiOfRig, peer } from './rig.ts'

type Made = { vault: string; deviceToken: string }

test('the site reaches the keyring of a vault that a Kotlin device made and sent its journal to', async ({ page }) => {
  test.setTimeout(120_000)
  const { vault, deviceToken } = await peer<Made>('POST', '/vault')
  await peer('POST', '/write', { record: 'channel_meta/S/one', field: 'name', text: 'One' })
  await peer('POST', '/sync/start')
  await peer('POST', '/sync/settle')
  expect(((await peer<{ count: number }>('GET', '/entries')).count)).toBeGreaterThan(0)
  expect((await peer<Record<string, unknown>>('GET', '/read?record=channel_meta%2FS%2Fone'))['name']).toBe('One')

  await withBuiltPage(
    page,
    'tests/sync',
    async (address) => {
      await openPage(page, address)
      const answer = await page.evaluate(
        async ([url, token]) => {
          const response = await fetch(url!, { headers: { Authorization: `Bearer ${token}` } })
          return { status: response.status, version: response.headers.get('ETag'), size: (await response.arrayBuffer()).byteLength }
        },
        [`${address}/api/v1/vaults/${vault}/keyring`, deviceToken],
      )
      expect(answer.status).toBe(200)
      expect(answer.version).toBe('"1"')
      expect(answer.size).toBeGreaterThan(0)
    },
    apiOfRig,
  )
  await peer('POST', '/sync/stop')
})
