import { signal } from '@preact/signals'
import { beforeEach, expect, test, vi } from 'vitest'
import { identifierOf } from '../crypto/identifier.ts'
import { recoveryWords } from '../crypto/recovery-code.ts'
import { Secret } from '../crypto/secret.ts'
import type { SendingProblem } from './sending.ts'

const words = () => recoveryWords(new Secret(new Uint8Array(32).fill(5))).join(' ')
const vault = identifierOf(new Uint8Array(16).fill(8))
const sending = signal<{ isOpen: boolean; problem: SendingProblem | null }>({ isOpen: true, problem: null })
let after: SendingProblem | null
const askAgain = vi.fn(async () => void (sending.value = { isOpen: true, problem: after }))

vi.mock('./sending.ts', () => ({ sending, askAgain, sendChanges: async () => {} }))
vi.mock('../crypto/keyring.ts', async (load) => ({ ...(await load<object>()), haveSameKeys: () => true }))
vi.mock('../device-store.ts', () => ({ openOwnDevice: async () => ({ identifier: vault, keyring: { close: () => {}, body: { recovery: {}, devices: [] }, vault, hash: new Uint8Array(32) } }) }))
vi.mock('../removal-store.ts', () => ({ removals: signal({ leaving: new Set(), takenOut: new Map(), refused: { sure: new Set(), maybe: new Set() } }), pendingRemovals: async () => new Set(), takeUpCut: async () => {} }))
const storage = { findVault: vi.fn(async () => vault), changeCode: vi.fn(), keepOnly: vi.fn() }

beforeEach(() => vi.clearAllMocks())
const prepare = async () => (await import('./new-code.ts')).prepareNewCode(words(), 'https://vault.example.org', { storage })

test('no words are given unless the list of the devices was just read, and it is asked for at once', async () => {
  after = 'away'
  expect(await prepare()).toEqual({ kind: 'away' })
  after = 'failed'
  expect(await prepare(), 'waiting would not have it read').toEqual({ kind: 'unchecked' })
  expect(askAgain).toHaveBeenCalledTimes(2)
  after = 'out'
  expect(await prepare()).toEqual({ kind: 'out' })
  // It was read: only what waits here did not leave.
  for (const problem of [null, 'full', 'clock'] as const) {
    after = problem
    const code = await prepare()
    expect(code.kind).toBe('ready')
    if (code.kind === 'ready') code.close()
  }
})
