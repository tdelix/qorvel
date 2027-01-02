import type { Change } from '../changes.ts'
import { randomBytes } from '../crypto/bytes.ts'
import { identifierOf } from '../crypto/identifier.ts'
import { DeviceSettings } from '../devices/device-settings.ts'
import { isOpened, WaitsForPin, writeGesture } from '../profiles/lock.ts'
import type { Gestures, Overlay, Source } from '../shared/shared.mjs'
import type { Asked } from './item-menu.ts'
import { areLinesAsDrawn, settingAlone } from './qualities.ts'
import { undoOf } from './undo.ts'
import { aloneOf } from './whole.ts'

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
      isWhole = still?.isWhole ?? true
      return still && still.changes
    }, made.vault)
    return taken !== null && (isWhole || 'part')
  }
}

/** What there is now, that a gesture is made on. */
export type MadeOn = { overlay: Overlay; delivered: Source[]; gestures: Gestures }

/** What is asked in a menu, or of all that is ticked, as the devices write it: null when something it is about is gone. */
export const gestureOf = (asked: Asked, on: MadeOn): Gesture | null => ('many' in asked ? ofMany(asked, on) : ofOne(asked, on)) ?? null

/**
 * Whether the channels that something is asked of, and those that they are put beside, are the lines that they were in `drawn`, when it was asked. The shared rule takes one that does not
 * lead its line for itself alone, as the app does: what the page says of a line would be done to one of its qualities.
 */
export function isAsDrawn(asked: Asked, drawn: Overlay, { overlay, delivered }: Omit<MadeOn, 'gestures'>): boolean {
  const ids = [...new Set([...channelsOf(asked), ...neighboursOf(asked)])]
  return ids.length === 0 || areLinesAsDrawn(ids, asked.profile, delivered, drawn, overlay)
}

const channelsOf = (asked: Asked): string[] => ('many' in asked ? asked.many : asked.of.channel && !['hide', 'separate', 'regroup'].includes(asked.does) ? [asked.of.channel.id] : [])

function neighboursOf(asked: Asked): string[] {
  const between = ({ after, before }: { after: string | null; before: string | null }) => [after, before].filter((id) => id !== null)
  if (asked.does === 'beside') return [asked.at.id, ...between(asked.place)]
  if (asked.does === 'toEnd') return asked.places.flatMap(between)
  return asked.does === 'move' && asked.of.channel ? between(asked) : []
}

function ofOne(asked: Extract<Asked, { of: unknown }>, on: MadeOn): Gesture | null | undefined {
  const { gestures } = on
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
    case 'engine': {
      const { id, qualities } = asked.of.channel!
      const settings = new DeviceSettings(on.overlay, asked.profile, isOpened.value)
      if (settings.isHeld) throw new WaitsForPin()
      return settings.setEngineOf(asked.device.identifier, [...new Set([id, ...qualities])], asked.drawn, asked.to)
    }
    case 'deleteGroup':
      return gestures.deleteGroup(group)
    case 'separate':
    case 'regroup':
      return settingAlone(on, asked.quality, asked.does === 'separate')
  }
}

function ofMany(asked: Extract<Asked, { many: unknown }>, { overlay, delivered, gestures }: MadeOn): Gesture | null | undefined {
  const { many } = asked
  switch (asked.does) {
    case 'hide':
      return gestures.hide([...asked.groups, ...many])
    case 'addFavourites':
      return gestures.addFavourites(many)
    case 'removeFavourites':
      return gestures.removeFavourites(many)
    case 'addToGroup':
      return gestures.addToGroup(asked.group.id, many)
    case 'removeFromGroup':
      return gestures.removeFromGroup(asked.group.id, many)
    case 'newGroup':
      return gestures.createGroup(identifierOf(randomBytes(16)), asked.name, many)
    case 'addToPlaylist':
      return gestures.addToPlaylist(asked.playlist.id, many)
    case 'newPlaylist':
      return gestures.createPlaylist(identifierOf(randomBytes(16)), asked.name, many)
    case 'beside': {
      const { group, channels, after, before } = asked.place
      return gestures.moveChannels(group.id, channels, after, before)
    }
    case 'show':
      return gestures.show(asked.shows)
    case 'showAlone': {
      // As it is hidden now: what is to stay so may have changed since the list was drawn.
      const its = aloneOf(overlay, asked.profile, delivered, many, asked.groups)
      return its && together([gestures.show(its.shows), ...(its.hides.length > 0 ? [gestures.hide(its.hides)] : [])])
    }
    case 'toEnd':
      return together(asked.places.map(({ group, channels, after, before }) => gestures.moveChannels(group.id, channels, after, before)))
  }
}

/** Several gestures as one, null when one of them cannot be made. Each is of something else than the others. */
function together(all: (Gesture | null | undefined)[]): Gesture | null {
  const made = all.flatMap((gesture) => gesture ?? [])
  return made.length < all.length ? null : { changes: made.flatMap(({ changes }) => changes), undo: made.flatMap(({ undo }) => undo) }
}
