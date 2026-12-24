import type { FunctionComponent } from 'preact'
import { useLayoutEffect, useRef } from 'preact/hooks'
import { Colours, themeName } from './colours.tsx'
import { BackArrow, Brand, Chevron, IconDrawing } from './icons.tsx'
import { language, languageNames, text } from './language.ts'
import { LanguageMenu } from './language-menu.tsx'
import { VaultList } from './list/vault-list.tsx'
import { addresses, iconOf, icons, parents, screen, type Screen } from './navigation.ts'
import { Home } from './home/home.tsx'
import { Pair } from './pair/pair.tsx'
import { search, SearchBar, SearchResults } from './search.tsx'
import { AddSource } from './sources/add-source.tsx'
import { Sources } from './sources/sources.tsx'
import { theme } from './theme.ts'
import { UpdateOffer } from './update.tsx'

export { keepOffline } from './update.tsx'

const titles = {
  home: 'nav_home',
  pair: 'site_pair_title',
  list: 'nav_list',
  search: 'nav_search',
  manage: 'nav_manage',
  sources: 'site_sources',
  addSource: 'source_title',
  settings: 'settings_title',
  language: 'settings_language',
  colours: 'settings_colors',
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

const contents: Record<Screen, FunctionComponent> = {
  home: () => <Home />,
  pair: () => <Pair />,
  list: () => <VaultList />,
  search: () => <SearchResults />,
  manage: () => (
    <div class="tiles">
      <a class="tile" href={addresses.sources}>
        <IconDrawing name="sources" />
        <span>{text(titles.sources)}</span>
      </a>
      <a class="tile" href={addresses.settings}>
        <IconDrawing name="manage" />
        <span>{text(titles.settings)}</span>
      </a>
    </div>
  ),
  sources: () => <Sources />,
  addSource: () => <AddSource />,
  settings: () => (
    <>
      <Row to="language" about={languageNames[language.value]} />
      <Row to="colours" about={themeName(theme.value)} />
    </>
  ),
  language: () => <LanguageMenu />,
  colours: () => <Colours />,
}

function Top() {
  const parent = parents[screen.value]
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
      {parent ? (
        <a class="round" href={addresses[parent]} aria-label={text('nav_back')}>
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
