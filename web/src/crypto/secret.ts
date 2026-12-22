import type { Bytes } from './bytes.ts'

/**
 * A key or what a key comes from, wiped by `close`. It takes over the array it is given: the caller keeps no copy. Its text and its JSON
 * tell nothing. Copies the browser or WebAssembly made stay out of reach.
 */
export class Secret {
  readonly #bytes: Bytes
  #isWiped = false

  constructor(bytes: Bytes) {
    this.#bytes = bytes
  }

  get size(): number {
    return this.#bytes.length
  }

  /** Lends the bytes to `use`, which neither keeps nor changes them. Fails once closed, rather than giving zeros as a key. */
  read<Result>(use: (bytes: Bytes) => Result): Result {
    if (this.#isWiped) throw new Error('secret already wiped')
    return use(this.#bytes)
  }

  close(): void {
    this.#isWiped = true
    this.#bytes.fill(0)
  }

  toString(): string {
    return 'Secret(hidden)'
  }

  toJSON(): string {
    return this.toString()
  }
}

/** Fails for a key of another size, which is a mistake in this code, not in what was received. */
export function requireSize(what: string, { size }: { size: number }, expected: number): void {
  if (size !== expected) throw new RangeError(`${what} holds ${expected} bytes, not ${size}`)
}
