import { takeUpCut } from '../removal-store.ts'

const lockName = 'qorvel-cut-off'

/** Says to every tab that this page goes on with the devices that it has the storage refuse, until what this gives is called or the page ends. */
export const holdCut = (): Promise<() => void> =>
  new Promise((resolve, reject) => {
    navigator.locks.request(lockName, { mode: 'shared' }, () => new Promise<void>((release) => resolve(release))).catch(reject)
  })

/**
 * Has the devices that a page had the storage refuse, and that it left a place in the vault when it ended, lose it by the exchange that follows. Does nothing while such a page is there: a keyring
 * signed in between would have it start again. It never fails: they are looked at again as the site opens next. Tells whether there was any.
 */
export async function finishCut(): Promise<boolean> {
  try {
    return await navigator.locks.request(lockName, { ifAvailable: true }, (lock) => (lock ? takeUpCut() : false))
  } catch (error) {
    console.warn('Devices that the storage refuses are still to be taken out', error instanceof Error ? error.name : error)
    return false
  }
}
