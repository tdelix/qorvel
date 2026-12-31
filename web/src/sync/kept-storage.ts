import { keptKeyrings, openKeptToken } from '../device-store.ts'
import { onLeft } from '../leaving.ts'
import { finishCut } from './cut-off.ts'
import { openStorage, tellOut } from './sending.ts'
import { pace } from './storage-pace.ts'
import { VaultStorage } from './vault-storage.ts'

/** Ends what the last opening began. */
let close = () => {}

/**
 * Goes on with the storage of the vault that this browser is of, under the token that it keeps, until a page leaves that vault: to be done as the site opens, and once it
 * joined a vault. Nothing is asked of any storage when it is of none. It ends once a first sending was tried, whatever came of it: `sending` tells, as it does of
 * a token that is not there or does not open.
 */
export async function openKeptStorage(): Promise<void> {
  close()
  let isLeft = false
  const stopListening = onLeft(() => close())
  close = () => {
    isLeft = true
    stopListening()
    close = () => {}
  }
  // What another key sealed, or what was damaged, opens no more than what is not there.
  const kept = await openKeptToken().catch((error: unknown) => {
    if (error instanceof DOMException && error.name === 'OperationError') return null
    throw error
  })
  if (isLeft) return kept?.token.close()
  const letGo = close
  if (!kept) {
    if ((await keptKeyrings()).length === 0 || isLeft) return
    close = () => {
      letGo()
      void openStorage(null)
    }
    return tellOut()
  }
  close = () => {
    letGo()
    void openStorage(null)
    kept.token.close()
  }
  const isAnyCut = await finishCut()
  if (isLeft) return
  // The page that they were noted by ended before it could ask. It is so once: from here on they wait as any other, however often the site is opened.
  if (isAnyCut) pace.askAgain()
  await openStorage(new VaultStorage(kept.vault, kept.token))
}
