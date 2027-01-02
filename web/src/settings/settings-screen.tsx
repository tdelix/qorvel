import { Chevron } from '../icons.tsx'
import { Colours } from '../colours.tsx'
import { LanguageMenu } from '../language-menu.tsx'
import { text } from '../language.ts'
import { addresses } from '../navigation.ts'
import { useSought } from './sought.ts'

/** The way to the settings of the profile, then those of this browser alone, chosen here. */
export function Settings() {
  useSought()
  return (
    <>
      <a class="row" href={addresses.profileSettings}>
        <span>
          <b>{text('site_profile_settings')}</b>
          <small>{text('site_profile_settings_about')}</small>
        </span>
        <Chevron />
      </a>
      <h2>{text('site_here')}</h2>
      <div id="setting-colours">
        <p class="hint">{text('site_theme')}</p>
        <Colours />
      </div>
      <div id="setting-language">
        <p class="hint">{text('site_language')}</p>
        <LanguageMenu />
      </div>
    </>
  )
}
