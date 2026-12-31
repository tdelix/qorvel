import { useState } from 'preact/hooks'
import { text } from '../language.ts'
import { accentOfHue, accents as sharedAccents, backgrounds as sharedBackgrounds, firstHue as sharedFirstHue, hueStep as sharedHueStep } from '../shared/shared.mjs'
import type { Chosen } from './controls.tsx'

const accents = sharedAccents.get()
const backgrounds = sharedBackgrounds.get()
const firstHue = sharedFirstHue.get()
const hueStep = sharedHueStep.get()
/** The hues of the app, from the lowest. */
const hues = Array.from({ length: 360 / hueStep }, (_, at) => (firstHue % hueStep) + at * hueStep)

/** One of the accents of the app, or any of its hues. What cannot be read is the original one, as on the TV. */
export function Accent({ values, choose }: Chosen) {
  const kept = values.get('accent')
  const current = typeof kept === 'string' && /^#[0-9a-f]{6}$/.test(kept) ? kept : accents[0]!
  const freeHue = accents.includes(current) ? undefined : hues.find((hue) => accentOfHue(hue) === current)
  /** Where the finger is, until it leaves. */
  const [under, setUnder] = useState<number | null>(null)
  const hue = under ?? freeHue ?? firstHue
  return (
    <div role="group" aria-label={text('settings_colors_accent')} class="colours">
      <b>{text('settings_colors_accent')}</b>
      <div class="swatches">
        {accents.map((accent, at) => (
          <button
            key={accent}
            type="button"
            aria-label={text('settings_colors_accent_place', at + 1, accents.length)}
            aria-pressed={accent === current}
            style={{ '--swatch': accent }}
            onClick={() => choose({ accent: at === 0 ? null : accent }, () => text('settings_colors_accent_place', at + 1, accents.length))}
          />
        ))}
      </div>
      <label for="hue">{text('settings_colors_hue')}</label>
      <input
        id="hue"
        type="range"
        class={freeHue === undefined && under === null ? '' : 'chosen'}
        min={hues[0]}
        max={hues.at(-1)}
        step={hueStep}
        value={hue}
        aria-valuetext={text('settings_colors_hue_at', hue)}
        style={{ '--swatch': accentOfHue(hue) }}
        onInput={({ currentTarget }) => setUnder(Number(currentTarget.value))}
        onChange={({ currentTarget }) => {
          const to = Number(currentTarget.value)
          setUnder(null)
          choose({ accent: accentOfHue(to) }, () => text('settings_colors_hue_at', to))
        }}
      />
    </div>
  )
}

const names: Record<string, 'settings_colors_night' | 'settings_colors_slate' | 'settings_colors_black' | 'settings_colors_ink'> = {
  night: 'settings_colors_night',
  slate: 'settings_colors_slate',
  black: 'settings_colors_black',
  ink: 'settings_colors_ink',
}

/** The background, then the way back to the colours of the app, both of them. */
export function Backgrounds({ values, choose }: Chosen) {
  const current = backgrounds.find(({ code }) => code === values.get('background')) ?? backgrounds[0]!
  const isOriginal = (values.get('accent') ?? null) === null && (values.get('background') ?? null) === null
  return (
    <div role="group" aria-label={text('settings_colors_background')} class="colours">
      <b>{text('settings_colors_background')}</b>
      <div class="backgrounds">
        {backgrounds.map((background, at) => (
          <button
            key={background.code}
            type="button"
            aria-pressed={background === current}
            style={{ '--swatch': background.colour }}
            onClick={() => choose({ background: at === 0 ? null : background.code }, () => text('site_setting_chosen', text('settings_colors_background'), text(names[background.code]!)))}
          >
            {text(names[background.code]!)}
          </button>
        ))}
      </div>
      <button type="button" class="secondary" aria-disabled={isOriginal || undefined} onClick={() => choose({ accent: null, background: null }, () => text('site_colours_original'))}>
        {text('settings_colors_original')}
      </button>
    </div>
  )
}
