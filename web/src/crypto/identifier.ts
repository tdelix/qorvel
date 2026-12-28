import { hex, type Bytes } from './bytes.ts'
import { requireSize } from './secret.ts'

/**
 * 16 bytes that name a vault, a device, an entry or an attachment, in their one text: 32 lowercase hexadecimal digits. Not a secret: the
 * storage sees most of them.
 */
export type Identifier = string & { readonly brand: 'Identifier' }

/** Null for any other text than the one an identifier has. */
export const parseIdentifier = (text: unknown): Identifier | null => (typeof text === 'string' && /^[0-9a-f]{32}$/.test(text) ? (text as Identifier) : null)

export function identifierOf(bytes: Uint8Array): Identifier {
  requireSize('an identifier', { size: bytes.length }, 16)
  return hex(bytes) as Identifier
}

export const identifierBytes = (identifier: Identifier): Bytes => Uint8Array.from({ length: 16 }, (_, index) => parseInt(identifier.slice(2 * index, 2 * index + 2), 16))

/** Stands for the recovery key where a device is expected; no device has it. */
export const recoveryIdentifier = '0'.repeat(32) as Identifier
