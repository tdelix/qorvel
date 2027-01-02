import { text } from '../language.ts'
import type { ShownChannel, Source } from '../shared/shared.mjs'
import { Sheet } from '../sheet.tsx'
import type { Chosen } from './item-menu.ts'
import { deliveredOf, markOf } from './qualities.ts'

/** The qualities of a line in the order they are played, each to be separated, then those that were, to be put back. */
export function QualitiesSheet({ line, separated, delivered, choose, close }: { line: ShownChannel; separated: string[]; delivered: Source[]; choose(entry: Chosen): void; close(): void }) {
  const isSeveral = line.qualities.length > 1
  const button = (does: 'separate' | 'regroup', quality: string, isFirst: boolean) => {
    const named = deliveredOf(delivered, quality)?.name ?? line.name
    return (
      <button key={quality} type="button" onClick={() => choose({ does, quality, named })}>
        {text(does === 'separate' ? 'site_quality_separate' : 'site_quality_regroup', markOf(delivered, quality))}
        <small>{isFirst ? `${named} · ${text('site_quality_first')}` : named}</small>
      </button>
    )
  }
  return (
    <Sheet key="qualities" title={line.name} close={close}>
      {isSeveral && (
        <>
          <p class="hint">{text('site_quality_order', text('settings_level_light'))}</p>
          <div class="menu">{line.qualities.map((id, at) => button('separate', id, at === 0))}</div>
        </>
      )}
      {separated.length > 0 && (
        <>
          <h3>{text('site_quality_separated')}</h3>
          <div class="menu">{separated.map((id) => button('regroup', id, false))}</div>
        </>
      )}
      <p class="hint">{text('site_quality_about')}</p>
    </Sheet>
  )
}
