import { sha256 } from '../../src/crypto/hash.ts'
import { Keyring } from '../../src/crypto/keyring.ts'
import { recipientOf } from '../../src/crypto/x25519.ts'
import { openEntries, type JournalWarning } from '../../src/sync/entry-reader.ts'
import { isThere, waitingFor, type LaterKey } from '../../src/sync/later-key.ts'
import { bytes, equal, group, identifier, secret, type Checks, type Vectors } from './assert.ts'

export type LaterKeyCase = Vectors['laterKey'][number]
export const readerOf = ({ reader, x25519Private }: LaterKeyCase) => ({ identifier: identifier(reader), recipient: recipientOf(secret(x25519Private)) })
export const vaultOfCases = () => identifier(group('keyring')[0]!.vault)
export const sealedKeyrings = () => group('keyring').map(({ sealed }) => bytes(sealed))

export const laterKeyChecks: Checks = {
  async 'what is under a later vault key waits, and the journal is read again from there once a keyring has it'() {
    for (const case_ of group('laterKey')) {
      let [position, waiting]: [string | null, LaterKey | null] = [null, null]
      const seen = new Set<string>()
      for (const { held, from, read, refused, waits } of case_.steps) {
        const what = `${case_.name}, version ${held}`
        const sealed = sealedKeyrings()[held - 1]!
        const keyring = await Keyring.reopen(sealed, sha256(sealed), vaultOfCases(), readerOf(case_))
        if (isThere(waiting, keyring.epoch)) [position, waiting] = [waiting.position, null]
        equal(Number(position), from, what)
        const warnings: JournalWarning[] = []
        const counted: string[] = []
        for (const [index, page] of case_.pages.entries()) {
          if (index < from) continue
          const opened = openEntries(page.map(bytes), { keyring, covered: new Map(), isKeyringLast: true, warn: (warning) => warnings.push(warning) })!
          if (opened.laterEpoch !== null) waiting = waitingFor(waiting, opened.laterEpoch, position, 0)
          counted.push(...opened.read.map(({ author, counter }) => `${author} ${counter}`).filter((name) => !seen.has(name)))
          counted.forEach((name) => seen.add(name))
          position = String(index + 1)
        }
        keyring.close()
        equal(counted.sort(), read.map(({ author, counter }) => `${author} ${counter}`).sort(), what)
        equal(warnings.includes('refusedEntry'), refused, what)
        equal(waiting && { page: Number(waiting.position), epoch: waiting.epoch }, waits, what)
      }
    }
  },
}
