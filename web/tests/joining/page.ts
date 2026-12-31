import { inTransaction, done } from '../../src/database.ts'
import { keptKeyrings } from '../../src/device-store.ts'
import { readPairingLink } from '../../src/crypto/pairing-link.ts'
import { readShortCode } from '../../src/crypto/short-code.ts'
import { pendingRemovals } from '../../src/removal-store.ts'
import { meet, MetDevice, type ShownCode } from '../../src/sync/join-by-pairing.ts'

let controller = new AbortController()
let met: MetDevice
let found: ShownCode

const later = setTimeout.bind(window)

const actions = {
  /** Six digits, or why there are none. */
  async meet(shown: string): Promise<string> {
    controller = new AbortController()
    found = shown.startsWith('QORVEL:') ? readPairingLink(shown) : { shortCode: readShortCode(shown)! }
    const given = await meet(found, 'A browser', controller.signal).catch((error: Error) => error.name)
    if (!(given instanceof MetDevice)) return given
    met = given
    return met.code
  },
  join: (userSaidYes?: boolean) => met.join(userSaidYes).catch((error: Error) => (error.name === 'Error' ? error.message : error.name)),
  refuse: () => met.refuse(),
  /** Has the five minutes of the codes read from now on be over after `millis`. */
  shortenLife(millis: number | null) {
    window.setTimeout = ((act: () => void, after = 0, ...given: []) => later(act, millis !== null && after > 200_000 ? millis : after, ...given)) as never
  },
  leave: () => controller.abort(),
  /** Whether what the code held can still be read. */
  isSecretOpen(): boolean {
    try {
      return 'secret' in found && found.secret.read(() => true)
    } catch {
      return false
    }
  },
  /** Has the browser refuse to write a vault, as one that has no space left. */
  fillDisk() {
    const put = IDBObjectStore.prototype.put
    IDBObjectStore.prototype.put = function (this: IDBObjectStore, ...given: Parameters<typeof put>) {
      if (given[1] === 'keyrings') throw new DOMException('no space', 'QuotaExceededError')
      return put.apply(this, given)
    }
  },
  versions: async () => (await keptKeyrings()).map(({ version }) => version),
  pending: async () => [...(await pendingRemovals())],
  names: () => inTransaction('readonly', ['device'], async (store) => (await done(store('device').getAllKeys())).map(String)),
}
export type Actions = typeof actions
Object.assign(window, { actions })
