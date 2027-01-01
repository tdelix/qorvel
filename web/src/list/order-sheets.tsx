import type { ComponentChildren } from 'preact'
import { text } from '../language.ts'
import { filterShown, filters, type Filter } from '../navigation.ts'
import { Sheet } from '../sheet.tsx'
import { rankings, type Ranking } from './effective-list.ts'
import { isHiddenByGroup, isOrderedByName, orderByName, orderHidden } from './view.ts'

export const rankingNames = { country: 'list_rank_country', theme: 'list_rank_theme', country_theme: 'list_rank_country_theme' } as const satisfies Record<Ranking, string>

type Choice = { name: string; isChosen: boolean; choose(): void }

export const Choices = ({ title, choices, close, children }: { title: string; choices: Choice[]; close(): void; children?: ComponentChildren }) => (
  <Sheet title={title} close={close}>
    <div class="menu">
      {choices.map(({ name, isChosen, choose }) => (
        <button
          key={name}
          type="button"
          aria-pressed={isChosen}
          onClick={() => {
            close()
            choose()
          }}
        >
          {name}
        </button>
      ))}
    </div>
    {children}
  </Sheet>
)

/** How the groups that are not the user's own are made. */
export const RankingSheet = ({ ranking, rank, close }: { ranking: Ranking; rank(ranking: Ranking): void; close(): void }) => (
  <Choices title={text('site_list_rank')} choices={rankings.map((name) => ({ name: text(rankingNames[name]), isChosen: name === ranking, choose: () => rank(name) }))} close={close} />
)

export const OrderSheet = ({ close }: { close(): void }) => (
  <Choices title={text('site_order')} choices={[false, true].map((its) => ({ name: text(its ? 'site_order_name' : 'site_order_tv'), isChosen: isOrderedByName.value === its, choose: () => orderByName(its) }))} close={close}>
    <p class="hint">{text('site_order_about')}</p>
  </Choices>
)

export const HiddenOrderSheet = ({ close }: { close(): void }) => (
  <Choices title={text('site_hidden_order')} choices={[false, true].map((its) => ({ name: text(its ? 'site_hidden_by_group' : 'site_hidden_recent'), isChosen: isHiddenByGroup.value === its, choose: () => orderHidden(its) }))} close={close} />
)

export const filterNames = { shown: 'site_filter_shown', hidden: 'site_filter_hidden', all: 'site_filter_all' } as const satisfies Record<Filter, string>

export const FilterSheet = ({ show, close }: { show(filter: Filter): void; close(): void }) => (
  <Choices title={text('site_filter')} choices={filters.map((its) => ({ name: text(filterNames[its]), isChosen: filterShown.value === its, choose: () => show(its) }))} close={close} />
)
