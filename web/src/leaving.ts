const name = 'qorvel-left'

/** Tells every page of this browser, this one included, that what it shows of the vault is of a vault no more. */
export function tellLeft(): void {
  const channel = new BroadcastChannel(name)
  channel.postMessage(null)
  channel.close()
}

/** Calls `act` each time a page left the vault. Gives what ends that. */
export function onLeft(act: () => void): () => void {
  const channel = new BroadcastChannel(name)
  channel.onmessage = act
  return () => channel.close()
}
