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

test('a new device starts from the snapshot, and the journal goes on from it', async ({ page }) => {
  await withPage(page, async () => {
    const all = { issue: null, warnings: [], names: ['after', 'from the snapshot'], standing: ['one'], position: '3' }
    expect(await act(page, 'snapshotFirst')).toEqual({ ...all, downloads: 1 })
    expect(await act(page, 'exchangeAndTell'), 'taken once').toEqual({ ...all, downloads: 0 })
  })
})

test('a journal whose start is gone, with no snapshot, is said to lack something until one comes', async ({ page }) => {
  await withPage(page, async () => {
    const read = { issue: null, names: [], standing: [], position: '2', downloads: 0 }
    const end = { asked: 1, last: { ...read, warnings: [], names: ['from the snapshot'], downloads: 1 }, end: false }
    const missing = { ...read, warnings: ['missingEntry'] }
    expect(await act(page, 'snapshotGone', false)).toEqual({ first: missing, again: missing, isPartial: true, ...end })
    // One that is whole, or a storage too old to say it.
    for (const isWhole of [true, null]) {
      const all = { ...read, warnings: [] }
      expect(await act(page, 'snapshotGone', isWhole)).toEqual({ first: all, again: all, isPartial: false, ...end })
    }
  })
})

test('one that nobody reads leaves its place to those before it, which are asked for once, and never when the latest is good', async ({ page }) => {
  await withPage(page, async () => {
    const read = { issue: null, names: ['after', 'from the snapshot'], standing: ['one'], position: '3' }
    expect(await act(page, 'snapshotPastFalseOnes', 0)).toEqual({ first: { ...read, warnings: [], downloads: 1 }, again: { ...read, warnings: [], downloads: 0 }, asked: 0 })
    for (const count of [1, 20]) {
      // One of this browser takes its place in the same exchange.
      expect(await act(page, 'snapshotPastFalseOnes', count)).toEqual({ first: { ...read, warnings: [], downloads: 1 }, again: { ...read, warnings: [], downloads: 0 }, asked: 1 })
    }
  })
})

test('so does one of a vault key that nobody has, which waits all the same', async ({ page }) => {
  await withPage(page, async () => {
    const read = { issue: null, names: ['after', 'from the snapshot'], standing: ['one'], position: '3', warnings: ['laterKey'] }
    expect(await act(page, 'snapshotPastFalseOnes', 2, 9)).toEqual({ first: { ...read, downloads: 1 }, again: { ...read, downloads: 0 }, asked: 1 })
    const { first, again, asked } = await act(page, 'snapshotAwayPastFalseOne', 9)
    expect(first).toMatchObject({ names: ['after'], standing: ['kept'], position: '3', downloads: 1 })
    expect(again).toMatchObject({ names: ['after'], standing: ['kept'], downloads: 0 })
    expect(asked, 'once as it started, before there was any, and once now').toBe(2)
  })
})

test('wherever the reading of a snapshot is cut, the next one ends with all of it', async ({ page }) => {
  test.setTimeout(60_000)
  await withPage(page, async () => {
    let at = 1
    for (let isCut = true; isCut; at++) {
      const end = await act(page, 'cutAt', 'snapshotThere', at)
      isCut = end.isCut
      const read = [[1, 'r1'], [1, 'r3'], [2, 'r2']]
      expect(end, `cut at the step ${at}`).toEqual({ isCut, issue: null, isDone: true, read, isKeyringKept: true, waiting: 0, repeated: 0, isStateWhole: true })
    }
    expect(at).toBeGreaterThan(20)
  })
})

test('what a snapshot does not hold any more was removed, if it stands for all that was read', async ({ page }) => {
  await withPage(page, async () => {
    expect(await act(page, 'snapshotAfter', true)).toMatchObject({ warnings: [], names: ['later'], standing: ['kept', 'sent', 'waits'], downloads: 1 })
    // The second entry says it, and the author of the snapshot had not read it.
    expect(await act(page, 'snapshotAfter', false)).toMatchObject({ warnings: [], names: ['read'], standing: ['gone', 'kept', 'sent', 'waits'], downloads: 0 })
    expect(await act(page, 'snapshotOfOwn')).toMatchObject({ warnings: [], names: ['theirs'], standing: [], downloads: 1 })
    expect(await act(page, 'snapshotOvertaken')).toMatchObject({ standing: ['one', 'two'] })
  })
})

for (const fault of ['changed', 'revoked', 'missing', 'stranger', 'attachment'] as const) {
  test(`a snapshot that is refused, ${fault}, is left out alone, and is not asked for again`, async ({ page }) => {
    await withPage(page, async () => {
      const { refused, isInPlace, again, next } = await act(page, 'snapshotRefused', fault)
      // The keyring says that five entries of the revoked one were read.
      const missing = fault === 'revoked' ? ['missingEntry'] : []
      expect(refused).toMatchObject({ issue: null, names: ['read'], position: '1' })
      // One that does not even open leaves its place in the same exchange to one of this browser, which has all that came. The others say that they stand for what it does not have.
      const isLeft = !['changed', 'stranger'].includes(fault)
      const said = [...missing, ...(isLeft ? ['refusedSnapshot'] : [])]
      expect(refused.warnings.sort()).toEqual(said)
      expect(isInPlace).toBe(isLeft)
      expect(again).toMatchObject({ names: ['read'], downloads: 0 })
      expect(again.warnings.sort()).toEqual(said)
      expect(next).toMatchObject({ warnings: [], names: ['theirs'], downloads: 1 })
    })
  })
}

test('a device away for longer than removals are remembered starts again from the snapshot', async ({ page }) => {
  await withPage(page, async () => {
    const all = { names: ['after'], standing: ['kept'], position: '4', downloads: 1 }
    // Its journal goes on: the last entry is read before the snapshot, whose author had not read it.
    expect(await act(page, 'snapshotAway', 179)).toMatchObject({ ...all, standing: ['gone', 'kept'], warnings: [] })
    expect(await act(page, 'snapshotAway', 181)).toMatchObject({ ...all, warnings: ['awayTooLong'] })
    expect(await act(page, 'snapshotOfRemoval', 179)).toBe(1)
    expect(await act(page, 'snapshotOfRemoval', 181)).toBe(0)
  })
})

test('a device that was away starts from the snapshot even when something is of a later vault key', async ({ page }) => {
  await withPage(page, async () => {
    const waiting = { warnings: ['missingEntry', 'laterKey'], names: ['after'], standing: ['kept', 'new'] }
    const done = { warnings: [], names: ['after', 'later'], standing: ['kept', 'new'], position: '5' }
    expect(await act(page, 'snapshotAwayLater', false), 'the entry is').toMatchObject([{ ...waiting, warnings: ['awayTooLong', 'missingEntry', 'laterKey'] }, waiting, done, done])
    // Until its key comes nothing tells what went, and it is still known then that this device was away.
    const unread = { names: ['after'], standing: ['gone', 'kept', 'new'], downloads: 0 }
    expect(await act(page, 'snapshotAwayLater', true), 'the snapshot is too').toMatchObject([unread, unread, { ...done, warnings: ['awayTooLong'] }, done])
    expect([await act(page, 'daysRead', 100), await act(page, 'daysRead', 181)]).toEqual([100, 0])
  })
})
