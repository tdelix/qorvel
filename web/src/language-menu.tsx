import { chooseLanguage, language, languageNames, languages, text } from './language.ts'

/** The languages of the site, the one in use ticked. */
export function LanguageMenu() {
  return (
    <div class="menu" role="group" aria-label={text('settings_language')}>
      {languages.map((name) => (
        <button key={name} type="button" lang={name} aria-pressed={language.value === name} onClick={() => chooseLanguage(name)}>
          {languageNames[name]}
        </button>
      ))}
    </div>
  )
}
