import type { FunctionComponent } from 'preact'
import { useLayoutEffect, useRef } from 'preact/hooks'
import { Colours, themeName } from './colours.tsx'
import { BackArrow, Brand, Chevron, IconDrawing } from './icons.tsx'
import { language, languageNames, text } from './language.ts'
import { LanguageMenu } from './language-menu.tsx'
import { VaultList } from './list/vault-list.tsx'
import { addresses, iconOf, icons, screen, wayOut, type Screen } from './navigation.ts'
import { Device } from './devices/device-screen.tsx'
import { Devices } from './devices/devices-screen.tsx'
import { HiddenItems } from './hidden/hidden-screen.tsx'
import { Home } from './home/home.tsx'
import { Playlists } from './playlists/playlists-screen.tsx'
import { Pair } from './pair/pair.tsx'
import { Words } from './pair/words.tsx'
import { search, SearchBar, SearchResults } from './search.tsx'
import { ProfileSettings } from './settings/profile-settings.tsx'
import { AddSource } from './sources/add-source.tsx'
import { Sources } from './sources/sources.tsx'
import { theme } from './theme.ts'
import { UpdateOffer } from './update.tsx'
import { ImportBackup } from './vault/import-backup.tsx'
import { ChangeCode } from './vault/new-code-screen.tsx'
import { VaultScreen } from './vault/vault-screen.tsx'

export { openKeptStorage } from './sync/kept-storage.ts'
export { keepOffline } from './update.tsx'

const titles = {
  home: 'nav_home',
  pair: 'site_pair_title',
  words: 'site_words_title',
  list: 'nav_list',
  search: 'nav_search',
  manage: 'nav_manage',
  sources: 'site_sources',
  addSource: 'source_title',
  settings: 'settings_title',
  playlists: 'site_playlists',
  devices: 'site_devices',
  device: 'site_device',
  vault: 'vault_title',
  importBackup: 'vault_backup_import',
  newCode: 'site_code_title',
  hidden: 'hidden_items_title',
  profileSettings: 'site_profile_settings',
  language: 'site_language',
  colours: 'site_theme',
} as const satisfies Record<Screen, string>

const Row = ({ to, about }: { to: Screen; about: string }) => (
  <a class="row" href={addresses[to]}>
    <span>
      <b>{text(titles[to])}</b>
      <small>{about}</small>
    </span>
    <Chevron />
  </a>
)

/** What can be managed, in the order of its tiles, each with its drawing. */
const managed = { sources: 'sources', playlists: 'playlists', devices: 'devices', vault: 'vault', settings: 'manage', hidden: 'hidden' } as const

const contents: Record<Screen, FunctionComponent> = {
  home: () => <Home />,
  pair: () => <Pair />,
  words: () => <Words />,
  list: () => <VaultList />,
  search: () => <SearchResults />,
  manage: () => (
    <div class="tiles">
      {(Object.keys(managed) as (keyof typeof managed)[]).map((name) => (
        <a key={name} class="tile" href={addresses[name]}>
          <IconDrawing name={managed[name]} />
          <span>{text(titles[name])}</span>
        </a>
      ))}
    </div>
  ),
  sources: () => <Sources />,
  addSource: () => <AddSource />,
  settings: () => (
    <>
      <Row to="profileSettings" about={text('site_profile_settings_about')} />
      <h2>{text('site_here')}</h2>
      <Row to="language" about={languageNames[language.value]} />
      <Row to="colours" about={themeName(theme.value)} />
    </>
  ),
  playlists: () => <Playlists />,
  profileSettings: () => <ProfileSettings />,
  devices: () => <Devices />,
  device: () => <Device />,
  vault: () => <VaultScreen />,
  importBackup: () => <ImportBackup />,
  newCode: () => <ChangeCode />,
  hidden: () => <HiddenItems />,
  language: () => <LanguageMenu />,
  colours: () => <Colours />,
}

function Top() {
  const out = wayOut(screen.value)
  const title = useRef<HTMLHeadingElement>(null)
  const drawn = useRef(screen.value)
  const name = text(titles[screen.value])
  useLayoutEffect(() => {
    document.title = `${name} · QorveL`
    // A screen reader starts at the top of the new screen, except in the search, where the field has the focus.
    if (drawn.current !== screen.value && screen.value !== 'search') title.current?.focus()
    drawn.current = screen.value
  }, [name, screen.value])
  return (
    <header class="top">
      {out ? (
        <a
          class="round"
          href={addresses[out.to]}
          aria-label={text('nav_back')}
          onClick={(event) => {
            if (!out.isBack) return
            event.preventDefault()
            history.back()
          }}
        >
          <BackArrow />
        </a>
      ) : (
        <Brand />
      )}
      <h1 ref={title} tabIndex={-1}>
        {name}
      </h1>
    </header>
  )
}

const Icons = () => (
  <nav aria-label={text('nav_label')}>
    {icons.map((name) => (
      <a
        key={name}
        href={addresses[name]}
        aria-current={iconOf(screen.value) === name ? 'page' : undefined}
        onClick={(event) => {
          if (name !== 'search') return
          event.preventDefault()
          search()
        }}
      >
        <IconDrawing name={name} />
        <span>{text(titles[name])}</span>
      </a>
    ))}
  </nav>
)

export function App() {
  const Content = contents[screen.value]
  return (
    <div class="app">
      <Top />
      <main key={screen.value}>
        <Content />
      </main>
      <UpdateOffer />
      <SearchBar />
      <Icons />
    </div>
  )
}
