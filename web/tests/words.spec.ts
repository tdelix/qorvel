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
      ['otherVault'],
    ])
  })
})

test('the devices are there to be shown before anything changes, and one that leaves is refused by the storage before it is counted', async ({ page }) => {
  await withPage(page, async () => {
    // From the last keyring that the words signed, version after version.
    // The last one is a spare of the household: the two others left with the former vault keys.
    const found = { version: 3, devices: ['Device 1', 'Device 2', 'Device e'], stranger: 'RangeError' }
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
    expect(await act(page, 'wordsAgain', false)).toEqual({ isNew: true, devices: ['Device 1', 'Device 2'], asked: ['drop unknown', 'read'] })
    expect(await act(page, 'wordsAgain', true), 'the same identifier with other keys').toEqual({ isNew: true, devices: ['Device 1', 'Device 2', 'Device 6'], asked: [] })
  })
})

const others = [
  { name: 'Device 1', platform: 'web', seen: null, byWords: true },
  { name: 'Device 2', platform: 'web', seen: null, byWords: true },
]
const self = { name: 'A browser', platform: 'web', seen: null, byWords: true }
const kept = ['keyrings', 'token']

test('the words add this browser under another vault key, once the storage has the keyring that says so', async ({ page }) => {
  await withPage(page, async () => {
    const asked = ['keyring', 'swap 3']
    const joined = { issue: null, isBusy: 'busy', asked, added: 1, kept }
    expect(await act(page, 'wordsJoin', false)).toEqual({ ...joined, devices: { version: 4, epoch: 4, devices: [...others, self] } })
    const seen = { max: 9, gaps: [[3, 3], [5, 8]] }
    const out = { version: 4, epoch: 4, devices: [others[0], { ...others[1], seen }, self] }
    expect(await act(page, 'wordsJoin', true)).toEqual({ ...joined, asked: ['drop known', 'read', 'read', ...asked], devices: out })
    expect(await act(page, 'wordsJoin', false, 'answerLost'), 'an answer that is lost').toEqual({ ...joined, asked: [...asked, 'keyring'], devices: { version: 4, epoch: 4, devices: [...others, self] } })
  })
})

test('devices that changed while they were looked at are not set aside by the words', async ({ page }) => {
  await withPage(page, async () => {
    const seen = { max: 0, gaps: [] }
    const devices = { version: 4, epoch: 4, devices: [others[0], { ...others[1], seen }] }
    expect(await act(page, 'wordsJoin', false, 'changed')).toEqual({ issue: 'changed', isBusy: 'busy', asked: ['keyring', 'drop known'], added: 0, kept: ['joinTries', 'nextKeys'], devices })
  })
})

test('a place that was taken and could not be kept is given up by the next try', async ({ page }) => {
  await withPage(page, async () => {
    for (const [trouble, issue] of [['gone', 'away'], ['notKept', 'notKept']] as const) {
      const { devices, ...said } = (await act(page, 'wordsJoin', false, trouble)) as Extract<Awaited<ReturnType<Actions['wordsJoin']>>, { again: unknown }>
      expect(said, trouble).toMatchObject({ issue, added: 1, kept: ['joinTries', 'nextKeys'], shown: ['Device 1', 'Device 2', 'Device e'], again: null })
      expect(devices, trouble).toEqual({ version: 5, epoch: 5, devices: [...others, { ...self, seen: { max: 0, gaps: [] } }, self] })
    }
  })
})

test('what a device that was taken out left in its snapshot is read, and what is written here is read by the others', async ({ page }) => {
  await withPage(page, async () => {
    for (const isOutBefore of [false, true]) {
      const read = { issue: null, names: ['here', 'later', 'stood for'], warnings: [], written: 'r1' }
      expect(await act(page, 'wordsThenExchange', isOutBefore), `out before it read anything: ${isOutBefore}`).toEqual(read)
    }
  })
})

test('a browser that a thief left out takes a place again wherever it is cut, tells all that it knows, and loses nothing', async ({ page }) => {
  test.setTimeout(180_000)
  await withPage(page, async () => {
    const all = ['channel/S/new', 'channel_meta/S/one', 'r1', 'r2']
    let isCut = true
    let at = 1
    for (; isCut; at++) {
      const end = await act(page, 'wordsBackAt', at)
      ;({ isCut } = end)
      expect(end, `cut at the step ${at}`).toEqual({
        ...{ isCut, out: 'leftOut', shown: ['Device 2'], issue: null, exchanged: null, warnings: [], isReadByFormer: false, active: 1, isPhoneOut: true, waiting: 0 },
        ...{ told: ['channel_meta/S/one', 'favorites/P', 'r1', 'r2'], inState: all },
      })
    }
    expect(at).toBeGreaterThan(20)
  })
})
