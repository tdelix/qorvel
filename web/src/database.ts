// IndexedDB keeps a key as the browser holds it, without giving its bytes; localStorage could only take bytes.
const databaseName = 'qorvel'

/** `device`: its keys, its keyrings and where it stands in the journal, by name. `journal`: the entries the storage has. `waiting`: those it may not have. */
export type StoreName = 'device' | 'journal' | 'waiting'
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

/** What `request` gives. */
export const done = <Result>(request: IDBRequest<Result>): Promise<Result> =>
  new Promise((resolve, reject) => {
    request.onsuccess = () => resolve(request.result)
    request.onerror = () => reject(request.error)
  })

function openDatabase(): Promise<IDBDatabase> {
  const request = indexedDB.open(databaseName, 1)
  request.onupgradeneeded = () => {
    const database = request.result
    database.createObjectStore('device')
    const journal = database.createObjectStore('journal', { autoIncrement: true })
    journal.createIndex('identifier', 'identifier', { unique: true })
    journal.createIndex('counter', 'counter')
    database.createObjectStore('waiting', { keyPath: 'counter' })
  }
  return done(request)
}
