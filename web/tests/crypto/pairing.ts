import { concat, hex, type Bytes } from '../../src/crypto/bytes.ts'
import { sha256 } from '../../src/crypto/hash.ts'
import { recoveryIdentifier } from '../../src/crypto/identifier.ts'
import type { KeyringDevice } from '../../src/crypto/keyring-body.ts'
import { commitmentTo, confirmationCode, describe, mailboxOf, publicBytes, readDescribed, transcriptOf, type PairingDevice } from '../../src/crypto/pairing.ts'
import { PairingAttempt } from '../../src/crypto/pairing-attempt.ts'
import { PairingGuest, type GuestAgreement } from '../../src/crypto/pairing-guest.ts'
import { PairingHost } from '../../src/crypto/pairing-host.ts'
import { readPairingLink } from '../../src/crypto/pairing-link.ts'
import { drawShortCode, readShortCode, shownShortCode } from '../../src/crypto/short-code.ts'
import { x25519PublicKey } from '../../src/crypto/x25519.ts'
import { bytes, equal, group, identifier, keysGiven, refused, secret, secretsLeft, secretsWiped, throws, type Checks, type Vectors } from './assert.ts'

type Case = Vectors['pairing'][number]
type Device = Case['host']

const cases = () => group('pairing')
/** One attempt with a QR code, one without. */
const oneOfEach = () => [1, 3].map((kind) => cases().find((case_) => case_.case === kind)!)

const deviceOf = ({ id, name, platform, x25519, ed25519 }: Device): PairingDevice => ({ identifier: identifier(id), name, platform, sealingKey: bytes(x25519), signingKey: bytes(ed25519) })
const inKeyring = (device: Device): KeyringDevice => ({ ...deviceOf(device), addedBy: recoveryIdentifier, seen: null, later: {} })
const revoked = (device: Device): KeyringDevice => ({ ...inKeyring(device), seen: { max: 1, gaps: [] } })
const originOf = ({ origin }: Case) => origin || null
const shortCodeOf = ({ shortCode }: Case) => readShortCode(shortCode!)!

/** Gives the bytes of the vectors in their order, and keeps them in `drawn`: what takes them over wipes them there too. */
function draws(all: string[], drawn: Bytes[]): (size: number) => Bytes {
  const left = [...all]
  return (size) => {
    const next = bytes(left.shift() ?? '')
    equal(next.length, size, 'the size of a draw')
    drawn.push(next)
    return next
  }
}

function hostOf(case_: Case, others: KeyringDevice[] = [], drawn: Bytes[] = []): PairingHost {
  const vault = { vault: identifier(case_.vault), devices: [inKeyring(case_.host), ...others], self: identifier(case_.host.id) }
  const random = draws(case_.hostRandom, drawn)
  return case_.link ? PairingHost.showingCode({ ...vault, origin: case_.origin }, random) : PairingHost.showingShortCode(shortCodeOf(case_), { ...vault, origin: originOf(case_) }, random)
}

function guestOf(case_: Case, drawn: Bytes[] = []): PairingGuest {
  const [self, random] = [deviceOf(case_.guest), draws(case_.guestRandom, drawn)]
  return case_.link ? PairingGuest.scan(readPairingLink(case_.link), self, random) : PairingGuest.typing(shortCodeOf(case_), originOf(case_), self, random)
}

const over = (what: string, act: () => unknown) => throws('Error', what, act)

export const pairingChecks: Checks = {
  'the same draws give the messages of the vectors, and one code on both sides'() {
    for (const case_ of cases()) {
      const host = hostOf(case_)
      const guest = guestOf(case_)
      equal([host.link, host.mailbox, guest.mailbox, guest.origin ?? ''], [case_.link ?? null, case_.mailbox, case_.mailbox, case_.origin], case_.name)
      equal(guest.commitment, case_.commitment, case_.name)
      const response = host.answer(guest.commitment)
      equal(response, case_.response, case_.name)
      const reveal = guest.reveal(response)
      equal(reveal, case_.reveal, case_.name)

      const [onHost, onGuest] = [host.agree(reveal), guest.agree()]
      equal([onHost.code, onGuest.code, onHost.guestName], [case_.code, case_.code, case_.guest.name], case_.name)
      const { device, enrolmentTokenHash } = onHost.accept()
      const { identifier: id, name, platform, sealingKey, signingKey, addedBy, seen } = device
      equal({ id, name, platform, x25519: hex(sealingKey), ed25519: hex(signingKey), addedBy, seen }, { ...case_.guest, addedBy: case_.host.id, seen: null }, case_.name)
      equal(enrolmentTokenHash, case_.enrolmentTokenSha256, case_.name)

      equal(onGuest.asksUser, case_.case === 3, case_.name)
      const joined = onGuest.join(onGuest.asksUser)
      equal([joined.vault, joined.host.identifier, hex(joined.host.sealingKey), hex(joined.host.signingKey)], [case_.vault, case_.host.id, case_.host.x25519, case_.host.ed25519], case_.name)
      equal(joined.enrolmentToken, case_.enrolmentToken, case_.name)
    }
    equal([cases().map((case_) => case_.case), cases().some(({ code }) => code.startsWith('0'))], [[1, 1, 3, 3], true], 'cases, and a code that keeps its first zeros')
  },

  'the transcript is that of the vectors'() {
    for (const case_ of cases()) {
      const isShort = case_.case === 3
      const transcript = transcriptOf({
        place: { case: isShort ? 'shortCode' : 'qr', mailbox: identifier(case_.mailbox) },
        vault: identifier(case_.vault),
        origin: case_.origin,
        hostKey: x25519PublicKey(secret(case_.hostRandom[isShort ? 0 : 1]!)),
        hostNonce: bytes(case_.hostRandom[isShort ? 1 : 3]!),
        guestKey: x25519PublicKey(secret(case_.guestRandom[0]!)),
        host: deviceOf(case_.host),
        described: describe(deviceOf(case_.guest)),
      })
      equal(transcript, case_.transcript, case_.name)
      equal([confirmationCode(transcript), hex(transcript)], [case_.code, case_.transcript], case_.name)
    }
  },

  async 'a QR code that is not one is refused by its own check'() {
    const links = group('pairingLinkRefused')
    equal([links.length, [...new Set(links.map(({ error }) => error))].sort()], [21, ['content', 'length', 'publicKey', 'version']], 'cases and checks')
    for (const { name, link, error } of links) await refused(error, name, () => PairingGuest.scan(readPairingLink(link), deviceOf(cases()[0]!.guest)))
  },

  async 'a message that is not the right one is refused by its own check, and ends the attempt'() {
    const all = group('pairingRefused')
    equal(all.length, 121, 'cases')
    for (const kind of [1, 3]) {
      const ofKind = all.filter(({ pairing }) => cases()[pairing]!.case === kind)
      equal([...new Set(ofKind.map(({ error }) => error))].sort(), ['commitment', 'content', 'decryption', 'known', 'length', 'publicKey', 'version'], `checks of case ${kind}`)
      equal([...new Set(ofKind.map(({ step }) => step))].sort(), ['commitment', 'response', 'reveal'], `steps of case ${kind}`)
    }
    for (const case_ of all) {
      const pairing = cases()[case_.pairing]!
      const what = `${case_.step}: ${case_.name}`
      const message = bytes(case_.message)
      if (case_.step === 'response') {
        const guest = guestOf(pairing)
        await refused(case_.error, what, () => guest.reveal(message))
        await over(what, () => guest.reveal(bytes(pairing.response)))
        await over(what, () => guest.agree())
        continue
      }
      const host = hostOf(pairing, (case_.known ?? []).map(inKeyring))
      if (case_.step === 'reveal') {
        host.answer(bytes(case_.commitment ?? pairing.commitment))
        await refused(case_.error, what, () => host.agree(message))
      } else {
        await refused(case_.error, what, () => host.answer(message))
        await over(what, () => host.answer(bytes(pairing.commitment)))
      }
      await over(what, () => host.agree(bytes(pairing.reveal)))
    }
  },

  'someone in the middle makes the codes differ'() {
    const attacks = group('pairingInTheMiddle')
    equal([...new Set(attacks.map(({ pairing }) => cases()[pairing]!.case))].sort(), [1, 3], 'cases attacked')
    for (const { name, pairing, toHost, toGuest, hostCode, guestCode } of attacks) {
      const [host, guest] = [hostOf(cases()[pairing]!), guestOf(cases()[pairing]!)]
      host.answer(bytes(toHost[0]!))
      const onHost = host.agree(bytes(toHost[1]!))
      guest.reveal(bytes(toGuest))
      equal([onHost.code, guest.agree().code, hostCode === guestCode], [hostCode, guestCode, false], name)
    }
  },

  async 'a revoked device does not pair again under what it had'() {
    for (const case_ of oneOfEach()) {
      const host = hostOf(case_, [revoked(case_.guest)])
      host.answer(bytes(case_.commitment))
      await refused('known', case_.name, () => host.agree(bytes(case_.reveal)))
    }
  },

  async 'each step is taken once and in its order'() {
    for (const case_ of oneOfEach()) {
      const [host, guest] = [hostOf(case_), guestOf(case_)]
      await over('a reveal before the commitment', () => host.agree(bytes(case_.reveal)))
      const response = host.answer(bytes(case_.commitment))
      await over('a second commitment', () => host.answer(bytes(case_.commitment)))
      await over('a code before the reveal', () => guest.agree())
      const reveal = guest.reveal(response)
      await over('a second response', () => guest.reveal(response))
      host.agree(reveal)
      guest.agree()
      await over('a second reveal', () => host.agree(reveal))
      await over('a second code', () => guest.agree())
    }
  },

  async 'an attempt given up goes no further and leaves no token'() {
    for (const case_ of oneOfEach()) {
      const host = hostOf(case_)
      host.answer(bytes(case_.commitment))
      host.close()
      await over('given up by the host', () => host.agree(bytes(case_.reveal)))
      const guest = guestOf(case_)
      guest.close()
      await over('given up by the guest', () => guest.reveal(bytes(case_.response)))
      const revealed = guestOf(case_)
      revealed.reveal(bytes(case_.response))
      equal(secretsWiped(() => revealed.close()).includes(case_.enrolmentToken), true, 'the token of an attempt given up')
      await over('given up after the reveal', () => revealed.agree())
      const agreed = guestOf(case_)
      agreed.reveal(bytes(case_.response))
      const agreement = agreed.agree()
      agreement.close()
      await over('given up once agreed', () => agreement.join(true).enrolmentToken.read(hex))
    }
  },

  async 'nothing secret stays when an attempt is over'() {
    const isWiped = (key: Uint8Array) => key.every((byte) => byte === 0)
    for (const case_ of oneOfEach()) {
      const wrong = (step: string) => bytes(group('pairingRefused').find((one) => cases()[one.pairing] === case_ && one.step === step && one.error === 'decryption')?.message ?? '')
      const endsOfHost: [string, (host: PairingHost) => unknown][] = [
        ['agreed', (host) => host.agree(bytes(case_.reveal))],
        ['refused', (host) => refused('decryption', case_.name, () => host.agree(wrong('reveal')))],
        ['given up', (host) => host.close()],
      ]
      for (const [name, end] of endsOfHost) {
        const drawn: Bytes[] = []
        const host = hostOf(case_, [], drawn)
        host.answer(bytes(case_.commitment))
        // With a QR code, the mailbox comes first and the secret of the code after the key.
        const secrets = case_.link ? drawn.slice(1, 3) : drawn.slice(0, 1)
        equal(secrets.map(isWiped), secrets.map(() => false), `${name}, before`)
        const left = await keysGiven(async () => end(host))
        equal([...secrets, ...left].every(isWiped), true, name)
        if (case_.link) await over(name, () => host.link)
      }
      const endsOfGuest: [string, (guest: PairingGuest) => unknown][] = [
        ['revealed', (guest) => guest.reveal(bytes(case_.response))],
        ['refused', (guest) => refused(case_.link ? 'decryption' : 'length', case_.name, () => guest.reveal(wrong('response')))],
        ['given up', (guest) => guest.close()],
      ]
      for (const [name, end] of endsOfGuest) {
        const drawn: Bytes[] = []
        const guest = guestOf(case_, drawn)
        equal(isWiped(drawn[0]!), false, `${name}, before`)
        const left = await keysGiven(async () => end(guest))
        equal([drawn[0]!, ...left].every(isWiped), true, name)
      }
    }
    const link = readPairingLink(cases()[0]!.link!)
    await throws('RangeError', 'a device without a name', () => PairingGuest.scan(link, { ...deviceOf(cases()[0]!.guest), name: '' }))
    await over('the secret of its code', () => link.secret.read(hex))
  },

  async 'every secret computed on the way is wiped, whether it works or not'() {
    for (const case_ of oneOfEach()) {
      const known = [inKeyring({ ...case_.guest, id: 'ee'.repeat(16) })]
      const whole = async (others: KeyringDevice[], isGivenUp: boolean) => {
        const [host, guest] = [hostOf(case_, others), guestOf(case_)]
        const reveal = guest.reveal(host.answer(guest.commitment))
        if (others.length > 0) await refused('known', case_.name, () => host.agree(reveal))
        else host.agree(reveal)
        if (isGivenUp) return guest.close()
        return guest.agree().join(true).enrolmentToken
      }
      equal(await secretsLeft(() => whole([], false)), [], `${case_.name}, agreed`)
      equal(await secretsLeft(() => whole([], true)), [], `${case_.name}, given up after the reveal`)
      equal(await secretsLeft(() => whole(known, true)), [], `${case_.name}, refused`)
    }
  },

  async 'a name that shows nothing, or something else, is refused of a peer and of this device'() {
    const device = deviceOf(cases()[0]!.host)
    const written = (text: string) => {
      const encoded = new TextEncoder().encode(text)
      return concat(Uint8Array.of(0, encoded.length), encoded)
    }
    for (const { name: what, text, isShown } of group('pairingTexts')) {
      for (const [name, platform] of [[text, 'web'], ['Phone', text]] as const) {
        const described = concat(publicBytes(device), written(name), written(platform))
        if (isShown) {
          const read = readDescribed(described)
          equal([read.name, read.platform], [name, platform], what)
          equal(hex(describe({ ...device, name, platform })), hex(described), what)
        } else {
          await refused('content', what, () => readDescribed(described))
          await throws('RangeError', what, () => describe({ ...device, name, platform }))
        }
      }
    }
  },

  async 'what was not committed to is refused before it is read, and a name comes out as it was hashed'() {
    const case_ = cases().find((one) => one.case === 3)!
    /** A reveal of `described` by whoever holds the key of the guest. */
    const revealOf = (described: Bytes, committed: Bytes, response: Bytes) => {
      const attempt = new PairingAttempt({ case: 'shortCode', mailbox: identifier(case_.mailbox) }, secret(case_.guestRandom[0]!), secret(''))
      const hostKey = x25519PublicKey(secret(case_.hostRandom[0]!))
      return attempt.exchange(hostKey, attempt.publicKey).sealReveal(attempt.publicKey, described, committed, response, bytes(case_.guestRandom[1]!))
    }
    const place = { case: 'shortCode', mailbox: identifier(case_.mailbox) } as const
    const guestKey = x25519PublicKey(secret(case_.guestRandom[0]!))
    const good = describe(deviceOf(case_.guest))
    const nameless = good.slice()
    nameless[80 + 2] = 0

    const host = hostOf(case_)
    const response = host.answer(bytes(case_.commitment))
    await refused('commitment', 'no text, and not committed to', () => host.agree(revealOf(nameless, bytes(case_.commitment).slice(1), response)))

    const marked = describe({ ...deviceOf(case_.guest), name: 'Te\u0301le\u0301phone' })
    const committed = commitmentTo(place, guestKey, marked)
    const other = hostOf(case_)
    const answered = other.answer(Uint8Array.from([1, ...committed]))
    equal(other.agree(revealOf(marked, committed, answered)).guestName, 'Te\u0301le\u0301phone', 'a name whose accents stand apart')
  },

  'two attempts share nothing and still agree'() {
    const case_ = cases()[0]!
    const vault = { vault: identifier(case_.vault), origin: case_.origin, devices: [inKeyring(case_.host)], self: identifier(case_.host.id) }
    const seen = [1, 2].flatMap(() => {
      const host = PairingHost.showingCode(vault)
      const guest = PairingGuest.scan(readPairingLink(host.link!), deviceOf(case_.guest))
      const made = [host.link!, host.mailbox, hex(guest.commitment)]
      const [onHost, onGuest] = [host.agree(guest.reveal(host.answer(guest.commitment))), guest.agree()]
      equal(onHost.code, onGuest.code, 'the codes')
      equal(onHost.accept().enrolmentTokenHash, onGuest.join().enrolmentToken.read((token) => hex(sha256(token))), 'the tokens')
      return made
    })
    equal(new Set(seen).size, 6, 'what differs')
  },

  async 'without a QR code, neither the token nor the vault comes out before a yes on the new device'() {
    const case_ = cases().find((one) => one.case === 3)!
    const guest = guestOf(case_)
    guest.reveal(bytes(case_.response))
    const agreement = guest.agree()
    equal(agreement.asksUser, true, 'a yes is asked')
    for (const notYes of [[], [false], [1], ['yes'], [{}]]) await over('no yes', () => agreement.join(...(notYes as Parameters<GuestAgreement['join']>)))
    // Nothing else of it leads there.
    equal([Object.getOwnPropertyNames(agreement), Object.getOwnPropertyNames(guest)], [[], ['origin']], 'what can be read')
    equal(agreement.join(true).enrolmentToken, case_.enrolmentToken, 'after the yes')
  },

  'no message without a QR code holds the token, its hash or a private key'() {
    for (const case_ of cases().filter((one) => one.case === 3)) {
      const messages = case_.commitment + case_.response + case_.reveal
      const secrets = [case_.enrolmentToken, case_.enrolmentTokenSha256, case_.hostRandom[0]!, case_.guestRandom[0]!]
      equal(secrets.filter((value) => messages.includes(value)), [], case_.name)
    }
  },

  'a short code is read as people type it'() {
    for (const { name, typed, code, mailbox } of group('pairingShortCode')) {
      const read = readShortCode(typed)!
      equal([read, shownShortCode(read), mailboxOf(read)], [code, `${code.slice(0, 5)} ${code.slice(5)}`, mailbox], name)
    }
    for (const { name, typed } of group('pairingShortCodeRefused')) equal(readShortCode(typed), null, name)
    // White space for a browser, not for the app.
    equal(readShortCode('\ufeffABCDE23456'), null, 'a byte order mark')
  },

  'a drawn short code uses every character alike'() {
    const drawn = Array.from({ length: 16 }, (_, row) => drawShortCode((size) => Uint8Array.from({ length: size }, (_, at) => 10 * row + at))).join('')
    const counts = new Map<string, number>()
    for (const character of drawn) counts.set(character, (counts.get(character) ?? 0) + 1)
    equal([[...counts.keys()].sort().join(''), [...new Set(counts.values())]], ['23456789ABCDEFGHJKLMNPQRSTUVWXYZ', [5]], 'characters')
    const code = drawShortCode()
    equal([readShortCode(shownShortCode(code)), code === drawShortCode()], [code, false], 'read again, and another')
  },

  async 'a device that nobody would accept is not sent'() {
    const device = deviceOf(cases()[0]!.guest)
    for (const text of ['', 'a'.repeat(65), 'é'.repeat(33), 'a\nb', 'a\u007fb', 'a\u0085b', 'a\u2028b', 'a\u202eb', 'a\u2066b', '\ud83d']) {
      await throws('RangeError', JSON.stringify(text), () => describe({ ...device, name: text }))
      await throws('RangeError', JSON.stringify(text), () => describe({ ...device, platform: text }))
    }
    describe({ ...device, name: '👩‍👩‍👧 é', platform: 'a'.repeat(64) })
    await throws('RangeError', 'the recovery keys', () => describe({ ...device, identifier: recoveryIdentifier }))
    await throws('RangeError', 'a key of low order', () => describe({ ...device, sealingKey: new Uint8Array(32) }))
    await throws('RangeError', 'one key for both uses', () => describe({ ...device, signingKey: device.sealingKey }))
    await throws('RangeError', 'a short key', () => describe({ ...device, signingKey: new Uint8Array(31) }))
  },

  async 'only an active device of the vault adds another, on a storage with a true address'() {
    const case_ = cases()[0]!
    const vault = { vault: identifier(case_.vault), origin: case_.origin, self: identifier(case_.host.id) }
    for (const wrong of [{ devices: [] }, { devices: [revoked(case_.host)] }, { devices: [{ ...inKeyring(case_.host), sealingKey: new Uint8Array(32) }] }, { devices: [inKeyring(case_.host)], origin: 'https://Vault.example.org' }]) {
      await throws('RangeError', 'with a QR code', () => PairingHost.showingCode({ ...vault, ...wrong }))
      await throws('RangeError', 'with a short code', () => PairingHost.showingShortCode(drawShortCode(), { ...vault, ...wrong }))
    }
    await throws('RangeError', 'the guest', () => PairingGuest.typing(drawShortCode(), 'https://vault.example.org/', deviceOf(case_.guest)))
  },

  'no text shows a code or a secret'() {
    for (const case_ of oneOfEach()) {
      const [host, guest] = [hostOf(case_), guestOf(case_)]
      const objects: unknown[] = [host, guest, ...(case_.link ? [readPairingLink(case_.link).secret] : [])]
      const [onHost, onGuest] = [host.agree(guest.reveal(host.answer(guest.commitment))), guest.agree()]
      objects.push(onHost, onGuest, onGuest.join(true))
      const shown = objects.map((value) => `${value} ${JSON.stringify(value)}`).join()
      const secrets = [case_.code, case_.enrolmentToken, case_.link, case_.guest.name].filter((value) => value !== undefined)
      equal(secrets.filter((value) => shown.includes(value)), [], case_.name)
    }
  },
}
