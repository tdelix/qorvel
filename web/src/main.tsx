import { render } from 'preact'
import { openLanguage } from './language.ts'
import { Refused } from './refused.tsx'
import { findRefusal } from './requirements.ts'
import './styles.css'
import './theme.ts'

const root = document.getElementById('app')
if (!root) throw new Error('index.html has no #app element')

const [refusal] = await Promise.all([findRefusal(), openLanguage()])
if (refusal) {
  render(<Refused why={refusal} />, root)
} else {
  // Apart, so that a browser too old for the site only reads what tells it so.
  const { App, keepOffline, openKeptStorage } = await import('./app.tsx')
  render(<App />, root)
  // Each screen tells by itself of a vault that does not open.
  openKeptStorage().catch(() => {})
  if (import.meta.env.PROD) await keepOffline()
}
