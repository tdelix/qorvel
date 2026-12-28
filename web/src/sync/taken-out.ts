import type { Identifier } from '../crypto/identifier.ts'
import type { KeyringBody, KeyringDevice } from '../crypto/keyring-body.ts'

/**
 * This browser lost its place by the hand of the device `by`, which may be in the wrong ones: `suspects` are those that still have theirs among it and those that it let in, itself or by another one.
 * `letInBy` are those that still have their place among those that `by` owes its own to, the nearest first, whoever let it in and lost its place since being looked past: any of them may have
 * used the others to be out of sight. It may as well be a device of the home, whose guest was stolen: none is a suspect, and each is for the user to answer for.
 */
export type TakenOut = { by: KeyringDevice; suspects: ReadonlySet<Identifier>; letInBy: readonly Identifier[] }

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
  return { by, suspects, letInBy: activeBehind(by, own, devices).filter((name) => !suspects.has(name)) }
}

/** The active ones of those that `device` owes its place to, the nearest first, up to `own`. */
function activeBehind(device: KeyringDevice, own: Identifier, devices: readonly KeyringDevice[]): Identifier[] {
  const looked = new Set([device.identifier, own])
  const active: Identifier[] = []
  let from: KeyringDevice | undefined = device
  // Nothing keeps a storage from showing devices that let each other in.
  while ((from = devices.find(({ identifier }) => identifier === from!.addedBy)) && !looked.has(from.identifier)) {
    looked.add(from.identifier)
    if (!from.seen) active.push(from.identifier)
  }
  return active
}
