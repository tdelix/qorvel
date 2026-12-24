import { randomBytes as random } from 'node:crypto'
import type { RequestListener } from 'node:http'
import type { Bytes } from '../src/crypto/bytes.ts'
import { sha256 } from '../src/crypto/hash.ts'
import type { Identifier } from '../src/crypto/identifier.ts'
import type { Keyring } from '../src/crypto/keyring.ts'
import { PairingHost, type HostAgreement } from '../src/crypto/pairing-host.ts'
import { drawShortCode, shownShortCode } from '../src/crypto/short-code.ts'
import { RecoveryKeys } from '../src/crypto/recovery-keys.ts'
import { recoveryWords } from '../src/crypto/recovery-code.ts'
import { secret } from './crypto/assert.ts'
import { firstKeyring, keyringAfter, member, start, vault, words, type Change } from './crypto/household.ts'

const written = (bytes: Uint8Array) => Buffer.from(bytes).toString('base64url')

type Box = { host: PairingHost; slots: Map<string, Uint8Array>; closing: string | null; enrolment: string | null; agreement: HostAgreement | null; isGone: boolean }

/** A TV of a vault that shows a code, and the storage of that vault, both in the memory of the tests. */
export class Tv {
  /** Everything that was asked, as `PUT /pairing/commitment`: no identifier in it. */
  readonly asked: string[] = []
  /** The storage answers nothing. */
  isAway = false
  /** What the storage gives in the place of the keyring in force. */
  instead: Bytes | null = null
  readonly #self = member('1')
  readonly #origin: () => string
  readonly #keyrings: Bytes[]
  readonly #boxes = new Map<string, Box>()
  readonly #tokens = new Map<string, Identifier>()
  #keyring: Keyring
  #last: Box | null = null
  #guest: Identifier | null = null
  #before: Box | null = null

  private constructor(origin: () => string, first: Bytes, keyring: Keyring) {
    this.#origin = origin
    this.#keyrings = [first]
    this.#keyring = keyring
  }

  static async of(origin: () => string): Promise<Tv> {
    const first = await firstKeyring([member('1')], words('1'))
    return new Tv(origin, first, await start(first, words('1')))
  }

  /** The 24 words of the vault, as written on paper. */
  static readonly words = recoveryWords(secret(words('1'))).join(' ')

  /** The text of the QR code. */
  showCode(origin = this.#origin()): string {
    return this.#show(PairingHost.showingCode({ ...this.#household, origin })).link!
  }

  showShortCode(): string {
    const code = drawShortCode()
    this.#show(PairingHost.showingShortCode(code, { ...this.#household, origin: this.#origin() }))
    return shownShortCode(code)
  }

  /** Goes back to the code before the last one. */
  showAgain(): void {
    this.#last = this.#before
  }
  /** How many tokens are good. */
  get tokens(): number {
    return this.#tokens.size
  }

  /** The six digits that it shows, null as long as nobody answered. */
  get code(): string | null {
    return this.#last?.agreement?.code ?? null
  }
  get guestName(): string | null {
    return this.#last?.agreement?.guestName ?? null
  }
  /** Whether the other device closed the mailbox, or got its token. */
  get isOver(): boolean {
    return this.#last!.isGone
  }
  get devices(): { name: string; isOut: boolean }[] {
    return this.#keyring.body.devices.map(({ name, seen }) => ({ name, isOut: seen !== null }))
  }

  /** The user says on the TV that both codes are the same. */
  async letIn(): Promise<void> {
    const { device, enrolmentTokenHash } = this.#last!.agreement!.accept()
    await this.#sign({ add: [{ device }] })
    this.#guest = device.identifier
    this.#last!.enrolment = written(enrolmentTokenHash)
  }

  /** The user says no on the TV, or leaves its screen. */
  giveUp(): void {
    this.#last!.isGone = true
  }

  /** Lets in a device that is not there: the TV of another room. */
  async letOtherIn(): Promise<void> {
    await this.#sign({ add: [member('2')] })
  }

  /** Takes the active device `name` out of the vault, or the last one that it let in. */
  async takeOut(name?: string): Promise<void> {
    const id = name ? this.#keyring.body.devices.find((device) => device.name === name && !device.seen)!.identifier : this.#guest!
    await this.#sign({ revoke: [{ id }] })
    for (const [token, device] of this.#tokens) if (device === id) this.#tokens.delete(token)
  }

  readonly api: RequestListener = async (request, response) => {
    const path = request.url!.replace('/api/v1', '').replace(/\?.*/, '')
    const parts = path.split('/').slice(1)
    this.asked.push(`${request.method} /${[parts[0], ...parts.slice(2)].join('/')}`)
    if (this.isAway) return void response.destroy()
    const chunks: Buffer[] = []
    for await (const chunk of request) chunks.push(chunk as Buffer)
    const answer = (status: number, body: Uint8Array | object = {}) => void response.writeHead(status).end(status === 204 ? undefined : body instanceof Uint8Array ? body : JSON.stringify(body))
    const token = request.headers.authorization?.replace('Bearer ', '') ?? ''
    const isByWords = token === new RecoveryKeys(secret(words('1'))).storeToken(this.#origin()).read(written)
    if (parts[0] === 'recovery') return isByWords ? answer(200, { vault }) : answer(401, { code: 'token_invalid' })
    if (parts[0] === 'vaults' && isByWords) return this.#ofTheWords(parts, new Uint8Array(Buffer.concat(chunks)), Number(request.headers['if-match']?.replaceAll('"', '')), answer)
    if (parts[0] === 'vaults') return this.#ofTheVault(parts, token, answer)
    const box = this.#boxes.get(parts[1]!)
    const hash = written(sha256(Buffer.from(token, 'base64url')))
    if (parts[2] === 'enrolment') return box && !box.isGone ? this.#enrol(box, hash, answer) : answer(401, { code: 'token_invalid' })
    if (!box || box.isGone) return answer(404, { code: 'not_found' })
    if (request.method === 'DELETE') {
      if (hash !== box.closing) return answer(401, { code: 'token_invalid' })
      box.isGone = true
      return answer(204)
    }
    const slot = parts[2]!
    if (request.method === 'GET') return box.slots.has(slot) ? answer(200, box.slots.get(slot)) : answer(204)
    if (box.slots.has(slot)) return answer(409, { code: 'slot_taken' })
    const message = new Uint8Array(Buffer.concat(chunks))
    box.slots.set(slot, message)
    if (slot === 'commitment') {
      box.closing = request.headers['x-close-token-hash'] as string
      box.slots.set('response', this.spoil(box.host.answer(message)))
    } else box.agreement = box.host.agree(message)
    answer(204)
  }

  /** What the storage does to the answer of the TV on its way. */
  spoil = (response: Bytes): Bytes => response

  get #household() {
    return { vault, devices: this.#keyring.body.devices, self: this.#self.id }
  }

  #show(host: PairingHost): PairingHost {
    this.#before = this.#last
    this.#last = { host, slots: new Map(), closing: null, enrolment: null, agreement: null, isGone: false }
    this.#boxes.set(host.mailbox, this.#last)
    return host
  }

  async #sign(change: Omit<Change, 'by'>): Promise<void> {
    const next = await keyringAfter(this.#keyring, { by: this.#self, ...change })
    this.#keyring = (await this.#keyring.openNext(next, this.#self.reader))!
    this.#keyrings.push(next)
  }

  #enrol(box: Box, hash: string, answer: (status: number, body?: object) => void): void {
    if (box.enrolment === null) return answer(202)
    if (box.enrolment !== hash) return answer(401, { code: 'token_invalid' })
    box.isGone = true
    const token = random(32).toString('base64url')
    this.#tokens.set(token, this.#guest!)
    answer(201, { deviceToken: token })
  }

  async #ofTheWords(parts: string[], body: Bytes, version: number, answer: (status: number, body?: object) => void): Promise<void> {
    if (parts[2] === 'devices') {
      const token = random(32).toString('base64url')
      this.#guest = (JSON.parse(new TextDecoder().decode(body)) as { device: Identifier }).device
      this.#tokens.set(token, this.#guest)
      return answer(201, { deviceToken: token })
    }
    this.#keyring = (await this.#keyring.openNext(body, this.#self.reader))!
    this.#keyrings.splice(version, Infinity, body)
    answer(204)
  }

  #ofTheVault(parts: string[], token: string, answer: (status: number, body?: Uint8Array | object) => void): void {
    if (parts[1] !== vault || !this.#tokens.has(token)) return answer(401, { code: 'token_invalid' })
    if (parts[2] === 'entries') return answer(200, { entries: [], cursor: '1', more: false, snapshot: null })
    if (parts[2] === 'devices') {
      for (const [one, device] of this.#tokens) if (device === parts[3]) this.#tokens.delete(one)
      return answer(204)
    }
    const keyring = parts[3] ? this.#keyrings[Number(parts[3]) - 1] : (this.instead ?? this.#keyrings.at(-1))
    return keyring ? answer(200, keyring) : answer(404, { code: 'not_found' })
  }
}
