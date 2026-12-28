export type Refusal = 'insecure' | 'browser'

async function makesKeys(algorithm: string, usages: KeyUsage[]): Promise<boolean> {
  try {
    await crypto.subtle.generateKey({ name: algorithm }, false, usages)
    return true
  } catch {
    return false
  }
}

/** Why the site cannot work here, if it cannot: it needs the keys only a recent browser makes, and only over HTTPS, and to keep its tabs from writing at once. */
export async function findRefusal(): Promise<Refusal | null> {
  if (!isSecureContext) return 'insecure'
  if (!('locks' in navigator)) return 'browser'
  const made = await Promise.all([makesKeys('X25519', ['deriveBits']), makesKeys('Ed25519', ['sign', 'verify'])])
  return made.every(Boolean) ? null : 'browser'
}
