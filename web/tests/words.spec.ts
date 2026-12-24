import { expect, type Page } from '@playwright/test'
import { withBuiltPage } from './built-page.ts'
import { test } from './checks.ts'
import type { Actions } from './journal/page.ts'
import { actOn, openPage } from './page-actions.ts'

const act = actOn<Actions>()
const withPage = (page: Page, use: () => Promise<void>) =>
  withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    await use()
  })
const search = ['find', 'add', 'keyring', 'keyring 2', 'keyring 1']

test('wrong words ask nothing of the storage, and a vault that the words did not sign is not theirs', async ({ page }) => {
  await withPage(page, async () => {
    expect(await act(page, 'wordsIssues')).toEqual([
      ['wordCount'],
      ['unknownWord'],
      ['unusableOrigin'],
      ['unknownWords', 'find'],
      ['notTheVault', ...search],
      ['notTheVault', ...search, 'keyring 2'],
      ['hasVault'],
    ])
  })
})

test('the devices are there to be shown before anything changes, and one that leaves is refused by the storage before it is counted', async ({ page }) => {
  await withPage(page, async () => {
    // From the last keyring that the words signed, version after version.
    const found = { version: 3, devices: ['Device 1', 'Device 2'], stranger: 'RangeError' }
    const asked = [...search, 'keyring 2', 'keyring 3']
    expect(await act(page, 'wordsFound', false)).toEqual({ ...found, asked, seen: {}, isSnapshotTaken: false })
    const seen = { phone: { max: 9, gaps: [[3, 3], [5, 8]] } }
    expect(await act(page, 'wordsFound', true)).toEqual({ ...found, asked: [...asked, 'drop known', 'read', 'read'], seen, isSnapshotTaken: false })
  })
})

test('a snapshot tells what it stood for of a device that leaves, unless that very device made it', async ({ page }) => {
  await withPage(page, async () => {
    const [byOneThatStays, byItself] = [await act(page, 'wordsFound', true, 'stays'), await act(page, 'wordsFound', true, 'leaves')]
    expect([byOneThatStays.seen, byOneThatStays.isSnapshotTaken]).toEqual([{ phone: { max: 12, gaps: [] } }, false])
    expect([byItself.seen, byItself.isSnapshotTaken]).toEqual([{ phone: { max: 9, gaps: [[3, 3], [5, 8]] } }, true])
  })
})

test('a try that was cut leaves its place by itself, and the next one has another name', async ({ page }) => {
  await withPage(page, async () => {
    expect(await act(page, 'wordsAgain')).toEqual({ isNew: true, devices: ['Device 1', 'Device 2'], asked: ['drop unknown', 'read'] })
  })
})
