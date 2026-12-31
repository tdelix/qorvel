import { expect } from '@playwright/test'
import vectors from '../../spec/crypto/vectors-v1.json' with { type: 'json' }
import { withBuiltPage } from './built-page.ts'
import { test } from './checks.ts'
import type { Actions } from './device-store/page.ts'
import { actOn, openPage } from './page-actions.ts'

const act = actOn<Actions>()
/** What the page of the tests keeps as the token that the storage gave. */
const token = '5c'.repeat(32)

test('the keys of the device still work after the page is opened again', async ({ page }) => {
  await withBuiltPage(page, 'tests/device-store', async (address) => {
    await openPage(page, address)
    expect(await act(page, 'read')).toBeNull()
    const keys = await act(page, 'enrol')
    const envelope = await act(page, 'seal', '07'.repeat(32))

    await page.reload()
    await page.waitForFunction(() => 'actions' in window)
    expect(await act(page, 'read')).toEqual(keys)
    expect(await act(page, 'open', envelope)).toBe('07'.repeat(32))
    expect(await act(page, 'signs')).toBe(true)
    expect(await act(page, 'takeOut')).toEqual(['InvalidAccessError', 'InvalidAccessError'])
  })
})

test('each enrolment has keys of its own until a keyring is kept: the others refuse those they may have seen', async ({ page, context }) => {
  await withBuiltPage(page, 'tests/device-store', async (address) => {
    await openPage(page, address)
    const cut = await act(page, 'enrol')
    const again = await act(page, 'enrol')
    for (const [index, key] of again.entries()) expect(key).not.toBe(cut[index])
    expect(await act(page, 'read')).toEqual(again)

    const other = await context.newPage()
    await openPage(other, address)
    const found = (await Promise.all([act(page, 'enrolTwice'), act(other, 'enrolTwice')])).flat()
    expect(new Set(found.map(String)).size).toBe(4)
    expect(found).toContainEqual(await act(page, 'read'))

    // In its vault, it is known by them.
    await act(page, 'enrolKnown')
    await act(page, 'keep', 1)
    const known = await act(page, 'read')
    expect(await act(other, 'enrol')).toEqual(known)
    expect(await act(page, 'vaultKey')).toMatchObject({ version: 1 })
  })
})

test('a keyring that came for the keys of an enrolment before is not kept', async ({ page }) => {
  await withBuiltPage(page, 'tests/device-store', async (address) => {
    await openPage(page, address)
    await act(page, 'enrolKnown')
    // Another tab began a pairing of its own.
    await act(page, 'enrol')
    await expect(act(page, 'keep', 1)).rejects.toThrow('the keys of this device are others')
    expect(await act(page, 'kept')).toEqual([])
  })
})

test('a device whose keys cannot be kept is not enrolled', async ({ page, context }) => {
  await withBuiltPage(page, 'tests/device-store', async (address) => {
    await openPage(page, address)
    expect(await act(page, 'read')).toBeNull()
    const browser = await context.newCDPSession(page)
    await browser.send('Storage.overrideQuotaForOrigin', { origin: address, quotaSize: 1 })
    await expect(act(page, 'enrol')).rejects.toThrow('QuotaExceededError')
    expect(await act(page, 'read')).toBeNull()
  })
})

test('the vault key is opened again at each load, and is written nowhere', async ({ page }) => {
  await withBuiltPage(page, 'tests/device-store', async (address) => {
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
      'secret AES-GCM key, not extractable',
      'secret AES-GCM key, not extractable',
    ])
    for (const key of [...keys, token]) {
      const forms = [key, Buffer.from(key, 'hex').toString('base64url'), Buffer.from(key, 'hex').toString('base64').replaceAll('=', '')]
      expect(kept.filter((value) => forms.some((form) => value.includes(form)))).toEqual([])
    }
    expect(await page.evaluate(() => caches.keys())).toEqual([])
  })
})

test('the token of the storage is kept with the vault, all at once, and opens again at each load', async ({ page }) => {
  await withBuiltPage(page, 'tests/device-store', async (address) => {
    await openPage(page, address)
    await act(page, 'enrolKnown')
    expect(await act(page, 'token')).toBeNull()
    let at = 1
    for (; await act(page, 'keepCutAt', at); at++) expect([await act(page, 'kept'), await act(page, 'token')], `cut at the writing ${at}`).toEqual([[], null])
    expect(at, 'the keyrings and the token, at least').toBeGreaterThan(2)
    const { id } = vectors.keyring[0]!.readers.find(({ id }) => id !== '0'.repeat(32))!
    const its = { device: id, vault: vectors.keyring[0]!.vault, token }
    await page.reload()
    await page.waitForFunction(() => 'actions' in window)
    expect(await act(page, 'token')).toEqual(its)
    // The storage gave it once: another tab that comes late with the same vault does not put its own in the place of it.
    await act(page, 'keepAll', [1], '5d'.repeat(32))
    expect(await act(page, 'token')).toEqual(its)
    // It is that of this device in this vault, and of nobody else.
    await act(page, 'moveToken')
    await expect(act(page, 'token')).rejects.toThrow('OperationError')
    await act(page, 'loseToken')
    expect(await act(page, 'token')).toBeNull()
  })
})

test('the keyrings that lead from the one of the host to the one in force are kept together', async ({ page }) => {
  await withBuiltPage(page, 'tests/device-store', async (address) => {
    await openPage(page, address)
    await act(page, 'enrolKnown')
    for (const [versions, name] of [[[1, 3], 'one is missing'], [[2, 1], 'the other way round'], [[], 'none']] as const) {
      await expect(act(page, 'keepAll', [...versions], token), name).rejects.toThrow('another keyring is kept')
      expect(await act(page, 'kept'), name).toEqual([])
    }
    await act(page, 'keepAll', [2, 3, 4], token)
    expect(await act(page, 'kept')).toEqual(hashes(2, 3, 4))
    expect(await act(page, 'vaultKey')).toEqual({ version: 4, key: vectors.keyring[3]!.vaultKey })
  })
})

const hashes = (...versions: number[]) => versions.map((version) => [version, vectors.keyring[version - 1]!.sha256])

test('the keyrings accepted are all kept, and none takes the place of another by itself', async ({ page }) => {
  await withBuiltPage(page, 'tests/device-store', async (address) => {
    await openPage(page, address)
    await act(page, 'enrolKnown')
    expect(await act(page, 'kept')).toEqual([])
    await expect(act(page, 'take', 1, 1, 2)).rejects.toThrow('another keyring is kept')
    await act(page, 'keep', 1)
    await act(page, 'keep', 1)
    await expect(act(page, 'keep', 3), 'a later one, without those before').rejects.toThrow('another keyring is kept')
    await expect(act(page, 'keepAs', '01'.repeat(16)), 'as another device').rejects.toThrow('another keyring is kept')
    await act(page, 'take', 1, 1, 3)
    expect(await act(page, 'kept')).toEqual(hashes(1, 2, 3))
    await expect(act(page, 'keep', 2), 'an earlier one').rejects.toThrow('another keyring is kept')
    await expect(act(page, 'take', 1, 1, 2), 'another tab went further').rejects.toThrow('another keyring is kept')
    await expect(act(page, 'take', 3, 0, 2), 'nothing in common').rejects.toThrow('another keyring is kept')
    await expect(act(page, 'take', 3, 4, 5), 'one is missing').rejects.toThrow('another keyring is kept')
    await expect(act(page, 'take', 3, 3, 3), 'nothing to take').rejects.toThrow('another keyring is kept')
    expect(await act(page, 'kept')).toEqual(hashes(1, 2, 3))
    expect(await act(page, 'vaultKey')).toEqual({ version: 3, key: vectors.keyring[2]!.vaultKey })
  })
})

test('a keyring that does not follow from the one before is not kept', async ({ page }) => {
  await withBuiltPage(page, 'tests/device-store', async (address) => {
    await openPage(page, address)
    await act(page, 'enrolKnown')
    await act(page, 'keep', 1)
    for (const other of [{ version: 3 }, { vault: '01'.repeat(16) }, { previousHash: Array<number>(32).fill(1) }]) await expect(act(page, 'takeAnother', other), JSON.stringify(other)).rejects.toThrow('another keyring is kept')
    expect(await act(page, 'kept')).toEqual(hashes(1))
  })
})

test('the branch that wins takes the place of all that came after the last keyring in common', async ({ page }) => {
  await withBuiltPage(page, 'tests/device-store', async (address) => {
    await openPage(page, address)
    await act(page, 'enrolKnown')
    await act(page, 'keep', 1)
    await act(page, 'take', 1, 1, 4)
    await act(page, 'takeBranch', 4, 2)
    expect(await act(page, 'kept')).toEqual([...hashes(1, 2), [3, '07'.repeat(32)]])
  })
})

test('what is kept is refused when it is not what was accepted, and when its keys are gone', async ({ page }) => {
  await withBuiltPage(page, 'tests/device-store', async (address) => {
    await openPage(page, address)
    await act(page, 'enrolKnown')
    await act(page, 'keep', 1)
    await act(page, 'spoil')
    await expect(act(page, 'vaultKey')).rejects.toThrow('refused: hash')
    await act(page, 'loseKeys')
    await expect(act(page, 'vaultKey')).rejects.toThrow('without the keys that open it')
  })
})
