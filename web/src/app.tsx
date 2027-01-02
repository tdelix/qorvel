import type { FunctionComponent } from 'preact'
import { useRef } from 'preact/hooks'
import { IconDrawing } from './icons.tsx'
import { text } from './language.ts'
import { News } from './list/news-screen.tsx'
import { VaultList } from './list/vault-list.tsx'
import { addresses, iconOf, icons, screen, showOnly, type Screen } from './navigation.ts'
import { Device } from './devices/device-screen.tsx'
import { Devices } from './devices/devices-screen.tsx'
import { CopyScreen } from './devices/copy-screen.tsx'
import { RemoteScreen } from './devices/remote-screen.tsx'
import { Home } from './home/home.tsx'
import { PageTop } from './page-top.tsx'
import { Playlists } from './playlists/playlists-screen.tsx'
import { Pair } from './pair/pair.tsx'
import { Words } from './pair/words.tsx'
import { titles } from './screen-titles.ts'
import { search, SearchBar, SearchResults } from './search.tsx'
import { isFollowing } from './profiles/lock.ts'
import { PinAsked } from './profiles/pin-sheet.tsx'
import { ProfileScreen } from './profiles/profile-screen.tsx'
import { Profiles } from './profiles/profiles-screen.tsx'
import { ProfileSettings } from './settings/profile-settings.tsx'
import { Settings } from './settings/settings-screen.tsx'
import { AddSource } from './sources/add-source.tsx'
import { EditSource } from './sources/edit-source.tsx'
import { SourceScreen } from './sources/source-screen.tsx'
import { Sources } from './sources/sources.tsx'
import { UpdateOffer } from './update.tsx'
import { ImportBackup } from './vault/import-backup.tsx'
import { ChangeCode } from './vault/new-code-screen.tsx'
import { VaultScreen } from './vault/vault-screen.tsx'

export { openKeptStorage } from './sync/kept-storage.ts'
export { keepOffline } from './update.tsx'

/** What can be managed, in the order of its tiles, each with its drawing. */
const managed = { sources: 'sources', playlists: 'playlists', devices: 'devices', profiles: 'profiles', vault: 'vault', settings: 'manage', hidden: 'hidden' } as const

const contents: Record<Screen, FunctionComponent> = {
  home: () => <Home />,
  pair: () => <Pair />,
  words: () => <Words />,
  news: () => <News />,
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
  source: () => <SourceScreen />,
  editSource: () => <EditSource />,
  profiles: () => <Profiles />,
  profile: () => <ProfileScreen />,
  settings: () => <Settings />,
  playlists: () => <Playlists />,
  profileSettings: () => <ProfileSettings />,
  devices: () => <Devices />,
  device: () => <Device />,
  remote: () => <RemoteScreen />,
  copyDevice: () => <CopyScreen />,
  vault: () => <VaultScreen />,
  importBackup: () => <ImportBackup />,
  newCode: () => <ChangeCode />,
  // Its address opens the list on it.
  hidden: () => <VaultList />,
}

const Icons = () => (
  <nav aria-label={text('nav_label')}>
    {icons.map((name) => (
      <a
        key={name}
        href={addresses[name]}
        aria-current={iconOf(screen.value) === name ? 'page' : undefined}
        onClick={(event) => {
          // A link to where the page is leaves the history as it is.
          if (name === 'list' && location.hash === addresses.list) showOnly('shown')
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
  // A page that comes back is only out of sight meanwhile: what was being typed in it stays.
  const isDrawn = useRef(false)
  isDrawn.current ||= !isFollowing.value
  return (
    <div class="app" hidden={isFollowing.value}>
      {isDrawn.current && (
        <>
          <PageTop />
          <main key={screen.value}>
            <Content />
          </main>
          <UpdateOffer />
          <SearchBar />
          <Icons />
        </>
      )}
      <PinAsked />
    </div>
  )
}
