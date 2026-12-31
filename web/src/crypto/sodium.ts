// Heavy: a page imports what needs it at the moment it needs it, never from the start.
import sodium from 'libsodium-wrappers'

await sodium.ready

export { sodium }
