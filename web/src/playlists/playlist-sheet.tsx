import { text } from '../language.ts'
import type { ShownPlaylist } from '../shared/shared.mjs'
import { Sheet } from '../sheet.tsx'
import { lackedBy } from './as-groups.ts'

/** Which playlist `channels` go into, `title` being what they are called: one of those there are, or a new one. */
export function PlaylistSheet({ title, channels, playlists, choose, make, close }: { title: string; channels: string[]; playlists: ShownPlaylist[]; choose(playlist: ShownPlaylist): void; make(): void; close(): void }) {
  return (
    <Sheet title={title} close={close}>
      <div class="menu">
        {playlists.map((playlist) => {
          const isThere = lackedBy(playlist, channels).length === 0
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
