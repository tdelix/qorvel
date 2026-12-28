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

// The disk is cut there as everything else.
test.use({ expectedProblem: /^What the storage refuses was not kept Error/ })

test('wrong words ask nothing of the storage, and a vault that the words did not sign is not theirs', async ({ page }) => {
  await withPage(page, async () => {
    expect(await act(page, 'wordsIssues')).toEqual([
      ['wordCount'],
      ['unknownWord'],
      ['unusableOrigin'],
      ['unknownWords', 'find'],
      ['notTheVault', ...search],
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
    const asked = [...search, 'keyring 2']
    expect(await act(page, 'wordsFound', false)).toEqual({ ...found, asked: [...asked, 'cut 0'], seen: {}, isSnapshotTaken: false })
    const seen = { phone: { max: 9, gaps: [[3, 3], [5, 8]] } }
    expect(await act(page, 'wordsFound', true)).toEqual({ ...found, asked: [...asked, 'cut 1', 'read', 'read'], seen, isSnapshotTaken: false })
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
    expect(await act(page, 'wordsAgain', false)).toEqual({ isNew: true, devices: ['Device 1', 'Device 2'], asked: ['cut 0', 'read'] })
    expect(await act(page, 'wordsAgain', true), 'the same identifier with other keys').toEqual({ isNew: true, devices: ['Device 1', 'Device 2', 'Device 6'], asked: ['cut 0'] })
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
    const signed = ['keyring', 'swap 3']
    const asked = ['cut 0', ...signed]
    const joined = { issue: null, isBusy: 'busy', asked, added: 1, kept }
    expect(await act(page, 'wordsJoin', false)).toEqual({ ...joined, devices: { version: 4, epoch: 4, devices: [...others, self] } })
    const seen = { max: 9, gaps: [[3, 3], [5, 8]] }
    const out = { version: 4, epoch: 4, devices: [others[0], { ...others[1], seen }, self] }
    expect(await act(page, 'wordsJoin', true)).toEqual({ ...joined, asked: ['cut 1', 'read', 'read', ...signed], devices: out })
    expect(await act(page, 'wordsJoin', false, 'answerLost'), 'an answer that is lost').toEqual({ ...joined, asked: [...asked, 'keyring'], devices: { version: 4, epoch: 4, devices: [...others, self] } })
  })
})

test('devices that changed while they were looked at are not set aside by the words', async ({ page }) => {
  await withPage(page, async () => {
    const seen = { max: 0, gaps: [] }
    const devices = { version: 4, epoch: 4, devices: [others[0], { ...others[1], seen }] }
    expect(await act(page, 'wordsJoin', false, 'changed')).toEqual({ issue: 'changed', isBusy: 'busy', asked: ['cut 0', 'drop known'], added: 0, kept: ['joinTries', 'nextKeys'], devices })
    const asked = ['cut 0', 'keyring', 'swap 3', 'keyring', 'drop known']
    expect(await act(page, 'wordsJoin', false, 'changedLate')).toEqual({ issue: 'changed', isBusy: 'busy', asked, added: 1, kept: ['joinTries', 'nextKeys'], devices })
  })
})

test('the words go past what nobody reads, and nobody keeps a place there unasked', async ({ page }) => {
  await withPage(page, async () => {
    const seen = { max: 9, gaps: [[3, 3], [5, 8]] }
    const said = { devices: 3, leaving: 3, isEndUnreadable: true, isUnlikeHeld: false, issue: null, inForce: { version: 4, epoch: 4, devices: [others[0], { ...others[1], seen }, self] } }
    const read = ['keyring', 'keyring 3', 'keyring 2', 'keyring 1', 'keyring 2', 'keyring 3']
    expect(await act(page, 'wordsPast', 'noise')).toEqual({ ...said, read, left: 2, isKept: true })
    expect(await act(page, 'wordsPast', 'noises'), 'several of them').toMatchObject({ ...said, isKept: false })
    expect(await act(page, 'wordsPast', 'otherEnvelope'), 'nothing vouches for the format that an envelope claims').toMatchObject(said)
    expect(await act(page, 'wordsPast', 'moreNoise'), 'some more, by accomplices that have no end').toMatchObject({ ...said, left: 2 })
  })
})

test('a storage that cannot cut them all at once is told from the others, and nothing changes there', async ({ page }) => {
  await withPage(page, async () => {
    // This browser alone gives its token back.
    expect(await act(page, 'wordsPast', 'oldStorage')).toMatchObject({ issue: 'oldStorage', left: 2, isKept: true })
  })
})

test('what holds and came meanwhile on top of the noise is not set aside', async ({ page }) => {
  await withPage(page, async () => {
    expect(await act(page, 'wordsPast', 'changedOnTop')).toMatchObject({ isEndUnreadable: true, issue: 'changed', isKept: true })
  })
})

test('the words start from where the storage says, and sign nothing where it says wrong, lacks a keyring or has one of a later version', async ({ page }) => {
  await withPage(page, async () => {
    expect(await act(page, 'wordsPast', 'hint')).toMatchObject({ isEndUnreadable: false, leaving: 0, read: ['keyring', 'keyring 1', 'keyring 2'], issue: null })
    expect(await act(page, 'wordsPast', 'falseHint')).toEqual({ kind: 'notTheVault', asked: ['find', 'add', 'keyring', 'keyring 2'], added: 3 })
    expect(await act(page, 'wordsPast', 'hole')).toMatchObject({ kind: 'notTheVault', added: 5 })
    expect(await act(page, 'wordsPast', 'laterFormat')).toMatchObject({ kind: 'newerFormat', added: 4 })
  })
})

test('a browser that knew more of the vault than the storage shows names whoever was taken out, and does not have it back unasked', async ({ page }) => {
  await withPage(page, async () => {
    const said = { returning: ['Device 2'], leaving: ['Device 2'], isEndUnreadable: false, isUnlikeHeld: true, issue: null, phone: { max: 1, gaps: [] } }
    expect(await act(page, 'wordsHeld', 'less'), 'what it wrote once out does not count').toEqual(said)
    expect(await act(page, 'wordsHeld', 'less', true), 'the user has the last word').toEqual({ ...said, phone: null })
    expect(await act(page, 'wordsHeld', 'twoFaces'), 'the right one to whoever asks twice').toEqual(said)
    expect(await act(page, 'wordsHeld', 'belowTheWords'), 'one that what follows does not follow').toEqual(said)
    expect(await act(page, 'wordsHeld', 'sameBytes')).toEqual({ ...said, returning: [], leaving: [], isUnlikeHeld: false })
  })
})

test('the former words sign nothing once this browser knows of the new ones, which find the vault though it knows of the former', async ({ page }) => {
  await withPage(page, async () => {
    expect(await act(page, 'wordsHeld', 'formerWords')).toEqual({ kind: 'formerWords', added: 1 })
    expect(await act(page, 'wordsHeld', 'newWords')).toMatchObject({ returning: [], leaving: [], isUnlikeHeld: false, issue: null, phone: null })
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

test('what stops this browser once the others are cut off says that they are', async ({ page }) => {
  await withPage(page, async () => {
    expect(await act(page, 'wordsJoin', true, 'gone')).toMatchObject({ issue: 'othersOut', added: 1, kept: ['joinTries', 'nextKeys'], again: null })
    expect(await act(page, 'wordsJoin', true, 'changedLate')).toMatchObject({ issue: 'othersOut', added: 1 })
    expect(await act(page, 'wordsJoin', true, 'changed'), 'nobody was').toMatchObject({ issue: 'changed', added: 0 })
    expect(await act(page, 'wordsJoin', true, 'notKept')).toMatchObject({ issue: 'othersOutNotKept', added: 1 })
    for (const trouble of ['cutLost', 'cutAway'] as const) expect(await act(page, 'wordsJoin', true, trouble), 'the answer to the cut is lost').toMatchObject({ issue: 'othersMayBeOut', added: 0, again: null })
    expect(await act(page, 'wordsJoin', false, 'cutAway'), 'nobody was to be').toMatchObject({ issue: 'away', added: 0 })
  })
})

test('those that the user took out are so at the next try, unless the user says otherwise', async ({ page }) => {
  await withPage(page, async () => {
    expect(await act(page, 'wordsChosen')).toEqual({ first: [], next: ['Device 2'], asChosen: ['Device 2'], otherwise: [], elsewhere: [], unreadable: [], halfRead: ['Device 2'], kept: [] })
  })
})

test('what a device that was taken out left in its snapshot is read, and what is written here is read by the others', async ({ page }) => {
  await withPage(page, async () => {
    for (const isOutBefore of [false, true]) {
      const read = { issue: null, names: ['here', 'later', 'stood for'], warnings: [], written: 'r1', stands: ['here', 'later', 'stood for'] }
      expect(await act(page, 'wordsThenExchange', isOutBefore), `out before it read anything: ${isOutBefore}`).toEqual(read)
    }
  })
})

for (const count of [1, 20]) {
  test(`${count} of them that nobody reads, put there after it, hide nothing`, async ({ page }) => {
    await withPage(page, async () => {
      // They leave their place in the same exchange to one that holds everything.
      const read = { issue: null, names: ['here', 'later', 'stood for'], warnings: [], written: 'r1', stands: ['here', 'later', 'stood for'] }
      for (const isOutBefore of [false, true]) expect(await act(page, 'wordsThenExchange', isOutBefore, count), `out before it read anything: ${isOutBefore}`).toEqual(read)
    })
  })
}

test('one of a vault key that nobody has hides nothing either', async ({ page }) => {
  await withPage(page, async () => {
    const read = { issue: null, names: ['here', 'later', 'stood for'], warnings: ['laterKey'], written: 'r1', stands: null }
    for (const isOutBefore of [false, true]) expect(await act(page, 'wordsThenExchange', isOutBefore, 1, 9), `out before it read anything: ${isOutBefore}`).toEqual(read)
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
