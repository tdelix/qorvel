// @vitest-environment happy-dom
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { WrongClock } from '../clock.ts'
import { parseIdentifier } from '../crypto/identifier.ts'
import { checkWriting, writeChanges } from '../profiles/lock.ts'
import { attachments } from '../sync/sending.ts'
import { emptyOverlay } from '../shared/shared.mjs'
import type { SealedFile } from './source-file.ts'
import { forgetFile, keepFile } from './source-store.ts'

vi.mock('../journal-store.ts', () => ({ sharedState: async () => emptyOverlay() }))
vi.mock('../profiles/lock.ts', () => ({ checkWriting: vi.fn(), writeChanges: vi.fn() }))
vi.mock('../sync/sending.ts', () => ({ attachments: vi.fn() }))

const [vault, other, identifier] = ['0b', '0c', 'ab'].map((pair) => parseIdentifier(pair.repeat(16))!) as [never, never, never]
const file: SealedFile = {
  vault,
  identifier,
  sealed: new Uint8Array(1),
  attachment: { attachment_id: identifier, attachment_key: 'AA', attachment_sha256: 'AA', attachment_size: 1, attachment_raw_size: 1 },
}
const asked: string[] = []
const storageOf = (its: typeof vault) => ({ vault: its, attachment: async () => null, putAttachment: async () => void asked.push('put'), dropAttachment: async () => void asked.push('drop') })

beforeEach(() => {
  asked.length = 0
  vi.mocked(attachments).mockReturnValue(storageOf(vault))
})
afterEach(() => void vi.resetAllMocks())

test('a file goes to the storage of its own vault alone, and its source is written in that vault or nowhere', async () => {
  await keepFile('Chalet', file)
  expect(asked).toEqual(['put'])
  expect(vi.mocked(checkWriting)).toHaveBeenCalledWith(vault)
  expect(vi.mocked(writeChanges)).toHaveBeenCalledWith(expect.arrayContaining([expect.objectContaining({ field: 'name', value: 'Chalet' })]), vault, { identifier, sealed: file.sealed })
  await forgetFile(file)
  expect(asked.splice(1)).toEqual(['drop'])
  vi.mocked(attachments).mockReturnValue(storageOf(other))
  await expect(keepFile('Chalet', file)).rejects.toThrow()
  await forgetFile(file)
  expect(asked).toEqual(['put'])
  expect(vi.mocked(writeChanges)).toHaveBeenCalledTimes(1)
})

test('a file is not sent when its source could not be written after', async () => {
  vi.mocked(checkWriting).mockRejectedValue(new WrongClock())
  const never = { ...file }
  await expect(keepFile('Chalet', never)).rejects.toThrow(WrongClock)
  await forgetFile(never)
  expect(asked).toEqual([])
})
