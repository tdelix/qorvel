import { text } from './language.ts'
import { chooseTheme, theme, themes, type Theme } from './theme.ts'

export const themeName = (name: Theme) => text(name === 'dark' ? 'site_theme_dark' : 'site_theme_light')

export function Colours() {
  return (
    <>
      <h2>{text('site_theme')}</h2>
      <div class="segments" role="group" aria-label={text('site_theme')}>
        {themes.map((name) => (
          <button key={name} type="button" aria-pressed={theme.value === name} onClick={() => chooseTheme(name)}>
            {themeName(name)}
          </button>
        ))}
      </div>
    </>
  )
}
