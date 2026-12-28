import { concat, hex, type Bytes } from '../../src/crypto/bytes.ts'
import { signerOf } from '../../src/crypto/ed25519.ts'
import { sha256 } from '../../src/crypto/hash.ts'
import { attachmentTiers, pad } from '../../src/crypto/padding.ts'
import { sealSigned, signedEpoch } from '../../src/crypto/signed.ts'
import { openSnapshotHeader, openSnapshotState, sealSnapshot, snapshotBody, type SnapshotHeader } from '../../src/crypto/snapshot.ts'
import { sodium } from '../../src/crypto/sodium.ts'
import type { SeenCounters } from '../../src/crypto/keyring-body.ts'
import { wrapFileKey } from '../../src/crypto/wrapped-key.ts'
import { bytes, equal, group, identifier, refused, secret, secretsLeft, type Checks, type Vectors } from './assert.ts'

type Case = Vectors['snapshot'][number] | Vectors['snapshotRefused'][number]

/** The attachment of a case, short enough to stand in one chunk. */
function sealedState({ vault, attachment, fileKey, stream, gzip }: Case): Bytes {
  const ad = concat(new TextEncoder().encode('qorvel/v1/blob'), bytes(vault), bytes(attachment))
  const state = sodium.crypto_secretstream_xchacha20poly1305_init_pull(bytes(stream), bytes(fileKey))
  return concat(Uint8Array.of(1), bytes(stream), sodium.crypto_secretstream_xchacha20poly1305_push(state, pad(bytes(gzip), attachmentTiers), ad, 3))
}

const openHeader = (case_: Case, header: Bytes = bytes(case_.header)): SnapshotHeader =>
  openSnapshotHeader(header, identifier(case_.vault), secret(case_.vaultKey), (asked) => (asked === case_.author ? bytes(case_.authorPublic) : null))
const openState = (case_: Case, header: SnapshotHeader) => openSnapshotState(sealedState(case_), header, identifier(case_.vault), secret(case_.vaultKey))

export const snapshotChecks: Checks = {
  async 'the snapshots of the vectors are read'() {
    const cases = group('snapshot')
    equal(cases.length, 3, 'cases')
    for (const case_ of cases) {
      equal(sha256(sealedState(case_)), case_.sha256, case_.name)
      equal(signedEpoch(bytes(case_.header)), case_.epoch, case_.name)
      const header = openHeader(case_)
      equal([header.epoch, header.author, header.attachment.identifier], [case_.epoch, case_.author, case_.attachment], case_.name)
      equal(Object.fromEntries(header.covered), case_.covered, case_.name)
      equal(await openState(case_, header), case_.state, case_.name)
    }
  },

  async 'the snapshots of the vectors are written, byte for byte'() {
    for (const case_ of group('snapshot')) {
      const { vaultKey, fileKey, attachment, epoch, name } = case_
      const place = { vault: identifier(case_.vault), identifier: identifier(attachment) }
      const [size, rawSize] = [bytes(case_.gzip).length, new TextEncoder().encode(JSON.stringify(case_.state)).length]
      const reference = { ...place, wrappedKey: wrapFileKey(secret(fileKey), secret(vaultKey), place, epoch, bytes(case_.keyNonce)), facts: { sha256: bytes(case_.sha256), size, rawSize } }
      const covered = new Map(Object.entries(case_.covered).map(([device, seen]) => [identifier(device), seen as SeenCounters]))
      const body = snapshotBody(identifier(case_.author), covered, reference)
      equal(hex(body), case_.body, name)
      equal(hex(await sealSigned(body, 'qorvel/v1/snapshot', { ...place, epoch }, secret(vaultKey), signerOf(secret(case_.authorSeed)), bytes(case_.nonce))), case_.header, name)
    }
  },

  async 'a snapshot that is made here is read back, and its key is wiped'() {
    const case_ = group('snapshot')[0]!
    const [vault, author] = [identifier(case_.vault), identifier(case_.author)]
    const covered = new Map([[author, { max: 3, gaps: [[2, 2]] } satisfies SeenCounters]])
    const seal = (state: object[]) => sealSnapshot({ vault, epoch: 2, vaultKey: secret(case_.vaultKey) }, author, signerOf(secret(case_.authorSeed)), covered, state)
    const state = case_.state as object[]
    let made!: Awaited<ReturnType<typeof seal>>
    const left = await secretsLeft(async () => void (made = await seal(state)))
    equal(left.filter((key) => key !== case_.vaultKey && key !== case_.authorSeed), [], 'keys')
    const header = openHeader(case_, made.header)
    equal([header.attachment.identifier, header.epoch, Object.fromEntries(header.covered)], [made.identifier, 2, Object.fromEntries(covered)], 'header')
    equal(await openSnapshotState(made.sealed, header, vault, secret(case_.vaultKey)), state, 'state')
    await refused('tooLarge', 'over 32 MiB', () => seal([{ record: 'x'.repeat(32 * 1_048_576) }]))
  },

  async 'what is not a snapshot of the vault is refused by its own check'() {
    const cases = group('snapshotRefused')
    equal(cases.length, 33, 'cases')
    for (const case_ of cases) {
      if (case_.at === 'header') await refused(case_.error, case_.name, () => openHeader(case_))
      else {
        const header = openHeader(case_)
        await refused(case_.error, case_.name, () => openState(case_, header))
      }
    }
  },

  async 'the key of a state is wiped, read or refused'() {
    for (const case_ of [...group('snapshot'), ...group('snapshotRefused').filter(({ at }) => at === 'state')]) {
      const left = await secretsLeft(async () => {
        await openState(case_, openHeader(case_)).catch(() => {})
      })
      // The vault keys stay the caller's to close.
      equal(left.filter((key) => key !== case_.vaultKey), [], case_.name)
    }
  },

  async 'a header says its sizes as every device can hold them'() {
    const case_ = group('snapshot')[0]!
    const body = JSON.parse(new TextDecoder().decode(bytes(case_.body))) as { attachment: object }
    const place = { vault: identifier(case_.vault), identifier: identifier(case_.attachment), epoch: case_.epoch }
    const saying = (sizes: object) =>
      sealSigned(new TextEncoder().encode(JSON.stringify({ ...body, attachment: { ...body.attachment, ...sizes } })), 'qorvel/v1/snapshot', place, secret(case_.vaultKey), signerOf(secret(case_.authorSeed)))
    equal(hex(await openHeader(case_, await saying({})).attachment.facts.sha256), case_.sha256, 'as it is')
    const largest = openHeader(case_, await saying({ size: 2 ** 31 - 1 }))
    await refused('tooLarge', 'over 50 MiB', () => openState(case_, largest))
    const [longer, negative] = [await saying({ size: 2 ** 31 }), await saying({ rawSize: -1 })]
    await refused('content', 'one byte more', () => openHeader(case_, longer))
    await refused('content', 'less than nothing', () => openHeader(case_, negative))
  },
}
