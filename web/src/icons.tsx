import type { ComponentChildren } from 'preact'
import type { Icon } from './navigation.ts'

// Drawn here rather than typed as symbols: a phone shows some of those as coloured emoji.
const Drawing = ({ children }: { children: ComponentChildren }) => (
  <svg class="icon" viewBox="0 0 24 24" aria-hidden="true">
    {children}
  </svg>
)

const gearTeeth = 'M12 2.5v3M12 18.5v3M2.5 12h3M18.5 12h3M5.3 5.3l2.1 2.1M16.6 16.6l2.1 2.1M5.3 18.7l2.1-2.1M16.6 7.4l2.1-2.1'

const drawings: Record<Icon | 'sources' | 'playlists' | 'devices' | 'profiles' | 'vault' | 'hidden', ComponentChildren> = {
  home: <path d="M4 11.5 12 4l8 7.5V20H4z" />,
  list: <path d="M4 5.5h16M4 12h16M4 18.5h16" />,
  search: (
    <>
      <circle cx="10.5" cy="10.5" r="6" />
      <path d="m15 15 5.5 5.5" />
    </>
  ),
  sources: <path d="M12 3.5v11M7.5 10l4.5 4.5 4.5-4.5M4 16.5v4h16v-4" />,
  // The dial that tells a playlist on the TV.
  playlists: (
    <>
      <circle cx="12" cy="12" r="9" />
      <path d="m12 12 4-4M12 3v2M21 12h-2M12 21v-2M3 12h2" />
    </>
  ),
  devices: <path d="M3 5h18v11H3zM8 20h8" />,
  profiles: (
    <>
      <circle cx="9" cy="8.5" r="3.5" />
      <path d="M2.5 19.5c.6-3.6 3-5.5 6.5-5.5s5.9 1.9 6.5 5.5M15.5 5.2a3.5 3.5 0 0 1 0 6.6M17.5 14.3c2.3.6 3.600 2.300 4 5.200" />
    </>
  ),
  // A closed padlock.
  vault: <path d="M5 10.5h14V20H5zM8 10.5V8a4 4 0 0 1 8 0v2.5M12 14v2.5" />,
  hidden: (
    <>
      <path d="M3 12c2-3.8 5.2-6 9-6s7 2.2 9 6c-2 3.8-5.2 6-9 6s-7-2.2-9-6z" />
      <circle cx="12" cy="12" r="2.6" />
      <path d="m4.5 19.5 15-15" />
    </>
  ),
  manage: (
    <>
      <circle cx="12" cy="12" r="6.5" />
      <circle cx="12" cy="12" r="1.8" />
      <path d={gearTeeth} />
    </>
  ),
}

export const IconDrawing = ({ name }: { name: keyof typeof drawings }) => <Drawing>{drawings[name]}</Drawing>
export const BackArrow = () => (
  <Drawing>
    <path d="m14.5 6-6 6 6 6" />
  </Drawing>
)
export const More = () => (
  <Drawing>
    <circle cx="5.5" cy="12" r="1.2" />
    <circle cx="12" cy="12" r="1.2" />
    <circle cx="18.5" cy="12" r="1.2" />
  </Drawing>
)
export const Grip = () => (
  <Drawing>
    {[6, 12, 18].map((y) => [9, 15].map((x) => <circle key={`${x} ${y}`} cx={x} cy={y} r="1.2" />))}
  </Drawing>
)
export const Chevron = () => (
  <Drawing>
    <path d="m9.5 6 6 6-6 6" />
  </Drawing>
)
export const Lock = () => (
  <Drawing>
    <path d="M6 11h12v9H6zM8.5 11V8a3.5 3.5 0 0 1 7 0v3" />
  </Drawing>
)
export const Up = () => (
  <Drawing>
    <path d="m6 14.5 6-6 6 6" />
  </Drawing>
)
export const Down = () => (
  <Drawing>
    <path d="m6 9.5 6 6 6-6" />
  </Drawing>
)
export const Cross = () => (
  <Drawing>
    <path d="m6 6 12 12M18 6 6 18" />
  </Drawing>
)

export const Eye = () => (
  <Drawing>
    <path d="M3 12c2-3.8 5.2-6 9-6s7 2.2 9 6c-2 3.8-5.2 6-9 6s-7-2.2-9-6z" />
    <circle cx="12" cy="12" r="2.6" />
  </Drawing>
)
/** What shows with what does not. */
export const Both = () => (
  <Drawing>
    <path d="M4 7h9M17 7h3M4 17h3M11 17h9M4 12h3M11 12h9" />
    <circle cx="15" cy="7" r="1.8" />
    <circle cx="9" cy="17" r="1.8" />
    <circle cx="9" cy="12" r="1.8" />
  </Drawing>
)
export const Sort = () => (
  <Drawing>
    <path d="M8 4v15m0 0-3.5-3.5M8 19l3.5-3.5M14 6h6M14 11h5M14 16h3" />
  </Drawing>
)
export const Move = () => (
  <Drawing>
    <path d="M12 3v18M12 3 8.5 6.5M12 3l3.5 3.5M12 21l-3.5-3.5M12 21l3.5-3.5M4 12h16" />
  </Drawing>
)
const star = 'm12 3.5 2.6 5.4 5.9.8-4.3 4.1 1 5.9-5.2-2.8-5.2 2.8 1-5.9L3.5 9.7l5.9-.8z'
/** A list that something is added to. */
export const Plus = () => (
  <Drawing>
    <path d="M4 6h11M4 11h11M4 16h6M17 13v7M13.5 16.5h7" />
  </Drawing>
)
export const Star = () => (
  <Drawing>
    <path d={star} />
  </Drawing>
)
/** Beside a name, whose size it has. */
export const StarMark = ({ label }: { label: string }) => (
  <svg class="star" viewBox="0 0 24 24" role="img" aria-label={label}>
    <path d={star} />
  </svg>
)

/** The sign of QorveL in its ring: the same outlines as in the app. */
export const Brand = () => (
  <svg class="brand" viewBox="0 0 120 120" aria-hidden="true">
    <circle class="ring" cx="60" cy="60" r="52" />
    <circle class="arc" cx="60" cy="60" r="52" pathLength="100" stroke-dasharray="72 100" transform="rotate(-90 60 60)" />
    <g class="sign" transform="translate(20 18) scale(.8)">
      <path d="M20 19h60a3 3 0 0 1 3 3v5a3 3 0 0 1-3 3h-60a3 3 0 0 1-3-3v-5a3 3 0 0 1 3-3z" />
      <path d="M17 36h15l18 29 18-29h15L50 85z" />
    </g>
  </svg>
)

/** The ring of the vault, whole once it is open. */
export const VaultRing = () => (
  <svg class="brand vault" viewBox="0 0 120 120" aria-hidden="true">
    <circle class="arc" cx="60" cy="60" r="52" />
    <path class="sign" d="M42 56h36a5 5 0 0 1 5 5v22a5 5 0 0 1-5 5H42a5 5 0 0 1-5-5V61a5 5 0 0 1 5-5z" />
    <path class="shackle" d="M46 56V44a14 14 0 0 1 27-5" />
  </svg>
)
