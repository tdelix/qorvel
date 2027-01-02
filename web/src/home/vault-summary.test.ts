import { expect, test, vi } from 'vitest'
import { member } from '../../tests/crypto/household.ts'
import { KeyringMoved, openOwnDevice } from '../device-store.ts'
import { readAll } from '../journal-store.ts'
import { quietDevices, readSummary } from './vault-summary.ts'

vi.mock('../device-store.ts', async (original) => ({ ...(await original<typeof import('../device-store.ts')>()), openOwnDevice: vi.fn() }))
vi.mock('../journal-store.ts', async (original) => ({ ...(await original<typeof import('../journal-store.ts')>()), readAll: vi.fn() }))

const day = 86_400_000
const now = 1_000 * day
const [here, tv, box] = [member('1').id, member('2').id, member('3').id]
const devices = [{ identifier: here, name: 'Here' }, { identifier: tv, name: 'TV' }, { identifier: box, name: 'Old box' }]
const quiet = (news: [typeof here, number][], readAt: number | null = now) => quietDevices({ devices, here, news: new Map(news), readAt, now }).map(({ name, days }) => [name, days])

test('a device is quiet once its last entry is more than 60 days old', () => {
  expect(quiet([[tv, now - 60 * day], [box, now - 94 * day]])).toEqual([['Old box', 94]])
  expect(quiet([[tv, now - 60 * day - 1]])).toEqual([['TV', 60]])
})

test('nothing is said of this browser, nor of a device whose last entry has no known date', () => {
  expect(quiet([[here, now - 90 * day]])).toEqual([])
})

test('the days run until the journal was last read: after that, it is this browser that heard nothing', () => {
  const news: [typeof here, number][] = [[tv, now - 90 * day]]
  expect(quiet(news, now - 80 * day)).toEqual([])
  expect(quiet(news, now - 20 * day)).toEqual([['TV', 70]])
  expect(quiet(news, null)).toEqual([])
  // A clock put back since does not make the devices look quiet for longer.
  expect(quiet(news, now + 500 * day)).toEqual([['TV', 90]])
})

test('it says that the vault is too large for a snapshot', async () => {
  vi.mocked(openOwnDevice).mockResolvedValue({ identifier: 'here', keyring: { body: { devices: [] }, close: vi.fn() } } as never)
  const writes = Array.from({ length: 33 }, () => ({ record: 'title_meta/s/movie/1', field: 'delivered_name', value: 'x'.repeat(1_048_576), clock: '000000000000001:0000000000:d' }))
  const read = { state: { laterKey: null, lastNews: new Map(), readAt: null }, shared: { sources: [], writes, additions: [] }, waiting: [] }
  vi.mocked(readAll).mockResolvedValueOnce(read as never)
  expect(await readSummary()).toMatchObject({ size: 'tooLarge' })
})

test('a keyring taken between the two readings has them made again, and any other failure is told', async () => {
  const close = vi.fn()
  vi.mocked(openOwnDevice).mockResolvedValue({ identifier: 'here', keyring: { body: { devices: [] }, close } } as never)
  const read = { state: { laterKey: null, lastNews: new Map(), readAt: null }, shared: { sources: [], writes: [], additions: [] }, waiting: [] }
  vi.mocked(readAll).mockRejectedValueOnce(new KeyringMoved()).mockResolvedValueOnce(read as never)
  expect(await readSummary()).toMatchObject({ devices: 0, unsent: 0 })
  expect(close).toHaveBeenCalledTimes(2)
  vi.mocked(readAll).mockRejectedValueOnce(new Error('spoilt'))
  await expect(readSummary()).rejects.toThrow('spoilt')
})
