import { recoveryIdentifier, type Identifier } from '../crypto/identifier.ts'
import type { KeyringDevice } from '../crypto/keyring-body.ts'
import type { Keyring } from '../crypto/keyring.ts'
import { text } from '../language.ts'
import { unquoted } from '../pair/shown-name.ts'

/** A device of the vault as it is shown. `addedBy` is the one that let it in, or the 24 words. */
export type Member = Pick<KeyringDevice, 'identifier' | 'name' | 'platform' | 'addedBy'> & { isOut: boolean }

/** `members` in the order they came, those that lost their place included; `here` is this browser. */
export type Vault = { identifier: Identifier; here: Identifier; members: Member[] }

export const vaultOf = ({ vault, body }: Keyring, here: Identifier): Vault => ({
  identifier: vault,
  here,
  members: body.devices.map(({ identifier, name, platform, addedBy, seen }) => ({ identifier, name: unquoted(name), platform, addedBy, isOut: seen !== null })),
})

/**
 * Those that have their place still and owe it to `device`, or to one that this one let in: when it was in the wrong hands, they are to be looked at too. Nothing is looked for past `own`, a place that
 * the user vouches for: what it let in itself is owed to nobody else.
 */
export function letInBy<One extends Pick<Member, 'identifier' | 'addedBy' | 'isOut'>>(device: Identifier, { here, members }: { here: Identifier | null; members: readonly One[] }, own: Identifier | null = null): One[] {
  const from = new Set([device])
  // Each round adds one at least, or is the last.
  for (let size = 0; size < from.size; ) {
    size = from.size
    for (const { identifier, addedBy } of members) if (identifier !== own && from.has(addedBy)) from.add(identifier)
  }
  return members.filter(({ identifier, isOut }) => !isOut && identifier !== device && identifier !== here && from.has(identifier))
}

/** What the keyring says of a browser. */
export const isBrowser = ({ platform }: Pick<Member, 'platform'>): boolean => platform === 'web'

/** Who let it in, null when the vault does not say. */
export function addedBy({ addedBy }: Member, { members }: Vault): string | null {
  if (addedBy === recoveryIdentifier) return text('vault_devices_added_by_words')
  const by = members.find(({ identifier }) => identifier === addedBy)
  return by ? text('vault_devices_added_by', by.name) : null
}

/** Whether another one that has its place would be taken for it at a glance. */
export const hasLike = (device: Member, { members }: Vault): boolean => {
  const plain = ({ name }: Member) => name.trim().toLowerCase()
  return members.some((other) => !other.isOut && other.identifier !== device.identifier && plain(other) === plain(device))
}
