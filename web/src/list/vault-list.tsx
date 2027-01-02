import type { ComponentChildren } from 'preact'
import { useEffect, useRef, useState } from 'preact/hooks'
import type { Identifier } from '../crypto/identifier.ts'
import type { KeyringDevice } from '../crypto/keyring-body.ts'
import type { Keyring } from '../crypto/keyring.ts'
import { openOwnDevice } from '../device-store.ts'
import { vaultOf, type Vault } from '../devices/members.ts'
import { ofOneKeyring } from '../home/vault-summary.ts'
import { ClosedVault, WithVault } from '../home/vault.tsx'
import { readAll } from '../journal-store.ts'
import { text } from '../language.ts'
import { onLeft } from '../leaving.ts'
import type { Gestures, Overlay } from '../shared/shared.mjs'
import type { LastNews } from '../sync/last-news.ts'
import { attachments, sendChanges, sending, writtenOver } from '../sync/sending.ts'
import { StorageUnreachable } from '../sync/storage.ts'
import type { VaultStorage } from '../sync/vault-storage.ts'
import { SourceIndexes, type ReadSources } from './effective-list.ts'
import { gestureOf, isAsDrawn, makeGesture, type Gesture, type Undo } from './gesture.ts'
import { indexesOnDisk } from './kept-indexes.ts'
import { ListScreen } from './list-screen.tsx'

export type Listed = {
  overlay: Overlay
  /** The other devices that open the vault, in the order they came. */
  devices: OtherDevice[]
  /** The vault, with all that ever had a place in it. */
  vault: Vault
  read: ReadSources
  isMissing: boolean
  /** When each device last wrote, as its entries say; null when some cannot be read yet. */
  lastNews: LastNews | null
  /** Whether the channels of some source are yet to come. */
  isReading?: boolean | undefined
  /** What tells which of two readings began last. */
  turn: number
}
export type OtherDevice = Pick<KeyringDevice, 'identifier' | 'name' | 'platform'>
type AttachmentsOf = Pick<VaultStorage, 'attachment'> & Partial<Pick<VaultStorage, 'vault'>>

/**
 * Makes a gesture of what `make` says of what the profile may do to its list now: `makeGesture`, and what took it back, are done once the screen has it. It is there with or
 * without the network, and leaves when it can.
 */
export type MakeOn = (profile: string, make: (gestures: Gestures, state: Overlay) => Gesture | null) => Promise<Undo | null>

/** The list of the vault that this browser is of: what it has of it at once, with or without the network, then what was published since. */
export const VaultList = () => (
  <WithList>
    {(listed, makeOn) => (
      <ListScreen
        {...listed}
        act={(asked) =>
          makeOn(asked.profile, (gestures, overlay) => {
            const on = { overlay, delivered: listed.read.delivered, gestures }
            return isAsDrawn(asked, listed.overlay, on) ? gestureOf(asked, on) : null
          })
        }
      />
    )}
  </WithList>
)

type OfLists = { children: (listed: Listed, makeOn: MakeOn) => ComponentChildren }

/** Draws what `children` makes of the lists of this vault, and `none` in a browser that is of none. */
export const WithList = ({ children, none }: OfLists & { none?: ComponentChildren }) => <WithVault none={none}>{() => <ReadList>{children}</ReadList>}</WithVault>

let turns = 0

function ReadList({ children }: OfLists) {
  const [listed, setListed] = useState<Listed | 'closed' | null>(null)
  const indexes = useRef<SourceIndexes>(null)
  indexes.current ??= new SourceIndexes(indexesOnDisk)
  /** One reading at a time: two would ask for the same indexes. */
  const reading = useRef(Promise.resolve())
  const { ended } = sending.value
  const written = writtenOver.value
  useEffect(() => {
    let isLeft = false
    const show = (read: Listed) => {
      // A gesture may have been made while the storage was asked for the indexes.
      if (!isLeft) setListed((shown) => (shown && shown !== 'closed' && shown.turn > read.turn ? { ...shown, read: read.read, isReading: read.isReading } : read))
    }
    reading.current = reading.current.then(() => (isLeft ? undefined : readList(indexes.current!, show))).catch(() => {
      if (!isLeft) setListed((shown) => (shown && shown !== 'closed' ? { ...shown, isReading: false } : 'closed'))
    })
    return () => {
      isLeft = true
    }
  }, [ended, written])
  if (listed === 'closed') return <ClosedVault />
  if (!listed) return <p class="hint">{text('site_list_receiving')}</p>

  /** What was just written, on the screen: the storage is asked for nothing. */
  const readAgain = async () => {
    try {
      const now = await ofOneKeyring(readOverlay)
      if (now) setListed((shown) => (shown && shown !== 'closed' && shown.turn < now.turn ? { ...shown, ...now } : shown))
    } catch (error) {
      // It is kept all the same: the next reading shows it.
      console.warn('The list cannot be read again', error)
    }
    void sendChanges()
  }
  const makeOn: MakeOn = async (profile, make) => {
    const undo = await makeGesture((state) => make(state.gestures(profile, listed.read.delivered), state))
    // When there was no making it, for the list to say why.
    await readAgain()
    return (
      undo &&
      (async () => {
        const isUndone = await undo()
        await readAgain()
        return isUndone
      })
    )
  }
  return <>{children(listed, makeOn)}</>
}

const away: AttachmentsOf = { attachment: () => Promise.reject(new StorageUnreachable()) }

async function readList(indexes: SourceIndexes, show: (read: Listed) => void): Promise<void> {
  const here = await ofOneKeyring(() => readWith(indexes, away))
  const storage = attachments()
  const isWhole = !here?.read.failure
  // A source that is about to be asked for is not said to have been refused.
  if (here && (isWhole || !storage || here.read.delivered.length > 0)) show(storage && !isWhole ? { ...here, isReading: true, read: { ...here.read, sources: here.read.sources.filter(({ state }) => state !== 'unanswered') } } : here)
  if (isWhole || !storage) return
  const read = await ofOneKeyring(() => readWith(indexes, storage))
  if (read) show(read)
}

/** Null when this browser is of no vault any more. */
async function readWith(indexes: SourceIndexes, storage: AttachmentsOf): Promise<Listed | null> {
  const own = await openOwnDevice()
  if (!own) return null
  try {
    const now = await overlayOf(own)
    // The storage may be that of a vault that was left since.
    const asked = storage.vault === own.keyring.vault ? storage : away
    return { ...now, read: await indexes.refresh(now.overlay, own.keyring, asked) }
  } finally {
    own.keyring.close()
  }
}

async function readOverlay(): Promise<Omit<Listed, 'read'> | null> {
  const own = await openOwnDevice()
  if (!own) return null
  try {
    return await overlayOf(own)
  } finally {
    own.keyring.close()
  }
}

/** What the lists were drawn from last, in memory alone, until the vault is left. */
let drawn: { seal: string; shared: Overlay } | null = null
onLeft(() => (drawn = null))

async function overlayOf({ identifier: here, keyring }: { identifier: Identifier; keyring: Keyring }): Promise<Omit<Listed, 'read'>> {
  const turn = ++turns
  const { state, kept, shared: opened } = await readAll(keyring)
  // Each time that it is kept, it is sealed anew: under the same nonce it is the same one, of which much is made.
  const seal = kept.sealed ? `${kept.sealed.slice(0, 12)}` : null
  const shared = seal !== null && seal === drawn?.seal ? drawn.shared : opened
  drawn = seal === null ? null : { seal, shared }
  const devices = keyring.body.devices.filter(({ identifier, seen }) => !seen && identifier !== here).map(({ identifier, name, platform }) => ({ identifier, name, platform }))
  return { overlay: shared, devices, vault: vaultOf(keyring, here), isMissing: state.laterKey !== null || state.isPartial === true, lastNews: state.laterKey ? null : state.lastNews, turn }
}
