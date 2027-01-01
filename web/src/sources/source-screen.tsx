import type { ComponentChildren } from 'preact'
import { Unsent } from '../home/unsent.tsx'
import type { VaultSummary } from '../home/vault-summary.ts'
import { WithVault } from '../home/vault.tsx'
import { moment, plural, text } from '../language.ts'
import { WhichProfile } from '../list/list-screen.tsx'
import { profileToOpen } from '../list/profile-choice.ts'
import { addresses, editSourceAddress, sourceShown } from '../navigation.ts'
import { HeldBack } from '../profiles/held-back.tsx'
import { isHeld } from '../profiles/lock.ts'
import { useChannelCounts } from './channel-counts.ts'
import { DeleteSource } from './delete-source.tsx'
import { detailOf, hostOf, type SourceDetail } from './source-detail.ts'
import { offsetName, refreshName, typeName } from './source-words.ts'
import { WaitingSource } from './sources.tsx'
import { ToldHere } from './told-next.tsx'

/** One source of the vault, whichever the address names: `children` is what there is of it. */
export const OneSource = ({ children }: { children: (vault: VaultSummary, source: SourceDetail) => ComponentChildren }) => (
  <WithVault>
    {(vault) => {
      const source = detailOf(vault.overlay, sourceShown.value)
      return source ? children(vault, source) : <Gone />
    }}
  </WithVault>
)

/**
 * `children`, what changes a source, or why there is nothing to change it with. Whoever is there is asked first when it is not known, for a child not to pass for nobody. No profile may be left,
 * two devices having each deleted the last one that the other kept: then it is for whoever is there, unless something is still to come here, which may be the profile of a child.
 * A source is of no profile: one whose PIN is to be given does not close it, and what was typed stays.
 */
export function ToChange({ vault: { profiles, overlay, isMissing }, children }: { vault: VaultSummary; children: ComponentChildren }) {
  if (profiles.length === 0) return isMissing ? <p class="hint">{text('site_source_no_profile')}</p> : <>{children}</>
  const profile = profileToOpen(profiles)
  if (!profile) return <WhichProfile overlay={overlay} />
  return isHeld(overlay, profile.id) ? <HeldBack why="site_source_child" /> : <>{children}</>
}

const Gone = () => (
  <>
    <p class="hint">{text('site_source_gone')}</p>
    <a class="secondary" href={addresses.sources}>
      {text('site_sources')}
    </a>
  </>
)

export const SourceScreen = () => (
  <>
    <OneSource>{(vault, source) => <About key={source.id} vault={vault} source={source} />}</OneSource>
    <ToldHere to="source" />
  </>
)

function About({ vault, source }: { vault: VaultSummary; source: SourceDetail }) {
  const { overlay, unsent, isMissing } = vault
  const { id, name, index, access, isFile, offsetMinutes, refreshMillis } = source
  const counts = useChannelCounts(overlay)
  const channels = counts?.get(id) ?? null
  const host = access && hostOf(access)
  return (
    <>
      <div role="status">{isMissing && <p class="card">{text('vault_missing')}</p>}</div>
      <Unsent count={unsent} />
      <h2 class="question name">{name}</h2>
      {!index && <WaitingSource name={name} />}
      <Row title={text('site_source_kind')}>
        <small>{typeName(source) ?? text('site_source_no_access')}</small>
      </Row>
      {host && (
        <Row title={text('site_source_where')}>
          <small class="name">{host}</small>
        </Row>
      )}
      {index && (
        <Row title={text('site_source_channels')}>
          {/* Its place is kept while they are counted. */}
          <small>{channels !== null ? plural('sources_channels', channels) : counts ? text('site_source_channels_unknown') : '…'}</small>
          <small>{text('site_list_changed_at', moment(new Date(index.madeAt), new Date()))}</small>
        </Row>
      )}
      {!isFile && (
        <Row title={text('sources_interval')}>
          <small>{refreshName(refreshMillis)}</small>
        </Row>
      )}
      <Row title={text('sources_offset')}>
        <small>{offsetName(offsetMinutes)}</small>
      </Row>
      <ToChange vault={vault}>
        <a class="secondary next" href={editSourceAddress(id)}>
          {text('site_source_edit')}
        </a>
        <DeleteSource vault={vault} source={source} channels={channels} />
      </ToChange>
    </>
  )
}

const Row = ({ title, children }: { title: string; children: ComponentChildren }) => (
  <div class="row about">
    <span>
      <b>{title}</b>
      {children}
    </span>
  </div>
)
