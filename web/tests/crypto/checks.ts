import { groups, played, type Checks } from './assert.ts'
import { attachmentChecks } from './attachments.ts'
import { backupChecks } from './backups.ts'
import { deviceKeyChecks } from './device-keys.ts'
import { entryChecks } from './entries.ts'
import { envelopeChecks } from './envelopes.ts'
import { keyringChecks } from './keyring.ts'
import { laterKeyChecks } from './later-key.ts'
import { pairingChecks } from './pairing.ts'
import { pinChecks } from './pins.ts'
import { recoveryChecks } from './recovery.ts'
import { snapshotChecks } from './snapshots.ts'

export const checks: Checks = {
  ...recoveryChecks,
  ...pinChecks,
  ...envelopeChecks,
  ...entryChecks,
  ...attachmentChecks,
  ...deviceKeyChecks,
  ...keyringChecks,
  ...laterKeyChecks,
  ...pairingChecks,
  ...backupChecks,
  ...snapshotChecks,

  // The last one: it looks at what the others did.
  'every group of the vectors was played'() {
    const missing = groups.filter((name) => !played.has(name))
    if (missing.length > 0) throw new Error(`not played: ${missing.join(', ')}`)
  },
}
