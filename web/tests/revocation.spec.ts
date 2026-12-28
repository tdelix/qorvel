import { expect, type Page } from '@playwright/test'
import { withBuiltPage } from './built-page.ts'
import { test } from './checks.ts'
import type { Actions } from './journal/page.ts'
import { actOn, openPage } from './page-actions.ts'

const act = actOn<Actions>()

/** What the phone wrote: the second one never came. */
const seen = { max: 3, gaps: [[2, 2]] }
const done = {
  version: 2,
  epoch: 2,
  byHere: true,
  phone: seen,
  dropped: ['phone'],
  // What was there before, and nothing that was sent since.
  readByPhone: ['here 1', 'phone 1', 'phone 3'],
  refusal: 'recipients',
  readByTablet: ['here 1', 'phone 1', 'phone 3', 'here 2'],
  pending: 0,
  waiting: 0,
  isKeyringKept: true,
}
/** What the household starts from then on: all that is known here, but not for the phone. */
const snapshot = { by: 'here', epoch: 2, covers: '3', covered: { here: { max: 2, gaps: [] }, phone: seen }, isStateWhole: true, isForPhone: false }

// The disk is cut there as everything else.
test.use({ expectedProblem: /^What the storage refuses was not kept Error/ })

test('wherever the removal of a device is cut, the next exchange ends it, once, and nothing that waits leaves before', async ({ page }) => {
  test.setTimeout(120_000)
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    let at = 1
    for (let isCut = true; isCut; at++) {
      const end = await act(page, 'revokeCutAt', at)
      isCut = end.isCut
      expect(end, `cut at the step ${at}`).toEqual({ isCut, isTooSoon: false, issue: null, ...done, snapshot: { ...snapshot, covers: expect.stringMatching(/^[34]$/) }, published: 1 })
    }
    expect(at).toBeGreaterThan(40)
  })
})

test('a keyring that came first is followed, and the removal made again on top of it', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    expect(await act(page, 'revokeWhile', 'added')).toEqual({ ended: [null], isAsBefore: false, sent: 1, pending: 0, versions: 3, changes: ['drop', 'swap', 'swap', 'snapshot'], after: { ...done, version: 3 } })
    // By another device meanwhile: there is nothing left to do.
    expect(await act(page, 'revokeWhile', 'outAlready')).toMatchObject({ ended: [null], isAsBefore: true, sent: 1, pending: 0, changes: ['drop', 'snapshot'] })
    expect(await act(page, 'revokeWhile', 'severalTabs')).toMatchObject({ ended: [null, null, null], versions: 2, pending: 0, after: { ...done } })
  })
})

test('a keyring of the same number that is not the one seen is not taken for it', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    const { ended, versions, pending, changes, after } = await act(page, 'revokeWhile', 'sameVersion')
    expect({ ended, versions, pending, changes }).toEqual({ ended: [null], versions: 3, pending: 0, changes: ['drop', 'swap', 'swap', 'snapshot'] })
    expect(after).toMatchObject({ byHere: true, phone: seen, refusal: 'recipients' })
  })
})

for (const [scene, issue] of [
  ['unreadable', 'unreadable'],
  ['laterFormat', 'unreadable'],
  ['missing', 'unreadable'],
  ['earlier', 'earlier'],
] as const) {
  test(`nothing is written over a keyring that is ${scene}, and the removal waits`, async ({ page }) => {
    await withBuiltPage(page, 'tests/journal', async (address) => {
      await openPage(page, address)
      expect(await act(page, 'revokeWhile', scene)).toEqual({ ended: [issue], isAsBefore: true, sent: 0, pending: 1, versions: scene === 'missing' ? 3 : scene === 'earlier' ? 1 : 2, changes: ['drop'] })
    })
  })
}

test('a storage that refuses is not taken for one that did it', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    const waits = { isAsBefore: true, sent: 0, pending: 1, versions: 1 }
    // Whoever may still write there could put anything in the place of the keyring.
    expect(await act(page, 'revokeWhile', 'refusesDrop')).toEqual({ ...waits, ended: ['the storage answered 503'], changes: [] })
    expect(await act(page, 'revokeWhile', 'refusesKeyring')).toEqual({ ...waits, ended: ['the storage answered 413 quota_exceeded'], changes: ['drop'] })
  })
})

test('a browser does not take itself out', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    expect(await act(page, 'revokeWhile', 'self')).toMatchObject({ ended: [null], pending: 0, versions: 2, after: { ...done } })
  })
})

test('a removal is for the vault it was asked in, and goes with the place of this browser there', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    expect(await act(page, 'removalsKept')).toEqual({ other: 'this browser is of another vault', noted: 1, issue: null, left: 0 })
  })
})

test('a removal leaves no vault key on the disk, nor in what the page keeps, nor in its address', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    expect(await act(page, 'keysLeft')).toEqual({ keys: 6, left: 0 })
  })
})

const publishing = async (page: Page, scene: Parameters<Actions['publishWhile']>[0]) =>
  withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    outcome = await act(page, 'publishWhile', scene)
  })
let outcome: Awaited<ReturnType<Actions['publishWhile']>>
const allDone = { pending: 0, waiting: 0 }

test('one snapshot is published under the new key, once all is sent, and stands for what was read alone', async ({ page }) => {
  await publishing(page, 'nothing')
  expect(outcome).toEqual({ first: { issue: null, sent: 1, snapshot }, then: { issue: null, sent: 1, snapshot }, ...allDone })
})

test('no snapshot is published as long as something may be missing', async ({ page }) => {
  await publishing(page, 'gap')
  expect(outcome.first).toEqual({ issue: null, sent: 0, snapshot: null })
  expect(outcome.then).toEqual({ issue: null, sent: 1, snapshot: { ...snapshot, covers: '6', covered: { ...snapshot.covered, tablet: { max: 2, gaps: [] } } } })
  for (const scene of ['partial', 'laterKey'] as const) {
    await publishing(page, scene)
    expect(outcome, scene).toEqual({ first: { issue: null, sent: 0, snapshot: null }, then: { issue: null, sent: 0, snapshot: null }, ...allDone })
  }
})

test('the snapshot of the device that is taken out leaves its place, unless it stands for what is not here', async ({ page }) => {
  await publishing(page, 'ofPhone')
  expect(outcome).toMatchObject({ first: { sent: 1, snapshot }, then: { sent: 1 }, ...allDone })
  await publishing(page, 'unreadable')
  expect(outcome).toMatchObject({ first: { issue: null, sent: 0, snapshot: null }, then: { sent: 0 }, ...allDone })
})

test('a snapshot that another device published first stays, and a key that changed meanwhile has its own', async ({ page }) => {
  await publishing(page, 'another')
  expect(outcome).toMatchObject({ first: { sent: 0, snapshot: { by: 'tablet' } }, then: { sent: 0, snapshot: { by: 'tablet' } }, ...allDone })
  await publishing(page, 'key')
  expect(outcome).toMatchObject({ first: { issue: null, snapshot: null }, then: { snapshot: { by: 'here', epoch: 3 } }, ...allDone })
})

test('a snapshot that does not leave fails nothing: it goes later, or not again when the storage refused it', async ({ page }) => {
  await publishing(page, 'away')
  expect(outcome).toMatchObject({ first: { issue: null, sent: 0, snapshot: null }, then: { sent: 1, snapshot: { ...snapshot, covers: '4' } }, ...allDone })
  await publishing(page, 'refused')
  expect(outcome).toEqual({ first: { issue: null, sent: 1, snapshot: null }, then: { issue: null, sent: 1, snapshot: null }, ...allDone })
})

test('a storage that is overloaded is asked again for the snapshot, no sooner than it can bear', async ({ page }) => {
  await publishing(page, 'busy')
  expect(outcome).toMatchObject({ first: { issue: null, sent: 1, snapshot: null }, then: { issue: null, sent: 2, snapshot: { ...snapshot, covers: '4' } }, ...allDone })
})

test('a snapshot that nobody will ever read leaves its place, once its key was waited for long enough', async ({ page }) => {
  await publishing(page, 'ofLaterKey')
  expect(outcome).toMatchObject({ first: { issue: null, snapshot: { by: 'here', epoch: 2 } }, ...allDone })
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    expect(await act(page, 'falseSnapshot', 'same', 0)).toEqual({ isThereAtOnce: true, by: 'here', isAgain: false })
    expect(await act(page, 'falseSnapshot', 'later', 29)).toEqual({ isThereAtOnce: false, by: null, isAgain: false })
    expect(await act(page, 'falseSnapshot', 'later', 31)).toEqual({ isThereAtOnce: false, by: 'here', isAgain: false })
  })
})

test('what no device can keep is left out, never published, and holds a snapshot back as long as its author has its place', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    const left = { guide: 'http://guide.example.invalid/', isRestThere: true }
    // Its number is said to be read, for whoever can keep it, and not to be in the snapshot.
    expect(await act(page, 'refusedRecord', 'phone', 'entry')).toEqual({
      ...left,
      warnings: ['missingEntry', 'refusedEntry'],
      seen: { max: 5, gaps: [[2, 2]] },
      snapshot: { ...snapshot, covers: '5', covered: { here: { max: 2, gaps: [] }, phone: { max: 4, gaps: [[2, 2]] } } },
    })
    expect(await act(page, 'refusedRecord', 'tablet', 'entry')).toEqual({ ...left, warnings: ['missingEntry', 'refusedEntry'], seen, snapshot: null })
    expect(await act(page, 'refusedRecord', 'phone', 'snapshot')).toMatchObject({ ...left, snapshot: { by: 'here', epoch: 2, isStateWhole: true } })
    expect(await act(page, 'refusedRecord', 'tablet', 'snapshot')).toMatchObject({ ...left, snapshot: null })
  })
})

test('what waits behind the lot that is on its way does not leave under the key of a device that is taken out meanwhile', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    expect(await act(page, 'revokeWhileSending')).toEqual({ issue: null, former: 20, next: 4, pending: 0 })
  })
})

test('what the storage refuses is kept as it said it, and as what may be when it did not answer', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    const none = [[], []]
    for (const [trouble, kept] of [['late', [['phone'], []]], ['away', [[], ['phone']]], ['refused', none], ['changed', none], ['oldStorage', none]] as const) {
      expect(await act(page, 'refusedByTry', trouble), trouble).toEqual({ kept, elsewhere: none, shown: kept, issue: null, after: kept })
    }
    expect(await act(page, 'refusedByRemoval', 'done')).toEqual([true, false])
    expect(await act(page, 'refusedByRemoval', 'away')).toEqual([false, true])
    expect(await act(page, 'refusedByRemoval', 'refused')).toEqual([false, false])
  })
})

test('one that the user kept since by a try to join does not leave by what was asked before, and leaves once it is asked again', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    expect(await act(page, 'keptSince', false)).toEqual({ isToLeave: true, left: 0, isKept: true, traces: [], isKeptAfter: false })
    expect(await act(page, 'keptSince', true)).toMatchObject({ isToLeave: true, left: 0, isKept: false, traces: [] })
  })
})

test('one that another tab is told to take out while this browser takes a place again leaves all the same', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    for (const when of ['looking', 'joining'] as const) expect(await act(page, 'removedMeanwhile', when), when).toEqual({ issue: null, left: true, ended: null, isOut: true, after: 0 })
  })
})

test('one that the user took out by a try to join is to leave once the place of before turns out to be good, unless it was only proposed', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    expect(await act(page, 'leavingSince', false)).toEqual({ isSaid: true, isOut: true, left: 0 })
    expect(await act(page, 'leavingSince', true)).toEqual({ isSaid: false, isOut: false, left: 0 })
  })
})

test('what answers in the place of the storage refuses nobody, and one ask that is answered says nothing of another', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    expect(await act(page, 'refusedAtOnce', 'foreign')).toEqual([false, false])
    expect(await act(page, 'refusedAtOnce', 'none')).toEqual([false, true])
    expect(await act(page, 'refusedByTwo')).toBe(true)
  })
})

test('a yes about a guest that a try to join was given says nothing of another device that is taken out since', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    expect.soft(await act(page, 'guestOfAnother', 'again')).toMatchObject({ issue: 'othersOut', isProposed: true })
    expect.soft(await act(page, 'guestOfAnother', 'back')).toEqual({ issue: 'othersOut', isProposed: null, asGuestOf: { phone: false, two: false } })
    expect.soft(await act(page, 'guestOfAnother', 'meanwhile')).toEqual({ issue: null, isProposed: null, asGuestOf: { phone: true, two: false } })
  })
})
