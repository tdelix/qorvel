import { titleOf as titleOfItem } from '../hidden/hidden-lines.ts'
import { plural, text } from '../language.ts'
import { Sheet } from '../sheet.tsx'
import type { Asked } from './item-menu.ts'
import type { Off, WholeList } from './whole.ts'

/** What is asked to be shown again, whatever the profile. */
export type ShowAgain = Of<Extract<Asked, { does: 'show' | 'showAlone' }>>
type Of<One> = One extends unknown ? Omit<One, 'profile'> : never
/** What does not show, as it is called, and why: `channel` when it is a line. */
export type NotShown = { title: string; channel: string | null; off: Off }

/** The one way there is to show it again, null when it is to be chosen: what hides it hides others too. */
export function onlyWay({ title, off: { channels, by }, channel }: NotShown, group: string | null): ShowAgain | null {
  if (by.length === 0) return channel === null ? showThese(channels, title) : { does: 'showAlone', many: [channel], groups: [], title }
  return channel === null && by.length === 1 && by[0] === group ? showThese(by, title) : null
}
/** Shows these again, whatever they are, as the overlay calls them. */
export const showThese = (shows: string[], title: string): ShowAgain => ({ does: 'show', many: [], shows, title })

/** `keepsAdults`: what hides it hides channels for adults too, which this list never shows. A line, or a group, that something else hides with it: it alone, or all of that. */
export function ShowSheet({ of, whole, keepsAdults, show, close }: { of: NotShown; whole: WholeList; keepsAdults: boolean; show(asked: ShowAgain): void; close(): void }) {
  const { title, channel, off } = of
  const titles = off.by.flatMap((id) => whole.lines.get(id) ?? []).map(titleOfItem)
  const with_ = titles.join(', ')
  // What takes nothing else away, alone, leaves nothing to choose.
  const freed = [...whole.off.values()].filter(({ by, channels }) => channels.length === 0 && by.length > 0 && by.every((id) => off.by.includes(id))).length
  return (
    <Sheet title={title} close={close}>
      {with_ && <p class="hint">{text('site_hidden_with', with_)}</p>}
      <div class="menu">
        {channel !== null && (
          <button type="button" onClick={() => show({ does: 'showAlone', many: [channel], groups: [], title })}>
            {off.by.length === 0 ? text('hidden_items_show_action') : text('site_show_alone')}
            {off.by.length > 0 && <small>{[text('site_show_alone_about'), ...(keepsAdults ? [text('site_show_alone_adults')] : [])].join(' ')}</small>}
          </button>
        )}
        {/* One that nobody can name, an adult one, is not to come back unseen. */}
        {off.by.length > 0 && titles.length === off.by.length && (
          <button type="button" onClick={() => show(showThese([...off.by, ...off.channels], with_))}>
            {text('site_show_whole', with_)}
            <small>{plural('list_group_channels', freed)}</small>
          </button>
        )}
      </div>
    </Sheet>
  )
}
