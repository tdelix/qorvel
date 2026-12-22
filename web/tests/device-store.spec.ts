import { expect } from '@playwright/test'
import vectors from '../../spec/crypto/vectors-v1.json' with { type: 'json' }
import { withBuiltPage } from './built-page.ts'
import { test } from './checks.ts'
import type { Actions } from './device-store/page.ts'
import { actOn, openPage } from './page-actions.ts'

const act = actOn<Actions>()

test('the keys of the device are created once, and still work after the page is opened again', async ({ page }) => {
  await withBuiltPage('tests/device-store', async (address) => {
    await openPage(page, address)
    expect(await act(page, 'read')).toBeNull()
    const keys = await act(page, 'enrol')
    const envelope = await act(page, 'seal', '07'.repeat(32))

    await page.reload()
    await page.waitForFunction(() => 'actions' in window)
    expect(await act(page, 'read')).toEqual(keys)
    expect(await act(page, 'enrol')).toEqual(keys)
    expect(await act(page, 'open', envelope)).toBe('07'.repeat(32))
    expect(await act(page, 'signs')).toBe(true)
    expect(await act(page, 'takeOut')).toEqual(['InvalidAccessError', 'InvalidAccessError'])
  })
})

test('two enrolments at the same time, in one tab or two, give the same keys', async ({ page, context }) => {
  await withBuiltPage('tests/device-store', async (address) => {
    await openPage(page, address)
    const other = await context.newPage()
    await openPage(other, address)
    const found = (await Promise.all([act(page, 'enrolTwice'), act(other, 'enrolTwice')])).flat()
    expect(new Set(found.map(String)).size).toBe(1)
    expect(await act(page, 'read')).toEqual(found[0])
  })
})

test('a device whose keys cannot be kept is not enrolled', async ({ page, context }) => {
  await withBuiltPage('tests/device-store', async (address) => {
    await openPage(page, address)
    expect(await act(page, 'read')).toBeNull()
    const browser = await context.newCDPSession(page)
    await browser.send('Storage.overrideQuotaForOrigin', { origin: address, quotaSize: 1 })
    await expect(act(page, 'enrol')).rejects.toThrow('QuotaExceededError')
    expect(await act(page, 'read')).toBeNull()
  })
})

test('the vault key is opened again at each load, and is written nowhere', async ({ page }) => {
  await withBuiltPage('tests/device-store', async (address) => {
    await openPage(page, address)
    await act(page, 'enrolKnown')
    expect(await act(page, 'vaultKey')).toBeNull()
    await act(page, 'keep', 5)
    const keys = vectors.keyring.map(({ vaultKey }) => vaultKey)
    for (let load = 0; load < 2; load++) {
      await page.goto('about:blank')
      await openPage(page, address)
      expect(await act(page, 'vaultKey')).toEqual({ version: 5, key: keys[4] })
    }
    const kept = await act(page, 'everythingKept')
    expect(kept).toContain(vectors.keyring[4]!.sealed)
    expect(kept.filter((value) => value.includes(' key, ')).sort()).toEqual([
      'private Ed25519 key, not extractable',
      'private X25519 key, not extractable',
      'public Ed25519 key, extractable',
      'public X25519 key, extractable',
    ])
    for (const key of keys) {
      const forms = [key, Buffer.from(key, 'hex').toString('base64url'), Buffer.from(key, 'hex').toString('base64').replaceAll('=', '')]
      expect(kept.filter((value) => forms.some((form) => value.includes(form)))).toEqual([])
    }
    expect(await page.evaluate(() => caches.keys())).toEqual([])
  })
})

test('a keyring never takes the place of a later one, nor of another of its version', async ({ page }) => {
  await withBuiltPage('tests/device-store', async (address) => {
    await openPage(page, address)
    await act(page, 'enrolKnown')
    await act(page, 'keep', 1)
    for (const other of [{}, { version: 9, vault: '01'.repeat(16) }]) await expect(act(page, 'keepAnother', other)).rejects.toThrow('another keyring is kept')
    await act(page, 'keep', 1)
    await act(page, 'keep', 3)
    await expect(act(page, 'keep', 2)).rejects.toThrow('another keyring is kept')
    expect(await act(page, 'vaultKey')).toEqual({ version: 3, key: vectors.keyring[2]!.vaultKey })
  })
})
