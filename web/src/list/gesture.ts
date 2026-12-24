import type { Change } from '../changes.ts'
import { writeGesture } from '../journal-store.ts'
import { randomBytes } from '../crypto/bytes.ts'
import { identifierOf } from '../crypto/identifier.ts'
import type { Gestures, Overlay } from '../shared/shared.mjs'
import type { Asked } from './item-menu.ts'
import { undoOf } from './undo.ts'

/** What a gesture on the list writes, and what takes it back. */
export type Gesture = { changes: Change[]; undo: Change[] }

/**
 * Takes back a gesture that was made, but for what another device changed since: 'part' when there was some of that, false, nothing being written, when nothing is left to be
 * taken back.
 */
export type Undo = () => Promise<boolean | 'part'>

/**
 * Makes the gesture that `make` says of what is there now, or null when there is no making it any more: another device may have deleted what it is about since the list was
 * drawn. Nothing is written then, nor when it fails, as `writeChanges` does.
 */
export async function makeGesture(make: (state: Overlay) => Gesture | null): Promise<Undo | null> {
  let undo: Change[] = []
  const made = await writeGesture((state) => {
    const gesture = make(state)
    undo = gesture?.undo ?? []
    return gesture?.changes ?? null
  })
  if (!made) return null
  const stillOurs = undoOf(undo, made.state)
  return async () => {
    let isWhole = true
    const taken = await writeGesture((state) => {
      const still = stillOurs(state)
      isWhole = undo.every((change) => still?.includes(change))
      return still
    }, made.vault)
    return taken !== null && (isWhole || 'part')
  }
}

/** What is asked in a menu, or of all that is ticked, as the devices write it: null when something it is about is gone. */
export const gestureOf = (asked: Asked, gestures: Gestures): Gesture | null => ('many' in asked ? ofMany(asked, gestures) : ofOne(asked, gestures)) ?? null

function ofOne(asked: Extract<Asked, { of: unknown }>, gestures: Gestures): Gesture | null | undefined {
  const group = asked.of.group.id
  const channels = asked.of.channel ? [asked.of.channel.id] : []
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
    case 'addToPlaylist':
      return gestures.addToPlaylist(asked.playlist.id, channels)
    case 'newPlaylist':
      return gestures.createPlaylist(identifierOf(randomBytes(16)), asked.name, channels)
    case 'hideChannel':
      return gestures.hide(channels)
    case 'hide':
      return gestures.hide([asked.item])
    case 'deleteGroup':
      return gestures.deleteGroup(group)
  }
}

function ofMany(asked: Extract<Asked, { many: unknown }>, gestures: Gestures): Gesture | null | undefined {
  const { channels, groups } = asked.many
  switch (asked.does) {
    case 'hide':
      return gestures.hide([...groups, ...channels])
    case 'addFavourites':
      return gestures.addFavourites(channels)
    case 'removeFavourites':
      return gestures.removeFavourites(channels)
    case 'addToGroup':
      return gestures.addToGroup(asked.group.id, channels)
    case 'removeFromGroup':
      return gestures.removeFromGroup(asked.group.id, channels)
    case 'newGroup':
      return gestures.createGroup(identifierOf(randomBytes(16)), asked.name, channels)
    case 'move':
    case 'toTop':
      return asked.group ? gestures.moveChannels(asked.group.id, channels, asked.after, asked.before) : gestures.moveGroups(groups, asked.after, asked.before)
  }
}
