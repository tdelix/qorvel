import { concat, hex, type Bytes } from '../../src/crypto/bytes.ts'
import { signerOf } from '../../src/crypto/ed25519.ts'
import { sha256 } from '../../src/crypto/hash.ts'
import { attachmentTiers, pad } from '../../src/crypto/padding.ts'
import { sealSigned, signedEpoch } from '../../src/crypto/signed.ts'
import { openSnapshotHeader, openSnapshotState, type SnapshotHeader } from '../../src/crypto/snapshot.ts'
import { sodium } from '../../src/crypto/sodium.ts'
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
