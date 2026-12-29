import { effect, signal, type ReadonlySignal } from '@preact/signals'
import { readChoice, saveChoice } from './saved.ts'

export const themes = ['dark', 'light'] as const
export type Theme = (typeof themes)[number]

/** `--bg` of each theme in styles.css. */
const backgrounds: Record<Theme, string> = { dark: '#0b1524', light: '#f6f1e6' }

const saved = readChoice('theme')
const chosen = signal<Theme>(themes.find((name) => name === saved) ?? 'dark')

/** Dark unless light was chosen, whatever the device prefers: the same look as on the TV. */
export const theme: ReadonlySignal<Theme> = chosen

export function chooseTheme(name: Theme): void {
  chosen.value = name
  saveChoice('theme', name)
}

effect(() => {
  document.documentElement.dataset['theme'] = chosen.value
  // The bars of the browser around the page.
  document.querySelector('meta[name=theme-color]')?.setAttribute('content', backgrounds[chosen.value])
})
