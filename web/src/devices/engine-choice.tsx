import { text } from '../language.ts'
import type { OtherDevice } from '../list/vault-list.tsx'
import type { ShownChannel } from '../shared/shared.mjs'
import { Sheet } from '../sheet.tsx'
import type { DeviceSettings, LineEngine, Standing } from './device-settings.ts'
import { standingOf } from './one-device.tsx'

// Which engine plays a channel on a device: what one cannot read another may.

const names = { media3: 'menu_engine_media3', libvlc: 'menu_engine_libvlc' } as const
const isNamed = (engine: string): engine is keyof typeof names => Object.hasOwn(names, engine)
/** Null for what the device chooses by itself. */
export const engineName = (engine: string | null): string => (engine === null ? text('menu_engine_automatic') : isNamed(engine) ? text(names[engine]) : engine)

/** What plays a line on one device, and what may. */
export type Player = { device: Pick<OtherDevice, 'identifier' | 'name'>; choices: string[]; drawn: LineEngine; standing: Standing }

/** The channel, then all that its line stands for. */
export const wholeLine = ({ id, qualities }: Pick<ShownChannel, 'id' | 'qualities'>): string[] => [...new Set([id, ...qualities])]

/** Those of `devices` that let what plays a channel be chosen. */
export const playersOf = (settings: DeviceSettings, devices: OtherDevice[], line: Pick<ShownChannel, 'id' | 'qualities'>): Player[] =>
  devices.flatMap((device) => {
    const choices = settings.engineChoices(device.identifier).filter(isNamed)
    if (choices.length === 0) return []
    const { standing, ...drawn } = settings.engineOf(device.identifier, wholeLine(line))
    return [{ device, choices, drawn, standing }]
  })

/** The choices for one line on one device; `label` is what is chosen for. */
export function Engines({ label, player, choose }: { label: string; player: Pick<Player, 'choices' | 'drawn' | 'standing'>; choose(to: string | null): void }) {
  const { choices, drawn, standing } = player
  const notes = [drawn.isUnknown ? text('site_device_unknown') : null, standingOf(standing)].filter((note) => note !== null)
  return (
    <>
      <div class="segments engines" role="group" aria-label={label}>
        {[null, ...choices].map((engine) => {
          const isChosen = !drawn.isUnknown && engine === drawn.value
          return (
            <button key={engine} type="button" aria-pressed={isChosen} onClick={() => !isChosen && choose(engine)}>
              {engineName(engine)}
            </button>
          )
        })}
      </div>
      {notes.length > 0 && <p class="reach standing">{notes.join(' · ')}</p>}
    </>
  )
}

/** What plays the channel `name`, device after device: each has its own. */
export const EnginesSheet = ({ name, players, choose, close }: { name: string; players: Player[]; choose(player: Player, to: string | null): void; close(): void }) => (
  <Sheet key="engines" title={text('site_engine_of', name)} leave={text('update_close')} close={close}>
    <p class="about">{text('site_engine_about')}</p>
    {players.map((player) => (
      <div key={player.device.identifier}>
        <h3>{player.device.name}</h3>
        <Engines label={player.device.name} player={player} choose={(to) => choose(player, to)} />
      </div>
    ))}
  </Sheet>
)
