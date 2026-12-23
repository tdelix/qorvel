import { readPairingLink, type PairingLink } from '../crypto/pairing-link.ts'
import { RefusedBytes } from '../crypto/refused.ts'

/** What a QR code of the TV holds, null for any other. */
export function readPairingCode(text: string): PairingLink | null {
  try {
    return readPairingLink(text)
  } catch (error) {
    if (error instanceof RefusedBytes) return null
    throw error
  }
}
