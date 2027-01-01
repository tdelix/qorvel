/** What is told to every page of this browser, the one that tells it included. `on` gives what ends the listening. */
const toEveryPage = (name: string) => ({
  tell(): void {
    const channel = new BroadcastChannel(name)
    channel.postMessage(null)
    channel.close()
  },
  on(act: () => void): () => void {
    const channel = new BroadcastChannel(name)
    channel.onmessage = act
    return () => channel.close()
  },
})

/** That what a page shows of the vault is of a vault no more. */
export const { tell: tellLeft, on: onLeft } = toEveryPage('qorvel-left')
/** That the PINs are to be given again. */
export const { tell: tellLocked, on: onLocked } = toEveryPage('qorvel-locked')
