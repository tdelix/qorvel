import { useMemo, useRef } from 'preact/hooks'
import { language, text } from '../language.ts'
import { WithList } from '../list/vault-list.tsx'
import { WithProfile } from '../list/with-profile.tsx'
import { hiddenLines, itemOf } from './hidden-lines.ts'
import { ItemsToShow, type OfProfile } from './items-to-show.tsx'

/** What the open profile hid, for it to be shown again. */
export const HiddenItems = () => (
  <WithList>
    {(listed, makeOn) => (
      <WithProfile profiles={listed.overlay.profiles} none={text('hidden_items_none')}>
        {(profile, isAlone) => <HiddenList key={profile.id} {...listed} makeOn={makeOn} profile={profile} isAlone={isAlone} />}
      </WithProfile>
    )}
  </WithList>
)

function HiddenList({ overlay, read, isMissing, makeOn, profile, isAlone }: OfProfile) {
  const items = useMemo(() => hiddenLines(overlay, profile.id, read).map(itemOf), [overlay, profile.id, read, language.value])
  const none = useRef<HTMLParagraphElement>(null)
  return (
    <>
      <div role="status">{isMissing && <p class="card">{text('vault_missing')}</p>}</div>
      {!isAlone && <p class="hint">{profile.name}</p>}
      {items.length === 0 && (
        <p ref={none} class="hint" tabIndex={-1}>
          {text('hidden_items_none')}
        </p>
      )}
      <ItemsToShow overlay={overlay} makeOn={makeOn} profile={profile} items={items} rest={none} />
    </>
  )
}
