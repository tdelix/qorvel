// IndexedDB keeps a key as the browser holds it, without giving its bytes; localStorage could only take bytes.
const databaseName = 'qorvel'

/**
 * `device`: its keys, its keyrings, where it stands in the journal and the state it shares, by name. `sent`: the entries of this device that the storage has.
 * `waiting`: those it may not have. `seen`: the hash of each entry that was read, by author and number. `indexes`: that of each source, sealed.
 * `files`: the sealed file that an entry of `waiting` names, until the storage has that entry.
 */
export const storeNames = ['device', 'sent', 'waiting', 'seen', 'indexes', 'files'] as const
export type StoreName = (typeof storeNames)[number]
export type Stores = (name: StoreName) => IDBObjectStore

/**
 * Runs `act` in one transaction and gives its result once everything is on the disk. All that it wrote is given up when it throws, or when the page goes.
 * It is to wait for nothing but its own requests: the transaction would end meanwhile.
 */
export async function inTransaction<Result>(mode: IDBTransactionMode, names: StoreName[], act: (store: Stores) => Promise<Result>): Promise<Result> {
  const database = await openDatabase()
  try {
    const transaction = database.transaction(names, mode, { durability: 'strict' })
    const ended = new Promise<void>((resolve, reject) => {
      transaction.oncomplete = () => resolve()
      transaction.onabort = () => reject(transaction.error ?? new Error('nothing was written'))
    })
    try {
      const result = await act((name) => transaction.objectStore(name))
      await ended
      return result
    } catch (error) {
      try {
        transaction.abort()
      } catch {
        // It is over already.
      }
      await ended.catch(() => {})
      throw error
    }
  } finally {
    database.close()
  }
}

/**
 * Runs `act` while no other tab, nor another call here, is in one: they wait for their turn, in order. It is for what takes several transactions. It is
 * neither to call another one, which would wait for ever, nor to wait for the storage. A vault may still be left meanwhile: `checkHeld` tells.
 */
export const alone = async <Result>(act: () => Promise<Result>): Promise<Result> => navigator.locks.request(databaseName, act)

/** What `request` gives. */
export const done = <Result>(request: IDBRequest<Result>): Promise<Result> =>
  new Promise((resolve, reject) => {
    request.onsuccess = () => resolve(request.result)
    request.onerror = () => reject(request.error)
  })

function openDatabase(): Promise<IDBDatabase> {
  const request = indexedDB.open(databaseName, 3)
  request.onupgradeneeded = ({ oldVersion }) => {
    const database = request.result
    if (oldVersion < 1) {
      database.createObjectStore('device')
      database.createObjectStore('sent', { keyPath: 'counter' })
      database.createObjectStore('waiting', { keyPath: 'counter' })
      database.createObjectStore('seen')
    }
    if (oldVersion < 2) database.createObjectStore('indexes')
    database.createObjectStore('files')
  }
  return done(request)
}
