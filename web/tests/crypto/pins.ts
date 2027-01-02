import { hashOfPin } from '../../src/profiles/pin.ts'
import { bytes, equal, group, type Checks } from './assert.ts'

export const pinChecks: Checks = {
  async 'the PIN of a profile is kept as the apps keep it'() {
    for (const { name, pin, salt, rounds, hash } of group('profilePin')) equal(await hashOfPin(pin, bytes(salt), rounds), hash, name)
  },
}
