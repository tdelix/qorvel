import type { Change } from '../changes.ts'
import { writeGesture } from '../journal-store.ts'
import { randomBytes } from '../crypto/bytes.ts'
import { identifierOf } from '../crypto/identifier.ts'
import type { Gestures, Overlay } from '../shared/shared.mjs'
import type { Asked } from './item-menu.ts'

/** What a gesture on the list writes, and what takes it back. */
export type Gesture = { changes: Change[]; undo: Change[] }

/** Takes back a gesture that was made: false, nothing being written, when what it was about is gone. */
export type Undo = () => Promise<boolean>

/**
 * Makes the gesture that `make` says of what is there now, or null when there is no making it any more: another device may have deleted what it is about since the list was
 * drawn. Nothing is written then, nor when it fails, as `writeChanges` does.
 */
export async function makeGesture(make: (state: Overlay) => Gesture | null): Promise<Undo | null> {
  let made: Gesture | null = null
  const vault = await writeGesture((state) => (made = make(state))?.changes ?? null)
  if (vault === null) return null
  const { changes, undo } = made!
  const renamed = changes.filter(isNameOfGroup).map(({ record }) => record)
  return async () => (await writeGesture((state) => (renamed.every((record) => isNamed(state, record)) ? undo : null), vault)) !== null
}

/** A group of the user is there as long as it has a name. One that was given another is not to come back by its former one, as one that was deleted is. */
const isNameOfGroup = (change: Change): boolean => change.record.startsWith('personal_group/') && 'field' in change && change.field === 'name' && change.value !== null

const isNamed = ({ writes }: Overlay, record: string): boolean => writes.some((write) => write.record === record && write.field === 'name' && (write.value ?? null) !== null)

/** What is asked in a menu, as the devices write it: null when something it is about is gone. */
export function gestureOf(asked: Asked, gestures: Gestures): Gesture | null {
  const group = asked.of.group.id
  const channels = asked.of.channel ? [asked.of.channel.id] : []
  const said = () => {
    switch (asked.does) {
      case 'addFavourite':
        return gestures.addFavourites(channels)
      case 'removeFavourite':
        return gestures.removeFavourites(channels)
      case 'addToGroup':
        return gestures.addToGroup(asked.group.id, channels)
      case 'removeFromGroup':
        return gestures.removeFromGroup(group, channels)
      case 'newGroup':
        return gestures.createGroup(identifierOf(randomBytes(16)), asked.name!, channels)
      case 'rename':
        return channels[0] ? gestures.renameChannel(channels[0], asked.name) : gestures.renameGroup(group, asked.name)
      case 'move':
        return channels.length > 0 ? gestures.moveChannels(group, channels, asked.after, asked.before) : gestures.moveGroups([group], asked.after, asked.before)
      case 'hideChannel':
        return gestures.hide(channels)
      case 'hide':
        return gestures.hide([asked.item])
      case 'deleteGroup':
        return gestures.deleteGroup(group)
    }
  }
  return said() ?? null
}
