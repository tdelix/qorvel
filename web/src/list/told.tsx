import { useCallback, useEffect, useRef, useState } from 'preact/hooks'
import { WrongClock } from '../clock.ts'
import { text } from '../language.ts'
import { countryTitle, themeTitle, titleOf } from './channel-list.tsx'
import type { Undo } from './gesture.ts'
import { canTakeBack, type Asked } from './item-menu.ts'

/** Makes a gesture, and is done once the list that is drawn has it. Null when there is no making it any more. */
export type Act = (asked: Asked) => Promise<Undo | null>

/** What came of the last gesture, in the language of the page, and the way back as long as there is one. */
export type Told = { words(): string; undo: Undo | null }

/** How long it is told. */
const shown = 8_000

/** What is told of the last gesture that was made on a screen: it alone can be taken back. */
export function useLast() {
  const [told, set] = useState<Told | null>(null)
  const last = useRef(0)
  const carryOut = useCallback(async (does: () => Promise<Told>): Promise<void> => {
    const its = ++last.current
    let end: Told
    try {
      end = await does()
    } catch (error) {
      const isClock = error instanceof WrongClock
      if (!isClock) console.error('A change of the list was not kept', error)
      end = { words: () => text(isClock ? 'organize_wrong_time' : 'organize_failed'), undo: null }
    }
    // Another gesture came since: what is told is what came of that one.
    if (its === last.current) set(end)
  }, [])
  const tell = (does: () => Promise<Told>): Promise<void> => {
    set(null)
    return carryOut(does)
  }
  const takeBack = () => {
    if (!told?.undo) return
    const { words, undo } = told
    // Once alone.
    set({ words, undo: null })
    void carryOut(async () => ((await undo()) ? { words: () => text('organize_undone'), undo: null } : unchanged))
  }
  return { told, tell, takeBack, forget: useCallback(() => set(null), []) }
}

/** The same for the gestures of the menus. */
export function useGestures(act: Act | undefined, isChild: boolean) {
  const { tell, ...last } = useLast()
  const make = (asked: Asked) =>
    tell(async () => {
      const undo = await act!(asked)
      return undo ? { words: () => wordsOf(asked), undo: canTakeBack(asked, isChild) ? undo : null } : unchanged
    })
  return { ...last, make }
}

/** What there was no making, or no taking back. */
export const unchanged: Told = { words: () => text('site_list_changed'), undo: null }

/** At the foot of the list. Its place is always in the page, for what comes there to be read aloud. */
export function ToldLast({ told, takeBack, forget }: { told: Told | null; takeBack(): void; forget(): void }) {
  const [isHeld, hold] = useState(false)
  useEffect(() => {
    // Whoever is on its button does not have it taken away.
    if (!told || isHeld) return
    const end = setTimeout(forget, shown)
    return () => clearTimeout(end)
  }, [told, isHeld])
  return (
    <div class="told" role="status">
      {told && (
        <div class="toast">
          <span>{told.words()}</span>
          {told.undo && (
            <button
              type="button"
              onFocus={() => hold(true)}
              onBlur={() => hold(false)}
              onClick={() => {
                hold(false)
                takeBack()
              }}
            >
              {text('organize_undo_action')}
            </button>
          )}
        </div>
      )}
    </div>
  )
}

function wordsOf(asked: Asked): string {
  const { group } = asked.of
  const channel = asked.of.channel?.name ?? ''
  switch (asked.does) {
    case 'addFavourite':
      return text('organize_favourite_added', channel)
    case 'removeFavourite':
      return text('organize_favourite_removed', channel)
    case 'addToGroup':
      return text('organize_group_joined', titleOf(asked.group), channel)
    case 'removeFromGroup':
      return text('organize_group_left', titleOf(group), channel)
    case 'newGroup':
      return text('organize_group_made', asked.name ?? '')
    case 'rename':
      return asked.name === null ? text('ask_name_original') : text('site_list_renamed', asked.name)
    case 'move':
      return text('organize_moved')
    case 'hideChannel':
      return text('organize_channel_hidden', channel)
    case 'deleteGroup':
      return text('organize_group_deleted', titleOf(group))
    case 'hide': {
      const [kind, code] = asked.item.split('/')
      if (kind === 'country') return text('organize_country_hidden', countryTitle(code || null))
      return kind === 'theme' ? text('organize_theme_hidden', themeTitle(code || null)) : text('organize_group_hidden', titleOf(group))
    }
  }
}
