import { createContext, type ComponentChildren, type FunctionComponent } from 'preact'
import { useContext, useState } from 'preact/hooks'
import { Chevron } from '../icons.tsx'
import { language, languageNames, languages, text } from '../language.ts'
import { emptyOverlay, interfaceLanguages, type Layout } from '../shared/shared.mjs'
import { Sheet } from '../sheet.tsx'
import { Accent, accentName, backgroundName, Backgrounds } from './colour-choice.tsx'
import { baseOf, offeredTrackLanguages, trackLanguageName } from './track-languages.ts'

export type Value = string | number | null
/** Chooses all of `values` in one gesture, then tells it by `words`. */
export type Choose = (values: Record<string, Value>, words: () => string) => void
/** What is chosen, null where nothing is, and how the lists are shown with it. */
export type Chosen = { values: ReadonlyMap<string, Value>; layout: Layout; choose: Choose }

/** The title of each heading of the registry. */
export const headings: Record<string, 'settings_section_playback' | 'settings_section_channels' | 'settings_section_appearance'> = {
  playback: 'settings_section_playback',
  lists: 'settings_section_channels',
  appearance: 'settings_section_appearance',
}

export const chosenAs = (title: string, value: string) => text('site_setting_chosen', title, value)

export type Choice = { value: string | null; name: string; about?: string }

/** `foot` is what is under the choices of a setting, in what its line opens; `close` closes that. `about` is the element that says more of it under its line. */
export const Foot = createContext<{ about: string | undefined; foot(close: () => void): ComponentChildren } | null>(null)

/** One among `choices`, opened by its line. */
export function Choices({ title, about, current, choices, choose }: { title: string; about?: string; current: string | null; choices: Choice[]; choose(value: string | null): void }) {
  const [isOpen, open] = useState(false)
  const its = useContext(Foot)
  return (
    <>
      <button type="button" class="row" aria-haspopup="dialog" aria-describedby={its?.about} onClick={() => open(true)}>
        <span>
          <b>{title}</b>
          <small>{choices.find(({ value }) => value === current)?.name}</small>
        </span>
        <Chevron />
      </button>
      {isOpen && (
        <Sheet title={title} close={() => open(false)}>
          {about && <p class="about">{about}</p>}
          <div class="menu">
            {choices.map(({ value, name, about }) => (
              <button
                key={value}
                type="button"
                aria-pressed={value === current}
                onClick={() => {
                  open(false)
                  choose(value)
                }}
              >
                {name}
                {about && <small>{about}</small>}
              </button>
            ))}
          </div>
          {its?.foot(() => open(false))}
        </Sheet>
      )}
    </>
  )
}

export function Switch({ title, about, isOn, turn }: { title: string; about: string; isOn: boolean; turn(isOn: boolean): void }) {
  return (
    <button type="button" class="row switch" role="switch" aria-checked={isOn} onClick={() => turn(!isOn)}>
      <span>
        <b>{title}</b>
        <small>{about}</small>
      </span>
    </button>
  )
}

const asDevice = (about?: string): Choice => ({ value: null, name: text('settings_language_device'), ...(about && { about }) })

const interfaceName = (tag: string | null) => (tag === null ? text('settings_language_device') : languageNames[languages.find((one) => one === baseOf(tag))!])

/** The language of the texts, among those of the app: one of another version counts as none, as on the TV. */
function InterfaceLanguage({ values, choose }: Chosen) {
  const kept = values.get('ui_language')
  return (
    <Choices
      title={text('settings_app_language')}
      about={text('settings_app_language_about')}
      current={(typeof kept === 'string' && interfaceLanguages.get().find((tag) => baseOf(tag) === baseOf(kept))) || null}
      choices={[null, ...interfaceLanguages.get()].map((value) => ({ value, name: interfaceName(value) }))}
      choose={(value) => choose({ ui_language: value }, () => chosenAs(text('settings_app_language'), interfaceName(value)))}
    />
  )
}

/** The first of the languages that are kept, separated by commas: '' for none of them, null for those of the device. */
const firstOf = (kept: Value | undefined): string | null => (typeof kept === 'string' ? kept.split(',')[0]!.trim() : null)

const trackName = (tag: string | null) => (tag === null ? text('settings_language_device') : tag === '' ? text('settings_subtitles_off') : trackLanguageName(tag, language.value))
const trackChoices = (chosen: string | null): Choice[] => offeredTrackLanguages(chosen, language.value).map((value) => ({ value, name: trackName(value) }))

function AudioLanguage({ values, choose }: Chosen) {
  // Empty, it asks for nothing.
  const current = firstOf(values.get('audio_languages')) || null
  return (
    <Choices
      title={text('settings_audio')}
      about={text('settings_audio_about')}
      current={current}
      choices={[asDevice(text('settings_audio_device_about')), ...trackChoices(current)]}
      choose={(value) => choose({ audio_languages: value }, () => chosenAs(text('settings_audio'), trackName(value)))}
    />
  )
}

function SubtitleLanguage({ values, choose }: Chosen) {
  const current = firstOf(values.get('subtitle_languages'))
  return (
    <Choices
      title={text('settings_subtitles')}
      about={text('settings_subtitles_about')}
      current={current}
      choices={[asDevice(text('settings_subtitles_device_about')), { value: '', name: trackName('') }, ...trackChoices(current)]}
      choose={(value) => choose({ subtitle_languages: value }, () => chosenAs(text('settings_subtitles'), trackName(value)))}
    />
  )
}

/** What ranks and groups the lists until something else is chosen, as on the TV. */
const unasked = 'country'

const rankings = { country: 'list_rank_country', theme: 'list_rank_theme', country_theme: 'list_rank_country_theme' } as const

const Ranking = ({ layout, choose }: Chosen) => (
  <Choices
    title={text('settings_ranking')}
    about={text('settings_ranking_about')}
    current={layout.ranking ?? unasked}
    choices={Object.entries(rankings).map(([value, name]) => ({ value, name: text(name) }))}
    choose={(value) => choose({ ranking: value }, () => chosenAs(text('settings_ranking'), text(rankings[value as keyof typeof rankings])))}
  />
)

const groupModes = {
  provider: ['groups_mode_provider', 'groups_about_provider'],
  country: ['groups_mode_country', 'groups_about_country'],
  global: ['groups_mode_global', 'groups_about_global'],
} as const

const GroupMode = ({ layout, choose }: Chosen) => (
  <Choices
    title={text('groups_title')}
    current={layout.groupMode ?? unasked}
    choices={Object.entries(groupModes).map(([value, [name, about]]) => ({ value, name: text(name), about: text(about) }))}
    choose={(value) => choose({ group_mode: value }, () => chosenAs(text('groups_title'), text(groupModes[value as keyof typeof groupModes][0])))}
  />
)

const flags = {
  group_variants: ['settings_qualities', 'settings_qualities_about', 'groupsVariants'],
  simple_names: ['settings_short_names', 'settings_short_names_about', 'simplifiesNames'],
  show_numbers: ['settings_numbers', 'settings_numbers_about', 'showsNumbers'],
} as const

function flag(key: keyof typeof flags): FunctionComponent<Chosen> {
  const [title, about, shown] = flags[key]
  return ({ layout, choose }) => (
    <Switch title={text(title)} about={text(about)} isOn={layout[shown]} turn={(isOn) => choose({ [key]: isOn ? 1 : 0 }, () => chosenAs(text(title), text(isOn ? 'settings_on' : 'settings_off')))} />
  )
}

const wholeList = (value: Value): Value => (typeof value === 'string' ? value.split(',').map((tag) => trackName(tag.trim())).join(', ') : value)

/** What a value of a setting of a profile is called, in full; two of the same name are one. */
export function valueName(key: string, value: Value): string {
  if (key === 'ui_language') return interfaceName(typeof value === 'string' && languages.some((one) => one === baseOf(value).toLowerCase()) ? baseOf(value).toLowerCase() : null)
  if (key === 'audio_languages' || key === 'subtitle_languages') return `${value === null ? trackName(null) : wholeList(value)}`
  if (key === 'accent') return accentName(value)
  if (key === 'background') return backgroundName(value)
  if (key === 'ranking') return text(rankings[(value ?? unasked) as keyof typeof rankings])
  if (key === 'group_mode') return text(groupModes[(value ?? unasked) as keyof typeof groupModes][0])
  const isOn = value === null && Object.hasOwn(flags, key) ? emptyOverlay().layoutOf('')[flags[key as keyof typeof flags][2]] : value === 1
  return text(isOn ? 'settings_on' : 'settings_off')
}

/** Those that are chosen on the page itself: their line opens nothing. */
export const areOnPage: ReadonlySet<string> = new Set(['accent', 'background', ...Object.keys(flags)])

/** How each setting of the registry is chosen, by its key. */
export const controls: Record<string, FunctionComponent<Chosen>> = {
  ui_language: InterfaceLanguage,
  audio_languages: AudioLanguage,
  subtitle_languages: SubtitleLanguage,
  accent: Accent,
  background: Backgrounds,
  ranking: Ranking,
  group_mode: GroupMode,
  group_variants: flag('group_variants'),
  simple_names: flag('simple_names'),
  show_numbers: flag('show_numbers'),
}
