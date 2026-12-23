const form = /^https?:\/\/([a-z0-9]([a-z0-9.-]*[a-z0-9])?|\[[0-9a-f:]+\])(:[1-9][0-9]*)?$/
/** The ASCII form of an international name. Which of them are right depends on the browser: all are refused. */
const international = /[/.]xn--/

/**
 * Whether this is a storage's scheme, host and port in the one way to write them: spec/crypto/format-v1.md, § 2. Another spelling of
 * the same address would give another token for the same storage.
 */
export function isOrigin(text: string): boolean {
  try {
    return form.test(text) && !international.test(text) && new URL(text).origin === text
  } catch {
    return false
  }
}
