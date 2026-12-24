import { text } from '../language.ts'
import type { ShownChannel, ShownPlaylist } from '../shared/shared.mjs'
import { Sheet } from '../sheet.tsx'
import { holds } from './as-groups.ts'

/** Which playlist `channel` goes into: one of those there are, or a new one. */
export function PlaylistSheet({ channel, playlists, choose, make, close }: { channel: ShownChannel; playlists: ShownPlaylist[]; choose(playlist: ShownPlaylist): void; make(): void; close(): void }) {
  return (
    <Sheet title={channel.name} close={close}>
      <div class="menu">
        {playlists.map((playlist) => {
          const isThere = holds(playlist, channel.id)
          // Not `disabled`, for whoever goes through them with a keyboard to be told of it.
          return (
            <button key={playlist.id} type="button" aria-disabled={isThere || undefined} onClick={() => !isThere && choose(playlist)}>
              {isThere ? `${playlist.name} · ${text('menu_in_playlist')}` : playlist.name}
            </button>
          )
        })}
        <button type="button" onClick={make}>
          {text('menu_new_playlist')}
        </button>
      </div>
    </Sheet>
  )
}
