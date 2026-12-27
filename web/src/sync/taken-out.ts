import type { Identifier } from '../crypto/identifier.ts'
import type { KeyringBody, KeyringDevice } from '../crypto/keyring-body.ts'

/**
 * This browser lost its place by the hand of the device `by`, which may be in the wrong ones: `suspects` are those that still have theirs among it and those that it let in, itself or by another one.
 * `letInBy` is the first one that still has its place among those that `by` owes its own to, whoever let it in and lost its place since being looked past: it may have used `by` to be out of
 * sight. It may as well be a device of the home, whose guest was stolen: it is no suspect, and is for the user to answer for.
 */
export type TakenOut = { by: KeyringDevice; suspects: ReadonlySet<Identifier>; letInBy: Identifier | null }

/**
 * What `body` says of whoever the device `own` was taken out by, `remover`. Null when the 24 words did, that nobody else has, or a device that it does not name. Nothing is looked for
 * past `own`: neither those that it let in itself, nor who let it in.
 */
export function takenOutBy(remover: Identifier, own: Identifier, { devices }: KeyringBody): TakenOut | null {
  const by = devices.find(({ identifier }) => identifier === remover)
  if (!by) return null
  const from = new Set([remover])
  // Each round adds one at least, or is the last.
  for (let size = 0; size < from.size; ) {
    size = from.size
    for (const { identifier, addedBy } of devices) if (identifier !== own && from.has(addedBy)) from.add(identifier)
  }
  const suspects = new Set(devices.filter(({ identifier, seen }) => !seen && from.has(identifier)).map(({ identifier }) => identifier))
  const letInBy = activeBehind(by, own, devices)?.identifier
  return { by, suspects, letInBy: letInBy && !suspects.has(letInBy) ? letInBy : null }
}

/** The first active one of those that `device` owes its place to, up to `own`. */
function activeBehind(device: KeyringDevice, own: Identifier, devices: readonly KeyringDevice[]): KeyringDevice | undefined {
  const looked = new Set([device.identifier, own])
  let next = devices.find(({ identifier }) => identifier === device.addedBy)
  // Nothing keeps a storage from showing devices that let each other in.
  while (next && !looked.has(next.identifier)) {
    const { identifier, addedBy, seen } = next
    if (!seen) return next
    looked.add(identifier)
    next = devices.find((device) => device.identifier === addedBy)
  }
  return undefined
}
