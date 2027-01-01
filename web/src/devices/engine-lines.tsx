import { useMemo, useState } from 'preact/hooks'
import { Chevron } from '../icons.tsx'
import { plural, text } from '../language.ts'
import type { OtherDevice } from '../list/vault-list.tsx'
import { familiesOf, linesOf } from '../list/qualities.ts'
import { without } from '../overlay-parts.ts'
import type { Overlay, ShownChannel, Source } from '../shared/shared.mjs'
import { Sheet } from '../sheet.tsx'
import type { DeviceSettings } from './device-settings.ts'
import { Engines, playersOf, wholeLine, type Player } from './engine-choice.tsx'

/** The lines that a choice was made for, by name, and the channels that have one and are in none: gone, or not for this profile to be told of. */
export type EngineLines = { lines: ShownChannel[]; unnamed: string[] }

/** `ids` are channels, as the lists call them. What the profile hides is told all the same: the choice was made for it. */
export function engineLinesOf(overlay: Overlay, profile: string, delivered: Source[], ids: string[]): EngineLines {
  const asked = new Set(ids)
  const every = linesOf(without(overlay, (record) => record === `hidden/${profile}`), profile, familiesOf(delivered, ids))
  // The user's own groups first, which have the line as well.
  const lines = new Map(every.filter((line) => wholeLine(line).some((id) => asked.has(id))).map((line) => [line.id, line]))
  const told = new Set([...lines.values()].flatMap(wholeLine))
  return { lines: [...lines.values()].sort((one, other) => one.name.localeCompare(other.name)), unnamed: ids.filter((id) => !told.has(id)) }
}

type Shown = { settings: DeviceSettings; overlay: Overlay; delivered: Source[]; profile: string; device: OtherDevice; choose(line: ShownChannel, player: Player, to: string | null): void }

/** Which engine plays the channels that were chosen for; the others are chosen for in the List, where they are. */
export function LineOfEngines({ settings, overlay, delivered, profile, device, choose }: Shown) {
  const [isOpen, open] = useState(false)
  const engines = settings.engines(device.identifier)
  const { lines, unnamed } = useMemo(() => engineLinesOf(overlay, profile, delivered, engines.map(({ channel }) => channel)), [settings, overlay, delivered, profile, device.identifier])
  /** One that is put back stays there to be chosen for again, until the sheet is closed. */
  const [kept, keep] = useState<ShownChannel[]>([])
  const drawn = [...lines, ...kept.filter(({ id }) => !lines.some((line) => line.id === id))].sort((one, other) => one.name.localeCompare(other.name))
  const others = unnamed.length
  const count = lines.length + others
  return (
    <div class="setting">
      <button
        type="button"
        class="row"
        aria-haspopup="dialog"
        onClick={() => {
          keep(lines)
          open(true)
        }}
      >
        <span>
          <b>{text('site_engine_by_channel')}</b>
          <small>{count === 0 ? text('site_engine_none') : plural('site_engine_set', count)}</small>
        </span>
        <Chevron />
      </button>
      {isOpen && (
        <Sheet title={text('site_engine_by_channel')} leave={text('update_close')} close={() => open(false)}>
          <p class="about">{text('site_engine_about')}</p>
          {drawn.map((line) =>
            playersOf(settings, [device], line).map((player) => (
              <div key={line.id}>
                <h3>{line.name}</h3>
                <Engines label={line.name} player={player} choose={(to) => choose(line, player, to)} />
              </div>
            )),
          )}
          {others > 0 && <p class="about">{plural('site_engine_not_shown', others)}</p>}
          <p class="about">{text('site_engine_elsewhere')}</p>
        </Sheet>
      )}
    </div>
  )
}
